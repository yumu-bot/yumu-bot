package com.now.nowbot.service.messageServiceImpl

import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.beatmapParse.OsuFile
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.osu.LazerMod.Companion.getFinalRate
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.skill.SkillMania7
import com.now.nowbot.model.skill.SkillMania7Dan
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.util.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.regex.Matcher
import kotlin.math.sqrt

@Service("SKILL") class SkillService(
    private val scoreApiService: OsuScoreApiService,
    private val userApiService: OsuUserApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val imageService: ImageService
) : MessageService<SkillService.SkillParam>, TencentMessageService<SkillService.SkillParam> {
    data class SkillParam(
        val isVs: Boolean,
        val me: OsuUser,
        val myBests: List<LazerScore>,
        val other: OsuUser?,
        val otherBests: List<LazerScore>?,
        val mode: OsuMode
    )

    data class SkillScore(
        val score: LazerScore,
        val skill: List<Double>,

        @get:JsonProperty("skill_sum")
        val skillSum: Double
    )

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.SKILL.matcher(messageText).find() || Instruction.SKILL_VS.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<SkillParam>
    ): Boolean {
        val m = Instruction.SKILL.matcher(messageText)
        val m2 = Instruction.SKILL_VS.matcher(messageText)

        val matcher: Matcher
        val isVs: Boolean

        if (m.find()) {
            matcher = m
            isVs = false
        } else if (m2.find()) {
            matcher = m2
            isVs = true
        } else return false

        data.value = getParam(event, matcher, isVs)
        return true
    }

    override fun handleMessage(event: MessageEvent, param: SkillParam): ServiceCallStatistic? {
        val image = param.getImage()

        try {
            event.replyAsync(image)
        } catch (_: Exception) {
            throw IllegalStateException.Send("技巧分析")
        }

        return if (param.other != null) {
            ServiceCallStatistic.builds(event,
                userIDs = listOf(param.me.userID, param.other.userID),
                modes = listOf(param.mode)
            )
        } else {
            ServiceCallStatistic.build(event,
                userID = param.me.userID,
                mode = param.mode
            )
        }
    }

    override fun accept(event: MessageEvent, messageText: String): SkillParam? {
        val m = OfficialInstruction.SKILL.matcher(messageText)
        val m2 = OfficialInstruction.SKILL_VS.matcher(messageText)

        val matcher: Matcher
        val isVs: Boolean

        if (m.find()) {
            matcher = m
            isVs = false
        } else if (m2.find()) {
            matcher = m2
            isVs = true
        } else return null

        return getParam(event, matcher, isVs)
    }

    override fun reply(event: MessageEvent, param: SkillParam): MessageChain? {
        return MessageChain(param.getImage())
    }

    private fun getParam(event: MessageEvent, matcher: Matcher, isVs: Boolean = false): SkillParam {
        val inputMode = InstructionObject(OsuMode.MANIA)// getMode(matcher)

        val ids = UserIDUtil.get2UserID(event, matcher, inputMode, isVs)

        val me: OsuUser
        val other: OsuUser?
        val myBests: List<LazerScore>
        val otherBests: List<LazerScore>?
        val mode: OsuMode

        val id1 = ids.first
        val id2 = ids.second

        if (id1 != null && id2 != null) {
            // 双人模式 (无论 isVs 是真或假，双人逻辑完全一致)
            mode = inputMode.data!!

            val async = AsyncMethodExecutor.awaitQuad(
                { userApiService.getOsuUser(id1, mode) },
                { scoreApiService.getBestScoresSerial(id1, mode) },
                { userApiService.getOsuUser(id2, mode) },
                { scoreApiService.getBestScoresSerial(id2, mode) }
            )

            me = async.first.first
            myBests = async.first.second
            other = async.second.first
            otherBests = async.second.second

        } else if (!isVs && id1 != null) {
            // 单人模式 (仅当不是 isVs 且只提供了第一个 id 时)
            mode = inputMode.data!!

            val async = AsyncMethodExecutor.awaitPair(
                { userApiService.getOsuUser(id1, mode) },
                { scoreApiService.getBestScores(id1, mode) }
            )

            me = async.first
            myBests = async.second
            other = null
            otherBests = null

        } else {
            // 缺东西，走常规路线 (合并两种情况，直接传入 isVs 变量)
            val users = InstructionUtil.get2User(event, matcher, inputMode, isVs)

            me = users.first()
            other = users.getOrNull(1)

            mode = inputMode.data.orElse(me.mode)

            myBests = scoreApiService.getBestScores(me.userID, mode)
            otherBests = other?.let { scoreApiService.getBestScores(it.userID, mode) }
        }

        beatmapApiService.applyAlias(myBests)
        beatmapApiService.applyAlias(otherBests.orEmpty())

        return SkillParam(isVs, me, myBests, other, otherBests, mode)
    }

    private fun SkillParam.getImage(): ByteArray {
        val hasOthers = other != null

        val my: Map<Long, SkillMania7?>
        val others: Map<Long, SkillMania7?>?

        if (hasOthers) {
            val async = AsyncMethodExecutor.awaitPair(
                { getSkillMap(myBests) },
                { getSkillMap(otherBests) }
            )

            my = async.first
            others = async.second
        } else {
            my = getSkillMap(myBests)
            others = null
        }

        val myBody = getBody(me, myBests, my, isMyself = true, !hasOthers)
        val othersBody = if (hasOthers) {
            getBody(other, otherBests!!, others!!, isMyself = false, isShowScores = false)
        } else null

        val image =
            if (hasOthers) {
                imageService.getPanel(myBody + othersBody!! + mapOf("panel" to "KV"), "K")
            } else {
                imageService.getPanel(myBody + mapOf("panel" to "K"), "K")
            }

        return image
    }

    private fun getSkillMap(bests: List<LazerScore>?): Map<Long, SkillMania7?> {
        if (bests.isNullOrEmpty()) return mapOf()

        // 所有 BP 都先走本地、镜像站等非官网来源；只有前 10 个 BP 在这些来源都拿不到时，
        // 才直接向 osu 官网请求，避免一次请求 200 个文件触发 429。
        val topIds = bests.take(SKILL_BEST_LIMIT).map { it.beatmapID }.toSet()
        val fileMap = bests.associate { score ->
            val id = score.beatmapID

            var file = beatmapApiService.getBeatmapFileString(id, noSave = true, allowOfficial = false)

            if (file.isNullOrBlank() && id in topIds) {
                file = beatmapApiService.getBeatmapFileString(id)
            }

            id to file
        }

        // 4. 统一解析 Skill (CPU密集型操作)
        // 注意：这里不需要用 !!，没下载到的图直接标记为 null 即可
        return bests.associate { score ->
            val fileString = fileMap[score.beatmapID]
            val skill = if (!fileString.isNullOrBlank()) {
                try {
                    SkillMania7(
                        OsuFile(fileString).getMania().apply {
                            this.clockRate = score.mods.getFinalRate().toDouble()
                        }
                    )
                } catch (e: Exception) {
                    log.error("解析谱面 ${score.beatmapID} 异常", e)
                    null
                }
            } else {
                null // 下载失败或本地没有的图
            }

            score.beatmapID to skill
        }
    }

    private fun getBody(
        user: OsuUser,
        bests: List<LazerScore>,
        skillMap: Map<Long, SkillMania7?>,
        isMyself: Boolean = false,
        isShowScores: Boolean = true,
    ): Map<String, Any> {
        val weightedMap = bests.mapNotNull { b ->
            val skills = skillMap[b.beatmapID]?.skills

            skills?.let {
                val nerf = nerfByAccuracy(b)

                b.beatmapID to skills.map { it * nerf }
            }
        }.toMap()

        val weightedSkills = weightedMap.values

        val skills = SkillUtil.collectScoreSkills(weightedSkills)

        val scores: List<SkillScore> = if (isShowScores) {
            val s10 = bests.take(10)

            // scoreApiService.asyncDownloadBackgroundFromScores(s10, CoverType.LIST)

            BeatmapUtil.applyBeatmapChanges(s10)
            calculateApiService.applyStarToScores(s10)

            s10.map {
                val skills = skillMap[it.beatmapID]?.skills ?: List(6) { 0.0 }

                val scoreRating = SkillUtil.getMapSkillRating(skills)

                SkillScore(it, skills, scoreRating) }
        } else {
            listOf()
        }

        val userRating = SkillUtil.getMapSkillRating(skills)

        val dan = SkillMania7Dan.getDanFromBests(weightedMap, bests)

        return if (isMyself) mapOf(
            "user" to user,
            "skill" to skills,
            "abbreviates" to SkillMania7.abbr,
            "scores" to scores,
            "total" to userRating,
            "dan" to dan,
        ) else mapOf(
            "vs_user" to user,
            "vs_skill" to skills,
            "vs_abbreviates" to SkillMania7.abbr,
            "vs_scores" to scores,
            "vs_total" to userRating,
            "vs_dan" to dan,
        )
    }

    companion object {

        private val log: Logger = LoggerFactory.getLogger(SkillService::class.java)

        /** 本地缺失时允许触发下载的 BP 数量上限（按 BP 顺序取前几个）。 */
        private const val SKILL_BEST_LIMIT = 10

        private fun nerfByAccuracy(score: LazerScore): Double {
            return when (score.mode) {
                OsuMode.MANIA -> when (score.accuracy) {
                    in 0.0..<0.85 -> 0.0
                    in 0.85..<1.0 -> sqrt((score.accuracy - 0.8) / 0.2)

                    else -> 1.0
                }

                else -> when (score.accuracy) {
                    in 0.0..<0.85 -> 0.0
                    in 0.85..<1.0 -> sqrt((score.accuracy - 0.8) / 0.2)

                    else -> 1.0
                }
            }
        }
    }
}
