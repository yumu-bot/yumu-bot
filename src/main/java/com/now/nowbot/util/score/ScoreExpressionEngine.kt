package com.now.nowbot.util.score

import com.now.nowbot.entity.RankConverter
import com.now.nowbot.model.osu.LazerScore
import dev.cel.checker.CelStandardDeclarations
import dev.cel.common.*
import dev.cel.common.types.SimpleType
import dev.cel.compiler.CelCompilerFactory
import dev.cel.expr.CheckedExpr
import dev.cel.parser.CelMacro
import dev.cel.parser.CelStandardMacro
import dev.cel.runtime.CelFunctionBinding
import dev.cel.runtime.CelRuntime
import dev.cel.runtime.CelRuntimeFactory
import dev.cel.runtime.CelStandardFunctions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.*

object ScoreExpressionEngine {
    private val options: CelOptions = CelOptions.current().enableHeterogeneousNumericComparisons(true).build()

    fun fields(): List<ScoreModelAdapter.Field> = ScoreModelAdapter().fields()
    fun aliases(): Map<String, String> = ScoreModelAdapter().aliases()
    fun addAlias(name: String, target: String) = ScoreModelAdapter().addAlias(name, target)
    fun removeAlias(name: String): Boolean = ScoreModelAdapter().removeAlias(name)

    private val calendarUnits =
        mapOf("years" to ChronoUnit.YEARS, "months" to ChronoUnit.MONTHS, "days" to ChronoUnit.DAYS)

    internal fun rankValue(rank: String): Long =
        requireNotNull(RankConverter.rankToByteOrNull(rank)) { "Invalid score rank: $rank" }.toLong()

    fun compile(expression: String): Program = compile(expression, Clock.systemUTC())

    internal fun compile(expression: String, clock: Clock): Program {
        val models = ScoreModelAdapter()
        return createProgram(compileAst(expression, models), models, clock)
    }

    fun compileToBytes(expression: String): ByteArray = CelProtoAbstractSyntaxTree
        .fromCelAst(compileAst(expression, ScoreModelAdapter()))
        .toCheckedExpr()
        .toByteArray()

    fun restore(bytes: ByteArray): Program = restore(bytes, Clock.systemUTC())

    internal fun restore(bytes: ByteArray, clock: Clock): Program {
        val ast = CelProtoAbstractSyntaxTree.fromCheckedExpr(CheckedExpr.parseFrom(bytes)).ast
        require(ast.resultType == SimpleType.BOOL) { "Expression result must be Boolean" }
        return createProgram(ast, ScoreModelAdapter(), clock)
    }

    private fun compileAst(expression: String, models: ScoreModelAdapter): CelAbstractSyntaxTree {
        val compiler = CelCompilerFactory.standardCelCompilerBuilder()
            .setOptions(options)
            .setStandardMacros(CelStandardMacro.STANDARD_MACROS)
            .setStandardDeclarations(
                CelStandardDeclarations.newBuilder()
                    .excludeFunctions(CelStandardDeclarations.StandardFunction.DURATION).build()
            )
            .addMacros(
                CelMacro.newGlobalMacro("timestamp", 0) { factory, _, _ ->
                    Optional.of(factory.newGlobalCall("int", factory.newIdentifier("_score_now")))
                },
                CelMacro.newGlobalMacro("timestamp", 1) { factory, _, args ->
                    Optional.of(factory.newGlobalCall("score_unix_seconds", args))
                },
            )
            .addMacros(calendarUnits.keys.map { name ->
                CelMacro.newGlobalMacro(name, 1) { factory, _, args ->
                    Optional.of(factory.newGlobalCall("score_$name", factory.newIdentifier("_score_now"), args[0]))
                }
            })
            .addFunctionDeclarations(calendarUnits.keys.map { name ->
                CelFunctionDecl.newFunctionDeclaration(
                    "score_$name",
                    CelOverloadDecl.newGlobalOverload(
                        "score_$name",
                        SimpleType.TIMESTAMP,
                        SimpleType.TIMESTAMP,
                        SimpleType.INT
                    )
                )
            })
            .addFunctionDeclarations(
                CelFunctionDecl.newFunctionDeclaration(
                    "score_unix_seconds",
                    CelOverloadDecl.newGlobalOverload("score_seconds_time", SimpleType.INT, SimpleType.TIMESTAMP),
                    CelOverloadDecl.newGlobalOverload("score_seconds_string", SimpleType.INT, SimpleType.STRING),
                    CelOverloadDecl.newGlobalOverload("score_seconds_int", SimpleType.INT, SimpleType.INT),
                ),
                CelFunctionDecl.newFunctionDeclaration(
                    "score_rank_value",
                    CelOverloadDecl.newGlobalOverload("score_rank_value", SimpleType.INT, SimpleType.STRING),
                )
            )
            .setTypeProvider(models)
            .addVar("s", models.rootType("s"))
            .addVar("u", models.rootType("u"))
            .addVar("m", models.rootType("m"))
            .addVar("_score_now", SimpleType.TIMESTAMP)
            .setResultType(SimpleType.BOOL)
            .build()
        val parsed = compiler.parse(ScoreExpressionSyntax.normalize(expression)).ast
        val checked = compiler.check(ScoreExpressionSyntax.rewriteCalendar(parsed)).ast
        return compiler.check(ScoreModGuards.rewrite(checked, models)).ast
    }

    private fun createProgram(ast: CelAbstractSyntaxTree, models: ScoreModelAdapter, clock: Clock): Program {
        val runtime = CelRuntimeFactory.plannerRuntimeBuilder()
            .setOptions(options)
            .setTypeProvider(models)
            .setStandardFunctions(
                CelStandardFunctions.newBuilder()
                    .excludeFunctions(CelStandardFunctions.StandardFunction.DURATION).build()
            )
            .addFunctionBindings(calendarUnits.map { (name, unit) ->
                CelFunctionBinding.from("score_$name", Instant::class.java, Long::class.javaObjectType) { now, amount ->
                    now.atOffset(ZoneOffset.UTC).plus(amount, unit).toInstant()
                }
            })
            .addFunctionBindings(
                CelFunctionBinding.from("score_seconds_time", Instant::class.java) { it.epochSecond },
                CelFunctionBinding.from("score_seconds_string", String::class.java) { Instant.parse(it).epochSecond },
                CelFunctionBinding.from("score_seconds_int", Long::class.javaObjectType) { it },
                CelFunctionBinding.from("score_rank_value", String::class.java) { rankValue(it) },
            )
            .build()
        return Program(runtime.createProgram(ast), models, clock)
    }

    class Program internal constructor(
        private val program: CelRuntime.Program,
        private val models: ScoreModelAdapter,
        private val clock: Clock,
    ) {
        fun evaluate(s: LazerScore): Boolean = program.eval(
            mapOf(
                "s" to models.adaptRoot("s", s),
                "u" to models.adaptRoot("u", s.user),
                "m" to models.adaptRoot("m", s.beatmap),
                "_score_now" to clock.instant(),
            )
        ) as Boolean
    }
}
