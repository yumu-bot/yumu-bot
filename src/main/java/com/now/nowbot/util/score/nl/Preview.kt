package com.now.nowbot.util.score.nl

import java.math.BigDecimal

@JvmRecord
data class Preview(val action: String, val cel: String, val ids: List<Int>) {
    override fun toString() = "Preview[action=$action, cel=$cel, ids=$ids]"

    companion object {
        private val RANKS = listOf("F", "D", "C", "B", "A", "S", "SH", "X", "XH")
        private val MODES = listOf("OSU", "TAIKO", "CATCH", "MANIA")
        private val UNITS = mapOf("DAY" to "days", "MONTH" to "months", "YEAR" to "years")
        private val OPS = mapOf("GT" to ">", "GE" to ">=", "LT" to "<", "LE" to "<=", "EQ" to "==", "NE" to "!=")
        private val NEGATED = mapOf("GT" to "LE", "GE" to "LT", "LT" to "GE", "LE" to "GT", "EQ" to "NE", "NE" to "EQ")

        @JvmStatic
        fun from(root: Node): Preview {
            val check = Check()
            val branch = Branch()
            val cel = check.render(root, false, branch, false)
            if (check.unsupported.isNotEmpty()) return issue("UNSUPPORTED", check.unsupported)
            if (check.invalid.isNotEmpty()) return issue("INVALID_VALUE", check.invalid)
            val conflicts = sortedSetOf<Int>()
            branch.check(emptyList(), emptyList(), conflicts)
            if (conflicts.isNotEmpty()) return issue("CONFLICT", conflicts)
            if (check.ask.isNotEmpty()) return issue("ASK", check.ask)
            return Preview("PREVIEW", cel, java.util.List.of())
        }

        private fun issue(action: String, ids: Set<Int>) = Preview(action, "", java.util.List.copyOf(ids))

        private fun decimal(raw: String): BigDecimal {
            if (!raw.matches(Regex("[0-9]+(\\.[0-9]+)?"))) throw NumberFormatException()
            return BigDecimal(raw)
        }

        private fun negate(expr: String, not: Boolean) = if (not) "!($expr)" else expr

        // One extra marker distinguishes an exact set from the same set plus an unlisted mod.
        private fun profiles(): List<Set<String>> = buildList {
            for (hd in listOf("", "HD")) {
                for (difficulty in listOf("", "HR", "EZ")) {
                    for (rate in listOf("", "DT", "NC", "HT")) {
                        for (extra in listOf("", "*")) {
                            val profile = sortedSetOf(hd, difficulty, rate, extra)
                            profile.remove("")
                            add(profile)
                        }
                    }
                }
            }
        }

        private fun checkRange(group: List<Test>, conflicts: MutableSet<Int>) {
            val field = group[0].field
            val discrete = when (field) {
                "acc", "pp", "star", "bpm", "ar", "od", "cs", "hp" -> false
                else -> true
            }
            val nonnegative = if (discrete) !field.startsWith("time:") else field == "acc"
            var lo = if (nonnegative) BigDecimal.ZERO else null
            var hi = when (field) {
                "rank" -> RANKS.lastIndex.toBigDecimal()
                "mode" -> MODES.lastIndex.toBigDecimal()
                "fc", "passed", "lazer", "acc" -> BigDecimal.ONE
                else -> null
            }
            var lowId = 0
            var highId = 0
            // Treat strict bounds as closed bounds plus a hole at the endpoint, just like NE.
            val excluded = sortedMapOf<BigDecimal, Int>()
            for (t in group) {
                val v = t.value
                if (t.op == "NE" || t.op == "GT" || t.op == "LT") excluded[v] = t.id
                if (t.op == "GT" || t.op == "GE" || t.op == "EQ") {
                    if (lo == null || v >= lo) {
                        lo = v
                        lowId = t.id
                    }
                }
                if (t.op == "LT" || t.op == "LE" || t.op == "EQ") {
                    if (hi == null || v <= hi) {
                        hi = v
                        highId = t.id
                    }
                }
            }
            var current = lo ?: return
            val upper = hi ?: return
            val blocked = mutableListOf<Int>()
            while (current <= upper) {
                if (!discrete && current < upper) return
                blocked.add(excluded[current] ?: return)
                current += BigDecimal.ONE
            }
            if (lowId != 0) conflicts.add(lowId)
            if (highId != 0) conflicts.add(highId)
            conflicts.addAll(blocked)
        }
    }

