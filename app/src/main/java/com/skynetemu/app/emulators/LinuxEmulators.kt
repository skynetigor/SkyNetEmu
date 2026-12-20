package com.skynetemu.app.emulators

import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.EmulatorKind
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.SchemaVersion
import com.skynetemu.core.api.Requirement
import com.skynetemu.core.api.SettingKey
import com.skynetemu.core.api.SettingScope
import com.skynetemu.core.api.SettingsSchema
import com.skynetemu.core.api.emulators.EmulatorDeclaration
import com.skynetemu.core.api.emulators.EmulatorIntegration
import com.skynetemu.core.api.emulators.EmulatorPlugin
import com.skynetemu.core.api.emulators.GraphicsDriverPlugin
import com.skynetemu.core.api.emulators.GuestIsa
import com.skynetemu.core.api.routing.EmulatorId
import com.winlator.cmod.linux.LinuxEmulator

private val NO_EXTENSIONS: List<Extension> = emptyList()
private val EDITOR_SCOPES = setOf(SettingScope.CONTAINER, SettingScope.SHORTCUT)

/**
 * Box64, the x86-64 emulator. Persisted choices keep their names: the preset under `linuxEmulatorPreset`, the installed build id
 * under `linuxEmulatorId`. Text settings, because presets and build ids are open sets (custom presets, builds from the catalog).
 */
object Box64Emulator : EmulatorPlugin {
    override val id = PluginId("box64")
    override val emulatorId: EmulatorId = ProgramRoutes.BOX64
    override val emulatorKind = EmulatorKind.BOX64
    override val guestIsas = setOf(GuestIsa.X86_64)

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.text(id, "preset", "", "The performance preset; empty uses the default", EDITOR_SCOPES),
            SettingKey.text(id, "build", "", "The installed Box64 build; empty uses the newest", EDITOR_SCOPES),
        )
    )
    override val legacyExtras = mapOf(
        "preset" to LinuxEmulator.EXTRA_PRESET,
        "build" to LinuxEmulator.EXTRA_ID,
    )

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/** FEX, the x86 and x86-64 emulator. It runs programs in its own root filesystem and can use GPU thunks. */
object FexEmulator : EmulatorPlugin {
    override val id = PluginId("fex")
    override val emulatorId: EmulatorId = ProgramRoutes.FEX
    override val emulatorKind = EmulatorKind.FEX
    override val guestIsas = setOf(GuestIsa.X86, GuestIsa.X86_64)

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.text(id, "preset", "", "The FEX performance preset; empty uses the default", EDITOR_SCOPES),
            SettingKey.text(id, "build", "", "The installed FEX build; empty uses the newest", EDITOR_SCOPES),
            SettingKey.text(id, "rootfs", "", "The root filesystem FEX runs programs in", EDITOR_SCOPES),
            SettingKey.bool(id, "thunks", false, "Use FEX's GPU thunks", EDITOR_SCOPES),
        )
    )
    override val legacyExtras = mapOf(
        "preset" to LinuxEmulator.EXTRA_FEX_PRESET,
        "build" to LinuxEmulator.EXTRA_ID,
        "rootfs" to LinuxEmulator.EXTRA_ROOTFS,
        "thunks" to LinuxEmulator.EXTRA_FEX_THUNKS,
    )

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/**
 * Venus: the program loads Mesa's Venus driver from its root filesystem, which sends the Vulkan calls over a socket to a server the app runs
 * on the phone's own driver (see `Cross86Venus` and `LinuxVenus`). Declared as a plugin of its own so another emulator can use it later.
 */
object VenusGraphicsDriver : GraphicsDriverPlugin {
    val VENUS = Requirement("venus")

    override val id = PluginId("venus")
    override val provides = setOf(VENUS)
    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/**
 * Cross86, an x86-64 translator that runs the program inside its own loader process (no server, no configuration file). Needs a root
 * filesystem with Mesa's Venus driver. The persisted extras are the ones the other emulators use for the build and the root filesystem.
 */
object Cross86Emulator : EmulatorPlugin {
    override val id = PluginId("cross86")
    override val emulatorId: EmulatorId = ProgramRoutes.CROSS86
    override val emulatorKind = EmulatorKind.CROSS86
    override val guestIsas = setOf(GuestIsa.X86_64)
    override val requires = setOf(VenusGraphicsDriver.VENUS)

    override val settings = SettingsSchema(
        id, SchemaVersion.V1, listOf(
            SettingKey.text(id, "preset", "", "The Cross86 preset (performance, compat or strict); empty uses the loader's default", EDITOR_SCOPES),
            SettingKey.text(id, "build", "", "The installed Cross86 build; empty uses the only one installed", EDITOR_SCOPES),
            SettingKey.text(id, "rootfs", "", "The root filesystem the program runs in", EDITOR_SCOPES),
        )
    )
    override val legacyExtras = mapOf(
        "preset" to LinuxEmulator.EXTRA_CROSS86_PRESET,
        "build" to LinuxEmulator.EXTRA_ID,
        "rootfs" to LinuxEmulator.EXTRA_ROOTFS,
    )

    override fun extensions(): List<Extension> = NO_EXTENSIONS
}

/** The launch code still lives in the session classes; these integrations only record that the path offers the emulator. */
object LegacyEmulatorIntegration : EmulatorIntegration<EmulatorPlugin>

/** The emulators of the Linux path, in the order the editors offer them. */
object LinuxEmulators {
    val declarations: List<EmulatorDeclaration> = listOf(
        EmulatorDeclaration(FexEmulator, LegacyEmulatorIntegration),
        EmulatorDeclaration(Box64Emulator, LegacyEmulatorIntegration),
        EmulatorDeclaration(Cross86Emulator, LegacyEmulatorIntegration),
    )

    /** The ways the Linux path gets a program's Vulkan calls to the phone's driver, for the emulators that need one. */
    val graphicsDrivers: List<GraphicsDriverPlugin> = listOf(VenusGraphicsDriver)
}

/** The one emulator registry of the app: every path's declarations, checked together at construction. */
object AppEmulators {
    @JvmField
    val registry = com.skynetemu.core.emulators.EmulatorRegistry(mapOf(ProgramRoutes.LINUX to LinuxEmulators.declarations))
}
