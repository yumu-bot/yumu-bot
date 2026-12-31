package com.now.nowbot.util.score.nl

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import java.text.Normalizer
import java.util.regex.Matcher
import java.util.regex.Pattern

internal class Classifier(model: ByteArray) : AutoCloseable {
    companion object {
        val NUMBER: Pattern = Pattern.compile("[0-9]+(?:\\.[0-9]+)?")
        private val ENV = OrtEnvironment.getEnvironment()
        private val BLANK = Pattern.compile("[\\s\\p{Z}]+")
        private val JUDGEMENT = Pattern.compile("50|100|200|300|320")

        fun clean(text: String): String =
            BLANK.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()).replaceAll("")

        fun judgement(text: String, m: Matcher): Boolean {
            if (!JUDGEMENT.matcher(m.group()).matches()) return false
            val left = text.substring(0, m.start()).trimEnd(Character::isWhitespace)
            val right = text.substring(m.end()).trimStart(Character::isWhitespace)
            return left.endsWith("n") || left.endsWith("count") ||
                    (left.endsWith("判定") && !left.matches(Regex(".*[0-9]判定"))) || right.startsWith("判定") ||
                    right.startsWith("的个数") || right.startsWith("的数量") || right.startsWith("的次数") ||
                    right.startsWith("判的个数") || right.startsWith("判数")
        }
    }

    val segmenter: Segmenter
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        ENV.createSession(model, options)
    }
    private val vocab = HashMap<String, Int>()
    private val fields: Array<String>
    private val actions: Array<String>
    private val links: Array<String>

    init {
        try {
            val meta = session.metadata.customMetadata
            require(meta["version"] in listOf("scorenl-1", "scorenl-1.1")) { "Not a supported ScoreNL model" }
            val newline = Pattern.compile("\n")
            for (gram in newline.split(meta["vocab"]!!)) vocab[gram] = vocab.size + 1
            fields = newline.split(meta["field"]!!)
            actions = newline.split(meta["action"]!!)
            links = newline.split(meta["link"]!!)
            segmenter = Segmenter(newline.split(meta["connectors"]!!))
        } catch (e: Exception) {
            if (e is RuntimeException || e is OrtException) session.close()
            throw e
        }
    }

    private fun best(logits: FloatArray): Int {
        var best = 0
        for (i in logits.indices) {
            check(logits[i].isFinite()) { "Non-finite ONNX output" }
            if (logits[i] > logits[best]) best = i
        }
        return best
    }

    private fun score(logits: FloatArray, best: Int): Double {
        var sum = 0.0
        for (v in logits) sum += Math.exp((v - logits[best]).toDouble())
        return 1.0 / sum
    }

    private fun encode(raw: String): List<Int> {
        val text = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
        val m = NUMBER.matcher(text)
        val word = StringBuilder("^")
        while (m.find()) m.appendReplacement(word, if (judgement(text, m)) m.group() else "#")
        val compact = BLANK.matcher(m.appendTail(word).append('$')).replaceAll("")
        val ids = mutableListOf<Int>()
        for (n in 1..3) {
            for (i in 0..compact.length - n) {
                vocab[compact.substring(i, i + n)]?.let { ids.add(it) }
            }
        }
        return ids
    }

    @Suppress("UNCHECKED_CAST")
    fun classify(text: List<String>): List<Prediction> {
        val ids = text.map(::encode)
        val width = ids.maxOf { it.size } + 1
        val values = Array(ids.size) { LongArray(width) }
        for (i in ids.indices) {
            for (j in ids[i].indices) values[i][j] = ids[i][j].toLong()
        }
        OnnxTensor.createTensor(ENV, values).use { input ->
            session.run(mapOf("tokens" to input)).use { result ->
                val field = result.get("field").orElseThrow().value as Array<FloatArray>
                val action = result.get("action").orElseThrow().value as Array<FloatArray>
                val link = result.get("link").orElseThrow().value as Array<FloatArray>
                return ids.indices.map { i ->
                    val f = best(field[i])
                    val a = best(action[i])
                    Prediction(fields[f], actions[a], links[best(link[i])], score(field[i], f), score(action[i], a))
                }
            }
        }
    }

    override fun close() = session.close()

    data class Prediction(
        val field: String,
        val action: String,
        val link: String,
        val fieldScore: Double,
        val actionScore: Double
    )
}
