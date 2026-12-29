package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA2
import com.now.nowbot.image.card.CardF
import com.now.nowbot.image.card.CardFData
import com.now.nowbot.image.card.MatchPlayerScore
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.VERSION_QUERY
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.match.Match.MatchRound
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.osu.LazerScore

object PanelF {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PF-1);\">"
    private const val MARK_CARD_C = "<g id=\"CardC\">"
    private const val MARK_CARD_A2 = "<g id=\"CardA2\">"
    private const val MARK_MAIN = "<g id=\"MainCard\">"

    fun render(rating: MatchRating, quickplay: Boolean, assets: ImageAssets): String {
        var svg = Templates.read("Panel_F.svg")
        val requestTime = "match time: ${PanelC.matchDuration(rating)} // request time: ${TimeFormat.nowTimestamp()}"
        val panelName = if (quickplay) {
            PanelBatchSupport.panelName("(Quick) Ranked Play (!ymrp)", "RP", requestTime)
        } else {
            PanelBatchSupport.panelName("Match Now (!ymmn)", "MN", requestTime)
        }
        svg = Svg.setText(svg, panelName, MARK_INDEX)
        svg = Svg.setText(svg, PanelBatchSupport.randomBanner(assets)?.let {
            Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7)
        }, MARK_BANNER)
        val params = rating.skipIgnoreMap
        val games = rating.match.events.mapNotNull { it.round }.filter { it.scores.isNotEmpty() }
        fun sliceIndex(i: Int) = if (i < 0) maxOf(0, games.size + i) else minOf(i, games.size)
        val start = sliceIndex(params["skip"]?.toInt() ?: 0)
        val end = sliceIndex(games.size - (params["ignore"]?.toInt() ?: 0))
        val rounds = games.subList(start, maxOf(start, end))
        val avatars = ScoreListGenerate.ratingAvatars(rating.match.players, assets)
        val maps = rounds.mapNotNull { it.beatmap }.filter { it.beatmapsetID != 0L }.distinctBy { it.beatmapsetID }
        assets.prefetch(buildMap {
            for (map in maps) {
                val set = map.beatmapset ?: continue
                val url = set.covers.list2x
                put(url, set.ranked > 0 || VERSION_QUERY.containsMatchIn(url))
            }
        })
        val covers = maps.associate { it.beatmapsetID to assets.mapBackground(it, "list@2x") }
        var redWins = 0
        var blueWins = 0
        val stringFs = rounds.mapIndexed { index, round ->
            when (round.winningTeam) {
                "red" -> redWins++
                "blue" -> blueWins++
            }
            val card = cardFor(round, redWins, blueWins, avatars, assets)
            Svg.group(510.0, 330.0 + index * 250.0, card)
        }.joinToString("\n")
        val stringA2s = rounds.mapIndexedNotNull { index, round ->
            val beatmap = round.beatmap ?: return@mapIndexedNotNull null
            val data = CardA2.fromMatchBeatmap(beatmap, assets)
            val background = beatmap.beatmapset?.let { covers[it.beatmapsetID] } ?: data.background
            Svg.group(40.0, 330.0 + index * 250.0, CardA2.render(data.copy(background = background), assets))
        }.joinToString("\n")
        svg = Svg.setText(svg, stringFs, MARK_CARD_C)
        svg = Svg.setText(svg, stringA2s, MARK_CARD_A2)
        val firstBeatmap = rounds.firstOrNull()?.beatmap
        val background = firstBeatmap?.beatmapset?.let { covers[it.beatmapsetID] } ?: firstBeatmap?.let { assets.mapBackground(it) }
        val info = ScoreListGenerate.matchRating2CardA2(rating, assets, background)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, CardA2.render(info, assets)), MARK_MAIN)
        val panelHeight = PanelBatchSupport.panelHeight(rounds.size, 210.0, 1, 290.0, 40.0, 40.0)
        return PanelBatchSupport.applyHeights(svg, panelHeight, panelHeight - 290.0, panelHeight - 290.0)
    }

    private fun cardFor(round: MatchRound, redWins: Int, blueWins: Int, avatars: Map<Long, String?>, assets: ImageAssets): String {
        val red = mutableListOf<MatchPlayerScore>()
        val blue = mutableListOf<MatchPlayerScore>()
        val none = mutableListOf<MatchPlayerScore>()
        round.scores.forEach { score ->
            val player = player(score, avatars, assets)
            when (score.playerStat?.team) {
                "red" -> red += player
                "blue" -> blue += player
                else -> none += player
            }
        }
        val data = CardFData(
            isTeamVs = round.teamType == "team-vs",
            redWin = round.winningTeam == "red",
            blueWin = round.winningTeam == "blue",
            redScore = round.redTeamScore,
            blueScore = round.blueTeamScore,
            totalScore = round.totalTeamScore,
            redWinsBefore = redWins,
            blueWinsBefore = blueWins,
            red = red,
            blue = blue,
            none = none,
        )
        return CardF.render(data, assets)
    }

    private fun player(score: LazerScore, avatars: Map<Long, String?>, assets: ImageAssets): MatchPlayerScore {
        val user = score.user
        return MatchPlayerScore(
            name = user.username,
            avatar = avatars[user.userID] ?: assets.avatar(user.avatarUrl),
            score = score.score.takeIf { it != 0L } ?: score.legacyScore ?: 0L,
            mods = score.mods,
            rank = score.ranking ?: 0,
        )
    }
}
