package com.skynetemu.core.api

/** Stable persisted id of a plugin (decision D4: strings). No dot: [SettingKey.id] joins plugin and key with one. */
@JvmInline
value class PluginId(val value: String) : Comparable<PluginId> {
    init {
        require(IdSyntax.isValid(value)) { "invalid plugin id '$value': ${IdSyntax.RULE}" }
    }

    override fun compareTo(other: PluginId): Int = value.compareTo(other.value)
    override fun toString(): String = value
}

/** What a plugin is. A closed list: a new kind is a plan change. */
enum class PluginKind { FEATURE, UPSCALER, INPUT, EMULATOR, GRAPHICS_DRIVER, AUDIO_BACKEND, DISPLAY_SERVER }

/** A capability a plugin needs from the path that uses it (for example motion vectors). Open set of names. */
@JvmInline
value class Requirement(val name: String) {
    init {
        require(IdSyntax.isValid(name)) { "invalid requirement '$name': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = name

    companion object {
        val MOTION_VECTORS = Requirement("motion-vectors")
        val DEPTH = Requirement("depth")
    }
}

/**
 * The one contract every plugin kind shares (6c of the plan). A plugin declares everything it contributes in
 * [extensions]; a path decides which installed plugins are active. Plugins are compile-time modules wired through DI
 * multibindings, never loaded code (decision D18).
 */
interface Plugin {
    val id: PluginId
    val kind: PluginKind
    val dependsOn: Set<PluginId> get() = emptySet()
    val conflictsWith: Set<PluginId> get() = emptySet()
    val requires: Set<Requirement> get() = emptySet()
    fun extensions(): List<Extension>
}

/** Where a settings section is shown. */
enum class Placement { SHORTCUT, CONTAINER, GAME_DEFAULTS, SIDEBAR, GLOBAL }

/** Where an action (menu entry) is shown. Provisional list, extended with the screens of phase 6. */
enum class ActionPlacement { LIBRARY_CARD_MENU, SIDEBAR_MENU, SHORTCUT_EDITOR, CONTAINER_EDITOR }

/**
 * The closed, ordered list of groups a settings section is put in (decision D21: a plugin picks a group and cannot add
 * one). Provisional names until the design system of phase 1 fixes the taxonomy.
 */
enum class SectionGroup { GENERAL, GRAPHICS, PERFORMANCE, INPUT, AUDIO, ADVANCED }

/** What a [Condition] can look at. */
interface ConditionContext {
    /** The platform of the route, when there is one. */
    val platform: PlatformKey?

    /** Capability names the current path and game offer. */
    val capabilities: Set<String>

    /** The resolved settings, to condition on another setting. */
    val settings: SettingsView
}

/** A typed predicate: when a section or an action is visible. Pure and cheap; evaluated by the UI and by tests. */
fun interface Condition {
    fun test(context: ConditionContext): Boolean

    infix fun and(other: Condition): Condition = Condition { test(it) && other.test(it) }
    infix fun or(other: Condition): Condition = Condition { test(it) || other.test(it) }
    operator fun not(): Condition = Condition { !test(it) }

    companion object {
        val ALWAYS = Condition { true }

        fun hasCapability(name: String) = Condition { name in it.capabilities }

        fun onPlatform(key: PlatformKey) = Condition { it.platform == key }

        fun <T> settingIs(key: SettingKey<T>, value: T) = Condition { it.settings[key] == value }
    }
}

/**
 * One contribution of a plugin. A closed first set (decision D16); an addition is a plan change. Handlers are small
 * interfaces defined below; their real shapes arrive with the phases that execute them.
 */
sealed interface Extension {
    /** A group of typed options shown at the [placements]; the UI is generated from [schema]. */
    data class SettingsSection(
        val placements: Set<Placement>,
        val schema: SettingsSchema,
        val group: SectionGroup,
        val order: Int,
        val visibleWhen: Condition? = null,
        val custom: UiContribution? = null,
    ) : Extension {
        init {
            require(placements.isNotEmpty()) { "a settings section needs at least one placement" }
        }
    }

    /** A step run by the launch pipeline in [phase], within a phase by [order] then plugin id. */
    data class LaunchContribution(
        val phase: LaunchPhase,
        val order: Int,
        val step: LaunchStep,
        val critical: Boolean,
    ) : Extension

    data class SessionHook(val on: SessionEvent, val handler: SessionHandler) : Extension

    data class Validation(val check: PreflightCheck) : Extension

    data class Diagnostics(val probe: DiagnosticsProbe) : Extension

    data class NativeAssets(val set: NativeAssetSet) : Extension

    data class Action(
        val id: String,
        val label: String,
        val placements: Set<ActionPlacement>,
        val order: Int,
        val visibleWhen: Condition?,
        val handler: ActionHandler,
    ) : Extension

    data class Location(val name: String, val of: LocationRef, val label: String) : Extension

    data class SetupStep(val phase: SetupPhase, val step: SetupAction) : Extension
}
