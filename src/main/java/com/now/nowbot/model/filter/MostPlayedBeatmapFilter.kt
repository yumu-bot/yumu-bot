package com.now.nowbot.model.filter

import com.now.nowbot.model.enums.Operator
import com.now.nowbot.model.enums.OsuGenre
import com.now.nowbot.model.enums.OsuLanguage
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.util.DataUtil
import com.now.nowbot.util.TimeParser
import com.now.nowbot.util.command.*
import org.intellij.lang.annotations.Language

enum class MostPlayedBeatmapFilter(@param:Language("RegExp") val regex: Regex) {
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

    SOURCE("(source|src|from|f|o|sc|来?源)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    ANY("(any(thing)?|y|任[何意]?(字段|文字)?|[字文])(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    DIFFICULTY("(difficult(y|ies)|diff|d|难度名?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    STAR("(stars?|rating|sr|r|星数?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)$PATTERN_STAR$LEVEL_MAYBE".toRegex()),

    LENGTH("(length|drain|time|长度?|时[长间]|l)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_DURATION)".toRegex()),

    // GENERAL("(general|bool(ean)?|常规?|总览?|布尔值?|值|e)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    MODE("(mode|模式?|m)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_MODE)".toRegex()),

    CATEGORY("(type|category|status|类型?|[分种]类|状态?|z|$PATTERN_STAR)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    GENRE("(genre|g|曲?风|风格|流派?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_ANYTHING_MORE)".toRegex()),

    LANGUAGE("(languages?|l|la|lang|语[言种]?|文字?)(?<n>$PATTERN_OPERATOR_WITH_SPACE(?=$PATTERN_LANGUAGE_VALUE)$PATTERN_ANYTHING_MORE)".toRegex()),

    // 独有
    COUNT("(counts?|n|游玩(次数)?|游|玩|次数)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_MORE)".toRegex()),


    RANGE(PATTERN_RANGE.toRegex());

    companion object {
        val regexes: List<Regex> by lazy { entries.map { it.regex } }

        fun filterMostPlayBeatmaps(beatmaps: List<Beatmap>, conditions: List<List<String>>): List<Beatmap> {
            val s = beatmaps.toMutableList()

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

        private fun filterConditions(beatmaps: MutableList<Beatmap>, filter: MostPlayedBeatmapFilter, conditions: List<String>) {
            for (c in conditions) {
                val operator = Operator.getOperator(c)
                val condition = Condition((c.split(REGEX_OPERATOR_WITH_SPACE).lastOrNull() ?: "").trim())

                beatmaps.removeIf { fitMostPlayedBeatmap(it, operator, filter, condition).not() }
            }
        }

        private fun fitMostPlayedBeatmap(b: Beatmap, operator: Operator, filter: MostPlayedBeatmapFilter, condition: Condition): Boolean {
            val long = condition.long
            val decimal = condition.decimal
            val str = condition.condition

            val s = b.beatmapset!!

            return when (filter) {
                HOST -> fit(operator, s.creator, str)

                MAPPER -> fitAny(operator, b.mappers) { mapper, op -> fitMapper(op, mapper, long, str) }

                GUEST -> {
                    val guests = b.mappers.filter { it.userID != s.creatorID }

                    fitAny(operator, guests) { mapper, op -> fitMapper(op, mapper, long, str) }
                }

                BID -> fit(operator, b.beatmapID, long)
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
                ANY -> fitAnyMatch(
                    operator,
                    { op -> fit(op, s.title, str) },
                    { op -> fit(op, s.titleUnicode, str) },
                    { op -> fit(op, s.artist, str) },
                    { op -> fit(op, s.artistUnicode, str) },
                    { op -> fit(op, s.source, str) },
                )
                DIFFICULTY -> fit(operator, b.difficultyName, str)
                STAR -> fit(operator, b.starRating.toBigDecimal(), decimal)
                LENGTH -> {
                    val seconds = TimeParser.parseDurationSeconds(str)

                    fit(operator, b.totalLength.toLong(), seconds)
                }
                MODE -> fit(operator, b.mode.modeValue.toInt(), str.toOsuMode().modeValue.toInt())
                CATEGORY -> fit(operator, DataUtil.getStatus(b.status), DataUtil.getStatus(str))
                GENRE -> fit(operator, s.genreID.toInt(), OsuGenre.getByte(str)?.toInt())
                LANGUAGE -> fit(operator, s.languageID.toInt(), OsuLanguage.getByte(str)?.toInt())
                COUNT -> fit(operator, b.currentPlayCount?.toLong(), long)
                else -> false
            }
        }
    }

}
