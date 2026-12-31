package com.now.nowbot.util.score.nl

import java.math.BigDecimal
import java.text.Normalizer
import java.util.regex.Pattern

internal object Atoms {
    val EXPLICIT_FIELD =
        Pattern.compile("(?i)(?<![a-z])(?:acc|cb|combo|totalcombo|maxcombo|pp|miss|score|star|sr|bpm|ar|od|cs|hp|fc|rank|lazer|lz|stable|passed|n\\d+)(?![a-z])|准确率|准度|表现分|总分|游戏得分|理论总连击|连击|失误|漏击|全连(?!击)|评级|等级|星级|星数|曲速|时长|过图|通过")
    private val COMPARISONS = setOf("GT", "GE", "LT", "LE", "EQ", "NE")
    private val FLAGS = setOf("fc", "passed", "lazer")
    private val SYMBOL = Pattern.compile("!=|==|>=|<=|>|<|=|\u2265|\u2264|\u2260")
    private val RANK = Pattern.compile("(?<![a-z])(?:ssh|ss|sh|xh|[xfdcbas])(?![a-z])")
    private val MODE = Pattern.compile("osu|标准|std|太鼓|taiko|catch|接果|ctb|mania")
    private val CLIENT = Pattern.compile("(?:is)?(?:lazer|lz|stable)")
    private val CLIENT_EXCLUDE =
        Pattern.compile(Mods.EXCLUDE.pattern() + "|不(?:算|许用?|让用|想要|考虑|在|选|包括|来自)|别选")
    private val DURATION =
        Pattern.compile("(?<![零一二两三四五六七八九十百千])([0-9]+|[一二两三四五六七八九十])个?(天|日|月|年)")
    private val INTENT =
        Pattern.compile("排序|升序|降序|倒序|统计|求和|平均|中位数|取前|top[0-9]+|推荐|忽略|跳过|返回全部|执行|脚本|cel|分组|最好的[0-9]+|从高到低|从低到高|分差|算一下|最后一次|列出|汇总|占比|比例|算算|播放|随机|抽取|分析|汇报|趋势|对比|分布|有多少|多少条|通过率|全连率|总计|前[0-9]+[个张条把]")
    private val UNSUPPORTED =
        Pattern.compile("手感|好听|好玩|好看|舒服|排名|排行榜|物件数|击打时长|打击时长|打击时间|谱师|作者|歌名|标题|难度名|收藏数|人气|上传|上架|官排|曲风|歌词|回放|故事板|视频|延迟|触屏|语歌|有意思|费手|阴间")
    private val CUE =
        Pattern.compile("于|过|以上|以下|以内|之内|及更|起|够|满|至少|至多|最[多少高低]|到|打底|封顶|恰好|正好|刚好|等|不足|不及|为|是|比|得有|不含|上限|下限|往上|破|卡在|别超|不能超")
    private val FOREIGN = Pattern.compile("^([a-z]{2,})(?=[<>!=0-9]|[\\u4e00-\\u9fff]+[0-9])")
    private val NAMES = setOf(
        "pp",
        "ar",
        "od",
        "cs",
        "hp",
        "hr",
        "hd",
        "dt",
        "ez",
        "nc",
        "ht",
        "sr",
        "acc",
        "accuracy",
        "cb",
        "combo",
        "totalcombo",
        "maxcombo",
        "miss",
        "score",
        "rank",
        "star",
        "bpm",
        "count",
        "fc",
        "passed",
        "lazer",
        "stable",
        "lz",
        "islazer",
        "nm",
        "mod",
        "mods",
        "mode",
        "ur",
        "uid",
        "bid",
        "osu",
        "mania",
        "ctb",
        "taiko",
        "catch"
    )
    private val BAD_NUMBER = Pattern.compile("[-+负]\\d|(?<![0-9])\\.\\d|\\d[eE][-+]?\\d|[0-9]\\.(?![0-9])")
    private val UNITS = Pattern.compile("^(分钟|min|秒钟|秒|s(?![a-z])|%)")
    private val REVERSE = mapOf("GT" to "LT", "LT" to "GT", "LE" to "GE", "GE" to "LE")
    private val ELLIPSIS =
        Pattern.compile("(?:[<>!]?=|==|[><]|大于等于|小于等于|至少|至多|不低于|不高于|不超过|超过|不到|大于|小于|低于|高于)[0-9]+(?:\\.[0-9]+)?(?:%|分钟|秒|min|s)?")
    private val MOD_WORD = Pattern.compile("(?<![a-z])(?:" + Mods.CODE + "+|(?:no)?mods?)(?![a-z])|模组|裸打")
    private val CEL = Pattern.compile("(?<![a-z])[ms]\\.[a-z]")

