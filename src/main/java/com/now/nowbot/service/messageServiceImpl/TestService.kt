package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.beatmapParse.OsuFile
import com.now.nowbot.model.enums.Operator
import com.now.nowbot.model.enums.Operator.Companion.getText
import com.now.nowbot.model.filter.ScoreClassifier
import com.now.nowbot.model.skill.SkillMania7
import com.now.nowbot.qq.contact.Group
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.util.CommandUtil
import com.now.nowbot.util.command.CommandExtractor
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.OsuModeExtractor
import com.now.nowbot.util.command.PATTERN_EXCLAMATION
import com.now.nowbot.util.command.RangeExtractor
import com.now.nowbot.util.command.ScoreClassifierExtractor
import com.now.nowbot.util.command.StripContext
import com.now.nowbot.util.command.StripPipeline
import com.now.nowbot.util.command.UserIDExtractor
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * 解析器自检。
 *
 * 给超级管理员用的「命令行调试器」：`!yuumu` 后面的整段文本就是待解析素材，
 * 原样交给 [com.now.nowbot.util.command.CommandExtractor] 剥离，再用 [CommandUtil]
 * 补出模式、玩家和范围，最后把每一步的中间结果回显到聊天里。
 *
 * 输出分三块：
 * 1. 剥离结果：剩余文本、`syntaxes`（名字形式的分类器命中）、`extracted`（符号形式的提取结果）；
 * 2. 顺序敏感性：同一组剥离器正序 / 逆序各跑一遍，结果不一致时给出提示；
 * 3. [CommandUtil]：最终生效的 mode、userID、offset / limit，以及它补写回 ctx 的 RANGE。
 *
 * 三块都只是读解析结果，不会真正执行业务指令，所以可以放心用各种脏输入试。
 *
 * 额外入口：`!yuumu skill7` 会按 `docs/skill7.md` 的 20 张测试图计算 SkillMania7，
 * 并回复一份 CSV（expected、6 个维度 RC/ST/SP/LN/CO/PR、各维度下的子维度与 rated_star 对照）。
 */
