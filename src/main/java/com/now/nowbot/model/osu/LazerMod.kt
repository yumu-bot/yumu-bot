package com.now.nowbot.model.osu

import com.fasterxml.jackson.annotation.*
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.JacksonUtil.json
import com.now.nowbot.util.command.REGEX_SPACE_MORE
import org.springframework.web.util.UriBuilder
import kotlin.collections.isNullOrEmpty
import kotlin.reflect.full.companionObjectInstance
import kotlin.text.isNullOrEmpty

sealed interface Mod {
    @get:JsonIgnore
    val type: String

    /**
     * mode 跟 incompatible 不知道用不用得到, 用不到就删了
     */
    @get:JsonIgnore
    val mode: Set<OsuMode>

    @get:JsonIgnore
    val incompatible: Set<Mod>
}

sealed interface ValueMod {
    @get:JsonIgnore
    val value: Int

    operator fun plus(other: ValueMod): Int {
        return value or other.value
    }

    operator fun Int.plus(other: ValueMod): Int {
        return this or other.value
    }
}

sealed interface KeyMod

sealed interface VisualImpairmentMod

sealed interface UncalculableMod

/** 当前 Rosu 不支持的模组，与官方 API 的计算限制分开维护。 */
sealed interface RosuUncalculableMod

sealed interface StarRatingAffectingMod

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.EXISTING_PROPERTY,
    property = "acronym",
    visible = true,
    defaultImpl = LazerMod.Unknown::class,
)
@JsonSubTypes(
    JsonSubTypes.Type(value = LazerMod.Easy::class, name = "EZ"),
    JsonSubTypes.Type(value = LazerMod.NoFail::class, name = "NF"),
    JsonSubTypes.Type(value = LazerMod.HalfTime::class, name = "HT"),
    JsonSubTypes.Type(value = LazerMod.Daycore::class, name = "DC"),
    JsonSubTypes.Type(value = LazerMod.HardRock::class, name = "HR"),
    JsonSubTypes.Type(value = LazerMod.SuddenDeath::class, name = "SD"),
    JsonSubTypes.Type(value = LazerMod.Perfect::class, name = "PF"),
    JsonSubTypes.Type(value = LazerMod.DoubleTime::class, name = "DT"),
    JsonSubTypes.Type(value = LazerMod.Nightcore::class, name = "NC"),
    JsonSubTypes.Type(value = LazerMod.Hidden::class, name = "HD"),
    JsonSubTypes.Type(value = LazerMod.Flashlight::class, name = "FL"),
    JsonSubTypes.Type(value = LazerMod.Blinds::class, name = "BL"),
    JsonSubTypes.Type(value = LazerMod.StrictTracking::class, name = "ST"),
    JsonSubTypes.Type(value = LazerMod.AccuracyChallenge::class, name = "AC"),
    JsonSubTypes.Type(value = LazerMod.TargetPractice::class, name = "TP"),
    JsonSubTypes.Type(value = LazerMod.DifficultyAdjust::class, name = "DA"),
    JsonSubTypes.Type(value = LazerMod.Classic::class, name = "CL"),
    JsonSubTypes.Type(value = LazerMod.Random::class, name = "RD"),
    JsonSubTypes.Type(value = LazerMod.Mirror::class, name = "MR"),
    JsonSubTypes.Type(value = LazerMod.Alternate::class, name = "AL"),
    JsonSubTypes.Type(value = LazerMod.SingleTap::class, name = "SG"),
    JsonSubTypes.Type(value = LazerMod.Autoplay::class, name = "AT"),
    JsonSubTypes.Type(value = LazerMod.Cinema::class, name = "CN"),
    JsonSubTypes.Type(value = LazerMod.Relax::class, name = "RX"),
    JsonSubTypes.Type(value = LazerMod.Autopilot::class, name = "AP"),
    JsonSubTypes.Type(value = LazerMod.SpunOut::class, name = "SO"),
    JsonSubTypes.Type(value = LazerMod.Transform::class, name = "TR"),
    JsonSubTypes.Type(value = LazerMod.Wiggle::class, name = "WG"),
    JsonSubTypes.Type(value = LazerMod.SpinIn::class, name = "SI"),
    JsonSubTypes.Type(value = LazerMod.Grow::class, name = "GR"),
    JsonSubTypes.Type(value = LazerMod.Deflate::class, name = "DF"),
    JsonSubTypes.Type(value = LazerMod.WindUp::class, name = "WU"),
    JsonSubTypes.Type(value = LazerMod.WindDown::class, name = "WD"),
    JsonSubTypes.Type(value = LazerMod.Traceable::class, name = "TC"),
    JsonSubTypes.Type(value = LazerMod.BarrelRoll::class, name = "BR"),
    JsonSubTypes.Type(value = LazerMod.ApproachDifferent::class, name = "AD"),
    JsonSubTypes.Type(value = LazerMod.Muted::class, name = "MU"),
    JsonSubTypes.Type(value = LazerMod.NoScope::class, name = "NS"),
    JsonSubTypes.Type(value = LazerMod.Magnetised::class, name = "MG"),
    JsonSubTypes.Type(value = LazerMod.Repel::class, name = "RP"),
    JsonSubTypes.Type(value = LazerMod.AdaptiveSpeed::class, name = "AS"),
    JsonSubTypes.Type(value = LazerMod.FreezeFrame::class, name = "FR"),
    JsonSubTypes.Type(value = LazerMod.Bubbles::class, name = "BU"),
    JsonSubTypes.Type(value = LazerMod.Synesthesia::class, name = "SY"),
    JsonSubTypes.Type(value = LazerMod.Depth::class, name = "DP"),
    JsonSubTypes.Type(value = LazerMod.TouchDevice::class, name = "TD"),
    JsonSubTypes.Type(value = LazerMod.Bloom::class, name = "BM"),
    JsonSubTypes.Type(value = LazerMod.ScoreV2::class, names = arrayOf("V2", "SV2")),
    JsonSubTypes.Type(value = LazerMod.Swap::class, name = "SW"),
    JsonSubTypes.Type(value = LazerMod.ConstantSpeed::class, name = "CS"),
    JsonSubTypes.Type(value = LazerMod.FloatingFruits::class, name = "FF"),
    JsonSubTypes.Type(value = LazerMod.RottenFruit::class, name = "RF"),
    JsonSubTypes.Type(value = LazerMod.SimplifiedRhythm::class, name = "SR"),
    JsonSubTypes.Type(value = LazerMod.MovingFast::class, name = "MF"),
    JsonSubTypes.Type(value = LazerMod.NoRelease::class, name = "NR"),
    JsonSubTypes.Type(value = LazerMod.FadeIn::class, name = "FI"),
    JsonSubTypes.Type(value = LazerMod.Cover::class, name = "CO"),
    JsonSubTypes.Type(value = LazerMod.DualStages::class, name = "DS"),
    JsonSubTypes.Type(value = LazerMod.Invert::class, name = "IN"),
    JsonSubTypes.Type(value = LazerMod.HoldOff::class, name = "HO"),
    JsonSubTypes.Type(value = LazerMod.Key1::class, name = "1K"),
    JsonSubTypes.Type(value = LazerMod.Key2::class, name = "2K"),
    JsonSubTypes.Type(value = LazerMod.Key3::class, name = "3K"),
    JsonSubTypes.Type(value = LazerMod.Key4::class, name = "4K"),
    JsonSubTypes.Type(value = LazerMod.Key5::class, name = "5K"),
    JsonSubTypes.Type(value = LazerMod.Key6::class, name = "6K"),
    JsonSubTypes.Type(value = LazerMod.Key7::class, name = "7K"),
    JsonSubTypes.Type(value = LazerMod.Key8::class, name = "8K"),
    JsonSubTypes.Type(value = LazerMod.Key9::class, name = "9K"),
    JsonSubTypes.Type(value = LazerMod.Key10::class, name = "10K"),
    JsonSubTypes.Type(value = LazerMod.NoMod::class, name = "NM"),
    JsonSubTypes.Type(value = LazerMod.FreeMod::class, name = "FM"),
    JsonSubTypes.Type(value = LazerMod.None::class, name = ""),
)
@JsonInclude(JsonInclude.Include.NON_NULL)
sealed class LazerMod {
    @get:JsonProperty("acronym")
    abstract val acronym: String