    fun contextualInput(prev: String, gap: String, current: String): String {
        if (gap.matches(Regex("且|并且|而且|同时|和|&&|and")) && ELLIPSIS.matcher(Classifier.clean(current))
                .matches()
        ) {
            val field = EXPLICIT_FIELD.matcher(prev)
            if (field.find() && !Mods.isPolicy(Classifier.clean(prev))) return field.group() + current
        }
        return current
    }

    fun decode(raw: String, id: Int, p: Classifier.Prediction): Node {
        val text = Classifier.clean(raw)
        var field = p.field
        var action = p.action
        if (INTENT.matcher(text).find() || CEL.matcher(text).find() || text.contains("加起来"))
            return Node.unknown(id, "_", "UNSUPPORTED_INTENT")
        if (UNSUPPORTED.matcher(text).find()) return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
        val foreign = FOREIGN.matcher(text)
        if (foreign.find() && !NAMES.contains(foreign.group(1))) return Node.unknown(id, "_", "UNKNOWN_FIELD")
        if (action.startsWith("UNSUPPORTED_") || action == "AMBIGUOUS_FIELD" || action == "UNKNOWN_FIELD") {
            return Node.unknown(id, "_", action)
        }
        if (field == "_" && (action == "TRUE" || action == "FALSE") &&
            text.matches(Regex("(?:只|仅)(?:看|收|要|留)(?:lz|lazer|stable)(?:端|版)?(?:的成绩)?"))
        ) field = "lazer"
        if (field == "_" || p.fieldScore < 0.45) return Node.unknown(id, "_", "UNKNOWN_FIELD")
        if (EXPLICIT_FIELD.matcher(text).results().count() > 1)
            throw IllegalArgumentException("Unsplit fields in part " + id)
        if ((field != "mod" && MOD_WORD.matcher(text).find()) ||
            (field != "time" && DURATION.matcher(text).find() && text.matches(Regex(".*(?:最近|过去|近[0-9]).*")))
        ) {
            throw IllegalArgumentException("Unsplit time or mod in part " + id)
        }
        if (text.contains("还是") && field != "rank") return Node.unknown(id, "_", "AMBIGUOUS_SCOPE")
        if (text.contains("\"") || text.contains("'") || text.contains("`") || text.contains("{") || text.contains("}")) {
            return Node.unknown(id, "_", "UNSUPPORTED_INTENT")
        }
        if (field == "time") {
            if (EXPLICIT_FIELD.matcher(text).find()) throw IllegalArgumentException("Unsplit time in part " + id)
            return time(id, text)
        }
        if (field == "mod") {
            if (MODE.matcher(text).find() || text.contains("半年") || EXPLICIT_FIELD.matcher(text).results()
                    .anyMatch { it.group() != "pp" && it.group() != "表现分" }
            ) {
                return Node.unknown(id, "_", "AMBIGUOUS_SCOPE")
            }
            return Mods.decode(id, text, action)
        }
        var symbol = symbol(text)
        if (field == "rank" || field == "mode") return enumeration(id, field, text, action, symbol)
        if (FLAGS.contains(field)) {
            if (Classifier.NUMBER.matcher(text).find()) return Node.unknown(id, field, "AMBIGUOUS_COMPARISON")
            if (field == "lazer") {
                if (text.matches(Regex(".*(?:不限|不要求|不需要|不用限定|不只|不光|都行|随便|随意|无需).*"))) {
                    return Node.unknown(id, field, "AMBIGUOUS_COMPARISON")
                }
                if (MODE.matcher(text).find() || text.contains("半年")) return Node.unknown(id, "_", "AMBIGUOUS_SCOPE")
                if (!flagEvidence(field, text)) return Node.unknown(id, "_", "UNKNOWN_FIELD")
                if (text.matches(Regex("(?:客户端|游戏端|版本)==?(?:lz|lazer|stable)"))) symbol = null
            }
            if (symbol != null && setOf(
                    "NE",
                    "EQ"
                ).contains(symbol) && (text.endsWith("true") || text.endsWith("false"))
            ) {
                val positive = text.endsWith("true") == (symbol == "EQ")
                return Node.atom("EQ", id, field, (positive != text.contains("stable")).toString())
            }
            if (symbol != null || !(action == "TRUE" || action == "FALSE") || !flagEvidence(field, text)) {
                return Node.unknown(id, "_", "UNKNOWN_FIELD")
            }
            if (field == "lazer") {
                val negative = CLIENT_EXCLUDE.matcher(text)
                val excluded = negative.find()
                if ((excluded && negative.find()) || negative.replaceAll("").matches(Regex(".*[不没无别].*"))) {
                    return Node.unknown(id, field, "AMBIGUOUS_NEGATION")
                }
                return Node.atom("EQ", id, field, (text.contains("stable") == excluded).toString())
            }
            return Node.atom("EQ", id, field, (action == "TRUE").toString())
        }
        val source = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
        val m = Classifier.NUMBER.matcher(source)
        var value: String? = null
        var unit = ""
        var reversed = false
        while (m.find()) {
            if (Classifier.judgement(source, m)) {
                if (field != "n" + m.group()) return Node.unknown(id, "_", "UNKNOWN_FIELD")
                continue
            }
            if (value != null) throw IllegalArgumentException("Unsplit values in part " + id)
            value = m.group()
            val suffix = source.substring(m.end()).trimStart(Character::isWhitespace)
            val u = UNITS.matcher(suffix)
            if (u.find()) unit = u.group()
            reversed = SYMBOL.matcher(suffix).find()
        }
        if (value == null) {
            if (field == "length" && text.contains("分钟半")) return Node.unknown(id, field, "AMBIGUOUS_UNIT")
            if (symbol == null && (field == "miss" || field.startsWith("n"))) {
                if (action == "ZERO") return Node.atom("EQ", id, field, "0")
                if (action == "POSITIVE") return Node.atom("GT", id, field, "0")
            }
            if (!numericEvidence(field, text) && !text.matches(Regex(".*(?:长图|短图|短点|长一点|时间短).*")))
                return Node.unknown(id, "_", "UNKNOWN_FIELD")
            return Node.unknown(id, field, "MISSING_THRESHOLD")
        }
        if (BAD_NUMBER.matcher(text).find()) throw IllegalArgumentException("Invalid number in part " + id)
        if (!numericEvidence(field, text)) return Node.unknown(id, "_", "UNKNOWN_FIELD")
        if (field == "length") {
            if (unit.isEmpty() || unit == "%") return Node.unknown(id, field, "AMBIGUOUS_UNIT")
            value += if (unit == "分钟" || unit == "min") "min" else "s"
        } else if (field == "acc") {
            if (unit == "%") value += "%"
            else if (unit.isNotEmpty() || BigDecimal(value).compareTo(BigDecimal.ONE) == 0)
                return Node.unknown(id, field, "AMBIGUOUS_UNIT")
        } else if (unit.isNotEmpty()) return Node.unknown(id, field, "AMBIGUOUS_UNIT")
        if (symbol != null) action = if (reversed) REVERSE.getOrDefault(symbol, symbol) else symbol
        if (action == "AMBIGUOUS_COMPARISON") return Node.unknown(id, field, action)
        if (symbol == null && p.actionScore < 0.50) return Node.unknown(id, field, "AMBIGUOUS_COMPARISON")
        if (!COMPARISONS.contains(action) || (symbol == null && !CUE.matcher(text).find())) {
            if (value == "0" && field == "miss" && text.matches(Regex("0(?:个|次)?(?:miss|漏击|失误)")))
                action = "EQ"
            else return Node.unknown(id, field, "MISSING_OPERATOR")
        }
        return Node.atom(action, id, field, value)
    }

