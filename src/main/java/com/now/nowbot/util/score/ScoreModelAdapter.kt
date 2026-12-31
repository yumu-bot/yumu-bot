package com.now.nowbot.util.score

import com.google.common.collect.ImmutableCollection
import com.google.common.collect.ImmutableList
import com.google.common.collect.ImmutableSet
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.*
import dev.cel.common.types.*
import dev.cel.common.values.NullValue
import dev.cel.common.values.StructValue
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KType
import kotlin.reflect.KVisibility
import kotlin.reflect.full.memberProperties

class ScoreModelAdapter : CelTypeProvider {
    data class Field(
        val name: String,
        val type: String,
        val nullable: Boolean,
        val aliasOf: String? = null,
        val availableOn: Set<String> = emptySet(),
    ) {
        override fun toString(): String = buildString {
            append("$name: $type")
            if (nullable) append("?")
            aliasOf?.let { append(" (alias of $it)") }
            if (availableOn.isNotEmpty()) {
                append(" [${availableOn.sorted().joinToString(", ")}]")
            }
        }
    }

    private data class Property(val name: String, val type: CelType, val nullable: Boolean, val read: (Any) -> Any?)
    private data class Schema(val properties: Map<String, Property>, val type: StructType)

    private val modProperties = subclasses(LazerMod::class).associateWith { properties(it, false) }
    private val modFields = modProperties.values.flatMap { it.entries }.groupBy({ it.key }, { it.value })
    private val modType = StructType.create(LazerMod::class.java.name, ImmutableSet.copyOf(modFields.keys)) { name ->
        Optional.ofNullable(
            modFields[name]?.map { it.type }?.distinct()?.singleOrNull()
                ?: if (name in modFields) SimpleType.DYN else null
        )
    }
    private val aliasSnapshot = synchronized(alias) { alias.mapValues { it.value.toMap() } }
    private val schemas = roots.mapValues { (_, model) ->
        val direct = properties(model, true)
        val fields = direct.toMutableMap()
        val aliases = aliasSnapshot[model].orEmpty()
        require(aliases.values.distinct().size == aliases.size) { "Duplicate alias for ${model.simpleName}" }
        aliases.forEach { (target, name) ->
            validateName(name)
            require(name !in direct && model.memberProperties.none { it.name == name }) {
                "Alias shadows a direct property: $name"
            }
            fields[name] = requireNotNull(direct[target]) { "Alias target is not an exposed direct property: $target" }
        }
        Schema(fields, StructType.create(model.java.name, ImmutableSet.copyOf(fields.keys)) { name ->
            Optional.ofNullable(fields[name]?.type)
        })
    }

    override fun types(): ImmutableCollection<CelType> = ImmutableList.copyOf(schemas.values.map { it.type } + modType)
    override fun findType(typeName: String): Optional<CelType> =
        Optional.ofNullable(types().firstOrNull { it.name() == typeName })

    internal fun rootType(name: String): CelType = schemas.getValue(name).type

    internal fun isRankField(owner: CelType?, field: String): Boolean {
        val score = schemas.getValue("s")
        if (owner?.name() != score.type.name()) return false
        val name = score.properties[field]?.name
        return name == "rank" || name == "lazerRank"
    }

    fun fields(): List<Field> = schemas.flatMap { (root, schema) ->
        schema.properties.map { (name, property) ->
            Field(
                "$root.$name", render(property.type), property.nullable,
                property.name.takeIf { it != name }?.let { "$root.$it" })
        }
    }.plus(modFields.map { (name, candidates) ->
        Field(
            "s.mods[].$name",
            render(modType.findField(name).get().type()),
            candidates.any { it.nullable },
            availableOn = modProperties.filterValues { name in it }.keys.map { it.java.name }.toSet()
        )
    }).sortedBy { it.name }

    fun aliases(): Map<String, String> = schemas.flatMap { (root, schema) ->
        schema.properties.filter { (name, property) -> name != property.name }
            .map { (name, property) -> "$root.$name" to "$root.${property.name}" }
    }.toMap()

