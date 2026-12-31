package com.now.nowbot.util.dice.nl

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer

internal data class Span(val role: String, val start: Int, val end: Int, val text: String) {
    data class Bounds(val low: BigDecimal?, val high: BigDecimal?, val fixed: BigDecimal?, val unit: String?)

    fun writeTo(obj: ObjectNode) {
        obj.put("role", role)
        obj.put("start", start)
        obj.put("end", end)
        obj.put("text", text)
    }

    fun constraint() = when (role) {
        "VALUE", "LOWER", "UPPER", "OPERATOR", "UNIT" -> true
        else -> false
    }

    fun normalized(): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    companion object {
        private const val UNCLEAR = "UNCLEAR_SCOPE"
        private val TIME = setOf(
            "纳秒", "微秒", "毫秒", "秒", "秒钟", "分", "分钟", "刻", "刻钟", "小时", "时", "钟头",
            "时辰", "炷香", "柱香", "天", "日", "周", "星期", "礼拜", "月", "个月", "季度", "季", "年", "年头", "世纪"
        )
        private val SEPARATORS = setOf("到", "至", "~", "-", "\u2014", "\u2013")
        private val INTEGER = Regex("[0-9]+")
        private val DECIMAL = Regex("[+-]?[0-9]+(?:\\.[0-9]+)?")
        private val CHINESE = Regex(
            "零|(?:[一二三四五六七八九两]万)?(?:[一二三四五六七八九两]千)?" +
                    "(?:零?[一二三四五六七八九两]百)?(?:零?[一二三四五六七八九两]?十)?(?:零?[一二三四五六七八九两])?"
        )

        fun read(ir: JsonNode): List<Span> = ir.path("spans").valueStream().map {
            Span(it["role"].asString(), it["start"].asInt(), it["end"].asInt(), it["text"].asString())
        }.toList()

        fun check(intent: String, body: String, spans: List<Span>): String? {
            when (intent) {
                "CHOICE", "COMPARE" -> {
                    val n = spans.count { it.role == "OPTION" }
                    if (n < 2) return "MISSING_OPTION"
                    if (intent == "COMPARE" && n != 2) return UNCLEAR
                }

                "CONDITIONAL" -> {
                    if (spans.none { it.role == "CONDITION" } || spans.none { it.role == "CONSEQUENCE" }) return UNCLEAR
                }

                "SCORE" -> {
                    if (spans.size != 2 || spans.any { !INTEGER.matches(it.normalized()) }) return UNCLEAR
                    val a = body.offsetByCodePoints(0, spans[0].start)
                    val b = body.offsetByCodePoints(0, spans[0].end)
                    val c = body.offsetByCodePoints(0, spans[1].start)
                    val d = body.offsetByCodePoints(0, spans[1].end)
                    val separator = body.substring(b, c).trim { Character.isWhitespace(it) }
                    val sep = Normalizer.normalize(separator, Normalizer.Form.NFKC)
                    if (sep != ":" && sep != "比") return UNCLEAR
                    if (a > 0 && (Character.isDigit(body.codePointBefore(a)) || body[a - 1] == '-')) return UNCLEAR
                    if (d < body.length && Character.isDigit(body.codePointAt(d))) return UNCLEAR
                }

                "RANGE", "DURATION", "AGE", "LIFETIME" -> if (bounds(intent, body, spans) == null) return UNCLEAR
            }
            return null
        }

        fun number(value: String): BigDecimal? {
            if (DECIMAL.matches(value)) return value.toBigDecimal()
            if (value == "半") return BigDecimal.valueOf(0.5)
            if (!CHINESE.matches(value)) return null
            var total = 0
            var digit = 0
            for (c in value) {
                val scale = when (c) {
                    '万' -> 10000
                    '千' -> 1000
                    '百' -> 100
                    '十' -> 10
                    else -> 0
                }
                if (scale > 0) {
                    total += maxOf(digit, 1) * scale
                    digit = 0
                } else {
                    digit = if (c == '两') 2 else "零一二三四五六七八九".indexOf(c)
                }
            }
            return (total + digit).toBigDecimal()
        }

        private fun seconds(unit: String?) = when (unit) {
            "秒", "秒钟" -> 1
            "分", "分钟" -> 60
            "时", "小时", "钟头" -> 3600
            else -> 0
        }

        fun bounds(intent: String, body: String, spans: List<Span>): Bounds? {
            var low: BigDecimal? = null
            var high: BigDecimal? = null
            var fixed: BigDecimal? = null
            var unit: String? = null
            var secondUnit: String? = null
            var openLow = false
            var openHigh = false
            var separator = false
            var upperFirst = false
            var needsLow = false
            var needsHigh = false
            var inequalities = 0
            for (span in spans) {
                if (!span.constraint()) continue
                val value = span.normalized()
                when (span.role) {
                    "UNIT" -> {
                        if (intent == "AGE") {
                            if (value != "岁") return null
                        } else if (value !in TIME && !(intent == "LIFETIME" && value == "岁")) return null
                        when {
                            unit == null -> unit = value
                            secondUnit == null -> secondUnit = value
                            else -> return null
                        }
                    }

                    "OPERATOR" -> when (value) {
                        in SEPARATORS -> {
                            if (separator || low == null || high != null) return null
                            separator = true
                        }

                        "大于", "超过", "高于", "多于", ">", "(" -> {
                            needsLow = true
                            openLow = true
                        }

                        "小于", "低于", "不到", "不满", "少于", ")" -> {
                            needsHigh = true
                            openHigh = true
                        }

                        "<", "<=" -> when {
                            low == null || needsLow -> {
                                needsHigh = true
                                openHigh = value == "<"
                            }

                            inequalities++ == 0 -> openLow = value == "<"
                            else -> openHigh = value == "<"
                        }

                        "[", "不少于", "不小于", "不低于", "大于等于", "至少", ">=" -> needsLow = true
                        "]", "小于等于", "最多", "至多", "不超过", "不大于" -> needsHigh = true
                        else -> return null
                    }

                    else -> {
                        val start = body.offsetByCodePoints(0, span.start)
                        val end = start + span.text.length
                        if (start > 0 && Character.isDigit(body.codePointBefore(start))) return null
                        if (end < body.length && Character.isDigit(body.codePointAt(end))) return null
                        val x = number(value) ?: return null
                        when (span.role) {
                            "LOWER" -> {
                                if (low != null) return null
                                low = x
                            }

                            "UPPER" -> {
                                if (high != null) return null
                                upperFirst = low == null
                                high = x
                            }

                            else -> fixed = x
                        }
                    }
                }
            }
            if (inequalities != 0 && inequalities != 2) return null
            if (needsLow && low == null || needsHigh && high == null) return null
            if (separator && (low == null || high == null)) return null
            if (intent == "RANGE" && (low == null && !needsHigh || high == null && !needsLow)) return null
            if (intent == "DURATION" && unit == null && (low != null || high != null)) return null
            if (low != null && high != null && secondUnit != null && secondUnit != unit) {
                val first = seconds(unit)
                val second = seconds(secondUnit)
                if (first == 0 || second == 0) return null
                low *= (if (upperFirst) second else first).toBigDecimal()
                high *= (if (upperFirst) first else second).toBigDecimal()
                unit = "秒"
            }
            if (openLow) low = low!!.setScale(0, RoundingMode.FLOOR) + BigDecimal.ONE
            if (openHigh) high = high!!.setScale(0, RoundingMode.CEILING) - BigDecimal.ONE
            require(low == null || high == null || low <= high) { "Empty numeric interval" }
            return Bounds(low, high, fixed, unit)
        }
    }
}