    private fun numericEvidence(field: String, text: String): Boolean = when (field) {
        "acc" -> text.matches(Regex(".*(?:acc|准|精确度|命中率|%).*"))
        "pp" -> text.contains("pp") || text.contains("表现")
        "cb" -> text.contains("cb") || text.contains("combo") || text.contains("连")
        "totalCombo" -> text.contains("理论") || text.contains("谱面总连击") || text.contains("totalcombo")
        "miss" -> text.contains("miss") || text.contains("漏") || text.contains("失误")
        "score" ->
            text.contains("score") || text.contains("得分") || text.contains("总分") || text.contains("游戏分")

        "star" -> text.contains("星") || text.contains("star") || text.contains("sr")
        "bpm" -> text.contains("bpm") || text.contains("曲速") || text.contains("拍数")
        "ar" -> text.contains("ar") || text.contains("预读")
        "od" -> text.contains("od") || text.contains("判定难度")
        "cs" -> text.contains("cs") || text.contains("圈")
        "hp" -> text.contains("hp") || text.contains("掉血")
        "length" -> text.matches(Regex(".*(?:时长|长度|分钟|秒|[0-9](?:s|min)).*"))
        else -> field.startsWith("n") && text.contains(field.substring(1))
    }

    private fun flagEvidence(field: String, text: String): Boolean = when (field) {
        "fc" -> text.matches(Regex(".*(?:fc|全连|满连|连满|断.*连|断.*combo|fullcombo).*"))
        "passed" -> text.matches(Regex(".*(?:过图|通过|过关|通关|过了|没过|未过|pass|fail|失败|挂|翻车).*"))
        else -> CLIENT.matcher(text).results().count() == 1L && !CLIENT.matcher(text).replaceAll("")
            .replace("only", "").replace("true", "").replace("false", "").matches(Regex(".*[a-z/].*"))
    }

