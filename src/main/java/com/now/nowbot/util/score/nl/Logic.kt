package com.now.nowbot.util.score.nl

internal class Logic {
    private val tokens = mutableListOf<Token>()
    private val doubts = mutableListOf<Doubt>()
    private var pos = 0
    private var variant = 0

    companion object {
        fun gap(text: String): String = Classifier.clean(text).replace('\u3001', ',').replace('\u3002', ';')
            .replace(Regex("(?:只看|只要|只留|筛选|满足)(?=\\()|(?<=\\))(?:的成绩|的)$"), "")
            .replace(Regex("(?:不要|并非|非|不是|排除|不满足|不)(?=\\()"), "!")

        fun words(gap: String) = gap.replace(Regex("[!()]"), "")

        private fun invalid() = IllegalArgumentException("Invalid or incomplete logical structure")
    }

    fun build(parts: List<String>, inputs: List<String>, predictions: List<Classifier.Prediction>): Node {
        val count = parts.size / 2
        val atoms = MutableList(count) { i -> Atoms.decode(inputs[2 * i], i + 1, predictions[2 * i]) }
        for (i in 0..count) {
            var gap = gap(parts[2 * i])
            while (gap.startsWith(")")) {
                tokens.add(Token(")", 0))
                gap = gap.substring(1)
            }
            val words = words(gap)
            if (i == count) {
                if (!gap.matches(Regex("[,;]*"))) throw invalid()
                break
            }
            if (i > 0) {
                var relation = predictions[2 * i - 1].link
                if (gap == "+" || (gap.isEmpty() && atoms[i - 1].field == "lazer" && atoms[i].field == "mod")) {
                    relation = "AND"
                }
                if ('|' in words || '&' in words) {
                    relation = when (words) {
                        "||", "|" -> "OR"
                        "&&", "&" -> "AND"
                        else -> throw invalid()
                    }
                }
                if (relation == "RANK_TAIL") {
                    if (Classifier.clean(parts[2 * i + 1]) != "还是a" || atoms[i].field != "rank") throw invalid()
                    atoms[i] = Node.atom("GE", i + 1, "rank", "A")
                    relation = "LOCAL"
                }
                tokens.add(Token(relation, i + 1))
            } else if (!words.matches(Regex("[,;]*(?:要么|既要)?"))) throw invalid()
            if (!gap.startsWith(words)) throw invalid()
            for (j in words.length until gap.length) {
                val c = gap[j]
                if (c != '!' && c != '(') throw invalid()
                tokens.add(Token(c.toString(), 0))
            }
            tokens.add(Token("ATOM", i + 1, atoms[i]))
        }
        val local = parse(0)
        if (doubts.isEmpty()) return local
        if (doubts.size > 1 || local.uncertain()) return parse(2)
        val d = doubts[0]
        return Node.choice(d.id, d.reason, local, parse(1))
    }

    private fun parse(variant: Int): Node {
        pos = 0
        this.variant = variant
        val root = expression(0)
        if (pos != tokens.size) throw invalid()
        return root
    }

    private fun term(depth: Int): Node {
        if (depth > 8 || pos >= tokens.size) throw invalid()
        val t = tokens[pos++]
        return when (t.op) {
            "!" -> Node.not(term(depth + 1))
            "(" -> {
                val nested = expression(depth + 1)
                if (pos >= tokens.size || tokens[pos++].op != ")") throw invalid()
                nested
            }

            "ATOM" -> {
                val n = t.atom!!
                if (n.op != "CHOICE") return n
                if (variant == 0) doubts.add(Doubt(n.id, n.value))
                if (variant == 2) Node.unknown(n.id, "mod", n.value) else n.children[variant]
            }

            else -> throw invalid()
        }
    }

    private fun expression(depth: Int): Node {
        val branches = mutableListOf(term(depth))
        var focus = -1
        while (pos < tokens.size && tokens[pos].op != ")") {
            val link = tokens[pos++]
            var right = term(depth)
            var relation = link.op
            if (relation == "OR") {
                branches.add(right)
                focus = -1
                continue
            }
            val last = branches.lastIndex
            if (relation == "PAUSE" && last > 0 && focus < 0) {
                when (variant) {
                    0 -> doubts.add(Doubt(link.id, "AMBIGUOUS_SCOPE"))
                    1 -> relation = "GLOBAL"
                    2 -> right = Node.unknown(link.id, right.field.ifEmpty { "_" }, "AMBIGUOUS_SCOPE")
                }
            }
            if (relation == "GLOBAL") {
                val all = Node.group("OR", branches)
                branches.clear()
                branches.add(Node.and(all, right))
                focus = -1
            } else {
                if (relation == "FIRST") focus = 0
                if (relation == "LOCAL") focus = last
                val target = if (focus < 0) last else focus
                branches[target] = Node.and(branches[target], right)
            }
        }
        return Node.group("OR", branches)
    }

    private data class Token(val op: String, val id: Int, val atom: Node? = null)
    private data class Doubt(val id: Int, val reason: String)
}
