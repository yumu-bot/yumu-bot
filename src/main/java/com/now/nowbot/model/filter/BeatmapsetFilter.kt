package com.now.nowbot.model.filter

import com.now.nowbot.model.enums.Operator
import com.now.nowbot.model.enums.OsuGenre
import com.now.nowbot.model.enums.OsuLanguage
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.util.DataUtil
import com.now.nowbot.util.TimeParser
import com.now.nowbot.util.command.*
import org.intellij.lang.annotations.Language
import java.time.ZoneOffset

// 完全版本的 beatmapset
enum class BeatmapsetFilter(@param:Language("RegExp") val regex: Regex) {

    // H：只匹配谱面集作者
    HOST("(host|h|作者|主)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NAME)".toRegex()),

    // C：匹配谱面谱师
    MAPPER("(creator|mapper|map|charter|c|谱师?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NAME)".toRegex()),

    // U：匹配谱面谱师，但排除作者本人
    GUEST("((gd(er)?|guest\\s*diff(er)?)|guest|gu|客串(谱师)?|客)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NAME)".toRegex()),

    BID("((beatmap\\s*)?id|bid|b|(谱面)?编?号)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),

    SID("((beatmap\\s*)?setid|sid|s|(谱面)?集编号)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),

    TITLE("(title|name|song|t|歌?曲名|歌曲|标题)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    ARTIST("(artist|singer|art|f?a|艺术家|曲师?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    SOURCE("(source|src|from|f|o|sc|se|来?源)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    TAG("(tags?|ta|tg|w|标签?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    ANY("(any(thing)?|y|任[何意]?(字段|文字)?|[字文])(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    GENRE("(genre|g|曲?风|风格|流派?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    LANGUAGE("(languages?|l|la|lang|语[言种]?|文字?)(?<n>$PATTERN_OPERATOR_WITH_SPACE(?=$PATTERN_LANGUAGE_VALUE)$PATTERN_ANYTHING_MORE)".toRegex()),

    DIFFICULTY("(difficult(y|ies)|diff|d|难度名?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    STAR("(stars?|rating|sr|r|星数?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)$PATTERN_STAR$LEVEL_MAYBE".toRegex()),

    MODE("(mode|模式?|m)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_MODE)".toRegex()),

    CATEGORY("(type|category|status|类型?|[分种]类|状态?|z|$PATTERN_STAR)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    AR("(ar|approach\\s*(rate)?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    CS("(cs|circle\\s*(size)?|keys?|键)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    OD("(od|overall\\s*(difficulty)?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    HP("(hp|health\\s*(point)?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    LENGTH("(length|drain|time|长度?|时[长间]|l)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_DURATION)".toRegex()),

    BPM("(bpm|曲速|速度|bm)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    CIRCLE("((hit)?circles?|hi?t|click|rice|ci|cr|rc|圆圈?|米)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    SLIDER("(slider?s?|sl|long(note)?|lns?|[滑长]?条|长键|面)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    SPINNER("(spin(ner)?s?|rattle|sp|转盘|[转盘])(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex()),

    TOTAL("(notes?|total|all|ttl|(hit)?objects?|tt|n|(物件|音符)数?|总数?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),

    CREATED_TIME("(at|(creat(ed)?|earn(ed)?)(\\s*(at|time))?|创建(时间)?|ct|ca)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_TIME)".toRegex()),

    RANKED_TIME("(at|rank(ed)?(\\s*(at|time))?|上架(时间)?|rt|ra)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_TIME)".toRegex()),

    PLAY_COUNT("(play\\s*counts?|游玩(次数)?|pc)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),

    FAVOURITE("(favou?rites?|favou?r|fav|fv|收藏(次数)?|收|藏)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),

    RANGE(PATTERN_RANGE.toRegex());

    companion object {
        val regexes: List<Regex> by lazy { entries.map { it.regex } }

        fun filterBeatmapsets(beatmapsets: List<Beatmapset>, conditions: List<List<String>>): List<Beatmapset> {
            val s = beatmapsets.toMutableList()

            // 最后一个筛选条件无需匹配
            conditions
                .dropLast(1)
                .forEachIndexed { index, strings ->
                    if (strings.isNotEmpty()) {
                        filterConditions(s, entries[index], strings)
                    }
                }

            return s
        }

        private fun filterConditions(beatmapsets: MutableList<Beatmapset>, filter: BeatmapsetFilter, conditions: List<String>) {
            for (c in conditions) {
                val operator = Operator.getOperator(c)
                val condition = Condition((c.split(REGEX_OPERATOR_WITH_SPACE).lastOrNull() ?: "").trim())

                beatmapsets.removeIf { fitBeatmapsets(it, operator, filter, condition).not() }
            }
        }


        private fun fitBeatmapsets(s: Beatmapset, operator: Operator, filter: BeatmapsetFilter, condition: Condition): Boolean {
            val long = condition.long
            val decimal = condition.decimal
            val str = condition.condition

            val bs = s.beatmaps.orEmpty()

            return when(filter) {
                HOST -> fit(operator, s.creator, str)

                MAPPER -> if (bs.isEmpty()) {
                    fit(operator, s.creator, str)
                } else {
                    fitAny(operator, bs.flatMap { it.mappers }) { mapper, op ->
                        fitMapper(op, mapper, long, str)
                    }
                }

                GUEST -> if (bs.isEmpty()) {
                    operator == Operator.NE
                } else {
                    val guests = bs.flatMap { beatmap ->
                        beatmap.mappers.filter { it.userID != s.creatorID }
                    }

                    fitAny(operator, guests) { mapper, op -> fitMapper(op, mapper, long, str) }
                }
                
                BID -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.beatmapID, long) }
                SID -> fit(operator, s.beatmapsetID, long)
                TITLE -> fitAnyMatch(
                    operator,
                    { op -> fit(op, s.title, str) },
                    { op -> fit(op, s.titleUnicode, str) },
                )
                ARTIST -> fitAnyMatch(
                    operator,
                    { op -> fit(op, s.artist, str) },
                    { op -> fit(op, s.artistUnicode, str) },
                )
                SOURCE -> fit(operator, s.source, str)
                TAG -> fitTags(operator, s.tags, str)

                ANY -> fitAnyMatch(
                    operator,
                    { op -> fitTags(op, s.tags, str) },
                    { op -> fit(op, s.title, str) },
                    { op -> fit(op, s.titleUnicode, str) },
                    { op -> fit(op, s.artist, str) },
                    { op -> fit(op, s.artistUnicode, str) },
                    { op -> fit(op, s.source, str) },
                )
                GENRE -> fit(operator, s.genreID.toInt(), OsuGenre.getByte(str)?.toInt() ?: return false)
                LANGUAGE -> fit(operator, s.languageID.toInt(), OsuLanguage.getByte(str)?.toInt() ?: return false)
                DIFFICULTY -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.difficultyName, str) }
                STAR -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.starRating.toBigDecimal(), decimal) }
                MODE -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.modeInt!!, str.toOsuMode().modeValue) }
                CATEGORY -> {
                    val status = DataUtil.getStatusByte(str) ?: return false

                    fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.ranked, status) }
                }
                AR -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.ar?.toBigDecimal(), decimal) }
                CS -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.cs?.toBigDecimal(), decimal) }
                OD -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.od?.toBigDecimal(), decimal) }
                HP -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.hp?.toBigDecimal(), decimal) }
                LENGTH -> {
                    val seconds = TimeParser.parseDurationSeconds(str)

                    fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.totalLength.toLong(), seconds) }
                }
                BPM -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.bpm, decimal) }
                CIRCLE -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.circles!!.toLong(), long) }
                SLIDER -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.sliders!!.toLong(), long) }
                SPINNER -> fitAny(operator, bs) { beatmap, op -> fit(op, beatmap.spinners!!.toLong(), long) }
                TOTAL -> fitAny(operator, bs) { beatmap, op ->
                    val total = beatmap.totalNotes

                    total != 0 && fit(op, total, long)
                }
                CREATED_TIME -> fitTime(operator, s.submittedDate.atZoneSameInstant(ZoneOffset.UTC).toEpochSecond(), str)
                RANKED_TIME -> fitTime(operator, s.rankedDate?.atZoneSameInstant(ZoneOffset.UTC)?.toEpochSecond() ?: return false, str)
                PLAY_COUNT -> fit(operator, s.playCount, long)
                FAVOURITE -> fit(operator, s.favouriteCount, long)

                else -> false
            }


        }

    }
}
