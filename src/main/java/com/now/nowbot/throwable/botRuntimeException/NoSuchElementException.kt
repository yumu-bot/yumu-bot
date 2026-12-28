package com.now.nowbot.throwable.botRuntimeException

import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.throwable.BotException
import com.now.nowbot.throwable.TipsRuntimeException

private fun newbieFilteredMessage(message: String, filteredCount: Int): String = """
    $message
    由于新人群超星限制，已过滤 $filteredCount 条成绩。
""".trimIndent()

open class NoSuchElementException(message: String?): TipsRuntimeException(message), BotException {

    class AnyBeatmapScore(name: String):
        NoSuchElementException("谱面 $name 有榜，但是奇异博士也没找到您的成绩。")

    class NewbieGroupAnyBeatmapScore(name: Any):
        NoSuchElementException("没有获取到您在谱面 $name 这个难度上的成绩。新人群内不会自动查询同一谱面集中的其他难度。")

    class Audio:
        NoSuchElementException("""
            试听音频下载失败。
            也许是谱面输入错误，或者谱面被版权限制了。
            自己去官网听算了。
            """.trimIndent())

    class Alias(title: Any = ""):
        NoSuchElementException("""「$title」下没有别名。""".trimIndent())

    class BindUser(group: Any = ""):
        NoSuchElementException("""没有找到群聊 $group 内的绑定玩家。""".trimIndent())

    class Beatmap(name: Any):
        NoSuchElementException("没有找到谱面 $name。")

    class BeatmapTopDiff(name: Any):
        NoSuchElementException("没有找到谱面集 $name 里的最高难度。")

    class BeatmapCache(name: Any):
        NoSuchElementException("没有找到谱面 $name 的缓存文件。")

    class BeatmapDownload(name: Any):
        NoSuchElementException("""
            谱面 $name 下载失败。
            也许是谱面输入错误，或者谱面被版权限制了。
        """.trimIndent())

    class BeatmapScore(name: Any):
        NoSuchElementException("没有找到您在谱面 $name 内的成绩。")

    class BeatmapRecentScore(name: Any):
        NoSuchElementException("没有找到您在谱面 $name 最近 100 个成绩之内的成绩。")

    class BeatmapScoreFiltered(name: Any):
        NoSuchElementException("没有找到您在谱面 $name 内符合条件的成绩。")

    class PlayerBeatmapScoreFiltered(name: Any, username: String):
        NoSuchElementException("没有找到玩家 $username 在谱面 $name 内符合条件的成绩。")

    class BeatmapScoreRange(name: Any):
        NoSuchElementException("没有找到您在谱面 $name 内所属范围的成绩。")

    class BestScore(name: String):
        NoSuchElementException("无法获取玩家 $name 的最好成绩...")

    class BestScoreNewbie(name: String, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("无法获取玩家 $name 的最好成绩...", filteredCount))

    class BestScoreWithOffset(name: Any, offset: Int):
        NoSuchElementException("无法获取玩家 $name #$offset 之后的最好成绩...")

    class BestScoreWithMode(name: Any, mode: OsuMode):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 内的最好成绩...")

    class BestScoreWithModeAndOffset(name: Any, mode: OsuMode, offset: Int):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 内，#$offset 之后的最好成绩...")

    class BestScoreFiltered(name: Any):
        NoSuchElementException("无法获取玩家 $name 符合条件的最好成绩...")

    class BestScoreFilteredNewbie(name: Any, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("无法获取玩家 $name 符合条件的最好成绩...", filteredCount))

    class BestScoreTheoretical:
        NoSuchElementException("您（选中）的最好成绩已经全是理论值了！")

    class Compare:
        NoSuchElementException("""
            请输入要对比的对象！
            可以输入对方的玩家名，或是艾特对方，或是输入 qq= 加上对方的 QQ。
        """.trimIndent())

    class Data:
        NoSuchElementException("数据是空的！")

    class DatabaseBeatmapScore(name: String):
        NoSuchElementException("谱面 $name 没有榜，也没有找到您在数据库内的成绩。")

    class GuestDiff:
        NoSuchElementException("你没有做过客串难度谱面，别人也没有给你赠送过客串难度谱面。")

    class Group:
        NoSuchElementException("这个机器人不在这个群。")

    class Friend:
        NoSuchElementException("""
            我叫奇异博士找遍了 2000 条世界线，
            都没找到你的游戏好友。
        """.trimIndent())

    class FriendMatched:
        NoSuchElementException("没有找到符合你提供的条件的游戏好友。")

    class GroupBeatmapScore(name: Any):
        NoSuchElementException("没有找到群内玩家在谱面 $name 内的成绩。")

    class GroupBeatmapScoreFiltered(name: Any):
        NoSuchElementException("没有找到群内玩家在谱面 $name 内符合条件的成绩。")