    private class Check {
        val unsupported = sortedSetOf<Int>()
        val invalid = sortedSetOf<Int>()
        val ask = sortedSetOf<Int>()

        fun render(n: Node, not: Boolean, branch: Branch, inAnd: Boolean): String {
            return when (n.op) {
                "NOT" -> render(n.children[0], !not, branch, inAnd)
                "AND", "OR", "CHOICE" -> {
                    if (n.op == "CHOICE") ask.add(n.id)
                    val and = (n.op == "AND") != not
                    val group = n.children.joinToString(if (and) " && " else " || ") { child ->
                        val part = render(child, not, if (and) branch else branch.alternative(), and)
                        if (and) part else "($part)"
                    }
                    if (inAnd && !and) "($group)" else group
                }

                "UNKNOWN" -> {
                    if (n.value == "UNSUPPORTED_FIELD" || n.value == "UNSUPPORTED_INTENT") {
                        unsupported.add(n.id)
                    } else ask.add(n.id)
                    ""
                }

                "HAS_MOD" -> {
                    if (n.value !in Mods.ACTIVE) return reject(unsupported, n)
                    branch.mods.add(ModTest(n.id) { (n.value in it) != not })
                    (if (not) "!" else "") + "s.mods.exists(mod, mod.acronym == '${n.value}')"
                }

                "PP_MODS" -> {
                    if (n.field != "mod" || n.value.isNotEmpty() || n.children.isNotEmpty()) return reject(invalid, n)
                    branch.tests.add(Test(n.id, "ppMods", "EQ", if (not) BigDecimal.ZERO else BigDecimal.ONE))
                    if (not) branch.mods.add(ModTest(n.id) { it.isNotEmpty() })
                    negate(PpMods.CEL, not)
                }

                "MOD_ONE_OF", "MOD_POOL" -> selection(n, not, branch)
                "RECENT" -> {
                    val unit = UNITS[n.value] ?: return reject(invalid, n)
                    if (!n.field.matches(Regex("[0-9]+"))) return reject(invalid, n)
                    val count = n.field.toIntOrNull() ?: return reject(invalid, n)
                    if (count <= 0) return reject(invalid, n)
                    branch.tests.add(Test(n.id, "time:$unit", if (not) "LT" else "GE", (-count).toBigDecimal()))
                    negate("s.time >= $unit(-$count) && s.time <= days(0)", not)
                }

                else -> try {
                    comparison(n, not, branch)
                } catch (_: ArithmeticException) {
                    reject(invalid, n)
                } catch (_: NumberFormatException) {
                    reject(invalid, n)
                }
            }
        }

        private fun reject(problems: MutableSet<Int>, n: Node): String {
            problems.add(n.id)
            return ""
        }

        private fun selection(n: Node, not: Boolean, branch: Branch): String {
            val pool = n.op == "MOD_POOL"
            val options = n.value.split(',')
            if (n.field != "mod" || n.children.isNotEmpty() || options.size > 32 ||
                !options.all { Mods.valid(it, pool) }
            ) return reject(invalid, n)
            val nm = "NM" in options
            val single = options.filter(Mods.ACTIVE::contains)
            val exact = mutableListOf<Set<String>>()
            val alternatives = mutableListOf<String>()
            if (single.isNotEmpty()) {
                val size = if (pool) {
                    if (nm) "" else "size(s.mods) > 0 && "
                } else "size(s.mods) " + (if (nm) "<=" else "==") + " 1 && "
                alternatives.add(size + "s.mods.all(mod, mod.acronym in ['" + single.joinToString("', '") + "'])")
            } else if (nm) alternatives.add("size(s.mods) == 0")
            for (item in options) {
                if (item.length <= 2) continue
                val codes = sortedSetOf<String>()
                val match = StringBuilder("size(s.mods) == ${item.length / 2}")
                for (i in item.indices step 2) {
                    val code = item.substring(i, i + 2)
                    codes.add(code)
                    match.append(" && s.mods.exists(mod, mod.acronym == '$code')")
                }
                exact.add(codes)
                alternatives.add(match.toString())
            }
            branch.mods.add(ModTest(n.id) { set ->
                val allowed = if (set.isEmpty()) nm else
                    ((pool || set.size == 1) && single.containsAll(set)) || set in exact
                allowed != not
            })
            val result = alternatives.joinToString(" || ")
            return negate(if (!not && alternatives.size > 1) "($result)" else result, not)
        }

