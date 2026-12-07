package com.skynetemu.core.api

/** Where a setting value is stored. Declared from the weakest to the strongest; see [SettingsResolver.PRECEDENCE]. */
enum class SettingScope { GLOBAL, CONTAINER, GAME_DEFAULTS, SHORTCUT }

/** When a changed value takes effect. Declared per key. */
enum class Applies { LIVE, NEXT_LAUNCH, RESTART_REQUIRED }

/**
 * The type of a setting: how a value is written as text, read back, and checked. Values are stored as text so one
 * storage format serves every plugin; an unreadable or out of range stored value is never used (see [SettingsResolver]).
 */
sealed interface SettingType<T> {
    fun encode(value: T): String

    /** The value for [text], or null when the text is not a value of this type. Range checks are in [validate]. */
    fun decode(text: String): T?

    /** Null when [value] is acceptable, otherwise the reason. */
    fun validate(value: T): String?

    object BoolType : SettingType<Boolean> {
        override fun encode(value: Boolean) = value.toString()
        override fun decode(text: String): Boolean? = when (text) {
            "true" -> true
            "false" -> false
            else -> null
        }
        override fun validate(value: Boolean): String? = null
    }

    data class IntType(val min: Int = Int.MIN_VALUE, val max: Int = Int.MAX_VALUE) : SettingType<Int> {
        init {
            require(min <= max) { "empty range $min..$max" }
        }
        override fun encode(value: Int) = value.toString()
        override fun decode(text: String): Int? = text.toIntOrNull()
        override fun validate(value: Int): String? =
            if (value in min..max) null else "$value is outside $min..$max"
    }

    data class DecimalType(val min: Double = -Double.MAX_VALUE, val max: Double = Double.MAX_VALUE) : SettingType<Double> {
        init {
            require(min <= max) { "empty range $min..$max" }
        }
        override fun encode(value: Double) = value.toString()
        override fun decode(text: String): Double? = text.toDoubleOrNull()?.takeIf { it.isFinite() }
        override fun validate(value: Double): String? =
            if (value.isFinite() && value in min..max) null else "$value is outside $min..$max"
    }

    data class TextType(val maxLength: Int = 4096) : SettingType<String> {
        override fun encode(value: String) = value
        override fun decode(text: String): String = text
        override fun validate(value: String): String? =
            if (value.length <= maxLength) null else "longer than $maxLength characters"
    }

    /**
     * An enum stored by constant name. The names are persisted ids: renaming a constant changes the stored format.
     */
    data class EnumType<E : Enum<E>>(val entries: List<E>) : SettingType<E> {
        init {
            require(entries.isNotEmpty()) { "an enum setting needs at least one entry" }
        }
        override fun encode(value: E) = value.name
        override fun decode(text: String): E? = entries.firstOrNull { it.name == text }
        override fun validate(value: E): String? =
            if (value in entries) null else "${value.name} is not one of ${entries.map { it.name }}"
    }
}

/**
 * A typed setting of one plugin. Replaces free-form string extras: the key carries its type, default, help text,
 * the scopes it may be stored in, and when a change applies. Two keys are equal when their [id] is equal.
 */