    fun addAlias(name: String, target: String) {
        val (root, field) = path(name)
        val (targetRoot, targetField) = path(target)
        require(root == targetRoot) { "Alias and target must use the same root" }
        val schema = schemas.getValue(root)
        require(field !in schema.properties && roots.getValue(root).memberProperties.none { it.name == field }) {
            "Property or alias already exists: $name"
        }
        val property = schema.properties[targetField]
        require(property != null && property.name == targetField) { "Target must be an exposed direct property: $target" }
        synchronized(alias) {
            val entries = alias.getOrPut(roots.getValue(root)) { mutableMapOf() }
            require(field !in entries.values) { "Alias already exists: $name" }
            require(targetField !in entries) { "Target already has an alias; remove it first: $target" }
            entries[targetField] = field
        }
    }

    fun removeAlias(name: String): Boolean {
        val (root, field) = path(name)
        return synchronized(alias) {
            val entries = alias[roots.getValue(root)] ?: return@synchronized false
            val target = entries.entries.firstOrNull { it.value == field }?.key ?: return@synchronized false
            entries.remove(target)
            true
        }
    }

    internal fun adaptRoot(root: String, model: Any): Any =
        ModelValue(model, schemas.getValue(root).properties, schemas.getValue(root).type)

    private fun properties(model: KClass<*>, allowMods: Boolean): Map<String, Property> = buildMap {
        for (property in model.memberProperties) {
            if (property.visibility != KVisibility.PUBLIC || property.getter.visibility != KVisibility.PUBLIC) continue
            val type = supportedType(property.returnType, allowMods) ?: continue
            @Suppress("UNCHECKED_CAST")
            val getter = property as KProperty1<Any, *>
            put(getter.name, Property(getter.name, type, getter.returnType.isMarkedNullable, getter))
        }
        if (model == LazerScore::class) addStatistics()
    }

    private fun MutableMap<String, Property>.addStatistics() {
        for ((name, stat) in properties(LazerStatistics::class, false)) {
            put(name, stat.copy(read = { stat.read((it as LazerScore).statistics) }))
            val maximum = "max${name.replaceFirstChar(Char::uppercaseChar)}"
            put(maximum, stat.copy(name = maximum, read = { stat.read((it as LazerScore).maximumStatistics) }))
        }

        fun count(name: String, read: (LazerScore) -> Int) {
            put(name, Property(name, SimpleType.INT, false) { read(it as LazerScore) })
        }
        count("count50") {
            when (it.mode) {
                OsuMode.CATCH -> it.statistics.smallTickHit
                OsuMode.TAIKO -> 0
                else -> it.statistics.meh
            }
        }
        count("count100") { if (it.mode == OsuMode.CATCH) it.statistics.largeTickHit else it.statistics.ok }
        count("count200") { it.statistics.good }
        count("count300") { it.statistics.great }
        count("count320") { it.statistics.perfect }
    }

    private fun scalarType(model: KClass<*>?): CelType? = when {
        model == Boolean::class -> SimpleType.BOOL
        model in integerTypes -> SimpleType.INT
        model in decimalTypes -> SimpleType.DOUBLE
        model == String::class || model == Char::class || model == UUID::class || model?.java?.isEnum == true -> SimpleType.STRING
        model in timestampTypes || (model != null && Date::class.java.isAssignableFrom(model.java)) -> SimpleType.TIMESTAMP
        model == Duration::class -> SimpleType.DURATION
        model == ByteArray::class -> SimpleType.BYTES
        else -> null
    }

    private fun supportedType(type: KType, allowMods: Boolean): CelType? {
        val model = type.classifier as? KClass<*> ?: return null
        scalarType(model)?.let { return it }
        if (allowMods && model == LazerMod::class) return modType
        if (Map::class.java.isAssignableFrom(model.java)) {
            val key = scalarType(type.arguments.getOrNull(0)?.type?.classifier as? KClass<*>) ?: return null
            if (key !in setOf(SimpleType.STRING, SimpleType.INT, SimpleType.BOOL)) return null
            val value = scalarType(type.arguments.getOrNull(1)?.type?.classifier as? KClass<*>) ?: return null
            return MapType.create(key, value)
        }
        if (Iterable::class.java.isAssignableFrom(model.java) || model.java.isArray) {
            val element =
                type.arguments.firstOrNull()?.type?.classifier as? KClass<*> ?: model.java.componentType?.kotlin
            val value = scalarType(element) ?: if (allowMods && element == LazerMod::class) modType else return null
            return ListType.create(value)
        }
        return null
    }

