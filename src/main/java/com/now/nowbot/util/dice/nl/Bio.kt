package com.now.nowbot.util.dice.nl

internal class Bio(private val tags: List<String>) {
    private val outside = tags.indexOf("O")
    private val option = tags.indexOf("B-OPTION")
    private val continuation = tags.indexOf("I-OPTION")
    private val begin = IntArray(tags.size) { i ->
        if (tags[i].startsWith("I-")) tags.indexOf("B-" + tags[i].substring(2)) else -1
    }

    private fun path(intent: String, codepoints: IntArray, logits: FloatArray): IntArray {
        val k = tags.size
        val from = IntArray(codepoints.size * k)
        var prev = DoubleArray(k)
        var next = DoubleArray(k)
        val allowed = BooleanArray(k) { it == outside || relevant(intent, tags[it].substring(2)) }
        var best = outside
        var separator = outside
        for (pos in codepoints.indices) {
            var top = outside
            // Keep ASCII names and combining sequences in one option.
            val contiguous = pos > 0 && (word(codepoints[pos - 1]) && word(codepoints[pos]) ||
                    Character.getType(codepoints[pos]) == Character.NON_SPACING_MARK.toInt())
            for (t in tags.indices) {
                if (!allowed[t] || contiguous && t == option || begin[t] >= 0 && pos == 0) {
                    next[t] = Double.NEGATIVE_INFINITY
                    continue
                }
                val source = when {
                    begin[t] >= 0 -> if (prev[begin[t]] > prev[t]) begin[t] else t
                    t == option || contiguous && t != continuation -> separator
                    else -> best
                }
                from[pos * k + t] = source
                next[t] = prev[source] + logits[(pos + 1) * k + t]
            }
            separator = outside
            for (t in tags.indices) {
                if (next[t] > next[top]) top = t
                if (t != option && begin[t] != option && next[t] > next[separator]) separator = t
            }
            best = top
            val tmp = prev
            prev = next
            next = tmp
        }
        val path = IntArray(codepoints.size)
        for (i in path.indices.reversed()) {
            path[i] = best
            best = from[i * k + best]
        }
        return path
    }

    private fun word(cp: Int) = cp <= 127 && (Character.isLetterOrDigit(cp) || cp == '_'.code)

    fun decode(intent: String, body: String, n: Int, logits: FloatArray): List<Span> {
        val codepoints = body.codePoints().toArray()
        val path = path(intent, codepoints, logits)
        val offsets = IntArray(n + 1)
        for (i in 0 until n) offsets[i + 1] = offsets[i] + Character.charCount(codepoints[i])
        val spans = mutableListOf<Span>()
        var i = 0
        while (i < n) {
            var start = i++
            val tag = path[start]
            if (tag == outside) continue
            while (i < n && begin[path[i]] == tag) i++
            val role = tags[tag].substring(2)
            var end = i
            while (start < end && DiceNL.space(codepoints[start])) start++
            while (end > start && DiceNL.space(codepoints[end - 1])) end--
            if (start < end) spans.add(Span(role, start, end, body.substring(offsets[start], offsets[end])))
        }
        return spans
    }

    private fun relevant(intent: String, role: String): Boolean = when (role) {
        "OPTION" -> intent == "CHOICE" || intent == "COMPARE"
        "CRITERION" -> intent == "COMPARE"
        "CONDITION", "CONSEQUENCE" -> intent == "CONDITIONAL"
        "PREDICATE", "OBJECT" -> intent == "WHETHER" || intent == "REAL"
        "UNIT" -> when (intent) {
            "RANK", "COUNT", "AMOUNT", "PROBABILITY", "ACCURACY", "DURATION", "CLOCK", "DATE", "AGE", "LIFETIME", "RANGE" -> true
            else -> false
        }

        "VALUE" -> intent == "SCORE" || intent == "DURATION"
        "LOWER", "UPPER", "OPERATOR" -> when (intent) {
            "RANGE", "DURATION", "AGE", "LIFETIME", "COUNT", "AMOUNT", "RANK" -> true
            else -> false
        }

        else -> intent != "SCORE" && intent != "RANGE"
    }
}
