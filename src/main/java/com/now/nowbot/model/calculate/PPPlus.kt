package com.now.nowbot.model.calculate

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.annotation.JsonDeserialize
import tools.jackson.databind.annotation.JsonNaming
import kotlin.math.pow

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
class PPPlus {

    data class Stats(
        val aim: Double = 0.0,
        @field:JsonProperty("jumpAim") val jumpAim: Double = 0.0,
        @field:JsonProperty("flowAim") val flowAim: Double = 0.0,
        val precision: Double = 0.0,
        val speed: Double = 0.0,
        val stamina: Double = 0.0,
        val accuracy: Double = 0.0,
        val total: Double = 0.0
    )

    data class AdvancedStats(
        val index: List<Double>,
        val general: Double,
        val advanced: Double,
        val sum: Double,
        val approval: Double
    )

    var accuracy: Double? = null

    // 契约允许 combo 是非有限值字符串（"NaN" / "Infinity" / "-Infinity"），要能容忍
    @field:JsonDeserialize(using = LenientComboDeserializer::class)
    var combo: Int? = null
    var difficulty: Stats? = null
    var performance: Stats? = null

    val skill: Stats
        get () {
            val d = difficulty ?: return Stats()

            return Stats(
                calculateSkillValue(d.aim),
                calculateSkillValue(d.jumpAim),
                calculateSkillValue(d.flowAim),
                calculateSkillValue(d.precision),
                calculateSkillValue(d.speed),
                calculateSkillValue(d.stamina),
                calculateSkillValue(d.accuracy),
                calculateSkillValue(d.total)
            )
        }

    var advancedStats: AdvancedStats? = null

    override fun toString(): String {
        return "PPPlus(accuracy=$accuracy, combo=$combo, difficulty=$difficulty, performance=$performance, skill=$skill, advancedStats=$advancedStats)"
    }

    companion object {
        // 计算出 legacy PP+ 显示的接近 1000 的值
        fun calculateSkillValue(difficultyValue: Double): Double {
            return difficultyValue.pow(3.0) * 3.9
        }

        val maxStats: Stats
            get() = Stats(
                99999.0,
                99999.0,
                99999.0,
                99999.0,
                99999.0,
                99999.0,
                99999.0,
                99999.0
            )
    }
}

/**
 * 把 PP+ 返回的 combo 宽容地收窄成 Int，非有限值（"NaN" / "Infinity" / "-Infinity"）一律当成 0。
 *
 * 说明：实现里 combo 只有两个用途，且都会被覆盖（用户面板=距上次快照的小时数，谱面面板=谱面最大连击），
 * 所以这里收窄不会影响展示，只是避免一条坏数据把整个批量响应解析炸掉。
 */
internal class LenientComboDeserializer : ValueDeserializer<Int?>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Int? {
        if (p.hasToken(JsonToken.VALUE_NULL)) return null
        if (p.hasToken(JsonToken.VALUE_NUMBER_INT)) return p.getIntValue()
        if (p.hasToken(JsonToken.VALUE_NUMBER_FLOAT)) return p.getDoubleValue().toInt()

        val text = p.getValueAsString()?.trim().orEmpty()
        text.toIntOrNull()?.let { return it }

        // "Infinity".toDoubleOrNull() 会得到 ±Infinity，"NaN" 会得到 NaN，都要收窄成 0
        val number = text.toDoubleOrNull()
        return if (number == null || !number.isFinite()) 0 else number.toInt()
    }
}
