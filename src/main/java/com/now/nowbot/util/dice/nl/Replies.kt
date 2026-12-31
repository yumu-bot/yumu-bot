package com.now.nowbot.util.dice.nl

import tools.jackson.databind.JsonNode
import java.text.Normalizer
import java.time.Clock
import java.util.random.RandomGenerator

internal class Replies private constructor(private val ir: JsonNode, private val rng: RandomGenerator) {
    private val body = ir["text"].asString()
    private val spans = Span.read(ir)

    companion object {
        private const val NO_IDEA = "我怎么知道. 我又不是 deepseek."
        private val END = Regex("[?\\uff1f\\u3002\\uff01]+$")
        private val EITHER = Regex("还是|或者|要么|(?i:\\bor\\b)|[/\\u3001]")
        private val COMPARE = Regex("^([^\\s比,\\uff0c]+?)\\s*比\\s*([^\\s比,\\uff0c]+?)\\s*更.+$")
        private val POLAR =
            Regex("^(我|你|他|她|咱们|我们|[A-Za-z]+)?\\s*(想要|想|能|要|喜欢|会|是|可以|应该|有)\\s*(.*)$")
        private val ALTERNATE = Regex("^(.{1,3}?)(不|没)(\\1.*)$")
        private val SPACED_POLAR = Regex("^([\\p{IsHan}A-Za-z]{1,3})\\s+([不没])\\s+\\1(?:\\s+(.+))?$")
        private val ASK_CHOICE =
            Regex("\\s+(?:(?:你|您)?(?:觉得|更喜欢|喜欢|想))?(?:吃什么|选哪个|哪个好|哪个|选什么)[呢啊呀]?$")

        @JvmStatic
        fun draw(ir: JsonNode, rng: RandomGenerator, clock: Clock): String? = Replies(ir, rng).render(clock)
    }

    private fun render(clock: Clock): String? {
        val intent = ir.path("intent").asString("").orEmpty()
        val text = trimEnd(body)
        if (intent.isEmpty() || intent == "CHOICE" || intent == "WHETHER") {
            SPACED_POLAR.matchEntire(text)?.let {
                val (verb, negative, tail) = it.destructured
                return statement("", verb + negative + verb, tail, rng.nextBoolean())
            }
        }
        if (intent.isEmpty() || intent == "CHOICE") {
            val recovered = recover(intent.isEmpty())
            if (recovered != null || intent.isEmpty()) return recovered
        }
        return when (intent) {
            "CHOICE", "COMPARE" -> options()
            "WHETHER" -> polar()
            "CONDITIONAL" -> conditional()
            "IDENTITY" -> identity()
            "WHAT", "WHY", "WHO", "REAL", "OPINION" -> shortAnswer(intent)
            "NESTED" -> "再扔一次吧."
            else -> Numbers.reply(ir, spans, rng, clock)
        }
    }

    private fun flag(name: String) = ir.path("flags").any { it.asString() == name }

    private fun egg(name: String) = name == ir["egg"].asString()

    private fun trimEnd(text: String) = END.replaceFirst(text, "").trim { Character.isWhitespace(it) }

