package com.now.nowbot.util.command

import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.util.score.ScoreExpressionEngine
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException as QueryError

class ScoreQuery(expression: String) {
    private val program = try {
        ScoreExpressionEngine.compile(expression)
    } catch (e: Exception) {
        val message = e.message ?: "无法编译表达式"
        val offset = Regex(" at position (\\d+)$").find(message)?.groupValues?.get(1)?.toIntOrNull()
        val detail = if (offset == null) message else {
            val before = expression.take(offset - 1)
            val line = before.substringAfterLast('\n')
            val rest = expression.drop(before.length).substringBefore('\n')
            "$message\n$line$rest\n${" ".repeat(line.length)}^"
        }
        throw QueryError("query 表达式错误:\n$detail")
    }

    fun matches(score: LazerScore): Boolean = try {
        program.evaluate(score)
    } catch (e: Exception) {
        throw QueryError("query 执行失败, 谱面 ${score.beatmapID}: ${e.message ?: "无法计算表达式"}")
    }
}

private const val SCORE_QUERY_ENABLED = false
private val queryHead = Regex("""(?i)(?<![\w.])query\s*(?=[=<>!~:])""")
private val quotedValue = Regex("""[=<>!~:]\s*(?:"[^"\n]*"|'[^'\n]*')""")
private const val quotes = "\"'\u2018\u2019\u201c\u201d\uff02\uff07"

// 在模式, Mod 和编号提取前剥离整个表达式, 避免字符串常量被当作指令参数.
val ScoreQueryExtractor = CommandExtractor { ctx ->
    val text = ctx.text
    val head = queryHead.findAll(text).firstOrNull { match ->
        quotedValue.findAll(text).none { match.range.first in it.range }
    } ?: return@CommandExtractor
    if (!SCORE_QUERY_ENABLED) throw QueryError("query 筛选暂未开放")
    if (ctx.scoreQuery != null) throw QueryError("query 只能指定一次")
    val equal = head.range.last + 1
    var i = equal + 1
    while (i < text.length && text[i].isWhitespace()) i++
    if (text[equal] != '=' || text.getOrNull(i) != '"') {
        throw QueryError("query 只支持 query=\"表达式\", 请检查第 ${equal + 1} 个字符处的参数格式")
    }
    val start = ++i
    val expression = StringBuilder()
    while (i < text.length && text[i] != '"') {
        val c = text[i++]
        when {
            c == '\\' && i < text.length && text[i] == '"' -> {
                expression.append('"')
                i++
            }

            c == '\\' && i < text.length && text[i] == '\\' -> expression.append(c).append(text[i++])
            c in quotes -> expression.append('"')
            else -> expression.append(c)
        }
    }
    if (i == text.length) throw QueryError("query 第 $start 个字符处的双引号未闭合")
    if (expression.isBlank()) throw QueryError("query 表达式不能为空")
    if (queryHead.containsMatchIn(text.substring(i + 1))) throw QueryError("query 只能指定一次")
    if (i + 1 < text.length && !text[i + 1].isWhitespace()) {
        throw QueryError("query 在第 ${i + 1} 个字符处结束, 内部双引号请使用 \\\" 转义")
    }
    ctx.scoreQuery = ScoreQuery(expression.toString())
    ctx.removeResidual(head.range.first, i + 1)
}
