package com.now.nowbot.util.score.nl

import ai.onnxruntime.OrtException
import java.io.IOException
import java.util.*

class ScoreNL @Throws(IOException::class, OrtException::class) constructor() : AutoCloseable {
    private val model = ScoreNL::class.java.getResourceAsStream("/static/onnx/scorenl.onnx").use {
        if (it == null) throw IOException("Missing classpath resource: static/onnx/scorenl.onnx")
        Classifier(it.readAllBytes())
    }

    private fun inspect(n: Node, depth: Int, ids: BitSet): Int {
        require(depth <= 8) { "Tree depth exceeds 8" }
        if (n.id > 0) ids.set(n.id)
        return 1 + n.children.sumOf { inspect(it, depth + 1, ids) }
    }

    @Throws(OrtException::class)
    fun parse(raw: String): Result = infer(model.segmenter.split(raw))

    @Throws(OrtException::class)
    fun parseParts(parts: List<String>): Result {
        require(parts.size <= 33 && parts.none { it.length > 512 }) { "Input too long" }
        val checked = model.segmenter.split(parts.joinToString(""))
        require(checked == parts) { "Segmenter version mismatch" }
        return infer(checked)
    }

    private fun infer(parts: List<String>): Result {
        require(parts.size <= 33) { "More than 16 parts" }
        val inputs = (1 until parts.lastIndex).map { i ->
            val s = parts[i]
            if (i % 2 == 1) {
                val normalized = Mods.aliases(s)
                if (i == 1) normalized else Atoms.contextualInput(parts[i - 2], Logic.gap(parts[i - 1]), normalized)
            } else if (Classifier.clean(parts[i + 1]).startsWith("还是")) {
                "~:" + parts.subList(i - 2, minOf(i + 4, parts.size)).joinToString("")
            } else "~" + Logic.words(Logic.gap(s))
        }
        val root = Logic().build(parts, inputs, model.classify(inputs))
        val trees = if (root.op == "CHOICE") root.children else listOf(root)
        for (tree in trees) {
            val ids = BitSet()
            require(inspect(tree, 1, ids) <= 64 && ids.cardinality() == parts.size / 2) {
                "Incomplete or oversized tree"
            }
        }
        return Result(parts, root, Preview.from(root))
    }

    @Throws(OrtException::class)
    override fun close() = model.close()

    @JvmRecord
    data class Span(val start: Int, val end: Int, val text: String) {
        override fun toString() = "Span[start=$start, end=$end, text=$text]"
    }

    @JvmRecord
    data class Result(val parts: List<String>, val root: Node, val preview: Preview) {
        override fun toString() = "Result[parts=$parts, root=$root, preview=$preview]"

        fun scoreIR() = root.scoreIR()

        fun span(id: Int): Span {
            require(id in 1..parts.size / 2) { "Unknown part" }
            val index = 2 * id - 1
            val start = parts.subList(0, index).sumOf { it.length }
            val text = parts[index]
            return Span(start, start + text.length, text)
        }
    }
}
