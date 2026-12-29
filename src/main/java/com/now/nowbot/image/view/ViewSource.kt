package com.now.nowbot.image.view

import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.enums.OsuMode
import kotlin.math.max

enum class ViewNoteType {
    CIRCLE, SLIDER, SPINNER, LONGNOTE
}

data class ViewNote(
    val x: Int,
    val time: Double,
    val endTime: Double?,
    val type: ViewNoteType,
    val soundMask: Int,
)

data class ViewTiming(
    val time: Int,
    val beatLength: Double,
    val sv: Double?,
    val bpm: Double?,
    val meter: Int,
    val isRed: Boolean,
)

data class ViewLine(
    var time: Int,
    var type: String,
    var beat: Double = 0.0,
    var beatLength: Double? = null,
    var sv: Double? = null,
    var bpm: Double? = null,
    var measureIndex: Double? = null,
    var isNearNext: Boolean = false,
    var meter: Int = 0,
    var standardSv: Double? = null,
    var nextStandardSv: Double? = null,
    var nextBeat: Double = 0.0,
    var prevStandardSv: Double? = null,
    var prevBeat: Double = 0.0,
)

data class ViewChunk(
    val index: Int,
    val startBar: Int,
    val notes: MutableList<ViewChunkNote> = mutableListOf(),
    val timings: MutableList<ViewLine> = mutableListOf(),
    var initialSv: Double? = 1.0,
)

data class ViewChunkNote(
    val note: ViewNote,
    val beat: Double,
    val endBeat: Double,
    val renderStart: Double,
    val renderEnd: Double,
)

data class ViewSource(
    val key: Int,
    val notes: List<ViewNote>,
    val timings: List<ViewTiming>,
    val previewTime: Int,
    val specialStyle: Boolean,
) {
    companion object {
        private val integerPrefix = Regex("""^[+-]?\d+""")

        private fun String.parseInt(): Int? = integerPrefix.find(trimStart())?.value?.toIntOrNull()

        fun fromText(text: String, mode: OsuMode): ViewSource {
            var section = ""
            var previewTime = 0
            var specialStyle = false
            var key = 0
            var sliderMultiplier = 0.0
            val timings = mutableListOf<ViewTiming>()
            val hitObjects = mutableListOf<String>()
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith('[')) {
                    section = line
                    continue
                }
                if (line.startsWith("//")) continue
                when (section) {
                    "[General]" -> {
                        val value = line.substringAfter(':', "").parseInt()
                        when (line.substringBefore(':').trim()) {
                            "PreviewTime" -> previewTime = value ?: 0
                            "SpecialStyle" -> specialStyle = value == 1
                        }
                    }
                    "[Difficulty]" -> {
                        val value = line.substringAfter(':', "").toDoubleOrNull() ?: continue
                        when (line.substringBefore(':').trim()) {
                            "CircleSize" -> key = Numbers.jsRound(value).toInt()
                            "SliderMultiplier" -> sliderMultiplier = value
                        }
                    }
                    "[TimingPoints]" -> timings += parseTiming(line)
                    "[HitObjects]" -> hitObjects += line
                }
            }
            require(timings.isNotEmpty()) { "$mode 谱面缺少计时点" }

            // 同一时间的绿线继承先排好的红线, 而非文件中上一行的速度.
            timings.sortWith(compareBy<ViewTiming> { it.time }.thenByDescending { it.isRed })
            var beatLength = 500.0
            for ((index, timing) in timings.withIndex()) {
                if (timing.isRed) {
                    beatLength = timing.beatLength
                } else {
                    timings[index] = timing.copy(beatLength = beatLength)
                }
            }
            val notes = hitObjects.mapNotNull { parseNote(it, timings, sliderMultiplier) }
                .sortedWith(compareBy<ViewNote> { it.time }.thenBy { it.endTime }.thenBy { it.x })
            return ViewSource(key, notes, timings, previewTime, specialStyle)
        }

        private fun parseTiming(line: String): ViewTiming {
            val fields = line.split(',', limit = 8)
            val red = fields.getOrNull(6)?.parseInt() == 1
            val rawLength = fields[1].toDouble()
            val length = if (red) max(rawLength, 1e-10) else rawLength
            return ViewTiming(
                time = requireNotNull(fields[0].parseInt()),
                beatLength = length,
                sv = if (red) null else 100.0 / (0.0 - rawLength),
                bpm = if (red) Numbers.jsRound(60_000_000.0 / length) / 1000 else null,
                meter = fields.getOrNull(2)?.parseInt() ?: 0,
                isRed = red,
            )
        }

        private fun parseNote(line: String, timings: List<ViewTiming>, sliderMultiplier: Double): ViewNote? {
            val fields = line.split(',', limit = 9)
            val mask = fields.getOrNull(3)?.parseInt() ?: return null
            val type = when {
                (mask and 1) != 0 -> ViewNoteType.CIRCLE
                (mask and 2) != 0 -> ViewNoteType.SLIDER
                (mask and 8) != 0 -> ViewNoteType.SPINNER
                (mask and 128) != 0 -> ViewNoteType.LONGNOTE
                else -> return null
            }
            val time = fields[2].toDouble()
            val endTime = when (type) {
                ViewNoteType.CIRCLE -> null
                ViewNoteType.LONGNOTE, ViewNoteType.SPINNER -> fields[5].parseInt()?.toDouble()
                ViewNoteType.SLIDER -> {
                    val timing = timings.lastOrNull { it.time <= time } ?: timings.first()
                    val length = requireNotNull(fields[7].parseInt())
                    val count = fields[6].parseInt() ?: 1
                    val duration = (length * timing.beatLength) / (sliderMultiplier * 100 * (timing.sv ?: 1.0))
                    time + duration * count
                }
            }
            require(time.isFinite() && endTime?.isFinite() != false) { "谱面物件时间无效" }
            return ViewNote(
                x = requireNotNull(fields[0].parseInt()),
                time = time,
                endTime = endTime,
                type = type,
                soundMask = fields.getOrNull(4)?.parseInt() ?: 0,
            )
        }
    }
}
