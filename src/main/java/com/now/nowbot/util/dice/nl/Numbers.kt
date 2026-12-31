package com.now.nowbot.util.dice.nl

import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.Normalizer
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.*
import java.util.random.RandomGenerator

internal object Numbers {
    private const val RESULT = "您许愿的结果是: "
    private const val UNCLEAR = "请再说明一下范围和单位吧."
    private val SCALES = arrayOf("SECOND", "MINUTE", "HOUR", "DAY", "WEEK", "MONTH", "YEAR")
    private val UNITS = arrayOf("秒", "分钟", "小时", "天", "周", "个月", "年")
    private val YEAR = Regex("([0-9]{4})年")
    private val MONTH = Regex("([0-9一二三四五六七八九十]+)月")
    private val FIXED_TIME = Regex("[0-9一二三四五六七八九十两]+(?:点|时|:[0-9])")
    private val FIXED_DATE = Regex("[0-9一二三四五六七八九十]+[日号]|(?:周|星期|礼拜)[一二三四五六日天]")

    fun reply(ir: JsonNode, spans: List<Span>, rng: RandomGenerator, clock: Clock): String {
        val intent = ir["intent"].asString()
        val body = ir["text"].asString()
        var unit = ""
        var context = ""
        for (span in spans) {
            when (span.role) {
                "UNIT" -> unit = span.normalized()
                "CONTEXT" -> context += span.normalized()
            }
        }
        return when (intent) {
            "PROBABILITY", "ACCURACY" -> percent(intent == "ACCURACY", rng)
            "SCORE" -> {
                if (Span.check(intent, body, spans) != null) return UNCLEAR
                var left = BigInteger(spans[0].normalized())
                var right = BigInteger(spans[1].normalized())
                if (rng.nextBoolean()) left += BigInteger.ONE else right += BigInteger.ONE
                "您许愿的比分是: $left:$right."
            }

            "RANK", "COUNT", "AMOUNT" -> quantity(intent, unit, rng)
            "CLOCK" -> time(context.ifEmpty { body }, rng)
            "DATE" -> date(context, Normalizer.normalize(body, Normalizer.Form.NFKC), LocalDate.now(clock), rng)
            "DURATION", "AGE", "LIFETIME", "RANGE" -> try {
                draw(ir, intent, body, spans, rng)
            } catch (_: ArithmeticException) {
                UNCLEAR
            } catch (_: IllegalArgumentException) {
                UNCLEAR
            }

            else -> UNCLEAR
        }
    }

    private fun percent(accuracy: Boolean, rng: RandomGenerator): String {
        if (accuracy) {
            val value = if (rng.nextDouble() < 0.9) {
                90 + Math.rint(rng.nextDouble() * 1400) / 100
            } else Math.sqrt(rng.nextDouble()) * 90
            return String.format(Locale.ROOT, "准确率是: %.2f%%", Math.min(100.0, value))
        }
        val value = Math.round(rng.nextDouble() * 10800) / 100.0 - 4
        return String.format(
            Locale.ROOT,
            "概率是: %.2f%s%%",
            value.coerceIn(0.0, 100.0),
            if (value >= 101) "0000" else ""
        )
    }

    fun quantity(intent: String, unit: String, rng: RandomGenerator): String {
        val rank = intent == "RANK"
        if (unit.length > 5 || !unit.matches(Regex("[a-zA-Z\\p{IsHan}]*"))) return UNCLEAR
        var n: Long
        var suffix = unit
        if (intent == "AMOUNT") {
            n = rng.nextInt(1, 102).toLong()
        } else {
            n = if (rank) (16 * Math.pow(rng.nextDouble(), 2.0)).toLong() + 1 else rng.nextInt(1, 101).toLong()
            val special = rng.nextDouble()
            if (special > 0.98) n = if (rank) Long.MAX_VALUE else Int.MAX_VALUE.toLong()
            else if (special > 0.95) n = 114514
            if (!rank && unit.isEmpty()) suffix = "次"
        }
        return RESULT + (if (rank) "第 " else "") + n + (if (suffix.isEmpty()) "" else " $suffix") + "."
    }

