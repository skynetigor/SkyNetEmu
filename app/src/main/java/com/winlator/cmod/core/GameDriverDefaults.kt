package com.winlator.cmod.core

import android.content.Context

/**
 * The graphics drivers a new Windows container or shortcut starts with, and what becomes of the old default.
 *
 * A game has two Vulkan drivers: the game's own Turnip (the `version` of `graphicsDriverConfig`) and the renderer's, which draws the game's
 * window (`rendererDriverId`). Both default to "auto": the catalog's pick for the device's GPU (`registry/renderer-drivers.json`, resolved at
 * launch by `RendererDriverCatalog`), the same choice the Linux bionic sessions make. A GPU without a Turnip build uses the phone's own driver.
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

    private fun isSystemDriver(context: Context): Boolean = GpuDriverType.forDevice(context) == GpuDriverType.SYSTEM

    /** What [migrated] decided for one container. */
    class Migration(val graphicsDriverConfig: String, val rendererDriverId: String)

    /**
     * The settings an app-created Windows container moves to when it still holds the old defaults: the bundled `turnip26.2.0` as the game's driver
     * (and, with it, the `system` renderer the same defaults wrote). Null when nothing changes: a Linux container, one the user made or has chosen
     * a driver for, or a GPU without a Turnip build.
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

    /** Applies [migrated] to every container of the app (a few small files; run off the main thread). */
    @JvmStatic
    fun migrate(context: Context) {
        val system = isSystemDriver(context)
        if (system) return
        val manager = com.winlator.cmod.container.ContainerManager(context)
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
