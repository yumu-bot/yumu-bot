package com.now.nowbot.restrict

/**
 * 全局关闭服务时使用的提示文案。
 *
 * 写法参考 GuessService.GuessReply：每个元素是一组同义句，每次随机取一个再拼接，
 * 避免每次回复都完全一样。想改文案时直接修改下面的列表即可。
 */
class GlobalServiceReply(private val service: String) {

    private val mixin: List<List<String>> = listOf(
        listOf("很抱歉，", "很可惜，", "遗憾的是，", "不好意思，"),
        listOf("这个功能", "这个指令", "这项服务", "$service 服务"),
        listOf("目前", "现在", "暂时"),
        listOf("无法使用。", "没有开放。", "已经关闭了。", "暂停服务了。"),
        listOf("", "", "请稍后再试。", "等恢复后再来吧。", "感谢您的理解。"),
    )

    override fun toString(): String {
        return mixin.joinToString("") { mix ->
            if (mix.isNotEmpty()) mix.random() else ""
        }.ifEmpty { "这个功能目前无法使用。" }
    }
}
