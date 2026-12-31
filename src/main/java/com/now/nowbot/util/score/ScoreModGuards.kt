package com.now.nowbot.util.score

import com.google.common.collect.ImmutableList
import com.now.nowbot.util.score.ScoreExpressionSyntax.mapChildren
import dev.cel.common.CelAbstractSyntaxTree
import dev.cel.common.ast.CelConstant
import dev.cel.common.ast.CelExpr
import dev.cel.common.ast.CelExpr.ExprKind.Kind
import dev.cel.common.types.SimpleType

internal object ScoreModGuards {
    private val comparisons = setOf("_<_", "_<=_", "_>_", "_>=_")

    /** Requires a checked AST and returns a parsed AST that must be checked again. */
    fun rewrite(ast: CelAbstractSyntaxTree, models: ScoreModelAdapter): CelAbstractSyntaxTree {
        require(ast.isChecked) { "Mod guards require a checked CEL AST" }
        return Rewriter(ast, models).rewrite()
    }

    private class Rewriter(private val ast: CelAbstractSyntaxTree, private val models: ScoreModelAdapter) {
        private var nextId = ast.typeMap.keys.maxOrNull() ?: 0L

        fun rewrite(): CelAbstractSyntaxTree {
            visit(ast.expr) { expression ->
                nextId = maxOf(nextId, expression.id())
                when (expression.kind) {
                    Kind.STRUCT -> expression.struct().entries().forEach { nextId = maxOf(nextId, it.id()) }
                    Kind.MAP -> expression.map().entries().forEach { nextId = maxOf(nextId, it.id()) }
                    else -> Unit
                }
            }
            return CelAbstractSyntaxTree.newParsedAst(transform(ast.expr), ast.source)
        }

        private fun transform(expression: CelExpr, negated: Boolean = false): CelExpr {
            if (expression.kind == Kind.CALL) {
                val invocation = expression.call()
                val args = invocation.args()
                if (invocation.function() == "!_" && args.size == 1) {
                    return transform(args[0], !negated)
                }
                if (invocation.function() == "_&&_" || invocation.function() == "_||_") {
                    val function = if (!negated) invocation.function()
                    else if (invocation.function() == "_&&_") "_||_" else "_&&_"
                    return call(expression.id(), function, args.map { transform(it, negated) })
                }
                if (invocation.function() == "_?_:_" && args.size == 3) {
                    return call(
                        expression.id(), invocation.function(), listOf(
                            transform(args[0]), transform(args[1], negated), transform(args[2], negated),
                        )
                    )
                }
            }

            val ordered = expression.kind == Kind.CALL && expression.call().function() in comparisons
            val compareRanks = ordered && expression.call().args().any(::isRank)
            var result = mapChildren(expression) {
                val child = transform(it)
                if (compareRanks) rankValue(child) else child
            }
            if (negated) result = call(++nextId, "!_", listOf(result))
            if (ast.getType(expression.id()).orElse(null) != SimpleType.BOOL) return result

            val guards = mutableListOf<CelExpr>()
            collectGuards(expression, guards)
            if (ordered) collectTimeGuards(expression, guards)
            for (guard in guards.asReversed()) {
                result = call(++nextId, "_&&_", listOf(guard, result))
            }
            return result
        }

        private fun isRank(expression: CelExpr): Boolean {
            if (expression.kind != Kind.SELECT) return false
            val select = expression.select()
            return !select.testOnly() && models.isRankField(
                ast.getType(select.operand().id()).orElse(null),
                select.field()
            )
        }

        private fun rankValue(expression: CelExpr): CelExpr {
            if (expression.kind == Kind.CONSTANT && expression.constant().kind == CelConstant.Kind.STRING_VALUE) {
                val value = ScoreExpressionEngine.rankValue(expression.constant().stringValue())
                return CelExpr.ofConstant(expression.id(), CelConstant.ofValue(value))
            }
            return call(++nextId, "score_rank_value", listOf(expression))
        }

        private fun collectGuards(expression: CelExpr, guards: MutableList<CelExpr>) {
            if (expression.kind == Kind.COMPREHENSION) return
            if (expression.kind == Kind.CALL) {
                val invocation = expression.call()
                if (invocation.function() in setOf("_&&_", "_||_")) return
                if (invocation.function() == "_?_:_" && invocation.args().size == 3) {
                    val args = invocation.args()
                    val whenTrue = presence(args[1])
                    val whenFalse = presence(args[2])
                    if (whenTrue != null || whenFalse != null) {
                        guards.add(
                            call(
                                ++nextId, "_?_:_", listOf(
                                    copy(transform(args[0])),
                                    whenTrue ?: CelExpr.ofConstant(++nextId, CelConstant.ofValue(true)),
                                    whenFalse ?: CelExpr.ofConstant(++nextId, CelConstant.ofValue(true)),
                                )
                            )
                        )
                    }
                    return
                }
            }
            if (expression.kind == Kind.SELECT) {
                val select = expression.select()
                if (select.testOnly()) return
                if (ast.getType(select.operand().id()).orElse(null)?.name() == "com.now.nowbot.model.osu.LazerMod") {
                    guards.add(CelExpr.ofSelect(++nextId, copy(transform(select.operand())), select.field(), true))
                }
            }
            mapChildren(expression) {
                collectGuards(it, guards)
                it
            }
        }

        private fun collectTimeGuards(expression: CelExpr, guards: MutableList<CelExpr>) {
            if (expression.kind == Kind.COMPREHENSION) return
            if (expression.kind == Kind.CALL && expression.call().function() == "_?_:_") {
                val args = expression.call().args()
                fun branchPresence(branch: CelExpr): CelExpr {
                    val branchGuards = mutableListOf<CelExpr>()
                    collectTimeGuards(branch, branchGuards)
                    return branchGuards.reduceOrNull { left, right -> call(++nextId, "_&&_", listOf(left, right)) }
                        ?: CelExpr.ofConstant(++nextId, CelConstant.ofValue(true))
                }
                guards.add(
                    call(
                        ++nextId, "_?_:_", listOf(
                            copy(transform(args[0])), branchPresence(args[1]), branchPresence(args[2]),
                        )
                    )
                )
                return
            }
            if (expression.kind == Kind.SELECT && !expression.select().testOnly() &&
                ast.getType(expression.id()).orElse(null) == SimpleType.TIMESTAMP
            ) {
                val select = expression.select()
                guards.add(CelExpr.ofSelect(++nextId, copy(transform(select.operand())), select.field(), true))
            }
            mapChildren(expression) {
                collectTimeGuards(it, guards)
                it
            }
        }

        private fun presence(expression: CelExpr): CelExpr? {
            val guards = mutableListOf<CelExpr>()
            collectGuards(expression, guards)
            return guards.reduceOrNull { left, right -> call(++nextId, "_&&_", listOf(left, right)) }
        }

        private fun copy(expression: CelExpr): CelExpr =
            mapChildren(expression, { ++nextId }) { copy(it) }.toBuilder().setId(++nextId).build()

        private fun call(id: Long, function: String, args: List<CelExpr>): CelExpr =
            CelExpr.ofCall(id, function, ImmutableList.copyOf(args))

        private fun visit(expression: CelExpr, action: (CelExpr) -> Unit) {
            action(expression)
            mapChildren(expression) {
                visit(it, action)
                it
            }
        }
    }
}
