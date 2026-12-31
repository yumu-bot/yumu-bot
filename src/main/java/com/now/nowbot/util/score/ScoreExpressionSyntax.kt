package com.now.nowbot.util.score

import com.google.common.collect.ImmutableList
import dev.cel.common.CelAbstractSyntaxTree
import dev.cel.common.ast.CelExpr
import dev.cel.common.ast.CelExpr.ExprKind.Kind

internal object ScoreExpressionSyntax {
    private val hitCounts = setOf("50", "100", "200", "300", "320")

    fun normalize(expression: String): String = Parser(expression).normalize()

    fun rewriteCalendar(ast: CelAbstractSyntaxTree): CelAbstractSyntaxTree {
        fun rewrite(expression: CelExpr): CelExpr {
            val result = mapChildren(expression, transform = ::rewrite)
            if (result.kind != Kind.CALL) return result
            val call = result.call()
            if (call.function() != "_-_" || call.args().size != 2) return result
            val left = call.args()[0]
            val right = call.args()[1]
            if (left.kind != Kind.CALL || right.kind != Kind.CALL) return result
            val current = left.call()
            val calendar = right.call()
            if (current.function() == "int" && current.args().size == 1 &&
                current.args()[0].kind == Kind.IDENT && current.args()[0].ident().name() == "_score_now" &&
                calendar.function() in setOf("score_years", "score_months", "score_days")
            ) {
                // This subtraction is a legacy spelling of the calendar time point, not arithmetic.
                return right
            }
            return result
        }
        return CelAbstractSyntaxTree.newParsedAst(rewrite(ast.expr), ast.source)
    }

    internal fun mapChildren(
        expression: CelExpr,
        nextEntryId: (() -> Long)? = null,
        transform: (CelExpr) -> CelExpr,
    ): CelExpr = when (expression.kind) {
        Kind.SELECT -> expression.toBuilder().setSelect(
            expression.select().toBuilder()
                .setOperand(transform(expression.select().operand())).build()
        ).build()

        Kind.CALL -> {
            val invocation = expression.call()
            val builder = invocation.toBuilder().clearArgs().addArgs(invocation.args().map(transform))
            if (invocation.target().isPresent) builder.setTarget(transform(invocation.target().get()))
            expression.toBuilder().setCall(builder.build()).build()
        }

        Kind.LIST -> CelExpr.ofList(
            expression.id(),
            ImmutableList.copyOf(expression.list().elements().map(transform)), expression.list().optionalIndices()
        )

        Kind.STRUCT -> CelExpr.ofStruct(
            expression.id(), expression.struct().messageName(),
            ImmutableList.copyOf(expression.struct().entries().map {
                CelExpr.ofStructEntry(
                    nextEntryId?.invoke() ?: it.id(),
                    it.fieldKey(),
                    transform(it.value()),
                    it.optionalEntry()
                )
            })
        )

        Kind.MAP -> CelExpr.ofMap(expression.id(), ImmutableList.copyOf(expression.map().entries().map {
            CelExpr.ofMapEntry(
                nextEntryId?.invoke() ?: it.id(),
                transform(it.key()),
                transform(it.value()),
                it.optionalEntry()
            )
        }))

        Kind.COMPREHENSION -> {
            val comprehension = expression.comprehension()
            expression.toBuilder().setComprehension(
                comprehension.toBuilder()
                    .setIterRange(transform(comprehension.iterRange()))
                    .setAccuInit(transform(comprehension.accuInit()))
                    .setLoopCondition(transform(comprehension.loopCondition()))
                    .setLoopStep(transform(comprehension.loopStep()))
                    .setResult(transform(comprehension.result())).build()
            ).build()
        }

        else -> expression
    }

    private data class Token(val text: String, val start: Int, val end: Int)

    private class Parser(private val source: String) {
        private val tokens = mutableListOf<Token>()
        private val pairs = mutableMapOf<Int, Int>()

        fun normalize(): String {
            tokenize()
            return rewrite(0, tokens.size, 0, source.length)
        }

        private fun fail(message: String, position: Int): Nothing =
            throw IllegalArgumentException("$message at position ${position + 1}")