    private fun draw(ir: JsonNode, intent: String, body: String, spans: List<Span>, rng: RandomGenerator): String {
        val bounds = Span.bounds(intent, body, spans) ?: return UNCLEAR
        var low = bounds.low
        var high = bounds.high
        if (bounds.fixed != null) {
            if (low != null || high != null || bounds.unit == null || spans.count { it.role == "VALUE" } != 1) return UNCLEAR
            low = bounds.fixed
            high = bounds.fixed
        }
        val age = intent == "AGE"
        val range = intent == "RANGE"
        val life = intent == "LIFETIME"
        var unit = bounds.unit ?: when {
            age -> "岁"
            life -> "年"
            range -> ""
            else -> {
                if (body.matches(Regex("(?:我|咱)?还?(?:要|有|得|需要|得等|需)?(?:多久|多长时间)[呀呢啊!?~\\uff1f]*"))) {
                    return "你指的是做什么要多久?"
                }
                scale(ir, rng) ?: return "一会儿吧."
            }
        }
        if (unit == "秒" && low != null && high != null && spans.none { it.role == "UNIT" && it.text.contains("秒") }) {
            // Mixed hour/minute bounds are validated in seconds, then sampled on the minute grid.
            low = low.divide(BigDecimal.valueOf(60), 0, RoundingMode.CEILING)
            high = high.divide(BigDecimal.valueOf(60), 0, RoundingMode.FLOOR)
            unit = "分钟"
        } else if ((unit == "小时" || unit == "钟头" || unit == "时") && (fraction(low) || fraction(high))) {
            low = low?.multiply(BigDecimal.valueOf(60))
            high = high?.multiply(BigDecimal.valueOf(60))
            unit = "分钟"
        }
        var a = low?.setScale(0, RoundingMode.CEILING)?.longValueExact() ?: if (age) 0L else 1L
        var b = high?.setScale(0, RoundingMode.FLOOR)?.longValueExact() ?: maximum(unit, life)
        if (range && low == null && b < 1) a = Math.subtractExact(b, 99L)
        if (range && high == null) b = when {
            a <= 100 -> 100L
            a <= 10000 -> 10000L
            else -> 1000000L
        }
        if (!range && unit != "岁" && high == null && a > b) b = Math.addExact(a, b - 1)
        if (!range) a = maxOf(0L, a)
        if (unit == "岁") b = minOf(120L, b)
        if (a > b || b == Long.MAX_VALUE || range && (a < -1000000 || b > 1000000)) return UNCLEAR
        val n = when {
            age -> {
                val gaussian = rng.nextGaussian()
                val peak = 20L.coerceIn(a, b)
                val width = if (gaussian < 0) peak - a else b - peak
                Math.round(peak + gaussian * width / 3.0).coerceIn(a, b)
            }

            a == b -> a
            else -> rng.nextLong(a, b + 1)
        }
        if (unit == "月") unit = "个月"
        return (if (age) "您许愿的年龄是: " else RESULT) + n + (if (unit.isEmpty()) "" else " $unit") + "."
    }

    private fun fraction(value: BigDecimal?) = value != null && value.stripTrailingZeros().scale() > 0

    private fun maximum(unit: String, life: Boolean): Long = when (unit) {
        "秒", "秒钟", "岁" -> 120
        "分", "分钟" -> 60
        "天", "日" -> 30
        "年", "年头" -> if (life) 100 else 10
        "毫秒" -> 1000
        "微秒" -> 1000000
        "纳秒" -> 100000000
        "柱香", "炷香" -> 48
        "季度", "季" -> 4
        else -> 12
    }