    @get:JsonProperty("settings")
    abstract val settings: Any?

    @get:JsonProperty("color")
    abstract val color: String

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LazerMod) return false
        if (acronym != other.acronym) return false
        if (settings != other.settings) return false
        return true
    }

    override fun hashCode(): Int {
        var result = acronym.hashCode()
        result = 31 * result + settings.hashCode()
        return result
    }

    class Easy(
        retries: Float? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#22AC38"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var retries: Float?
            get() = settings?.let { (it as Value).retries }
            set(v) {
                if (settings == null) settings = Value(retries = v)
                else (settings as Value).retries = v
            }

        private data class Value(
            @field:JsonProperty("retries") var retries: Float? = null,
        )

        init {
            retries?.let { this.retries = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "EZ"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(HardRock, AccuracyChallenge, DifficultyAdjust)
            override val value: Int = 2
        }
    }

    class NoFail : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#0068B7"

        companion object : Mod, ValueMod {
            override val type: String = "NF"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(SuddenDeath, Perfect, AccuracyChallenge, Cinema)
            override val value: Int = 1
        }
    }

    class HalfTime(
        speedChange: Float? = null,
        adjustPitch: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#BDBDBD"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var speedChange: Float?
            get() = settings?.let { (it as Value).speedChange }
            set(v) {
                if (settings == null) settings = Value(speedChange = v)
                else (settings as Value).speedChange = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var adjustPitch: Boolean?
            get() = settings?.let { (it as Value).adjustPitch }
            set(v) {
                if (settings == null) settings = Value(adjustPitch = v)
                else (settings as Value).adjustPitch = v
            }

        private data class Value(
            @field:JsonProperty("speed_change") var speedChange: Float? = null,
            @field:JsonProperty("adjust_pitch") var adjustPitch: Boolean? = null,
        )

        init {
            speedChange?.let { this.speedChange = it }
            adjustPitch?.let { this.adjustPitch = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "HT"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindUp, WindDown, AdaptiveSpeed)
            override val value: Int = 256
        }
    }

    class Daycore(
        speedChange: Float? = null,
    ) : LazerMod(), Mod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#DADADA"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var speedChange: Float?
            get() = settings?.let { (it as Value).speedChange }
            set(v) {
                if (settings == null) settings = Value(speedChange = v)
                else (settings as Value).speedChange = v
            }

        private data class Value(
            @field:JsonProperty("speed_change") var speedChange: Float? = null,
        )

        init {
            speedChange?.let { this.speedChange = it }
        }

        companion object : Mod {
            override val type: String = "DC"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindUp, WindDown, AdaptiveSpeed)

        }
    }

    class HardRock : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#D32F2F"

        companion object : Mod, ValueMod {
            override val type: String = "HR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Easy, DifficultyAdjust, Mirror)
            override val value: Int = 16
        }
    }

    class SuddenDeath(
        restart: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#FF9800"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var restart: Boolean?
            get() = settings?.let { (it as Value).restart }
            set(v) {
                if (settings == null) settings = Value(restart = v)
                else (settings as Value).restart = v
            }

        private data class Value(
            @field:JsonProperty("restart") var restart: Boolean? = null,
        )

        init {
            restart?.let { this.restart = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "SD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(NoFail, Perfect, TargetPractice, Cinema)
            override val value: Int = 32
        }
    }

    class Perfect(
        restart: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#FFF100"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var restart: Boolean?
            get() = settings?.let { (it as Value).restart }
            set(v) {
                if (settings == null) settings = Value(restart = v)
                else (settings as Value).restart = v
            }

        private data class Value(
            @field:JsonProperty("restart") var restart: Boolean? = null,
        )

        init {
            restart?.let { this.restart = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "PF"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(NoFail, SuddenDeath, AccuracyChallenge, Cinema)
            override val value: Int = 16384
        }
    }

    class DoubleTime(
        speedChange: Float? = null,
        adjustPitch: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#00A0E9"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var speedChange: Float?
            get() = settings?.let { (it as Value).speedChange }
            set(v) {
                if (settings == null) settings = Value(speedChange = v)
                else (settings as Value).speedChange = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var adjustPitch: Boolean?
            get() = settings?.let { (it as Value).adjustPitch }
            set(v) {
                if (settings == null) settings = Value(adjustPitch = v)
                else (settings as Value).adjustPitch = v
            }

        private data class Value(
            @field:JsonProperty("speed_change") var speedChange: Float? = null,
            @field:JsonProperty("adjust_pitch") var adjustPitch: Boolean? = null,
        )

        init {
            speedChange?.let { this.speedChange = it }
            adjustPitch?.let { this.adjustPitch = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "DT"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindUp, WindDown, AdaptiveSpeed)
            override val value: Int = 64
        }
    }

    class Nightcore(
        speedChange: Float? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9922EE"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var speedChange: Float?
            get() = settings?.let { (it as Value).speedChange }
            set(v) {
                if (settings == null) settings = Value(speedChange = v)
                else (settings as Value).speedChange = v
            }

        private data class Value(
            @field:JsonProperty("speed_change") var speedChange: Float? = null,
        )

        init {
            speedChange?.let { this.speedChange = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "NC"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindUp, WindDown, AdaptiveSpeed)
            override val value: Int = 512
        }
    }

    class Hidden(
        onlyFadeApproachCircles: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, VisualImpairmentMod, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#F8B551"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var onlyFadeApproachCircles: Boolean?
            get() = settings?.let { (it as Value).onlyFadeApproachCircles }
            set(v) {
                if (settings == null) settings = Value(onlyFadeApproachCircles = v)
                else (settings as Value).onlyFadeApproachCircles = v
            }

        private data class Value(
            @field:JsonProperty("only_fade_approach_circles") var onlyFadeApproachCircles: Boolean? = null,
        )

        init {
            onlyFadeApproachCircles?.let { this.onlyFadeApproachCircles = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "HD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(SpinIn, Traceable, ApproachDifferent, Depth, FadeIn, Cover)
            override val value: Int = 8
        }
    }

    class Flashlight(
        followDelay: Float? = null,
        sizeMultiplier: Float? = null,
        comboBasedSize: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, VisualImpairmentMod, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#000000"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var followDelay: Float?
            get() = settings?.let { (it as Value).followDelay }
            set(v) {
                if (settings == null) settings = Value(followDelay = v)
                else (settings as Value).followDelay = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var sizeMultiplier: Float?
            get() = settings?.let { (it as Value).sizeMultiplier }
            set(v) {
                if (settings == null) settings = Value(sizeMultiplier = v)
                else (settings as Value).sizeMultiplier = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var comboBasedSize: Boolean?
            get() = settings?.let { (it as Value).comboBasedSize }
            set(v) {
                if (settings == null) settings = Value(comboBasedSize = v)
                else (settings as Value).comboBasedSize = v
            }

        private data class Value(
            @field:JsonProperty("follow_delay") var followDelay: Float? = null,
            @field:JsonProperty("size_multiplier") var sizeMultiplier: Float? = null,
            @field:JsonProperty("combo_based_size") var comboBasedSize: Boolean? = null,
        )

        init {
            followDelay?.let { this.followDelay = it }
            sizeMultiplier?.let { this.sizeMultiplier = it }
            comboBasedSize?.let { this.comboBasedSize = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "FL"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Blinds, FadeIn, Cover)
            override val value: Int = 1024
        }
    }

    class Blinds : LazerMod(), Mod by Companion, VisualImpairmentMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#EB6100"

        companion object : Mod {
            override val type: String = "BL"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Flashlight)

        }
    }

    class StrictTracking : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#D32F2F"

        companion object : Mod {
            override val type: String = "ST"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(TargetPractice, Classic)

        }
    }

    class AccuracyChallenge(
        minimumAccuracy: Float? = null,
        accuracyJudgeMode: String? = null,
        restart: Boolean? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9E040D"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var minimumAccuracy: Float?
            get() = settings?.let { (it as Value).minimumAccuracy }
            set(v) {
                if (settings == null) settings = Value(minimumAccuracy = v)
                else (settings as Value).minimumAccuracy = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var accuracyJudgeMode: String?
            get() = settings?.let { (it as Value).accuracyJudgeMode }
            set(v) {
                if (settings == null) settings = Value(accuracyJudgeMode = v)
                else (settings as Value).accuracyJudgeMode = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var restart: Boolean?
            get() = settings?.let { (it as Value).restart }
            set(v) {
                if (settings == null) settings = Value(restart = v)
                else (settings as Value).restart = v
            }

        private data class Value(
            @field:JsonProperty("minimum_accuracy") var minimumAccuracy: Float? = null,
            @field:JsonProperty("accuracy_judge_mode") var accuracyJudgeMode: String? = null,
            @field:JsonProperty("restart") var restart: Boolean? = null,
        )

        init {
            minimumAccuracy?.let { this.minimumAccuracy = it }
            accuracyJudgeMode?.let { this.accuracyJudgeMode = it }
            restart?.let { this.restart = it }
        }

        companion object : Mod {
            override val type: String = "AC"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Easy, NoFail, Perfect, Cinema)

        }
    }

    class TargetPractice(
        seed: Float? = null,
        metronome: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#920783"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var seed: Float?
            get() = settings?.let { (it as Value).seed }
            set(v) {
                if (settings == null) settings = Value(seed = v)
                else (settings as Value).seed = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var metronome: Boolean?
            get() = settings?.let { (it as Value).metronome }
            set(v) {
                if (settings == null) settings = Value(metronome = v)
                else (settings as Value).metronome = v
            }

        private data class Value(
            @field:JsonProperty("seed") var seed: Float? = null,
            @field:JsonProperty("metronome") var metronome: Boolean? = null,
        )

        init {
            seed?.let { this.seed = it }
            metronome?.let { this.metronome = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "TP"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> =
                setOf(SuddenDeath, StrictTracking, Random, SpunOut, Traceable, ApproachDifferent, Depth)

            override val value: Int = 8388608
        }
    }

    class DifficultyAdjust(
        circleSize: Float? = null,
        approachRate: Float? = null,
        drainRate: Float? = null,
        overallDifficulty: Float? = null,
        extendedLimits: Boolean? = null,
        scrollSpeed: Float? = null,
        hardRockOffsets: Boolean? = null,
    ) : LazerMod(), Mod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#601986"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var circleSize: Float?
            get() = settings?.let { (it as Value).circleSize }
            set(v) {
                if (settings == null) settings = Value(circleSize = v)
                else (settings as Value).circleSize = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var approachRate: Float?
            get() = settings?.let { (it as Value).approachRate }
            set(v) {
                if (settings == null) settings = Value(approachRate = v)
                else (settings as Value).approachRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var drainRate: Float?
            get() = settings?.let { (it as Value).drainRate }
            set(v) {
                if (settings == null) settings = Value(drainRate = v)
                else (settings as Value).drainRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var overallDifficulty: Float?
            get() = settings?.let { (it as Value).overallDifficulty }
            set(v) {
                if (settings == null) settings = Value(overallDifficulty = v)
                else (settings as Value).overallDifficulty = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var extendedLimits: Boolean?
            get() = settings?.let { (it as Value).extendedLimits }
            set(v) {
                if (settings == null) settings = Value(extendedLimits = v)
                else (settings as Value).extendedLimits = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var scrollSpeed: Float?
            get() = settings?.let { (it as Value).scrollSpeed }
            set(v) {
                if (settings == null) settings = Value(scrollSpeed = v)
                else (settings as Value).scrollSpeed = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var hardRockOffsets: Boolean?
            get() = settings?.let { (it as Value).hardRockOffsets }
            set(v) {
                if (settings == null) settings = Value(hardRockOffsets = v)
                else (settings as Value).hardRockOffsets = v
            }

        private data class Value(
            @field:JsonProperty("circle_size") var circleSize: Float? = null,
            @field:JsonProperty("approach_rate") var approachRate: Float? = null,
            @field:JsonProperty("drain_rate") var drainRate: Float? = null,
            @field:JsonProperty("overall_difficulty") var overallDifficulty: Float? = null,
            @field:JsonProperty("extended_limits") var extendedLimits: Boolean? = null,
            @field:JsonProperty("scroll_speed") var scrollSpeed: Float? = null,
            @field:JsonProperty("hard_rock_offsets") var hardRockOffsets: Boolean? = null,
        )

        init {
            circleSize?.let { this.circleSize = it }
            approachRate?.let { this.approachRate = it }
            drainRate?.let { this.drainRate = it }
            overallDifficulty?.let { this.overallDifficulty = it }
            extendedLimits?.let { this.extendedLimits = it }
            scrollSpeed?.let { this.scrollSpeed = it }
            hardRockOffsets?.let { this.hardRockOffsets = it }
        }

        companion object : Mod {
            override val type: String = "DA"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Easy, HardRock)

        }
    }

    class Classic(
        noSliderHeadAccuracy: Boolean? = null,
        classicNoteLock: Boolean? = null,
        alwaysPlayTailSample: Boolean? = null,
        fadeHitCircleEarly: Boolean? = null,
        classicHealth: Boolean? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#920783"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var noSliderHeadAccuracy: Boolean?
            get() = settings?.let { (it as Value).noSliderHeadAccuracy }
            set(v) {
                if (settings == null) settings = Value(noSliderHeadAccuracy = v)
                else (settings as Value).noSliderHeadAccuracy = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var classicNoteLock: Boolean?
            get() = settings?.let { (it as Value).classicNoteLock }
            set(v) {
                if (settings == null) settings = Value(classicNoteLock = v)
                else (settings as Value).classicNoteLock = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var alwaysPlayTailSample: Boolean?
            get() = settings?.let { (it as Value).alwaysPlayTailSample }
            set(v) {
                if (settings == null) settings = Value(alwaysPlayTailSample = v)
                else (settings as Value).alwaysPlayTailSample = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var fadeHitCircleEarly: Boolean?
            get() = settings?.let { (it as Value).fadeHitCircleEarly }
            set(v) {
                if (settings == null) settings = Value(fadeHitCircleEarly = v)
                else (settings as Value).fadeHitCircleEarly = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var classicHealth: Boolean?
            get() = settings?.let { (it as Value).classicHealth }
            set(v) {
                if (settings == null) settings = Value(classicHealth = v)
                else (settings as Value).classicHealth = v
            }

        private data class Value(
            @field:JsonProperty("no_slider_head_accuracy") var noSliderHeadAccuracy: Boolean? = null,
            @field:JsonProperty("classic_note_lock") var classicNoteLock: Boolean? = null,
            @field:JsonProperty("always_play_tail_sample") var alwaysPlayTailSample: Boolean? = null,
            @field:JsonProperty("fade_hit_circle_early") var fadeHitCircleEarly: Boolean? = null,
            @field:JsonProperty("classic_health") var classicHealth: Boolean? = null,
        )

        init {
            noSliderHeadAccuracy?.let { this.noSliderHeadAccuracy = it }
            classicNoteLock?.let { this.classicNoteLock = it }
            alwaysPlayTailSample?.let { this.alwaysPlayTailSample = it }
            fadeHitCircleEarly?.let { this.fadeHitCircleEarly = it }
            classicHealth?.let { this.classicHealth = it }
        }

        companion object : Mod {
            override val type: String = "CL"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(StrictTracking)

        }
    }

    class Random(
        angleSharpness: Float? = null,
        seed: Float? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#009944"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var angleSharpness: Float?
            get() = settings?.let { (it as Value).angleSharpness }
            set(v) {
                if (settings == null) settings = Value(angleSharpness = v)
                else (settings as Value).angleSharpness = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var seed: Float?
            get() = settings?.let { (it as Value).seed }
            set(v) {
                if (settings == null) settings = Value(seed = v)
                else (settings as Value).seed = v
            }

        private data class Value(
            @field:JsonProperty("angle_sharpness") var angleSharpness: Float? = null,
            @field:JsonProperty("seed") var seed: Float? = null,
        )

        init {
            angleSharpness?.let { this.angleSharpness = it }
            seed?.let { this.seed = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "RD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(TargetPractice, Swap)
            override val value: Int = 2097152
        }
    }

    class Mirror(
        reflection: String? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#007130"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var reflection: String?
            get() = settings?.let { (it as Value).reflection }
            set(v) {
                if (settings == null) settings = Value(reflection = v)
                else (settings as Value).reflection = v
            }

        private data class Value(
            @field:JsonProperty("reflection") var reflection: String? = null,
        )

        init {
            reflection?.let { this.reflection = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "MR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(HardRock)
            override val value: Int = 1073741824
        }
    }

    class Alternate : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#F16DAA"

        companion object : Mod {
            override val type: String = "AL"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(SingleTap, Autoplay, Cinema, Relax)

        }
    }

    class SingleTap : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#F59AC3"

        companion object : Mod {
            override val type: String = "SG"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO)
            override val incompatible: Set<Mod> = setOf(Alternate, Autoplay, Cinema, Relax)

        }
    }

    class Autoplay : LazerMod(), Mod by Companion, ValueMod by Companion, UncalculableMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#00B7EE"

        companion object : Mod, ValueMod {
            const val alias: String = "AU"
            override val type: String = "AT"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(
                Alternate, SingleTap, Cinema, Relax, Autopilot, SpunOut, Magnetised, Repel, AdaptiveSpeed, TouchDevice
            )
            override val value: Int = 2048
        }
    }

    class Cinema : LazerMod(), Mod by Companion, ValueMod by Companion, UncalculableMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#00B7EE"

        companion object : Mod, ValueMod {
            const val alias: String = "CM"
            override val type: String = "CN"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(
                NoFail,
                SuddenDeath,
                Perfect,
                AccuracyChallenge,
                Alternate,
                SingleTap,
                Autoplay,
                Cinema,
                Relax,
                Autopilot,
                SpunOut,
                Magnetised,
                Repel,
                AdaptiveSpeed,
                TouchDevice
            )
            override val value: Int = 4194304
        }
    }

    class Relax(
        perfectTiming: Boolean? = null,
    ) : LazerMod(), Mod by Companion, ValueMod by Companion, UncalculableMod, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#BFC31F"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var perfectTiming: Boolean?
            get() = settings?.let { (it as Value).perfectTiming }
            set(v) {
                if (settings == null) settings = Value(perfectTiming = v)
                else (settings as Value).perfectTiming = v
            }

        private data class Value(
            @field:JsonProperty("perfect_timing") var perfectTiming: Boolean? = null,
        )

        init {
            perfectTiming?.let { this.perfectTiming = it }
        }

        companion object : Mod, ValueMod {
            override val type: String = "RX"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH)
            override val incompatible: Set<Mod> = setOf(Alternate, SingleTap, Autoplay, Cinema, Autopilot, Magnetised)
            override val value: Int = 128
        }
    }

    class Autopilot : LazerMod(), Mod by Companion, ValueMod by Companion, UncalculableMod, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#B3D465"

        companion object : Mod, ValueMod {
            override val type: String = "AP"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> =
                setOf(Autoplay, Cinema, Relax, SpunOut, Magnetised, Repel, TouchDevice)
            override val value: Int = 8192
        }
    }

    class SpunOut : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#B28850"

        companion object : Mod, ValueMod {
            override val type: String = "SO"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(TargetPractice, Autoplay, Cinema, Autopilot)
            override val value: Int = 4096
        }
    }

    class Transform : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "TR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Wiggle, Magnetised, Repel, FreezeFrame, Depth)

        }
    }

    class Wiggle(
        strength: Float? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var strength: Float?
            get() = settings?.let { (it as Value).strength }
            set(v) {
                if (settings == null) settings = Value(strength = v)
                else (settings as Value).strength = v
            }

        private data class Value(
            @field:JsonProperty("strength") var strength: Float? = null,
        )

        init {
            strength?.let { this.strength = it }
        }

        companion object : Mod {
            override val type: String = "WG"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Transform, Magnetised, Repel, Depth)

        }
    }

    class SpinIn : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "SI"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Hidden, Grow, Deflate, Traceable, ApproachDifferent, Depth)

        }
    }

    class Grow(
        startScale: Float? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var startScale: Float?
            get() = settings?.let { (it as Value).startScale }
            set(v) {
                if (settings == null) settings = Value(startScale = v)
                else (settings as Value).startScale = v
            }

        private data class Value(
            @field:JsonProperty("start_scale") var startScale: Float? = null,
        )

        init {
            startScale?.let { this.startScale = it }
        }

        companion object : Mod {
            override val type: String = "GR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(SpinIn, Grow, Deflate, Traceable, ApproachDifferent, Depth)

        }
    }

    class Deflate(
        startScale: Float? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var startScale: Float?
            get() = settings?.let { (it as Value).startScale }
            set(v) {
                if (settings == null) settings = Value(startScale = v)
                else (settings as Value).startScale = v
            }

        private data class Value(
            @field:JsonProperty("start_scale") var startScale: Float? = null,
        )

        init {
            startScale?.let { this.startScale = it }
        }

        companion object : Mod {
            override val type: String = "DF"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(SpinIn, Grow, Deflate, Traceable, ApproachDifferent, Depth)

        }
    }

    class WindUp(
        initialRate: Float? = null,
        finalRate: Float? = null,
        adjustPitch: Boolean? = null,
    ) : LazerMod(), Mod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var initialRate: Float?
            get() = settings?.let { (it as Value).initialRate }
            set(v) {
                if (settings == null) settings = Value(initialRate = v)
                else (settings as Value).initialRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var finalRate: Float?
            get() = settings?.let { (it as Value).finalRate }
            set(v) {
                if (settings == null) settings = Value(finalRate = v)
                else (settings as Value).finalRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var adjustPitch: Boolean?
            get() = settings?.let { (it as Value).adjustPitch }
            set(v) {
                if (settings == null) settings = Value(adjustPitch = v)
                else (settings as Value).adjustPitch = v
            }

        private data class Value(
            @field:JsonProperty("initial_rate") var initialRate: Float? = null,
            @field:JsonProperty("final_rate") var finalRate: Float? = null,
            @field:JsonProperty("adjust_pitch") var adjustPitch: Boolean? = null,
        )

        init {
            initialRate?.let { this.initialRate = it }
            finalRate?.let { this.finalRate = it }
            adjustPitch?.let { this.adjustPitch = it }
        }

        companion object : Mod {
            override val type: String = "WU"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindDown, AdaptiveSpeed)

        }
    }

    class WindDown(
        initialRate: Float? = null,
        finalRate: Float? = null,
        adjustPitch: Boolean? = null,
    ) : LazerMod(), Mod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var initialRate: Float?
            get() = settings?.let { (it as Value).initialRate }
            set(v) {
                if (settings == null) settings = Value(initialRate = v)
                else (settings as Value).initialRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var finalRate: Float?
            get() = settings?.let { (it as Value).finalRate }
            set(v) {
                if (settings == null) settings = Value(finalRate = v)
                else (settings as Value).finalRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var adjustPitch: Boolean?
            get() = settings?.let { (it as Value).adjustPitch }
            set(v) {
                if (settings == null) settings = Value(adjustPitch = v)
                else (settings as Value).adjustPitch = v
            }

        private data class Value(
            @field:JsonProperty("initial_rate") var initialRate: Float? = null,
            @field:JsonProperty("final_rate") var finalRate: Float? = null,
            @field:JsonProperty("adjust_pitch") var adjustPitch: Boolean? = null,
        )

        init {
            initialRate?.let { this.initialRate = it }
            finalRate?.let { this.finalRate = it }
            adjustPitch?.let { this.adjustPitch = it }
        }

        companion object : Mod {
            override val type: String = "WD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(HalfTime, Daycore, DoubleTime, Nightcore, WindUp, AdaptiveSpeed)

        }
    }

    class Traceable : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "TC"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Hidden, TargetPractice, SpinIn, Grow, Deflate, Depth)

        }
    }

    class BarrelRoll(
        spinSpeed: Float? = null,
        direction: String? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var spinSpeed: Float?
            get() = settings?.let { (it as Value).spinSpeed }
            set(v) {
                if (settings == null) settings = Value(spinSpeed = v)
                else (settings as Value).spinSpeed = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var direction: String?
            get() = settings?.let { (it as Value).direction }
            set(v) {
                if (settings == null) settings = Value(direction = v)
                else (settings as Value).direction = v
            }

        private data class Value(
            @field:JsonProperty("spin_speed") var spinSpeed: Float? = null,
            @field:JsonProperty("direction") var direction: String? = null,
        )

        init {
            spinSpeed?.let { this.spinSpeed = it }
            direction?.let { this.direction = it }
        }

        companion object : Mod {
            override val type: String = "BR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Bubbles)

        }
    }

    class ApproachDifferent(
        scale: Float? = null,
        style: String? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var scale: Float?
            get() = settings?.let { (it as Value).scale }
            set(v) {
                if (settings == null) settings = Value(scale = v)
                else (settings as Value).scale = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var style: String?
            get() = settings?.let { (it as Value).style }
            set(v) {
                if (settings == null) settings = Value(style = v)
                else (settings as Value).style = v
            }

        private data class Value(
            @field:JsonProperty("scale") var scale: Float? = null,
            @field:JsonProperty("style") var style: String? = null,
        )

        init {
            scale?.let { this.scale = it }
            style?.let { this.style = it }
        }

        companion object : Mod {
            override val type: String = "AD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Hidden, TargetPractice, SpinIn, Grow, Deflate, FreezeFrame)

        }
    }

    class Muted(
        inverseMuting: Boolean? = null,
        enableMetronome: Boolean? = null,
        muteComboCount: Float? = null,
        affectsHitSounds: Boolean? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var inverseMuting: Boolean?
            get() = settings?.let { (it as Value).inverseMuting }
            set(v) {
                if (settings == null) settings = Value(inverseMuting = v)
                else (settings as Value).inverseMuting = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var enableMetronome: Boolean?
            get() = settings?.let { (it as Value).enableMetronome }
            set(v) {
                if (settings == null) settings = Value(enableMetronome = v)
                else (settings as Value).enableMetronome = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var muteComboCount: Float?
            get() = settings?.let { (it as Value).muteComboCount }
            set(v) {
                if (settings == null) settings = Value(muteComboCount = v)
                else (settings as Value).muteComboCount = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var affectsHitSounds: Boolean?
            get() = settings?.let { (it as Value).affectsHitSounds }
            set(v) {
                if (settings == null) settings = Value(affectsHitSounds = v)
                else (settings as Value).affectsHitSounds = v
            }

        private data class Value(
            @field:JsonProperty("inverse_muting") var inverseMuting: Boolean? = null,
            @field:JsonProperty("enable_metronome") var enableMetronome: Boolean? = null,
            @field:JsonProperty("mute_combo_count") var muteComboCount: Float? = null,
            @field:JsonProperty("affects_hit_sounds") var affectsHitSounds: Boolean? = null,
        )

        init {
            inverseMuting?.let { this.inverseMuting = it }
            enableMetronome?.let { this.enableMetronome = it }
            muteComboCount?.let { this.muteComboCount = it }
            affectsHitSounds?.let { this.affectsHitSounds = it }
        }

        companion object : Mod {
            override val type: String = "MU"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class NoScope(
        hiddenComboCount: Float? = null,
    ) : LazerMod() {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var hiddenComboCount: Float?
            get() = settings?.let { (it as Value).hiddenComboCount }
            set(v) {
                if (settings == null) settings = Value(hiddenComboCount = v)
                else (settings as Value).hiddenComboCount = v
            }

        private data class Value(
            @field:JsonProperty("hidden_combo_count") var hiddenComboCount: Float? = null,
        )

        init {
            hiddenComboCount?.let { this.hiddenComboCount = it }
        }

        companion object : Mod {
            override val type: String = "NS"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.CATCH)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class Magnetised(
        attractionStrength: Float? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var attractionStrength: Float?
            get() = settings?.let { (it as Value).attractionStrength }
            set(v) {
                if (settings == null) settings = Value(attractionStrength = v)
                else (settings as Value).attractionStrength = v
            }

        private data class Value(
            @field:JsonProperty("attraction_strength") var attractionStrength: Float? = null,
        )

        init {
            attractionStrength?.let { this.attractionStrength = it }
        }

        companion object : Mod {
            override val type: String = "MG"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> =
                setOf(Autoplay, Cinema, Relax, Autopilot, Transform, Wiggle, Repel, Bubbles, Depth)

        }
    }

    class Repel(
        repulsionStrength: Float? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var repulsionStrength: Float?
            get() = settings?.let { (it as Value).repulsionStrength }
            set(v) {
                if (settings == null) settings = Value(repulsionStrength = v)
                else (settings as Value).repulsionStrength = v
            }

        private data class Value(
            @field:JsonProperty("repulsion_strength") var repulsionStrength: Float? = null,
        )

        init {
            repulsionStrength?.let { this.repulsionStrength = it }
        }

        companion object : Mod {
            override val type: String = "RP"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> =
                setOf(Autoplay, Cinema, Autopilot, Transform, Wiggle, Magnetised, Bubbles, Depth)

        }
    }

    class AdaptiveSpeed(
        initialRate: Float? = null,
        adjustPitch: Boolean? = null,
    ) : LazerMod(), Mod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var initialRate: Float?
            get() = settings?.let { (it as Value).initialRate }
            set(v) {
                if (settings == null) settings = Value(initialRate = v)
                else (settings as Value).initialRate = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var adjustPitch: Boolean?
            get() = settings?.let { (it as Value).adjustPitch }
            set(v) {
                if (settings == null) settings = Value(adjustPitch = v)
                else (settings as Value).adjustPitch = v
            }

        private data class Value(
            @field:JsonProperty("initial_rate") var initialRate: Float? = null,
            @field:JsonProperty("adjust_pitch") var adjustPitch: Boolean? = null,
        )

        init {
            initialRate?.let { this.initialRate = it }
            adjustPitch?.let { this.adjustPitch = it }
        }

        companion object : Mod {
            override val type: String = "AS"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.MANIA)
            override val incompatible: Set<Mod> =
                setOf(HalfTime, Daycore, DoubleTime, Nightcore, Autoplay, Cinema, WindUp, WindDown)

        }
    }

    class FreezeFrame : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "FR"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Transform, ApproachDifferent, Depth)

        }
    }

    class Bubbles : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "BU"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(BarrelRoll, Magnetised, Repel)

        }
    }

    class Synesthesia : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "SY"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class Depth(
        maxDepth: Float? = null,
        showApproachCircles: Boolean? = null,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var maxDepth: Float?
            get() = settings?.let { (it as Value).maxDepth }
            set(v) {
                if (settings == null) settings = Value(maxDepth = v)
                else (settings as Value).maxDepth = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var showApproachCircles: Boolean?
            get() = settings?.let { (it as Value).showApproachCircles }
            set(v) {
                if (settings == null) settings = Value(showApproachCircles = v)
                else (settings as Value).showApproachCircles = v
            }

        private data class Value(
            @field:JsonProperty("max_depth") var maxDepth: Float? = null,
            @field:JsonProperty("show_approach_circles") var showApproachCircles: Boolean? = null,
        )

        init {
            maxDepth?.let { this.maxDepth = it }
            showApproachCircles?.let { this.showApproachCircles = it }
        }

        companion object : Mod {
            override val type: String = "DP"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(
                Hidden,
                TargetPractice,
                Transform,
                Wiggle,
                SpinIn,
                Grow,
                Deflate,
                Traceable,
                Magnetised,
                Repel,
                FreezeFrame,
                Depth
            )

        }
    }

    class TouchDevice : LazerMod(), Mod by Companion, ValueMod by Companion, StarRatingAffectingMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#7ECEF4"

        companion object : Mod, ValueMod {
            override val type: String = "TD"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Autoplay, Cinema, Autopilot)
            override val value: Int = 4
        }
    }

    class Bloom : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9E005E"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var maxSizeComboCount: Int?
            get() = settings?.let { (it as Value).maxSizeComboCount }
            set(v) {
                if (settings == null) settings = Value(maxSizeComboCount = v)
                else (settings as Value).maxSizeComboCount = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var maxCursorSize: Float?
            get() = settings?.let { (it as Value).maxCursorSize }
            set(v) {
                if (settings == null) settings = Value(maxCursorSize = v)
                else (settings as Value).maxCursorSize = v
            }


        private data class Value(
            @field:JsonProperty("max_size_combo_count") var maxSizeComboCount: Int? = null,
            @field:JsonProperty("max_cursor_size") var maxCursorSize: Float? = null,
        )

        companion object : Mod {
            override val type: String = "BM"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU)
            override val incompatible: Set<Mod> = setOf(Flashlight, NoScope, TouchDevice)
        }
    }

    class ScoreV2 : LazerMod(), Mod by Companion, ValueMod by Companion, UncalculableMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#000000"

        companion object : Mod, ValueMod {
            override val type: String = "V2"
            override val mode: Set<OsuMode> = setOf(OsuMode.OSU, OsuMode.TAIKO, OsuMode.CATCH, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf()
            override val value: Int = 536870912
        }
    }

    class Swap : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#7B0046"

        companion object : Mod {
            override val type: String = "SW"
            override val mode: Set<OsuMode> = setOf(OsuMode.TAIKO)
            override val incompatible: Set<Mod> = setOf(Random)

        }
    }

    class ConstantSpeed : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#A086BF"

        companion object : Mod {
            override val type: String = "CS"
            override val mode: Set<OsuMode> = setOf(OsuMode.TAIKO, OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class FloatingFruits : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "FF"
            override val mode: Set<OsuMode> = setOf(OsuMode.CATCH)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class RottenFruit : LazerMod(), Mod by Companion, UncalculableMod, RosuUncalculableMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9922ee"

        companion object : Mod {
            override val type: String = "RF"
            override val mode: Set<OsuMode> = setOf(OsuMode.CATCH)
            override val incompatible: Set<Mod> = setOf()
        }
    }

    class SimplifiedRhythm(
        oneThird: Boolean = false,
        oneSixth: Boolean = true,
        oneEighth: Boolean = false,
    ) : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        private data class Value(
            @field:JsonProperty("one_third_conversion") var oneThirdConversion: Boolean = false,
            @field:JsonProperty("one_sixth_conversion") var oneSixthConversion: Boolean = true,
            @field:JsonProperty("one_eighth_conversion") var oneEighthConversion: Boolean = false,
        )

        @get:JsonIgnore
        @set:JsonIgnore
        var oneThird: Boolean
            get() = settings?.let { (it as Value).oneThirdConversion } ?: false
            set(v) {
                if (settings == null) settings = Value(oneThirdConversion = true)
                else (settings as Value).oneThirdConversion = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var oneSixth: Boolean
            get() = settings?.let { (it as Value).oneSixthConversion } ?: false
            set(v) {
                if (settings == null) settings = Value(oneSixthConversion = true)
                else (settings as Value).oneSixthConversion = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var oneEighth: Boolean
            get() = settings?.let { (it as Value).oneEighthConversion } ?: false
            set(v) {
                if (settings == null) settings = Value(oneEighthConversion = true)
                else (settings as Value).oneEighthConversion = v
            }

        init {
            oneThird.let { this.oneThird = it }
            oneSixth.let { this.oneSixth = it }
            oneEighth.let { this.oneEighth = it }
        }

        companion object : Mod {
            override val type: String = "SR"
            override val mode: Set<OsuMode> = setOf(OsuMode.TAIKO)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class MovingFast : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = FUN_MOD_COLOR

        companion object : Mod {
            override val type: String = "MF"
            override val mode: Set<OsuMode> = setOf(OsuMode.CATCH)
            override val incompatible: Set<Mod> = setOf(Autoplay, Cinema, Relax)

        }
    }

    class NoRelease : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#68BE8D"

        companion object : Mod {
            override val type: String = "NR"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(HoldOff)

        }
    }

    class FadeIn : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#F8B551"

        companion object : Mod, ValueMod {
            override val type: String = "FI"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(FadeIn, Hidden, Cover, Flashlight)
            override val value: Int = 1048576
        }
    }

    class Cover(
        coverage: Float? = null,
        direction: String? = null,
    ) : LazerMod(), Mod by Companion, VisualImpairmentMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#F8B551"

        @JsonProperty("settings")
        private fun setSettings(node: JsonNode) {
            settings = node.json<Value>()
        }

        @get:JsonIgnore
        @set:JsonIgnore
        var coverage: Float?
            get() = settings?.let { (it as Value).coverage }
            set(v) {
                if (settings == null) settings = Value(coverage = v)
                else (settings as Value).coverage = v
            }

        @get:JsonIgnore
        @set:JsonIgnore
        var direction: String?
            get() = settings?.let { (it as Value).direction }
            set(v) {
                if (settings == null) settings = Value(direction = v)
                else (settings as Value).direction = v
            }

        private data class Value(
            @field:JsonProperty("coverage") var coverage: Float? = null,
            @field:JsonProperty("direction") var direction: String? = null,
        )

        init {
            coverage?.let { this.coverage = it }
            direction?.let { this.direction = it }
        }

        companion object : Mod {
            override val type: String = "CO"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(FadeIn, Hidden, Flashlight)

        }
    }

    class DualStages : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9E005E"

        companion object : Mod {
            override val type: String = "DS"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class Invert : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#5F5BA8"

        companion object : Mod {
            const val alias: String = "IV"
            override val type: String = "IN"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(HoldOff)

        }
    }

    class HoldOff : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#8781BE"

        companion object : Mod {
            override val type: String = "HO"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(NoRelease, Invert)

        }
    }

    class Key1 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "1K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key2, Key3, Key4, Key5, Key6, Key7, Key8, Key9, Key10)
            override val value: Int = 67108864
        }
    }

    class Key2 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "2K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key3, Key4, Key5, Key6, Key7, Key8, Key9, Key10)
            override val value: Int = 268435456
        }
    }

    class Key3 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "3K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key4, Key5, Key6, Key7, Key8, Key9, Key10)
            override val value: Int = 134217728
        }
    }

    class Key4 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "4K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key5, Key6, Key7, Key8, Key9, Key10)
            override val value: Int = 32768
        }
    }

    class Key5 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "5K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key6, Key7, Key8, Key9, Key10)
            override val value: Int = 65536
        }
    }

    class Key6 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "6K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key5, Key7, Key8, Key9, Key10)
            override val value: Int = 131072
        }
    }

    class Key7 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "7K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key5, Key6, Key8, Key9, Key10)
            override val value: Int = 262144
        }
    }

    class Key8 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "8K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key5, Key6, Key7, Key9, Key10)
            override val value: Int = 524288
        }
    }

    class Key9 : LazerMod(), Mod by Companion, ValueMod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod, ValueMod {
            override val type: String = "9K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key5, Key6, Key7, Key8, Key10)
            override val value: Int = 16777216
        }
    }

    class Key10 : LazerMod(), Mod by Companion, KeyMod {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = KEY_MOD_COLOR

        companion object : Mod {
            const val alias: String = "XK"
            override val type: String = "10K"
            override val mode: Set<OsuMode> = setOf(OsuMode.MANIA)
            override val incompatible: Set<Mod> = setOf(Key1, Key2, Key3, Key4, Key5, Key6, Key7, Key8, Key9)
        }
    }

    /**
     * API 新增但尚未收录的模组。保留缩写和原始配置，避免整份成绩反序列化失败。
     * 不推断其模式、位掩码或计算规则；命令字符串解析仍只接受已登记的模组。
     */
    class Unknown(
        @param:JsonProperty(value = "acronym", required = true)
        @get:JsonProperty("acronym")
        override val acronym: String,
        @param:JsonProperty("settings")
        @get:JsonProperty("settings")
        override val settings: JsonNode? = null,
    ) : LazerMod() {
        @get:JsonProperty("color")
        override val color: String = "#616161"
    }

    class None : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "none"

        companion object : Mod {
            override val type: String = ""
            override val mode: Set<OsuMode> = setOf()
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class NoMod : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#22AC38"

        companion object : Mod {
            override val type: String = "NM"
            override val mode: Set<OsuMode> = setOf()
            override val incompatible: Set<Mod> = setOf(FreeMod, Tiebreaker)
        }
    }

    class Extra : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#FF9800"

        companion object : Mod {
            override val type: String = "EX"
            override val mode: Set<OsuMode> = setOf()
            override val incompatible: Set<Mod> = setOf()

        }
    }

    class FreeMod : LazerMod(), Mod by Companion, ValueMod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#9922EE"

        companion object : Mod, ValueMod {
            override val type: String = "FM"
            override val mode: Set<OsuMode> = setOf()
            override val incompatible: Set<Mod> = setOf(NoMod, Tiebreaker)
            override val value: Int = 522171579
        }
    }

    class Tiebreaker : LazerMod(), Mod by Companion {
        @get:JsonProperty("acronym")
        override val acronym: String = type

        @get:JsonProperty("settings")
        override var settings: Any? = null

        @get:JsonProperty("color")
        override val color: String = "#000000"

        companion object : Mod {
            override val type: String = "TB"
            override val mode: Set<OsuMode> = setOf()
            override val incompatible: Set<Mod> = setOf(NoMod, FreeMod)
        }
    }

    override fun toString() = acronym

    companion object {
        const val FUN_MOD_COLOR = "#EA68A2"
        const val KEY_MOD_COLOR = "#616161"

        val hiddenAcronymSet: Set<String> by lazy {
            VisualImpairmentMod::class.sealedSubclasses
                .mapNotNull { kClass ->
                    (kClass.companionObjectInstance as? Mod)?.type
                }
                .toSet()
        }

        fun List<LazerMod>.isValueMod(): Boolean =
            isNotEmpty() && all { it.settings == null && it is ValueMod }

        /**
         * 注意，OFFICIAL_API 是不支持 Relax 星数计算的
         */
        fun List<LazerMod>.isOfficialCalculateAbleMod(): Boolean =
            isValueMod() && none { it is UncalculableMod }

        fun List<LazerMod>.isRosuCalculateAbleMod(): Boolean =
            none { it is RosuUncalculableMod }

        /**
         * 老 stable 会改变星数的模组
         */
        fun List<LazerMod>.isAffectStarRating(): Boolean =
            any { it is StarRatingAffectingMod }

        fun List<LazerMod>.isNotAffectStarRating(): Boolean =
            !isAffectStarRating()

        fun List<LazerMod>.contains(target: Mod): Boolean =
            any { it == target || it.acronym == target.type }

        fun List<LazerMod>.containsAny(targets: Collection<Mod>): Boolean {
            if (targets.isEmpty()) return false

            val targetTypes = targets.mapTo(HashSet(targets.size)) { it.type }
            return any { it.acronym in targetTypes }
        }

        fun List<String>?.containsHiddenAcronym(): Boolean =
            this?.any { it in hiddenAcronymSet } == true

        fun List<LazerMod>?.containsHidden(): Boolean =
            this?.any { it is VisualImpairmentMod } == true

        fun List<LazerMod>.getKey(cs: Float): Float {
            var keyIndex = -1
            var hasDualStages = false

            // 单次遍历完成所有判断
            for (i in indices) {
                val mod = this[i]

                if (keyIndex == -1 && mod is KeyMod) {
                    keyIndex = i
                }
                if (mod is DualStages) {
                    hasDualStages = true
                }
            }

            val c = if (keyIndex != -1) (keyIndex + 1).toFloat() else cs
            return if (hasDualStages) c * 2.0f else c
        }

        fun List<LazerMod>.toJson(): String {
            return JacksonUtil.objectToJson(this.filterNot { it::class == ScoreV2::class })
        }

        /**
         * 传给 rosu 的 mods JSON。
         * 当前 rosu-pp 不认识该字段，会直接抛 RosuPpException（unknown field `perfect_timing`）；
         * 这里先剔除它让计算继续，代价是这类 RX 成绩按未开启 Perfect timing 计算，pp 会有偏差。
         */
        //TODO: rosu-pp 支持 Relax 的 perfect_timing 设置后，删掉这个过滤并改回 [toJson]。
        fun List<LazerMod>.toRosuJson(): String {
            val json = toJson()
            val root = JacksonUtil.toNode(json)
            if (root !is ArrayNode) return json

            var filtered = false
            root.forEach { node ->
                if (node !is ObjectNode || node.get("acronym")?.asString() != Relax.type) return@forEach

                val settings = node.get("settings")
                if (settings is ObjectNode && settings.has("perfect_timing")) {
                    settings.remove("perfect_timing")
                    filtered = true
                }
            }

            return if (filtered) JacksonUtil.objectToJson(root) else json
        }

        fun getModsListFromModInt(modInt: Int): List<LazerMod> {
            val list = List(31) { it }

            val i = if (modInt and Nightcore.value != 0 && modInt and DoubleTime.value != 0) {
                modInt and DoubleTime.value.inv()
            } else {
                modInt
            }

            return list.mapNotNull {
                val value = 1 shl it

                if (i and value != 0) {
                    getModFromIndex(it)
                } else {
                    null
                }
            }
        }

        private fun getModFromIndex(index: Int): LazerMod {
            // TODO Key 10 本来是 keyMode
            val list = listOf(
                NoFail(), Easy(), TouchDevice(), Hidden(), HardRock(), SuddenDeath(), DoubleTime(), Relax(), HalfTime(), Nightcore(), Flashlight(), Autoplay(), SpunOut(), Autopilot(), Perfect(), Key4(), Key5(), Key6(), Key7(), Key8(), FadeIn(), Random(), Cinema(), TargetPractice(), Key9(), Key10(), Key1(), Key3(), Key2(), ScoreV2(), Mirror()
            )

            return list[index]
        }

        private val modSuppliers: Map<String, () -> LazerMod> by lazy {
            buildMap {
                fun register(supplier: () -> LazerMod, vararg keys: String?) {
                    for (key in keys) {
                        if (!key.isNullOrEmpty()) {
                            put(key.uppercase(), supplier)
                        }
                    }
                }

                register(::Easy, Easy.type)
                register(::NoFail, NoFail.type)
                register(::HalfTime, HalfTime.type)
                register(::Daycore, Daycore.type)
                register(::HardRock, HardRock.type)
                register(::SuddenDeath, SuddenDeath.type)
                register(::Perfect, Perfect.type)
                register(::DoubleTime, DoubleTime.type)
                register(::Nightcore, Nightcore.type)
                register(::Hidden, Hidden.type)
                register(::Flashlight, Flashlight.type)
                register(::DifficultyAdjust, DifficultyAdjust.type)

                register(::Autoplay, Autoplay.type, Autoplay.alias)
                register(::Cinema, Cinema.type, Cinema.alias)
                register(::Relax, Relax.type)
                register(::Autopilot, Autopilot.type)
                register(::SpunOut, SpunOut.type)

                register(::Blinds, Blinds.type)
                register(::StrictTracking, StrictTracking.type)
                register(::AccuracyChallenge, AccuracyChallenge.type)
                register(::TargetPractice, TargetPractice.type)
                register(::Classic, Classic.type)
                register(::Random, Random.type)
                register(::Mirror, Mirror.type)
                register(::Alternate, Alternate.type)
                register(::SingleTap, SingleTap.type)
                register(::Transform, Transform.type)
                register(::Wiggle, Wiggle.type)
                register(::SpinIn, SpinIn.type)
                register(::Grow, Grow.type)
                register(::Deflate, Deflate.type)
                register(::WindUp, WindUp.type)
                register(::WindDown, WindDown.type)
                register(::Traceable, Traceable.type)
                register(::BarrelRoll, BarrelRoll.type)
                register(::ApproachDifferent, ApproachDifferent.type)
                register(::Muted, Muted.type)
                register(::NoScope, NoScope.type)
                register(::Magnetised, Magnetised.type)
                register(::Repel, Repel.type)
                register(::AdaptiveSpeed, AdaptiveSpeed.type)
                register(::FreezeFrame, FreezeFrame.type)
                register(::Bubbles, Bubbles.type)
                register(::Synesthesia, Synesthesia.type)
                register(::Depth, Depth.type)
                register(::TouchDevice, TouchDevice.type)
                register(::ScoreV2, ScoreV2.type)
                register(::Swap, Swap.type)
                register(::ConstantSpeed, ConstantSpeed.type)
                register(::FloatingFruits, FloatingFruits.type)
                register(::RottenFruit, RottenFruit.type)
                register(::SimplifiedRhythm, SimplifiedRhythm.type)
                register(::MovingFast, MovingFast.type)
                register(::NoRelease, NoRelease.type)
                register(::FadeIn, FadeIn.type)
                register(::Cover, Cover.type)
                register(::DualStages, DualStages.type)
                register(::Invert, Invert.type, Invert.alias)
                register(::HoldOff, HoldOff.type)

                register(::Key1, Key1.type)
                register(::Key2, Key2.type)
                register(::Key3, Key3.type)
                register(::Key4, Key4.type)
                register(::Key5, Key5.type)
                register(::Key6, Key6.type)
                register(::Key7, Key7.type)
                register(::Key8, Key8.type)
                register(::Key9, Key9.type)
                register(::Key10, Key10.type, Key10.alias)

                register(::NoMod, NoMod.type)
                register(::FreeMod, FreeMod.type)
                register(::Extra, Extra.type)
                register(::Tiebreaker, Tiebreaker.type)
            }
        }

        /**
         * 必须2个字符或3个字符
         */
        fun String?.toLazerMod(): LazerMod {
            if (this.isNullOrEmpty()) return None()

            val key = this.uppercase()
            val supplier = modSuppliers[key]

            return supplier?.invoke() ?: None()
        }

        /**
         * splitModAcronyms(acronyms: String): List<String>
         */
        fun String?.toLazerModAcronyms(): List<String> {
            if (this.isNullOrBlank()) return emptyList()

            val clean = this.replace(REGEX_SPACE_MORE, "").uppercase()
            val result = mutableListOf<String>()

            var i = 0
            while (i < clean.length) {
                // 1. 如果剩余长度 >= 3，优先尝试提取 3 个字符
                if (i + 3 <= clean.length) {
                    val possible3 = clean.substring(i, i + 3)
                    val mod3 = possible3.toLazerMod()
                    if (mod3 !is None) {
                        result.add(mod3.acronym)
                        i += 3 // 成功匹配 3 字符 Mod，指针前进 3 步
                        continue
                    }
                }

                // 2. 尝试提取 2 个字符
                if (i + 2 <= clean.length) {
                    val possible2 = clean.substring(i, i + 2)
                    val mod2 = possible2.toLazerMod()
                    if (mod2 !is None) {
                        result.add(mod2.acronym)
                        i += 2 // 成功匹配 2 字符 Mod，指针前进 2 步
                        continue
                    }
                }

                // 3. 如果 3 字符和 2 字符都匹配失败，说明遇到了非法字符或无法识别的缩写，跳过 1 个字符防止死循环
                i++
            }

            return result
        }

        /**
         * 字符串
         */
        fun String?.toLazerMods(): List<LazerMod> {
            if (this.isNullOrBlank()) return emptyList()
            return this.toLazerModAcronyms().toLazerMods()
        }

        fun List<String>?.toLazerMods(): List<LazerMod> {
            if (this.isNullOrEmpty()) return emptyList()

            return this
                .map { it.toLazerMod() }
                .distinctBy { it::class }
                .filter { it !is None }
        }

        fun List<LazerMod>?.toValue(): Int {
            if (this.isNullOrEmpty()) return 0

            return this.fold(0) { acc, mod ->
                val modValue = when (mod) {
                    is ValueMod -> mod.value
                    is Daycore -> HalfTime.value
                    else -> 0
                }
                acc or modValue
            }
        }

        fun List<LazerMod>?.toAcronyms(): String {
            if (this.isNullOrEmpty()) return ""

            return this.joinToString("") { it.acronym.uppercase() }
        }

        /**
         * 原 speed 方法
         */
        private fun getInitialRate(mod: LazerMod): Float? {
            return when (mod) {
                is HalfTime -> mod.speedChange ?: 0.75f
                is Daycore -> mod.speedChange ?: 0.75f
                is DoubleTime -> mod.speedChange ?: 1.5f
                is Nightcore -> mod.speedChange ?: 1.5f
                is WindUp -> mod.initialRate ?: 1f
                is WindDown -> mod.initialRate ?: 1f
                is AdaptiveSpeed -> mod.initialRate ?: 1f
                else -> null
            }
        }

        /**
         * 原 speed final 方法
         */
        private fun getFinalRate(mod: LazerMod): Float? {
            return when (mod) {
                is HalfTime -> mod.speedChange ?: 0.75f
                is Daycore -> mod.speedChange ?: 0.75f
                is DoubleTime -> mod.speedChange ?: 1.5f
                is Nightcore -> mod.speedChange ?: 1.5f
                is WindUp -> mod.finalRate ?: 1.5f
                is WindDown -> mod.finalRate ?: 0.75f
                is AdaptiveSpeed -> mod.initialRate ?: 1f
                else -> null
            }
        }

        /**
         * 一般用于算星数
         */
        fun List<LazerMod>?.getFinalRate(): Float {
            return this?.firstNotNullOfOrNull { getFinalRate(it) } ?: 1f
        }

        /**
         * 不能用于算星数，会偏低
         * 只用于算 pp
         */
        fun List<LazerMod>?.getClockRate(): Float {
            return this?.firstNotNullOfOrNull { getInitialRate(it) } ?: 1f
        }

        /**
         * 用于在 URI 链接中加一组模组
         */
        fun setMods(builder: UriBuilder, mods: Collection<LazerMod?>?) {
            if (mods.isNullOrEmpty()) return

            val filtered = mods.filterNotNull()

            // 先检查是否有 NoMod
            if (filtered.any { it is NoMod }) {
                builder.queryParam("mods[]", "NM")
                return
            }

            // 否则添加所有 mods
            filtered.forEach { builder.queryParam("mods[]", it.acronym) }
        }

        fun List<LazerScore>.filterMod(
            mods: Collection<LazerMod>,
            onEmpty: () -> Unit = {}
        ): List<LazerScore> {
            if (mods.isEmpty()) return this

            // 1. 使用 is 类型判断替代字符串比对
            val isNoMod = mods.any { it is NoMod }
            val isFreeMod = mods.any { it is FreeMod }

            val filtered = when {
                isNoMod -> filter { it.mods.isEmpty() }
                isFreeMod -> filter { it.mods.isNotEmpty() }
                else -> {
                    val targetAcronyms = mods.mapNotNullTo(HashSet(mods.size)) {
                        it.acronym.ifEmpty { null }
                    }

                    filter { score ->
                        if (score.mods.size < targetAcronyms.size) return@filter false

                        targetAcronyms.all { target ->
                            score.mods.any { it.acronym == target }
                        }
                    }
                }
            }

            return filtered.ifEmpty {
                onEmpty()
                emptyList()
            }
        }

        fun List<LazerMod>?.filterByMode(mode: OsuMode?): List<LazerMod> {
            return if (mode == null || mode == OsuMode.DEFAULT || mode.safeModeValue == 0.toByte()) {
                this ?: emptyList()
            } else {
                this?.filter { mode in ((it as? Mod)?.mode ?: emptySet()) } ?: emptyList()
            }
        }
    }
}
