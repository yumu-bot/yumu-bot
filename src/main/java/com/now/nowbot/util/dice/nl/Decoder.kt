package com.now.nowbot.util.dice.nl

import com.now.nowbot.util.JacksonUtil
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.text.Normalizer
import java.util.regex.Pattern
import kotlin.math.exp

internal class Decoder(meta: Map<String, String>) {
    private val labels: Array<List<String>>
    private val temperature = DoubleArray(HEADS.size)
    private val minEgg: DoubleArray
    private val minIntent: Double
    private val minMargin: Double
    private val minStyle: Double
    private val minFlag: Double
    private val bio: Bio

    init {
        checkModel(meta.containsKey("calibration"), "calibration")
        val cal = JacksonUtil.toNode(meta["calibration"])
        checkModel(cal.isObject, "calibration")
        labels = Array(HEADS.size) { h ->
            val key = HEADS[h]
            val items = DiceNL.strings(meta, "labels_$key")
            val names = LABELS[h].split(' ')
            val expected = if (h == TAGS) {
                buildSet {
                    add("O")
                    for (role in names) {
                        add("B-$role")
                        add("I-$role")
                    }
                }
            } else {
                temperature[h] = number(cal.path("temperature"), key, true)
                names.toSet()
            }
            checkModel(items.size == expected.size && items.containsAll(expected), key)
            items
        }
        bio = Bio(labels[TAGS])
        minIntent = number(cal, "min_intent")
        minMargin = number(cal, "min_margin")
        minStyle = number(cal, "min_style")
        minFlag = number(cal, "min_flag")
        minEgg = DoubleArray(labels[EGG].size) { i ->
            val egg = labels[EGG][i]
            if (egg == "NONE") 0.0 else number(cal.path("min_egg"), egg)
        }
    }

    private fun number(obj: JsonNode, key: String, temperature: Boolean = false): Double {
        val node = obj.path(key)
        checkModel(node.isNumber, key)
        val value = node.asDouble()
        checkModel(value.isFinite() && (if (temperature) value > 0 else value in 0.0..1.0), key)
        return value
    }

    fun shape(h: Int, width: Int): LongArray {
        val batch = if (width == -1) -1L else 1L
        val classes = labels[h].size.toLong()
        return if (h == TAGS) longArrayOf(batch, width.toLong(), classes) else longArrayOf(batch, classes)
    }

    private fun best(scores: DoubleArray): Int {
        var top = 0
        for (i in 1 until scores.size) if (scores[i] > scores[top]) top = i
        return top
    }

    private fun softmax(raw: Array<FloatArray>, h: Int): DoubleArray {
        val logits = raw[h]
        val max = logits.max().toDouble()
        var sum = 0.0
        val prob = DoubleArray(logits.size) { i ->
            val value = exp((logits[i] - max) / temperature[h])
            sum += value
            value
        }
        for (i in prob.indices) prob[i] /= sum
        return prob
    }

    private fun flags(intent: String, logits: FloatArray, result: ArrayNode) {
        var preference: String? = null
        var highest = Double.NEGATIVE_INFINITY
        for (i in logits.indices) {
            val score = logits[i].toDouble()
            if (1.0 / (1 + exp(-score / temperature[FLAGS])) < minFlag) continue
            val flag = labels[FLAGS][i]
            if (flag.startsWith("PREFER_")) {
                if (intent == "CHOICE" && score >= highest) {
                    preference = if (score == highest) null else flag
                    highest = score
                }
            } else if (intent == (if (flag == "NEGATED") "WHETHER" else "CONDITIONAL")) {
                result.add(flag)
            }
        }
        if (preference != null) result.add(preference)
    }

    private fun compatible(egg: String, intent: String, body: String, spans: List<Span>): Boolean {
        if (egg == "NONE") return true
        if (MENTION.containsMatchIn(body)) return false
        if (egg != "SAME_OPTION" && ALTERNATIVES.containsMatchIn(body)) return false
        return when (egg) {
            "BOT_IDENTITY" -> intent == "IDENTITY" && ADDRESS.containsMatchIn(body) && !INDIRECT.containsMatchIn(body)
            "NESTED_QUESTION" -> intent == "NESTED" && NESTED_MARKERS.any { it in body }
            "SAME_OPTION" -> intent == "CHOICE" && sameOptions(body, spans)
            "IMPOSSIBLE_WISH" -> intent == "DURATION" && !OBSERVATION.containsMatchIn(body) && spans.none(Span::constraint)
            else -> false
        }
    }

    private fun sameOptions(body: String, spans: List<Span>): Boolean {
        // Equal slices are insufficient if a clipped suffix remains between them.
        var end = -1
        var first: String? = null
        for (span in spans) {
            if (span.role != "OPTION") continue
            val value = Normalizer.normalize(span.text, Normalizer.Form.NFC)
            val start = body.offsetByCodePoints(0, span.start)
            if (first == null) first = value
            else if (first != value || !SEPARATOR.matcher(body).region(end, start).matches()) return false
            end = start + span.text.length
        }
        return end >= 0 && CHOICE_END.matcher(body).region(end, body.length).matches()
    }

    private fun reject(ir: ObjectNode, reason: String): JsonNode {
        ir.put("status", if (reason == "UNKNOWN_INTENT") "UNSUPPORTED" else "AMBIGUOUS")
        ir.put("reason", reason)
        return ir
    }