        private fun comparison(n: Node, not: Boolean, branch: Branch): String {
            val field = n.field
            val raw = n.value
            val path = when (field) {
                "acc", "totalCombo", "miss", "pp", "score", "rank", "passed", "mode" -> "s.$field"
                "cb" -> "s.maxCombo"
                "fc" -> "s.fullCombo"
                "lazer" -> "s.isLazer"
                "star", "bpm", "ar", "od", "cs", "hp" -> "m.$field"
                "length" -> "m.totalLength"
                "n50", "n100", "n200", "n300", "n320" -> "s.count" + field.substring(1)
                else -> return reject(unsupported, n)
            }
            val op = OPS[n.op] ?: return reject(invalid, n)
            val equality = n.op == "EQ" || n.op == "NE"
            var value: BigDecimal
            var literal: String
            when (field) {
                "rank", "mode" -> {
                    val rank = field == "rank"
                    if (!rank && !equality) return reject(invalid, n)
                    var name = if (rank) raw.uppercase() else raw
                    if (name == "SS") name = "X"
                    if (name == "SSH") name = "XH"
                    val index = (if (rank) RANKS else MODES).indexOf(name)
                    if (index < 0) return reject(invalid, n)
                    value = index.toBigDecimal()
                    literal = "'$name'"
                }

                "fc", "passed", "lazer" -> {
                    if (!equality || (raw != "true" && raw != "false")) return reject(invalid, n)
                    value = if (raw == "true") BigDecimal.ONE else BigDecimal.ZERO
                    literal = raw
                }

                "acc", "pp", "star", "bpm", "ar", "od", "cs", "hp" -> {
                    val percent = field == "acc" && raw.endsWith("%")
                    value = decimal(if (percent) raw.dropLast(1) else raw)
                    if (field == "acc") {
                        val cmp = value.compareTo(BigDecimal.ONE)
                        if (!percent && cmp == 0) return reject(ask, n)
                        if (percent || cmp > 0) value = value.movePointLeft(2)
                        if (value > BigDecimal.ONE) return reject(invalid, n)
                    }
                    val d = value.toDouble()
                    if (!d.isFinite() || (d == 0.0 && value.signum() != 0)) return reject(invalid, n)
                    literal = value.stripTrailingZeros().toPlainString()
                    if ('.' !in literal) literal += ".0"
                }

                "length" -> {
                    value = when {
                        raw.endsWith("min") -> decimal(raw.dropLast(3)) * BigDecimal.valueOf(60)
                        raw.endsWith("s") -> decimal(raw.dropLast(1))
                        else -> return reject(if (raw.matches(Regex("[0-9]+(\\.[0-9]+)?"))) ask else invalid, n)
                    }
                    literal = value.longValueExact().toString()
                }

                else -> {
                    if (!raw.matches(Regex("[0-9]+"))) return reject(invalid, n)
                    value = BigDecimal(raw)
                    literal = value.longValueExact().toString()
                }
            }
            branch.tests.add(Test(n.id, field, if (not) NEGATED.getValue(n.op) else n.op, value))
            val expr = negate("$path $op $literal", not)
            return when (field) {
                "ar", "od", "cs", "hp" -> "$path != null && $expr"
                else -> expr
            }
        }
    }

    private data class Test(val id: Int, val field: String, val op: String, val value: BigDecimal)
    private data class ModTest(val id: Int, val matches: (Set<String>) -> Boolean)

    private class Branch {
        companion object {
            private val PROFILES = profiles()
        }

        val tests = mutableListOf<Test>()
        val mods = mutableListOf<ModTest>()
        private val alternatives = mutableListOf<Branch>()

        fun alternative() = Branch().also { alternatives.add(it) }

        // Inherit only enclosing conjunctions, never constraints from siblings of an OR.
        fun check(outer: List<Test>, inherited: List<ModTest>, conflicts: MutableSet<Int>) {
            val all = outer + tests
            for (group in all.groupBy { it.field }.values) {
                if (group.size > 1) checkRange(group, conflicts)
            }
            val constraints = inherited + mods
            if (constraints.size > 1 && PROFILES.none { set -> constraints.all { it.matches(set) } }) {
                for (t in constraints) conflicts.add(t.id)
            }
            for (child in alternatives) child.check(all, constraints, conflicts)
        }
    }
}