    class GroupPlayerFiltered(group: Any, mode: OsuMode):
        NoSuchElementException("没有找到群聊 $group 在 ${mode.fullName} 模式内符合条件的玩家。")

    class Leaderboard:
        NoSuchElementException("这张谱面没有在线排行榜。")

    class LeaderboardScore:
        NoSuchElementException("没有找到这张谱面在线排行榜内的成绩。")

    class LeaderboardScoreType(type: String):
        NoSuchElementException("没有找到这张谱面在线排行榜内的 $type 成绩。")

    class LeaderboardScoreFiltered(name: Any):
        NoSuchElementException("没有找到谱面 $name 内符合条件的成绩。")

//    class LocalBG:
//        NoSuchElementException("""
//            获取本地镜像站的单一难度背景失败，正在为您获取谱面背景。
//            （如果不同难度用的不同背景，则只能获取到预览图、官网可见的那个背景）
//        """.trimIndent())

    class MaiCollection:
        NoSuchElementException("数据库里没有找到这个收藏品。")

    class MaiPlateShinShou:
        NoSuchElementException("""
            真代没有将牌。
            SSS 的充分必要条件是完美无缺 (AP)，即真神牌。
        """.trimIndent())

    class MaiPlateType:
        NoSuchElementException("""
            没有找到这个牌子类别。
            请输入“极”、“将”、“神”、“舞舞”。
        """.trimIndent())

    class MaiVersion:
        NoSuchElementException("没有找到这个游戏版本。")

    class Match(id: Any? = null):
        NoSuchElementException(
            if (id == null) "没有找到比赛。"
            else "没有找到比赛 $id。\n请检查比赛编号是否正确、比赛记录是否过期！"
        )

    class Room(id: Any? = null):
        NoSuchElementException(
            if (id == null) "没有找到房间。"
            else "没有找到房间 $id。\n请检查房间编号是否正确、房间记录是否过期！"
        )

    /**
     * 纯数字的编号在旧版比赛和新版房间两边都没查到。
     */
    class MatchOrRoom(id: Any? = null):
        NoSuchElementException(
            if (id == null) "没有找到比赛和房间。"
            else """
            没有找到编号为 $id 的比赛，也没有找到同编号的房间。
            请检查编号是否正确、记录是否已经过期！
        """.trimIndent())

    class MatchRound:
        NoSuchElementException("没有找到比赛里的对局。")

    class MatchRoundSelected(round: Any):
        NoSuchElementException("没有找到比赛里的对局 $round。")

    class MatchRoundKeyword:
        NoSuchElementException("没有找到含有此关键字的对局...")

    class MostPlayed:
        NoSuchElementException("没有找到您的最多游玩谱面。")

    class PassedScore(name: String, mode: OsuMode):
        NoSuchElementException("没有找到玩家 $name 在 ${mode.fullName} 模式内的最近通过成绩。")

    class PassedScoreNewbie(name: String, mode: OsuMode, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("没有找到玩家 $name 在 ${mode.fullName} 模式内的最近通过成绩。", filteredCount))

    class PassedScoreWithOffset(name: Any, mode: OsuMode, offset: Int):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 内，#$offset 之后的最近通过成绩...")

    class PassedScoreFiltered(name: String, mode: OsuMode):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 模式内符合条件的最近通过成绩...")

    class PassedScoreFilteredNewbie(name: String, mode: OsuMode, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("无法获取玩家 $name 在 ${mode.fullName} 模式内符合条件的最近通过成绩...", filteredCount))

    class PeriodBestScore(name: String, mode: OsuMode):
        NoSuchElementException("""
            玩家 $name 这段时间之内，在 ${mode.fullName} 内没有新增的 BP 呢...
            尝试修改范围，或尝试扩大搜索天数吧。
        """.trimIndent())

    class Player(name: String? = null):
        NoSuchElementException("没有找到玩家${
            if (name.isNullOrBlank()) { 
                "" 
            } else { 
                " $name" 
            }}。")

    class PlayerBadge(name: String? = null):
        NoSuchElementException("没有找到玩家${
            if (name.isNullOrBlank()) {
                ""
            } else {
                " $name "
            }}的主页奖牌。")

    class PlayerBestScore(name: String, mode: OsuMode):
        NoSuchElementException("""
            玩家 $name 在 ${mode.fullName} 模式上的最好成绩数量不够呢...
            灼热分析 EX
            """.trimIndent())

    class PlayerInactive(name: String):
        NoSuchElementException("玩家 $name 最近不活跃...")

    class PlayerPlay(name: String):
        NoSuchElementException("玩家 $name 的游戏时长太短了，快去多玩几局吧！")

    class PlayerPlayWithMode(name: String, mode: OsuMode):
        NoSuchElementException("玩家 $name 在 ${mode.fullName} 模式上的游戏时长太短了，快去多玩几局吧！")