    fun decode(body: String, n: Int, raw: Array<FloatArray>): JsonNode {
        checkModel(raw.size == HEADS.size, "outputs")
        for (h in raw.indices) {
            checkModel(raw[h].size == labels[h].size * (if (h == TAGS) n + 1 else 1), HEADS[h])
            check(raw[h].all { it.isFinite() }) { "Non-finite ${HEADS[h]}" }
        }
        val ir = JacksonUtil.mapper.createObjectNode()
        ir.put("v", 1)
        ir.put("text", body)
        val p = softmax(raw, INTENT)
        val top = best(p)
        var second = 0.0
        for (i in p.indices) if (i != top) second = maxOf(second, p[i])
        if (p[top] < minIntent || p[top] - second < minMargin) return reject(ir, "UNCLEAR_SCOPE")
        val intent = labels[INTENT][top]
        if (intent == "UNKNOWN") return reject(ir, "UNKNOWN_INTENT")

        val spans = bio.decode(intent, body, n, raw[TAGS])
        Span.check(intent, body, spans)?.let { return reject(ir, it) }
        ir.put("status", "OK")
        ir.put("intent", intent)
        val parts = ir.putArray("spans")
        for (span in spans) span.writeTo(parts.addObject())
        flags(intent, raw[FLAGS], ir.putArray("flags"))
        if (intent == "DURATION" && spans.none { it.role == "UNIT" }) {
            val scale = ir.putObject("scale")
            softmax(raw, SCALE).forEachIndexed { i, weight -> scale.put(labels[SCALE][i], weight) }
        } else {
            ir.putNull("scale")
        }
        val eggs = softmax(raw, EGG)
        val styles = softmax(raw, STYLE)
        var egg = best(eggs)
        val style = best(styles)
        if (eggs[egg] <= minEgg[egg] || !compatible(labels[EGG][egg], intent, body, spans)) {
            egg = labels[EGG].indexOf("NONE")
        }
        ir.put("egg", labels[EGG][egg])
        val joke = labels[STYLE][style] == "ABSURD" && labels[EGG][egg] == "NONE"
        ir.put("style", if (!joke && styles[style] >= minStyle) labels[STYLE][style] else "NORMAL")
        val confidence = ir.putObject("confidence")
        confidence.put("intent", p[top])
        confidence.put("egg", eggs[egg])
        return ir
    }

    companion object {
        val HEADS = listOf("intent", "tags", "flags", "scale", "egg", "style")
        private const val INTENT = 0
        private const val TAGS = 1
        private const val FLAGS = 2
        private const val SCALE = 3
        private const val EGG = 4
        private const val STYLE = 5
        private val ADDRESS =
            Regex("(?i)[你您].{0,10}(?:谁|哪|叫|名|姓|身份|是啥|是什么|是真人|是人|机器人|bot|雨沐|Yumu|介绍)|称呼[你您]")
        private val INDIRECT = Regex("谁的|开发|设计|维护|作者|主人|客服|的人|你会回答|问过|跟你说|选|/|吗[和与跟]")
        private val MENTION =
            Regex("引用|转述|[他她]说|有人说|说的是|原话|这句|台词|例句|口号|昵称|这个梗|怎么用|如何使用|不要执行|[\"`\\u201c\\u2018]")
        private val ALTERNATIVES = Regex("还是|或者|投票|挑一|选一|选哪|留一|\\s/\\s")
        private val OBSERVATION =
            Regex("看到|看见|拍|录像|摄影|观测|观察|目睹|参观|天文台|望远镜|模拟|特效|模型|电影|小说")
        private val NESTED_MARKERS = listOf("问", "决定", "判断", "骰", "!d", "/d", "!roll", "/roll")
        private val SEPARATOR = Pattern.compile(
            "(?iU)\\s*(?:还是(?:说|选)?|或(?:者|是|者是)?|要么|和|与|跟|or|[,;/|\\u3001\\uff0c])\\s*|\\s+"
        )
        private val CHOICE_END = Pattern.compile(
            "(?U)\\s*(?:[,\\uff0c]\\s*)?(?:选哪个|哪个好|好|比较好|选一个|挑一个|随机留一个|[二三四五]选一)?" +
                    "[呀啊呢嘛吗吧呐啦]*[!?~.\\uff1f\\uff01\\u3002]*"
        )
        private val LABELS = listOf(
            "DURATION CLOCK DATE LIFETIME AGE RANK COUNT AMOUNT PROBABILITY ACCURACY RANGE SCORE " +
                    "COMPARE CHOICE WHETHER CONDITIONAL IDENTITY WHAT WHY WHO REAL OPINION NESTED UNKNOWN",
            "OPTION SUBJECT CONTEXT PREDICATE OBJECT CRITERION VALUE UNIT LOWER UPPER OPERATOR CONDITION CONSEQUENCE",
            "PREFER_LEFT PREFER_RIGHT NEGATED CONDITIONAL CONCESSIVE",
            "SECOND MINUTE HOUR DAY WEEK MONTH YEAR",
            "NONE BOT_IDENTITY SAME_OPTION NESTED_QUESTION IMPOSSIBLE_WISH",
            "NORMAL CONFIDENT HESITANT TEASE ENCOURAGE ABSURD"
        )
    }
}