        private fun tokenize() {
            val stack = mutableListOf<Int>()
            var position = 0
            while (position < source.length) {
                val start = position
                val char = source[position]
                when {
                    char.isWhitespace() -> position++
                    source.startsWith("//", position) -> {
                        while (position < source.length && source[position] != '\n') position++
                    }

                    source.startsWith("/*", position) -> {
                        var depth = 1
                        position += 2
                        while (position < source.length && depth > 0) {
                            when {
                                source.startsWith("/*", position) -> {
                                    depth++; position += 2
                                }

                                source.startsWith("*/", position) -> {
                                    depth--; position += 2
                                }

                                else -> position++
                            }
                        }
                        if (depth != 0) fail("Unterminated comment", start)
                    }

                    char == '\'' || char == '"' -> {
                        val delimiter = if (source.startsWith(char.toString().repeat(3), position)) {
                            char.toString().repeat(3)
                        } else char.toString()
                        position += delimiter.length
                        while (position < source.length && !source.startsWith(delimiter, position)) {
                            position += if (source[position] == '\\' && position + 1 < source.length) 2 else 1
                        }
                        if (position >= source.length) fail("Unterminated string", start)
                        position += delimiter.length
                        tokens.add(Token(source.substring(start, position), start, position))
                    }

                    char.isLetterOrDigit() || char == '_' -> {
                        position++
                        while (position < source.length &&
                            (source[position].isLetterOrDigit() || source[position] == '_')
                        ) position++
                        tokens.add(Token(source.substring(start, position), start, position))
                    }

                    else -> {
                        val index = tokens.size
                        tokens.add(Token(char.toString(), start, ++position))
                        when (char) {
                            '(', '[', '{' -> stack.add(index)
                            ')', ']', '}' -> {
                                if (stack.isEmpty()) fail("Unexpected '$char'", start)
                                val opening = stack.removeAt(stack.lastIndex)
                                val expected = when (tokens[opening].text) {
                                    "(" -> ')'
                                    "[" -> ']'
                                    else -> '}'
                                }
                                if (char != expected) fail("Expected '$expected', found '$char'", start)
                                pairs[opening] = index
                            }
                        }
                    }
                }
            }
            if (stack.isNotEmpty()) {
                val token = tokens[stack.last()]
                fail("Unclosed '${token.text}'", token.start)
            }
        }

        private fun isIf(index: Int, end: Int): Boolean =
            tokens[index].text == "if" &&
                    (index == 0 || tokens[index - 1].text != ".") &&
                    (index + 1 >= end || tokens[index + 1].text != ":")

        private fun rewrite(start: Int, end: Int, from: Int, until: Int): String {
            val result = StringBuilder()
            var cursor = from
            var index = start
            while (index < end) {
                if (isIf(index, end)) {
                    result.append(source, cursor, tokens[index].start)
                    val (text, next) = parseIf(index, end)
                    result.append(text)
                    cursor = tokens[next - 1].end
                    index = next
                } else if (index >= start + 2 && tokens[index - 2].text == "s" && tokens[index - 1].text == "." &&
                    tokens[index].text in hitCounts
                ) {
                    val token = tokens[index++]
                    result.append(source, cursor, token.start).append("count").append(token.text)
                    cursor = token.end
                } else {
                    index++
                }
            }
            return result.append(source, cursor, until).toString()
        }

        private fun parseIf(start: Int, end: Int): Pair<String, Int> {
            var block = start + 1
            while (block < end) {
                when (tokens[block].text) {
                    "(", "[" -> block = pairs.getValue(block) + 1
                    "{" -> {
                        val close = pairs.getValue(block)
                        if (isMap(block, close) && close + 1 < end && tokens[close + 1].text != "else") {
                            block = close + 1
                        } else break
                    }

                    "else", "}" -> fail("Expected '{' after if condition", tokens[block].start)
                    else -> block++
                }
            }
            if (block >= end) fail("Expected '{' after if condition", tokens[start].start)
            if (block == start + 1) fail("Missing if condition", tokens[start].start)
            val condition = rewrite(start + 1, block, tokens[start].end, tokens[block].start).trim()
            val close = pairs.getValue(block)
            val yes = branch(block, close)
            val otherwise = close + 1
            if (otherwise >= end || tokens[otherwise].text != "else") {
                fail("If expression requires else", tokens[close].end)
            }
            val next = otherwise + 1
            if (next >= end) fail("Expected '{' or if after else", tokens[otherwise].end)
            val no: String
            val finish: Int
            when (tokens[next].text) {
                "if" -> {
                    val nested = parseIf(next, end)
                    no = nested.first
                    finish = nested.second
                }

                "{" -> {
                    val last = pairs.getValue(next)
                    no = branch(next, last)
                    finish = last + 1
                }

                else -> fail("Expected '{' or if after else", tokens[next].start)
            }
            return "(($condition\n) ? ($yes\n) : ($no\n))" to finish
        }

        private fun branch(open: Int, close: Int): String {
            if (open + 1 == close) fail("Empty if branch", tokens[open].end)
            return rewrite(open + 1, close, tokens[open].end, tokens[close].start).trim()
        }

        private fun isMap(open: Int, close: Int): Boolean {
            if (open + 1 == close) return true
            var index = open + 1
            var ternaries = 0
            while (index < close) {
                when (tokens[index].text) {
                    "(", "[", "{" -> index = pairs.getValue(index)
                    "?" -> ternaries++
                    ":" -> if (ternaries == 0) return true else ternaries--
                }
                index++
            }
            return false
        }
    }
}