    // The compatibility path is separate from the model's IR. Do not treat spaces in a question as a menu.
    private fun recover(rejected: Boolean): String? {
        val s = trimEnd(body)
        if (EITHER.containsMatchIn(s)) return null
        COMPARE.matchEntire(s)?.let { return pick(listOf(it.groupValues[1], it.groupValues[2]), 0.5) }
        if (s.matches(Regex("^(?:我|你|他|她|这|那|它|咱们|我们)?是(?:什么|啥).*$"))) return shortAnswer("WHAT")
        if (!rejected) return null
        if (s.matches(Regex("^(?:你|您|你们)?(?:觉得|认为).+$"))) return shortAnswer("OPINION")
        if (s.matches(Regex("^(?:即使|就算|哪怕).+[,\\uff0c]\\s*也.+$"))) {
            return if (rng.nextDouble() < 0.7) "当然会啦!" else "不会."
        }
        if (s.matches(Regex(".+(?:是多少|有多少|值多少|多少个)[呀呢啊]?$"))) return Numbers.quantity("AMOUNT", "", rng)
        if (s.matches(Regex("(.{1,3})[不没]\\1"))) return statement("", s, "", rng.nextBoolean())
        val match = POLAR.matchEntire(s) ?: return null
        val (subject, verb, rest) = match.destructured
        if ((match.groups[1] != null || rest.endsWith("吗")) &&
            (rest.isEmpty() || ir["status"].asString() == "AMBIGUOUS")
        ) {
            val tail = rest.replaceFirst(Regex("(?<!什)[吗么嘛]$"), "").removePrefix("不$verb")
            return statement(person(subject), verb, tail, rng.nextBoolean())
        }
        return null
    }

    private fun options(): String? {
        val values = mutableListOf<String>()
        val stop = ASK_CHOICE.find(trimEnd(body))?.range?.first ?: -1
        for (s in spans) {
            if (s.role != "OPTION") continue
            val start = body.offsetByCodePoints(0, s.start)
            var end = start + s.text.length
            if (stop >= 0 && start >= stop) continue
            if (stop > end && body.substring(end, stop).matches(Regex("[\\p{IsHan}]{1,2}"))) end = stop
            var value = body.substring(start, end)
            if (end == body.length) value = trimEnd(value)
            if (value.all { Character.isWhitespace(it) }) return null
            values.add(value)
        }
        if (values.size > 2 && body.startsWith(values[0] + "是" + values[1]) && body.contains("还是")) {
            values.removeAt(0)
        }
        val split = when {
            flag("PREFER_LEFT") -> 0.35
            flag("PREFER_RIGHT") -> 0.65
            else -> 0.5
        }
        return pick(values, split)
    }

    private fun pick(options: List<String>, split: Double): String? {
        if (options.size < 2) return null
        val normalized = options.asSequence().map { Normalizer.normalize(it, Normalizer.Form.NFC) }
        if (normalized.distinct().take(2).count() == 1) return "有区别吗? 重新选吧!"
        val index = if (options.size == 2) {
            val x = rng.nextDouble() - split
            if (Math.abs(x) <= 0.002) return if (x > 0.001) "我全都要!!!" else "硬币立在墙角了. 再投一次?"
            if (x < 0) 0 else 1
        } else rng.nextInt(options.size)
        val value = person(options[index])
        return if (value.contains("是")) "我觉得, $value." else "当然${value}啦!"
    }

    private fun person(word: String) = when (word) {
        "我", "我们", "咱", "咱们" -> "你"
        "你", "你们", "您" -> "雨沐"
        else -> word
    }

    private fun polar(): String {
        val prefix = StringBuilder()
        var predicate: Span? = null
        var target: Span? = null
        for (s in spans) {
            when (s.role) {
                "PREDICATE" -> predicate = when {
                    predicate == null -> s
                    predicate.end == s.start -> Span("PREDICATE", predicate.start, s.end, predicate.text + s.text)
                    else -> return if (rng.nextBoolean()) "是的." else "不是."
                }

                "OBJECT" -> if (predicate != null) target = s
                "SUBJECT" -> if (predicate == null) prefix.append(person(s.text))
                "CONTEXT" -> if (predicate == null) prefix.append(s.text)
            }
        }
        if (predicate == null) {
            if (trimEnd(body).endsWith("是")) return "我怎么知道."
            return if (rng.nextBoolean()) "是的." else "不是."
        }
        val tail = if (target != null && target.start >= predicate.end) {
            val start = body.offsetByCodePoints(0, predicate.end)
            trimEnd(body.substring(start, body.offsetByCodePoints(0, target.end)))
        } else ""
        val verb = predicate.text
        if (verb == "不" || verb == "没") {
            val match = POLAR.matchEntire(tail)
            if (match != null && match.groups[1] == null) {
                return statement(
                    prefix.toString(),
                    verb + match.groupValues[2],
                    match.groupValues[3],
                    rng.nextBoolean()
                )
            }
            if (verb == "没") return if (rng.nextBoolean()) "有." else "没有."
        }
        return statement(prefix.toString(), verb, tail, rng.nextBoolean())
    }

