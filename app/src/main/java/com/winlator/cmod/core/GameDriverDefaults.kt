package com.winlator.cmod.core

import android.content.Context

/**
 * The graphics drivers a new Windows container or shortcut starts with, and what becomes of the old default.
 *
 * A game has two Vulkan drivers: the game's own Turnip (the `version` of `graphicsDriverConfig`) and the renderer's, which draws the game's
 * window (`rendererDriverId`). Both default to "auto": the catalog's pick for the device's GPU (`registry/renderer-drivers.json`, resolved at
 * launch by `RendererDriverCatalog`), the same choice the Linux bionic sessions make. A GPU the catalog has no driver for uses the phone's own.
 *
 * Before 2026-12-21 a new container wrote the fixed bundled build [DefaultVersion.WRAPPER_ADRENO] (`turnip26.2.0`, Mesa 26.2, packaged for
 * Adreno 6xx/7xx) for the game and `system` for the renderer, whatever the GPU was: BeamNG 0.41 ran at 12 FPS on an Adreno 840 with it and at 35
 * with a Mesa 26.3 build. [migrated] moves the containers the app created itself off it.
 */
object GameDriverDefaults {
    /** The driver value that means "the one the catalog maps to this device's GPU". */
    const val AUTO = "auto"
    private const val SYSTEM_RENDERER = "system"

    /** The game's driver (`version=` of the graphics driver config) of a new container or shortcut. */
    @JvmStatic
    fun gameDriver(systemDriver: Boolean): String = if (systemDriver) DefaultVersion.WRAPPER else AUTO

    /** The renderer's driver (`rendererDriverId`) of a new container. */
    @JvmStatic
    fun rendererDriver(systemDriver: Boolean): String = if (systemDriver) SYSTEM_RENDERER else AUTO

    @JvmStatic
    fun gameDriver(context: Context): String = gameDriver(isSystemDriver(context))

    @JvmStatic
    fun rendererDriver(context: Context): String = rendererDriver(isSystemDriver(context))

    private fun isSystemDriver(context: Context): Boolean = com.winlator.cmod.contents.RendererDriverCatalog.systemOnly(context)

    /** What [migrated] decided for one container. */
    class Migration(val graphicsDriverConfig: String, val rendererDriverId: String)

    /**
     * The settings an app-created Windows container moves to when it still holds the old defaults: the bundled `turnip26.2.0` as the game's driver
     * (and, with it, the `system` renderer the same defaults wrote). Null when nothing changes: a Linux container, one the user made or has chosen
     * a driver for, or a GPU with no driver but the phone's own.
     */
    @JvmStatic
    fun migrated(
        autoCreated: Boolean, linux: Boolean, systemDriver: Boolean, graphicsDriverConfig: String, rendererDriverId: String,
    ): Migration? {
        if (!autoCreated || linux || systemDriver) return null
        val items = graphicsDriverConfig.split(";").toMutableList()
        val at = items.indexOfFirst { it.startsWith("version=") }
        if (at < 0 || items[at].substring("version=".length) != DefaultVersion.WRAPPER_ADRENO) return null
        items[at] = "version=$AUTO"
        val renderer = if (rendererDriverId.isEmpty() || rendererDriverId == SYSTEM_RENDERER) AUTO else rendererDriverId
        return Migration(items.joinToString(";"), renderer)
    }

    private const val SYSTEM_MOVED = "system_driver_moved_to_auto"

    /**
     * [config] with "auto" in place of "System", or null when it names something else. For a GPU that got its first catalog driver (Xclipse, Mali): "System"
     * was the only driver there until then, so a stored one is no choice of the user's.
     */
    @JvmStatic
    fun systemToAuto(config: String): String? {
        val items = config.split(";").toMutableList()
        val at = items.indexOfFirst { it.equals("version=${DefaultVersion.WRAPPER}", ignoreCase = true) }
        if (at < 0) return null
        items[at] = "version=$AUTO"
        return items.joinToString(";")
    }

    /** Applies [systemToAuto] to every container and shortcut, once: a "System" stored after that is the user's choice. */
    private fun moveSystemToAuto(context: Context, manager: com.winlator.cmod.container.ContainerManager) {
        val preferences = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        if (preferences.getBoolean(SYSTEM_MOVED, false)) return
        for (shortcut in manager.loadShortcuts()) {
            shortcut.putExtra("graphicsDriverConfig", systemToAuto(shortcut.getExtra("graphicsDriverConfig")) ?: continue)
            shortcut.saveData()
        }
        for (container in manager.containers) {
            container.graphicsDriverConfig = systemToAuto(container.graphicsDriverConfig) ?: continue
            container.saveData()
        }
        preferences.edit().putBoolean(SYSTEM_MOVED, true).apply()
        android.util.Log.i("GameDriverDefaults", "Game driver System -> auto: the catalog has a driver for this GPU")
    }

    /** Applies [migrated] to every container of the app (a few small files; run off the main thread). */
    @JvmStatic
    fun migrate(context: Context) {
        val system = isSystemDriver(context)
        if (system) return
        val manager = com.winlator.cmod.container.ContainerManager(context)
        if (com.winlator.cmod.contents.RendererDriverCatalog.otherGpuEntry(context) != null) moveSystemToAuto(context, manager)
        for (container in manager.containers) {
            val result = migrated(
                container.getExtra(com.winlator.cmod.container.EnvironmentProvider.EXTRA_AUTO_CREATED) == "1", container.isLinux, system,
                container.graphicsDriverConfig, container.rendererDriverId,
            ) ?: continue
            container.graphicsDriverConfig = result.graphicsDriverConfig
            container.rendererDriverId = result.rendererDriverId
            container.saveData()
            android.util.Log.i("GameDriverDefaults", "Container ${container.id}: game and renderer driver ${DefaultVersion.WRAPPER_ADRENO}/system -> auto")
        }
    }
}