    private fun scale(ir: JsonNode, rng: RandomGenerator): String? {
        val dist = ir.path("scale")
        if (!dist.isObject) return null
        val mass = DoubleArray(SCALES.size)
        val order = Array(SCALES.size) { it }
        for (i in order) {
            if (dist.has(SCALES[i])) mass[i] = dist[SCALES[i]].asDouble()
            if (!mass[i].isFinite() || mass[i] < 0) return null
        }
        order.sortBy { -mass[it] }
        val total = Arrays.stream(mass).sum()
        if (total <= 0 || mass[order[0]] < 0.25 * total) return null
        var keep = 0.0
        var k = 0
        while (k < order.size && keep < 0.9 * total) keep += mass[order[k++]]
        var x = rng.nextDouble() * keep
        for (i in 0 until k) {
            x -= mass[order[i]]
            if (x < 0) return UNITS[order[i]]
        }
        return UNITS[order[k - 1]]
    }

    private fun time(context: String, rng: RandomGenerator): String {
        if (FIXED_TIME.containsMatchIn(context)) return "请再说明一下可以选的时段吧."
        val (start, end) = when {
            context.contains("凌晨") -> 0 to 6
            context.contains("深夜") || context.contains("半夜") -> 22 to 24
            context.contains("晚") || context.contains("夜") -> 18 to 24
            context.contains("下午") || context.contains("午后") -> 13 to 18
            context.contains("中午") -> 11 to 13
            context.contains("早") || context.contains("晨") -> 6 to 10
            context.contains("上午") -> 6 to 12
            else -> 0 to 24
        }
        return RESULT + LocalTime.ofSecondOfDay(rng.nextInt(60 * start, 60 * end) * 60L) + "."
    }

    private fun date(context: String, body: String, now: LocalDate, rng: RandomGenerator): String {
        if (FIXED_DATE.containsMatchIn(body)) return "你想在哪段时间里挑一天?"
        val year = YEAR.find(body)?.groupValues?.get(1)?.toInt() ?: when {
            context.contains("明年") -> now.year + 1
            context.contains("去年") -> now.year - 1
            else -> now.year
        }
        if (year !in 1..9999) return UNCLEAR
        val shift = when {
            body.contains("下下") -> 2L
            body.contains("上上") -> -2L
            context.startsWith("下") -> 1L
            context.startsWith("上") -> -1L
            else -> 0L
        }
        val month = MONTH.find(body)
        var first: LocalDate
        var until: LocalDate
        if (month != null) {
            val m = Span.number(month.groupValues[1]) ?: return UNCLEAR
            if (m.signum() <= 0 || m > BigDecimal.valueOf(12)) return UNCLEAR
            first = LocalDate.of(year, m.toInt(), 1)
            until = first.plusMonths(1)
        } else if (context.contains("月")) {
            first = now.withDayOfMonth(1).plusMonths(shift)
            until = first.plusMonths(1)
        } else if (context.matches(Regex(".*(周|星期|礼拜).*")) || context.isEmpty() && body.matches(Regex(".*(周几|星期几|礼拜几).*"))) {
            first = now.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(shift)
            until = first.plusWeeks(1)
            if (context.contains("周末")) first = first.plusDays(5)
        } else if (context.contains("年") || context.isEmpty() && body.contains("几月")) {
            first = LocalDate.of(year, 1, 1)
            until = first.plusYears(1)
        } else if (context.isEmpty() && body.contains("几号")) {
            first = now.withDayOfMonth(1)
            until = first.plusMonths(1)
        } else return "你想在哪段时间里挑一天?"
        if (body.contains("月底") && context.contains("月")) first = until.minusDays(3)
        else if (body.contains("月初") && context.contains("月")) until = first.plusDays(3)
        val day = LocalDate.ofEpochDay(rng.nextLong(first.toEpochDay(), until.toEpochDay()))
        return RESULT + day + " 星期" + "一二三四五六日"[day.dayOfWeek.value - 1] + "."
    }
}