@Service("TEST")
class TestService(
    private val commandUtil: CommandUtil,
    private val beatmapApiService: OsuBeatmapApiService,
) : MessageService<String> {

    val instruction = "yuumu"

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return messageText.contains(instruction)
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<String>
    ): Boolean {
        if (messageText.contains(instruction) && event.isSuperAdmin()) {
            data.value = messageText.replaceFirst(PATTERN_EXCLAMATION.toRegex(), "")
                .replaceFirst(instruction, "")
            return true
        } else {
            return false
        }
    }

    override fun handleMessage(event: MessageEvent, param: String): ServiceCallStatistic? {
        // `!yuumu skill7`：按 docs/skill7.md 的测试谱面跑一遍 SkillMania7，回复 CSV。
        val command = param.trim()
        if (command.equals("skill7", ignoreCase = true) || command.startsWith("skill7 ", ignoreCase = true)) {
            event.replyAsync("正在计算 SkillMania7…")

            val csv = try {
                getSkill7Csv()
            } catch (e: Exception) {
                log.warn("SkillMania7 CSV 计算失败", e)
                event.reply("SkillMania7 CSV 计算失败：${e.javaClass.simpleName}: ${e.message}")
                return null
            }

            if (event.subject is Group) {
                event.replyFileInGroupAsync(csv.toByteArray(StandardCharsets.UTF_8), "skill7.csv")
            } else {
                event.reply(csv)
            }

            return null
        }

        val message = try {
            inspect(event, param)
        } catch (e: Exception) {
            log.warn("解析器自检异常", e)

            "解析器自检异常：${e.javaClass.simpleName}: ${e.message}"
        }

        event.reply(message)

        return null
    }

    /**
     * 计算并导出 SkillMania7 的 CSV。
     *
     * 默认跑 `docs/skill7.md` 里的 20 张测试图；也可以传入自定义列表。
     * 列顺序：
     * `beatmap_id,name,expected,` + 6 个标定维度 `RC,ST,SP,LN,CO,PR`
     * + 每个维度下按 `docs/skill7.md` 分组的子维度（`RC_CHORD, RC_STREAM, ST_FATIGUE, …`）
     * + `rated_star,error`。
     *
     * 子维度顺序跟 [SkillMania7.subDimensionGroups] 走，和「13 → 6 的最终分组」表一致；
     * 不属于任何维度的 `COORDINATE` 不导出。
     * 单张谱面失败不会中断整个导出，会留一行空值并在最后一列写 `ERROR: ...`。
     */
    fun getSkill7Csv(maps: List<Skill7TestMap> = SKILL7_TEST_MAPS): String {
        val subNames = SkillMania7.groupedSubNames

        val header = buildList {
            add("beatmap_id")
            add("name")
            add("expected")
            addAll(SkillMania7.abbr)
            subNames.forEach(::addAll)
            add("rated_star")
            add("error")
        }

        val sb = StringBuilder()
        sb.append(header.joinToString(",")).append('\n')

        for (map in maps) {
            val row = mutableListOf<String>()
            row.add(map.id.toString())
            row.add(map.name)
            row.add(map.expected?.let(::format) ?: "")

            try {
                val text = beatmapApiService.getBeatmapFileString(map.id)
                    ?: error("beatmap file unavailable")

                val attr = OsuFile(text).getMania()
                val skill = SkillMania7(attr)

                skill.calibratedSkills.forEach { row.add(format(it)) }
                SkillMania7.subDimensionGroups.forEach { group ->
                    group.forEach { row.add(format(skill.subDimensions[it])) }
                }
                row.add(format(skill.ratedStar))
                row.add("")
            } catch (e: Exception) {
                // 6 个维度 + 12 个子维度 + rated_star
                repeat(SkillMania7.abbr.size + subNames.sumOf { it.size } + 1) { row.add("") }
                row.add("ERROR: ${(e.message ?: e.javaClass.simpleName).replace('\n', ' ')}")
            }

            sb.append(row.joinToString(",") { csvEscape(it) }).append('\n')
        }

        return sb.toString()
    }

    private fun format(value: Double): String {
        if (!value.isFinite()) return "NaN"
        return String.format(Locale.US, "%.4f", value)
    }

    private fun csvEscape(value: String): String {
        if (value.none { it == ',' || it == '"' || it == '\n' || it == '\r' }) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    /**
     * 把一次自检的完整过程拼成一段可直接发出去的文本。
     *
     * @param param `!yuumu` 之后、尚未做任何处理的原始素材
     */
    private fun inspect(event: MessageEvent, param: String): String {
        val source = param.trim()

        if (source.isEmpty()) {
            return """
                用法：!yuumu <待解析文本>
                示例：!yuumu pp>=600 acc>98.5% title='My Song' :m #2-5 剩下的名字
            """.trimIndent()
        }

        val forward = parse(source, EXTRACTORS)
        val backward = parse(source, EXTRACTORS.reversed())

        val orderStable = forward.text == backward.text &&
                forward.extracted == backward.extracted &&
                forward.syntaxes == backward.syntaxes

        // CommandUtil 会往 ctx 里补写 MODE / RANGE，单独开一份上下文，避免影响上面的剥离结果
        val utilCtx = parse(source, EXTRACTORS)

        val mode = runCatching { commandUtil.getMode(utilCtx, event) }
            .onFailure { log.debug("CommandUtil.getMode 失败：{}", it.message) }
            .getOrNull()

        val userID = runCatching { commandUtil.getUserID(utilCtx, event) }
            .onFailure { log.debug("CommandUtil.getUserID 失败：{}", it.message) }
            .getOrNull()

        // 别名补写依赖 getUserID 的结果：解析失败时剩余文本不该被当成别名
        val alias = if (userID != null) {
            commandUtil.addResidualAliases(utilCtx)

            utilCtx[Pair(ScoreClassifier.ALIASES.name, Operator.EQ)]
        } else {
            emptyList()
        }

        val range = runCatching { commandUtil.getRange(utilCtx) }
            .onFailure { log.debug("CommandUtil.getRange 失败：{}", it.message) }
            .getOrNull()

        return buildString {
            appendLine("【原始】$source")
            appendLine()
            appendLine("【剥离结果】")
            append(describe(forward))

            if (!orderStable) {
                appendLine("⚠ 顺序敏感：逆序结果不同")
                append(describe(backward))
            }

            appendLine()
            appendLine("【CommandUtil】")
            appendLine("mode     = ${mode?.let { "${it.name}/${it.shortName}" } ?: "null"}")
            appendLine("userID   = ${userID ?: "null"}")
            appendLine("alias    = ${alias.ifEmpty { listOf("(无)") }.joinToString("、")}")
            appendLine("range    = ${range?.let { (offset, limit) -> "offset=$offset, limit=$limit" } ?: "null"}")
            appendLine("ctx.RANGE = ${utilCtx[ExtractType.RANGE]}")
        }
    }

    /** 用同一组剥离器跑一遍，等价于正式指令里的 `StripPipeline(...).apply(...).trim()`。 */
    private fun parse(source: String, extractors: List<CommandExtractor>): StripContext {
        val pipeline = StripPipeline(source)

        extractors.forEach { pipeline.apply(it) }

        return pipeline.trim().context
    }

    /** 把 [StripContext] 里的三类结果摊平成几行文本。 */
    private fun describe(ctx: StripContext): String = buildString {
        appendLine("剩余文本：\"${ctx.text}\"")
        appendLine("剩余片段：${ctx.segments.joinToString(" | ") { "[${it.start},${it.end})\"${it.text}\"" }}")
        appendLine("保底名字：\"${ctx.separatedText}\"")

        appendLine("syntaxes：")
        if (ctx.syntaxes.isEmpty()) {
            appendLine("  (无)")
        } else {
            ctx.syntaxes.forEach { (key, values) ->
                // key = (分类器名, 运算符)，例如 (PERFORMANCE, GE)
                appendLine("  ${key.first}${key.second.getText()}${values.joinToString("、")}")
            }
        }

        appendLine("extracted：")
        if (ctx.extracted.isEmpty()) {
            appendLine("  (无)")
        } else {
            ctx.extracted.forEach { (key, values) ->
                appendLine("  $key = ${values.joinToString("、")}")
            }
        }
    }

    data class Skill7TestMap(
        val id: Long,
        val name: String,
        val expected: Double?,
    )

    private companion object {
        private val log: Logger = LoggerFactory.getLogger(TestService::class.java)

        /** `docs/skill7.md` 给出的基准谱面；expected 是文档里的人工参考值。 */
        private val SKILL7_TEST_MAPS: List<Skill7TestMap> = listOf(
            Skill7TestMap(451984L, "dreamin' feat.Ryu*", 1.81),
            Skill7TestMap(4174402L, "旧时约", 2.40),
            Skill7TestMap(3973506L, "隐形的翅膀", 2.56),
            Skill7TestMap(476823L, "黑与白", 3.38),
            Skill7TestMap(2418797L, "MEJIRUSHI", 3.64),
            Skill7TestMap(3525373L, "Feel My Rhythm", 4.06),
            Skill7TestMap(4422858L, "喵内", 4.32),
            Skill7TestMap(1207033L, "樱桃炸弹", 4.38),
            Skill7TestMap(4461841L, "巴西叠", 4.71),
            Skill7TestMap(2711124L, "月华", 4.83),
            Skill7TestMap(4123096L, "Duvet", 4.84),
            Skill7TestMap(4499579L, "月光", 4.9),
            Skill7TestMap(1938170L, "Cyber Inductance (Speed Up Ver.)", 5.2),
            Skill7TestMap(2351412L, "labyrinth", 5.2),
            Skill7TestMap(1009933L, "大钱", 5.42),
            Skill7TestMap(559657L, "VERSUS!", 6.51),
            Skill7TestMap(2170140L, "#be_fortunate", 6.56),
            Skill7TestMap(770127L, "暴徒", 7.02),
            Skill7TestMap(1701890L, "Help", 7.48),
            Skill7TestMap(3867525L, "进入天空之城", 8.92),
            Skill7TestMap(3855004L, "BEYOND", 9.17),
            Skill7TestMap(4094064L, "Rebirth the end", 9.3),
            Skill7TestMap(4001513L, "SYSTEM ERROR", 9.3),
            Skill7TestMap(4487439L, "重霄", 11.06),
            Skill7TestMap(4208754L, "星河一天", 10.4),
            Skill7TestMap(3817746L, "Nibelungen", 14.0),
            Skill7TestMap(4097226L, "中央核", 11.07),
            Skill7TestMap(5273531L, "Buzz", 10.37),
        )

        /**
         * 和正式指令保持同一批剥离器；这里的顺序只是模拟真实执行，
         * [inspect] 会再跑一遍逆序来验证「顺序不影响结果」。
         *
         * - [UserIDExtractor]：`uid=123`
         * - [ScoreClassifierExtractor]：`pp>=600`、`title='My Song'` 这类名字形式
         * - [OsuModeExtractor]：`:m`
         * - [RangeExtractor]：`#3-5`
         */
        private val EXTRACTORS: List<CommandExtractor> = listOf(
            UserIDExtractor,
            ScoreClassifierExtractor,
            OsuModeExtractor,
            RangeExtractor,
        )
    }
}