    private fun statement(prefix: String, predicate: String, target: String, yes: Boolean): String {
        if (predicate.startsWith("是不是")) return if (yes) "是." else "不是."
        val alternate = ALTERNATE.matchEntire(predicate)
        var verb = alternate?.groupValues?.get(3) ?: predicate.replaceFirst(Regex("^是否(?=.)|[吗么嘛否]$"), "")
        if (verb == "可") verb = "可以"
        verb = verb.replaceFirst(Regex("^[不没]"), "")
        val past = if (alternate != null) alternate.groupValues[2] == "没"
        else predicate.startsWith("没") || verb.length > 1 && verb.endsWith("过")
        if (verb.matches(Regex(".+[不得]了"))) {
            verb = verb.dropLast(2) + if (yes) "得了" else "不了"
        } else {
            if (verb.all { Character.isWhitespace(it) } || verb.matches(Regex(".*[不没].*"))) {
                return if (yes) "是的." else "不是."
            }
            if (!yes) verb = when {
                past || verb == "有" -> "没$verb"
                verb == "过" -> "过不了"
                else -> "不$verb"
            }
        }
        if (verb.matches(Regex("[不没]?(是|有|喜欢|爱)"))) return "$verb."
        val tail = if (target.matches(Regex("^[A-Za-z0-9].*"))) " $target" else target
        return "$prefix$verb$tail."
    }

    private fun conditional(): String {
        val clause = spans.firstOrNull { it.role == "CONSEQUENCE" }?.text.orEmpty()
        if (body.matches(Regex("^(无论|不管|只要|只有).*"))) return if (rng.nextBoolean()) "是的." else "不是."
        if (flag("CONCESSIVE")) {
            val action = trimEnd(clause).replaceFirst(Regex("^(?:是不是|是否)?(?:也|还)?"), "")
                .replaceFirst(Regex("[吗么嘛]$"), "")
            val yes = rng.nextDouble() < 0.7
            if (action.all { Character.isWhitespace(it) } || action.matches(Regex("^[不没我你他她].*")) || ALTERNATE.matches(
                    action
                )) {
                return if (yes) "当然会啦!" else "不会."
            }
            if (!yes && action.startsWith("得")) return "当然不用${action.substring(1)}啦!"
            val negative = if (yes) "" else if (action.startsWith("有")) "没" else "不"
            return "当然$negative${action}啦!"
        }
        if (!rng.nextBoolean()) return "没有如果."
        if (trimEnd(body).endsWith("就好了")) return "那就好了."
        return "是的."
    }

    private fun identity(): String {
        if (!egg("BOT_IDENTITY") && !body.matches(Regex("[你您]是[?\\uff1f]+"))) {
            return if (body.contains("我")) "你就是你啦!" else "我怎么知道."
        }
        return "我是 Yumu 机器人."
    }

    private fun shortAnswer(intent: String): String? = when (intent) {
        "WHAT" -> if (rng.nextDouble() < 0.8) NO_IDEA else "是哈基米. 整个宇宙都是哈基米组成的."
        "WHY" -> if (rng.nextDouble() < 0.8) NO_IDEA else "你不如去问问神奇海螺?"
        "WHO" -> if (rng.nextBoolean()) NO_IDEA else "我知道, 芝士雪豹."
        "REAL" -> when {
            rng.nextDouble() < 0.1 -> "我怎么知道."
            rng.nextBoolean() -> "我觉得, 是真的."
            else -> "我觉得, 是假的."
        }

        "OPINION" -> if (rng.nextBoolean()) "嗯." else "也没有吧."
        else -> null
    }
}