    class PlayerTeam(name: String):
        NoSuchElementException("没有找到玩家 $name 所属的战队。")

    class PlayerWithRange(name: String):
        NoSuchElementException(
            """
            没有找到玩家 $name。
            你可能把范围和玩家名输反了。
            """.trimIndent())

    class PlayerWithBeatmapID(name: String):
        NoSuchElementException(
            """
            没有找到玩家 $name。
            你可能把谱面号和玩家名输反了。
            """.trimIndent())

    class Quickplay:
        NoSuchElementException("没有找到快速对局。")

    class QuickplaySelected:
        NoSuchElementException("没有找到特定的快速对局。")

    class QuickplayEvent:
        NoSuchElementException("这场快速对局内没有成绩。")

    class RankedPlay:
        NoSuchElementException("没有找到您的排位赛成绩。")

    class RecentBestNoRecorded(name: String):
        NoSuchElementException("玩家 $name 可能没有绑定，因此没有最近记录成绩。")

    class RecentBest(name: String, mode: OsuMode):
        NoSuchElementException("没有找到玩家 $name 在 ${mode.fullName} 模式内的最近记录成绩。")

    class RecentBestFiltered(name: String, mode: OsuMode):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 模式内表现尚可的最近记录成绩...")

    class RecentScore(name: String, mode: OsuMode):
        NoSuchElementException("没有找到玩家 $name 在 ${mode.fullName} 模式内的最近成绩。")

    class RecentScoreNewbie(name: String, mode: OsuMode, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("没有找到玩家 $name 在 ${mode.fullName} 模式内的最近成绩。", filteredCount))

    class RecentScoreWithOffset(name: Any, mode: OsuMode, offset: Int):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 内，#$offset 之后的最近成绩...")

    class RecentScoreFiltered(name: String, mode: OsuMode):
        NoSuchElementException("无法获取玩家 $name 在 ${mode.fullName} 模式内符合条件的最近成绩...")

    class RecentScoreFilteredNewbie(name: String, mode: OsuMode, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("无法获取玩家 $name 在 ${mode.fullName} 模式内符合条件的最近成绩...", filteredCount))

    class RecentMatchScore(name: String, matchID: Long):
        NoSuchElementException("""
            没有找到玩家 $name 在比赛 $matchID 内的最近成绩。
            如果要查询您的比赛，可能需要提供新的比赛 ID。
            """.trimIndent())

    class RecentMatchScoreFiltered(name: String, matchID: Long):
        NoSuchElementException("""
            没有找到玩家 $name 在比赛 $matchID 内的指定最近成绩。
            请修改要查询的成绩位次，或不输入位次。
            """.trimIndent())

    class Result:
        NoSuchElementException("没有找到结果！")

    class ResultNotAccurate:
        NoSuchElementException("""
            没有找到可能的结果...
            试试输入更常见的外号或准确的歌曲编号吧。
        """.trimIndent())

    class Score :
        NoSuchElementException("没有找到成绩。")

    class ScorePeriod:
        NoSuchElementException("""
            这段时间内没有成绩记录。
            尝试修改范围，或尝试扩大搜索天数吧。
        """.trimIndent())

    class Search:
        NoSuchElementException("没有找到搜索结果。")

    class SeriesRound:
        NoSuchElementException("没有找到这一系列赛里的对局。")

    class Snapshot:
        NoSuchElementException("没有可以追溯的预览切片。")

    class SnapshotSelected:
        NoSuchElementException("没有找到特定的预览切片。")

    class Song(name: Any):
        NoSuchElementException("没有找到歌曲 $name。")

    class TakePlayer(name: String? = null):
        NoSuchElementException("没有找到玩家${
            if (name.isNullOrBlank()) {
                ""
            } else {
                " $name"
            }}。你也许可以尝试使用这个名字，但它也可能是违禁词。")

//    class Team(name: String):
//        NoSuchElementException("没有找到战队 $name。")

    class TeamID(id: Number):
        NoSuchElementException("没有找到编号为 $id 的战队。")

    class TodayBestScore(name: String, mode: OsuMode):
        NoSuchElementException("""
            玩家 $name 今天在 ${mode.shortName} 内没有新增的 BP 呢...
            尝试修改范围，或尝试扩大搜索天数吧。
        """.trimIndent())

    class TodayBestScoreFiltered(name: Any):
        NoSuchElementException("无法获取玩家 $name 符合条件的今日最好成绩...")

    class TodayBestScoreFilteredNewbie(name: Any, filteredCount: Int):
        NoSuchElementException(newbieFilteredMessage("无法获取玩家 $name 符合条件的今日最好成绩...", filteredCount))

    class UserBeatmapset(type: String):
        NoSuchElementException("没有找到玩家的 $type 谱面。")

    class UnrankedBeatmapScore(name: String):
        NoSuchElementException("谱面 $name 没有榜，无法获取成绩。")
}
