package com.skynetemu.app.platform

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.core.GpuDriverType
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.linux.LinuxDriverManager
import com.winlator.cmod.linux.LinuxEmulator
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.linux.SharedLinuxContainers
import com.winlator.cmod.steam.SteamContainer
import org.json.JSONException
import org.json.JSONObject

/**
 * The managed Steam container: finding, marking and creating it (moved from `SteamContainer`, `SharedLinuxContainers.find` and the
 * import filter, behaviour unchanged). Its defaults and the download plan stay in `SteamContainer` until the `:steam` module move.
 */
class SteamContainerService(private val shortcuts: SteamShortcuts = SteamShortcutService()) : SteamContainers {
    override fun isManaged(container: Container?): Boolean = container != null && container.isLinux && !SharedLinuxContainers.isUserDesktop(container)

    override fun find(manager: ContainerManager): Container? {
        var first: Container? = null
        for (c in manager.containers) {
            if (!c.isLinux || SharedLinuxContainers.isUserDesktop(c)) continue
            if (MANAGED_STEAM == c.getExtra(EXTRA_MANAGED)) return c
            if (first == null || c.id < first.id) first = c
        }
        return first
    }

    override fun mark(container: Container) {
        container.putExtra(EXTRA_MANAGED, MANAGED_STEAM)
    }

    override fun stripSteamKeys(extra: JSONObject) {
        extra.remove(EXTRA_MANAGED)
        extra.remove("linuxSteam")
        extra.remove("linuxSteamBigPicture")
    }

    override fun ensure(context: Context, manager: ContainerManager): Container? {
        synchronized(ContainerManager.LINUX_LOCK) {
            var steam = find(manager)
            if (steam == null) {
                val defaults = SteamContainer.defaults(context, false)
                if (!SteamContainer.componentsReady(context, defaults)) return null
                steam = create(context, manager, defaults) ?: return null
            }
            shortcuts.removeClient(context, steam)
            return steam
        }
    }

    override fun reset(context: Context, manager: ContainerManager): Container? =
        synchronized(ContainerManager.LINUX_LOCK) { ensure(context, manager) }

    private fun create(context: Context, manager: ContainerManager, defaults: SteamContainer.Defaults): Container? {
        // The configuration names builds by id; an installed build of the same kind stands in for one that is not there.
        val runtimes = LinuxRuntime.listInstalled(context)
        val runtime = if (LinuxRuntime.isInstalled(context, defaults.runtime)) defaults.runtime else if (runtimes.isEmpty()) "" else runtimes[0].id
        val boxes = LinuxEmulator.list(context, LinuxEmulator.BOX64)
        val box64 = if (LinuxEmulator.isInstalled(context, defaults.emulator)) defaults.emulator else if (boxes.isEmpty()) "" else boxes[0].id
        val drivers = LinuxDriverManager.list(context)
        val driver = if (LinuxDriverManager.isInstalled(context, defaults.driver) || defaults.gpuDriverMapped) defaults.driver
            else if (drivers.isEmpty()) "" else drivers[0].id
        if (runtime.isEmpty() || box64.isEmpty()) return null
        try {
            val data = JSONObject()
            data.put("name", NAME)
            // Steam always runs at the device's own size.
            data.put("screenSize", "native")
            data.put("linuxRuntime", runtime)
            data.put("envVars", "")
            val container = manager.createLinuxContainerFromData(data) ?: return null
            mark(container)
            container.putExtra(LinuxEmulator.EXTRA_EMULATOR, LinuxEmulator.BOX64)
            container.putExtra(LinuxEmulator.EXTRA_ID, box64)
            container.putExtra(LinuxEmulator.EXTRA_PRESET, defaults.emulatorPreset)
            container.putExtra(LinuxDriverManager.EXTRA_DRIVER, driver)
            container.putExtra(LinuxSession.EXTRA_GL_DRIVER, defaults.glDriver)
            container.putExtra(LinuxSession.EXTRA_VULKAN_PRESENT, defaults.vulkanPresent)
            container.putExtra(LinuxSession.EXTRA_TOUCHSCREEN, "1")
            container.putExtra(LinuxSession.EXTRA_KEYBOARD_BUTTON, "1")
            container.putExtra(LinuxSession.EXTRA_AUTO_KEYBOARD, "1")
            // Native size: a game's own window (Tomb Raider's 1280x720) is smaller than the screen, so it is fitted and scaled to it.
            container.setFullscreenStretched(true)
            container.putExtra("scaleGameWindow", "1")
            if (GpuDriverType.forDevice(context) == GpuDriverType.SYSTEM) {
                // The client stays on the glibc runtime under PRoot (its launch is never bionic); the games it starts run on Android's
                // own libraries with the phone's Vulkan driver, and the client does not use the GPU.
                container.putExtra(LinuxSession.EXTRA_STEAM_GPU, "0")
                container.putExtra(LinuxSession.EXTRA_NO_PROOT, "1")
                container.putExtra(LinuxBionicSession.EXTRA, "1")
                container.setRendererDriverId("system")
            }
            container.saveData()
            Log.i(TAG, "Created the Steam container " + container.id)
            return container
        } catch (e: JSONException) {
            Log.e(TAG, "Cannot create the Steam container", e)
            return null
        }
    }

    companion object {
        private const val TAG = "SteamContainer"

        /** Container extra that marks the app's Steam container (the name and value are kept as 0.2.x wrote them). */
        const val EXTRA_MANAGED = "linuxManaged"
        const val MANAGED_STEAM = "steam"
        const val NAME = "Linux"
    }
}