    private fun symbol(text: String): String? {
        val m = SYMBOL.matcher(text)
        if (!m.find()) return null
        val op = m.group()
        if (m.find()) throw IllegalArgumentException("Multiple comparison signs in one part")
        return when (op) {
            ">" -> "GT"
            "<" -> "LT"
            ">=", "\u2265" -> "GE"
            "<=", "\u2264" -> "LE"
            "!=", "\u2260" -> "NE"
            else -> "EQ"
        }
    }

    private fun enumeration(id: Int, field: String, text: String, predicted: String, symbol: String?): Node {
        val rank = field == "rank"
        val m = (if (rank) RANK else MODE).matcher(text.replace("rank", ""))
        if (!m.find())
            return if (text.matches(Regex(".*(?:rank|评级|等级|模式|mode).*"))) Node.unknown(
                id,
                field,
                "MISSING_THRESHOLD"
            )
            else Node.unknown(id, "_", "UNKNOWN_FIELD")
        val name = m.group()
        if (m.find() || Classifier.NUMBER.matcher(text).find()) return Node.unknown(id, field, "AMBIGUOUS_COMPARISON")
        val value = when (name) {
            "ss" -> "X"
            "ssh" -> "XH"
            "标准", "std" -> "OSU"
            "太鼓" -> "TAIKO"
            "接果", "ctb" -> "CATCH"
            else -> name.uppercase()
        }
        val action = symbol ?: predicted
        if (!COMPARISONS.contains(action)) return Node.unknown(id, field, "AMBIGUOUS_COMPARISON")
        return Node.atom(action, id, field, value)
    }

    private fun time(id: Int, text: String): Node {
        if (!text.matches(Regex(".*(?:近|过去|往前|往回|内|以来).*")) && text != "半年")
            return Node.unknown(id, "_", "UNSUPPORTED_FIELD")
        if (text.contains("半年") && !Classifier.NUMBER.matcher(text).find()) return Node.atom(
            "RECENT",
            id,
            "6",
            "MONTH"
        )
        val m = DURATION.matcher(text)
        if (!m.find())
            return Node.unknown(
                id,
                "time",
                if (Classifier.NUMBER.matcher(text).find()) "AMBIGUOUS_UNIT" else "MISSING_THRESHOLD"
            )
        val count = m.group(1)
        val unit = m.group(2)
        if (m.find() || text.matches(Regex(".*[.\\-].*")) || Classifier.NUMBER.matcher(text).results().count() > 1) {
            return Node.unknown(id, "time", "AMBIGUOUS_UNIT")
        }
        val digit = "零一二三四五六七八九十".indexOf(count.replace('两', '二'))
        return Node.atom(
            "RECENT", id, if (digit >= 0) digit.toString() else count,
            if (unit == "年") "YEAR" else if (unit == "月") "MONTH" else "DAY"
        )
    }
}