class SettingKey<T>(
    val plugin: PluginId,
    val name: String,
    val type: SettingType<T>,
    val default: T,
    val help: String = "",
    val scopes: Set<SettingScope> = SettingScope.entries.toSet(),
    val applies: Applies = Applies.NEXT_LAUNCH,
) {
    init {
        require(NAME.matches(name)) { "invalid setting name '$name': must match ${NAME.pattern}" }
        require(scopes.isNotEmpty()) { "setting $plugin.$name must be storable in at least one scope" }
        val problem = type.validate(default)
        require(problem == null) { "default of $plugin.$name is invalid: $problem" }
    }

    /** The stable persisted id, `plugin.name`. Plugin ids contain no dot, so it is unambiguous. */
    val id: String get() = "${plugin.value}.$name"

    override fun equals(other: Any?): Boolean = other is SettingKey<*> && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = "SettingKey($id)"

    companion object {
        private val NAME = Regex("[a-z][a-z0-9-]*")

        fun bool(
            plugin: PluginId, name: String, default: Boolean, help: String = "",
            scopes: Set<SettingScope> = SettingScope.entries.toSet(), applies: Applies = Applies.NEXT_LAUNCH,
        ) = SettingKey(plugin, name, SettingType.BoolType, default, help, scopes, applies)

        fun int(
            plugin: PluginId, name: String, default: Int, range: IntRange, help: String = "",
            scopes: Set<SettingScope> = SettingScope.entries.toSet(), applies: Applies = Applies.NEXT_LAUNCH,
        ) = SettingKey(plugin, name, SettingType.IntType(range.first, range.last), default, help, scopes, applies)

        fun decimal(
            plugin: PluginId, name: String, default: Double, range: ClosedFloatingPointRange<Double>, help: String = "",
            scopes: Set<SettingScope> = SettingScope.entries.toSet(), applies: Applies = Applies.NEXT_LAUNCH,
        ) = SettingKey(plugin, name, SettingType.DecimalType(range.start, range.endInclusive), default, help, scopes, applies)

        fun text(
            plugin: PluginId, name: String, default: String, help: String = "",
            scopes: Set<SettingScope> = SettingScope.entries.toSet(), applies: Applies = Applies.NEXT_LAUNCH,
        ) = SettingKey(plugin, name, SettingType.TextType(), default, help, scopes, applies)

        inline fun <reified E : Enum<E>> enum(
            plugin: PluginId, name: String, default: E, help: String = "",
            scopes: Set<SettingScope> = SettingScope.entries.toSet(), applies: Applies = Applies.NEXT_LAUNCH,
        ) = SettingKey(plugin, name, SettingType.EnumType(enumValues<E>().toList()), default, help, scopes, applies)
    }
}

/**
 * All settings of one plugin at a schema version. The version starts at [SchemaVersion.V1]; a change that alters the
 * meaning of stored values raises it (there are no legacy keys: the 0.3 formats start at v1).
 */
class SettingsSchema(
    val plugin: PluginId,
    val version: Int,
    keys: List<SettingKey<*>>,
) {
    val keys: List<SettingKey<*>> = keys.toList()

    init {
        require(version >= SchemaVersion.V1) { "schema version must be at least ${SchemaVersion.V1}" }
        val seen = HashSet<String>()
        for (key in this.keys) {
            require(key.plugin == plugin) { "key ${key.id} does not belong to plugin $plugin" }
            require(seen.add(key.id)) { "duplicate key ${key.id}" }
        }
    }

    fun find(id: String): SettingKey<*>? = keys.firstOrNull { it.id == id }
}

/** Read access to resolved settings. */
interface SettingsView {
    operator fun <T> get(key: SettingKey<T>): T
}

/** The raw stored values of one scope, by [SettingKey.id], in the text form of [SettingType.encode]. */
data class SettingsLayer(val scope: SettingScope, val values: Map<String, String>)

/** A resolved value: where it came from ([origin] is null for the key's default) and which scopes held unusable values. */
data class Resolved<T>(val value: T, val origin: SettingScope?, val rejected: List<SettingScope> = emptyList())

/**
 * Resolves a key against the stored layers. Precedence, strongest first: shortcut, game defaults, container, global
 * ([PRECEDENCE]); then the key's default. A layer is consulted only when the key lists its scope. A stored value that
 * cannot be read or fails [SettingType.validate] is skipped (reported in [Resolved.rejected]) and the next layer decides.
 */
class SettingsResolver(layers: Collection<SettingsLayer>) : SettingsView {
    private val byScope: Map<SettingScope, SettingsLayer>

    init {
        val map = HashMap<SettingScope, SettingsLayer>()
        for (layer in layers) require(map.put(layer.scope, layer) == null) { "two layers for ${layer.scope}" }
        byScope = map
    }

    fun <T> resolve(key: SettingKey<T>): Resolved<T> {
        val rejected = ArrayList<SettingScope>()
        for (scope in PRECEDENCE) {
            if (scope !in key.scopes) continue
            val text = byScope[scope]?.values?.get(key.id) ?: continue
            val value = key.type.decode(text)
            if (value != null && key.type.validate(value) == null) return Resolved(value, scope, rejected)
            rejected += scope
        }
        return Resolved(key.default, null, rejected)
    }

    override fun <T> get(key: SettingKey<T>): T = resolve(key).value

    companion object {
        /** Strongest first: shortcut over game defaults over container over global. */
        val PRECEDENCE: List<SettingScope> =
            listOf(SettingScope.SHORTCUT, SettingScope.GAME_DEFAULTS, SettingScope.CONTAINER, SettingScope.GLOBAL)
    }
}