    private fun adapt(value: Any?): Any = when (value) {
        null -> NullValue.NULL_VALUE
        is Byte, is Short, is Int, is Long -> (value as Number).toLong()
        is BigInteger -> value.longValueExact()
        is Float, is Double, is BigDecimal -> (value as Number).toDouble()
        is Boolean, is String, is ByteArray, is Instant, is Duration -> value
        is Char, is UUID -> value.toString()
        is Enum<*> -> value.name
        is OffsetDateTime -> value.toInstant()
        is ZonedDateTime -> value.toInstant()
        is Date -> value.toInstant()
        is LazerMod -> ModelValue(value, modProperties.getValue(value::class), modType)
        is Map<*, *> -> value.entries.associate { (key, item) ->
            requireNotNull(key) { "CEL map keys cannot be null" }
            adapt(key) to adapt(item)
        }

        is Iterable<*> -> value.map(::adapt)
        else -> {
            require(value.javaClass.isArray) { "Nested model values are not exposed: ${value.javaClass.name}" }
            (0 until java.lang.reflect.Array.getLength(value)).map { adapt(java.lang.reflect.Array.get(value, it)) }
        }
    }

    private inner class ModelValue(
        private val model: Any,
        private val properties: Map<String, Property>,
        private val type: CelType,
    ) : StructValue<String, Any>() {
        // Preserve field selection when CEL unwraps collection elements.
        override fun value(): Any = this
        override fun celType(): CelType = type
        override fun isZeroValue(): Boolean = false
        override fun equals(other: Any?): Boolean = other is ModelValue && model == other.model
        override fun hashCode(): Int = model.hashCode()
        override fun select(field: String): Any =
            adapt(requireNotNull(properties[field]) { "Unavailable property: $field" }.read(model))

        override fun find(field: String): Optional<Any> =
            Optional.ofNullable(properties[field]?.read?.invoke(model)?.let(::adapt))
    }

    companion object {
        val alias: MutableMap<KClass<*>, MutableMap<String, String>> = mutableMapOf(
            LazerScore::class to mutableMapOf(
                "accuracy" to "acc",
                "endedTime" to "time",
                "totalCombo" to "combo",
                "totalHit" to "tth",
                "miss" to "countMiss",
                "count50" to "n50",
                "count100" to "n100",
                "count200" to "n200",
                "count300" to "n300",
                "count320" to "n320",
            ),
            Beatmap::class to mutableMapOf("starRating" to "star"),
            MicroUser::class to mutableMapOf("username" to "name"),
        )
        private val roots = mapOf("s" to LazerScore::class, "u" to MicroUser::class, "m" to Beatmap::class)
        private val integerTypes = setOf(Byte::class, Short::class, Int::class, Long::class, BigInteger::class)
        private val decimalTypes = setOf(Float::class, Double::class, BigDecimal::class)
        private val timestampTypes = setOf(Instant::class, OffsetDateTime::class, ZonedDateTime::class)
        private val keywords = setOf(
            "true",
            "false",
            "null",
            "in",
            "if",
            "else",
            "as",
            "break",
            "const",
            "continue",
            "for",
            "function",
            "import",
            "let",
            "loop",
            "package",
            "namespace",
            "return",
            "var",
            "void",
            "while"
        )

        private fun validateName(name: String) {
            require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && name !in keywords) { "Invalid alias: $name" }
        }

        private fun path(path: String): Pair<String, String> {
            val parts = path.split('.')
            require(parts.size == 2 && parts[0] in roots) { "Expected a direct field path such as s.acc: $path" }
            validateName(parts[1])
            return parts[0] to parts[1]
        }

        private fun subclasses(model: KClass<*>): List<KClass<*>> =
            listOf(model) + model.sealedSubclasses.flatMap(::subclasses)

        private fun render(type: CelType): String = type.name() + type.parameters().takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "<", postfix = ">") { render(it) }.orEmpty()
    }
}
