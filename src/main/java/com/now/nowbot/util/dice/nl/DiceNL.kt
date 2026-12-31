package com.now.nowbot.util.dice.nl

import ai.onnxruntime.*
import com.now.nowbot.util.JacksonUtil
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.LongBuffer

class DiceNL(model: ByteArray) : AutoCloseable {
    private val session: OrtSession
    private val vocab = HashMap<Int, Int>()
    private val decoder: Decoder

    constructor() : this(resource())

    init {
        try {
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(1)
                options.setInterOpNumThreads(1)
                session = ENV.createSession(model, options)
                try {
                    decoder = loadDecoder()
                } catch (e: Exception) {
                    if (e is RuntimeException || e is OrtException) session.close()
                    throw e
                }
            }
        } catch (e: OrtException) {
            throw IllegalStateException("Cannot initialize DiceNL", e)
        }
    }

    private fun loadDecoder(): Decoder {
        val meta = session.metadata.customMetadata
        FORMAT.forEach { (key, value) -> checkModel(value == meta[key], key) }
        val words = strings(meta, "vocab")
        checkModel(words.size > 3 && words.take(3) == SPECIAL, "special tokens")
        for (i in 3 until words.size) {
            val token = words[i]
            checkModel(token.codePointCount(0, token.length) == 1, "vocab token")
            val cp = token.codePointAt(0)
            checkModel(Character.getType(cp) != Character.SURROGATE.toInt() && vocab.put(cp, i) == null, "vocab")
        }

        val decoder = Decoder(meta)
        val inputs = session.inputInfo
        val outputs = session.outputInfo
        checkModel(inputs.keys == setOf("tokens", "attention_mask"), "inputs")
        checkModel(outputs.keys == Decoder.HEADS.toSet(), "outputs")
        inputs.forEach { (name, node) -> tensor(name, node.info, OnnxJavaType.INT64, longArrayOf(-1, -1)) }
        Decoder.HEADS.forEachIndexed { h, name ->
            tensor(name, outputs.getValue(name).info, OnnxJavaType.FLOAT, decoder.shape(h, -1))
        }
        return decoder
    }

    fun parse(body: String): JsonNode {
        val text = body.trim { space(it.code) }
        val n = text.codePointCount(0, text.length)
        require(n in 1..MAX_CHARS) { "Expected 1-$MAX_CHARS code points" }
        return try {
            decoder.decode(text, n, run(text, n + 1))
        } catch (e: OrtException) {
            throw IllegalStateException("DiceNL inference failed", e)
        }
    }

    private fun run(body: String, width: Int): Array<FloatArray> {
        val ids = LongArray(width)
        val mask = LongArray(width) { 1L }
        ids[0] = 2L
        var offset = 0
        for (i in 1 until width) {
            val cp = body.codePointAt(offset)
            require(Character.getType(cp) != Character.SURROGATE.toInt()) { "Unpaired surrogate" }
            ids[i] = (vocab[cp] ?: 1).toLong()
            offset += Character.charCount(cp)
        }
        val shape = longArrayOf(1, width.toLong())
        OnnxTensor.createTensor(ENV, LongBuffer.wrap(ids), shape).use { tokens ->
            OnnxTensor.createTensor(ENV, LongBuffer.wrap(mask), shape).use { attention ->
                session.run(mapOf("tokens" to tokens, "attention_mask" to attention)).use { result ->
                    return Array(Decoder.HEADS.size) { h ->
                        val name = Decoder.HEADS[h]
                        val output = result.get(name).orElseThrow() as OnnxTensor
                        tensor(name, output.info, OnnxJavaType.FLOAT, decoder.shape(h, width))
                        val buffer = output.floatBuffer
                        FloatArray(buffer.remaining()).also { buffer.get(it) }
                    }
                }
            }
        }
    }

    override fun close() {
        try {
            session.close()
        } catch (e: OrtException) {
            throw IllegalStateException("Cannot close DiceNL", e)
        }
    }

    companion object {
        internal const val MAX_CHARS = 256
        private const val RESOURCE = "/static/onnx/dicenl.onnx"
        private val ENV = OrtEnvironment.getEnvironment()
        private val FORMAT = mapOf(
            "version" to "dicenl-1", "ir_version" to "1", "max_chars" to MAX_CHARS.toString(),
            "preprocessing" to "codepoint-v1", "pad_id" to "0", "unk_id" to "1", "cls_id" to "2"
        )
        private val SPECIAL = listOf("[PAD]", "[UNK]", "[CLS]")

        private fun resource(): ByteArray = try {
            DiceNL::class.java.getResourceAsStream(RESOURCE)?.use { it.readAllBytes() }
                ?: error("Missing classpath resource: $RESOURCE")
        } catch (e: IOException) {
            throw UncheckedIOException(e)
        }

        internal fun strings(meta: Map<String, String>, key: String): List<String> {
            checkModel(meta.containsKey(key), key)
            val values = JacksonUtil.toNode(meta[key])
            checkModel(values.isArray, key)
            return values.valueStream().map {
                checkModel(it.isString, key)
                it.asString()
            }.toList()
        }

        private fun tensor(name: String, info: ValueInfo, type: OnnxJavaType, expected: LongArray) {
            check(info is TensorInfo) { "Invalid DiceNL model: $name" }
            val shape = info.shape
            if (expected[0] == -1L && shape.firstOrNull() == 1L) expected[0] = 1L
            checkModel(info.type == type && shape.contentEquals(expected), name)
        }

        internal fun space(cp: Int) = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0x85
    }
}

internal fun checkModel(ok: Boolean, key: String) {
    check(ok) { "Invalid DiceNL model: $key" }
}
