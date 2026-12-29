package com.skynetemu.app.session

import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.winlator.cmod.R
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contentdialog.RendererOptionsDialog
import com.winlator.cmod.contents.AdrenotoolsManager
import com.winlator.cmod.contents.RendererDriverCatalog
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.linux.LinuxBionicSession
import com.winlator.cmod.linux.LinuxEmulatorSetup
import com.winlator.cmod.telemetry.Telemetry
import com.winlator.cmod.widget.VulkanXServerView
import java.io.File

/** What [RendererChoice] reads from the session. Every getter reads the activity's current value at the moment of the call. */
interface RendererChoiceHost {
    val activity: AppCompatActivity
    val container: Container?
    val shortcut: Shortcut?
    val graphicsDriverConfig: HashMap<String, String>?
    val preloaderDialog: PreloaderDialog?
    val exiting: Boolean
    val linuxSession: Boolean

    fun isLinuxNativeOutput(): Boolean
    fun useEglRenderer(): Boolean
    fun isDisplayXEnabled(): Boolean
    fun exit()
}

/**
 * Which Android renderer driver the session uses and what happens when it cannot be had: the "auto" resolution on its own
 * thread before the UI is built, the driver setup of the Vulkan renderer (called by [UiSetup] at the point the old
 * `setupUI` did it), and the failure dialog. Moved out of XServerDisplayActivity as it was.
 */
class RendererChoice(private val host: RendererChoiceHost) {
    companion object {
        /**
         * The renderer driver of a bionic Linux session: the one the shortcut itself names, else Auto. The container's value is not used (an old
         * container may hold a driver that cannot take the game's buffers); a shortcut saved by the editor holds "auto" unless the user chose another.
         */
        @JvmStatic
        fun bionicChoice(own: String?): String = if (own.isNullOrBlank()) RendererDriverCatalog.AUTO else own
    }

    /** The driver that "auto" resolved to; null until the resolution thread has run (or when the choice was not "auto"). */
    var resolvedRendererDriverId: String? = null
        private set

    /**
     * A bionic Linux session has two Vulkan drivers: the game's Turnip (the `version` of the graphics driver config, the user's choice)
     * and the renderer's, which draws the game's window in the app and imports its dma-bufs. The renderer's is never the user's choice:
     * it is the catalog's recommended driver for the GPU, one that can import dma-bufs ("auto"; the phone's own driver where no Turnip
     * applies). The phone's own driver on Adreno cannot take the game's buffers without a copy, and a game Turnip picked for the game's
     * sake may not serve the renderer.
     */
    private fun hasOwnRenderer(): Boolean {
        val container = host.container ?: return false
        return host.linuxSession && LinuxBionicSession.enabled(LinuxEmulatorSetup.of(container, host.shortcut))
    }

    fun selectedRendererDriverId(): String? {
        if (resolvedRendererDriverId != null) return resolvedRendererDriverId
        if (hasOwnRenderer()) return bionicChoice(host.shortcut?.getExtra("rendererDriverId"))
        val shortcut = host.shortcut
        val container = host.container
        var id: String? = if (shortcut != null) shortcut.rendererDriverId
        else (if (container != null) container.rendererDriverId else "")
        if (id == null || id.isEmpty()) {
            val config = host.graphicsDriverConfig
            id = if (config != null) config["version"] else null
        }
        return id
    }

    /**
     * The tail of `onCreate`: when the driver is "auto" (and the output is neither DisplayX nor EGL) it is resolved on a daemon
     * thread and [begin] runs on the UI thread afterwards; otherwise [begin] runs right here.
     */
    fun resolveThenBegin(begin: Runnable) {
        if ("auto".equals(selectedRendererDriverId(), ignoreCase = true) && !host.isDisplayXEnabled() && !host.useEglRenderer()) {
            val activity = host.activity
            val prepareRenderer = Thread({
                try {
                    if (host.linuxSession) LinuxSessionStarter.stage("renderer_selection")
                    host.preloaderDialog!!.setStatusText("Selecting Android renderer driver…")
                    resolvedRendererDriverId = RendererDriverCatalog.resolve(
                        activity.applicationContext, "auto",
                        if (host.isLinuxNativeOutput()) RendererDriverCatalog.Use.NATIVE_RENDERER else RendererDriverCatalog.Use.RENDERER,
                        host.preloaderDialog!!::setStatusText)
                    Log.i("RendererDriver", "requested=auto selected=$resolvedRendererDriverId")
                    if (host.linuxSession) LinuxSessionStarter.stage("renderer_selected")
                    host.preloaderDialog!!.setStatusText(activity.getString(R.string.starting_up))
                    activity.runOnUiThread(begin)
                } catch (error: Exception) {
                    activity.runOnUiThread { showFailure(error.message) }
                }
            }, "RendererDriverSelection")
            prepareRenderer.isDaemon = true
            prepareRenderer.start()
        } else begin.run()
    }

    /** The Vulkan renderer's setup (driver, validation, present and filter mode) that `setupUI` ran inline, in the same order. */
    fun configureVulkanRenderer(vkRenderer: VulkanXServerView, linuxNativeOutput: Boolean) {
        val activity = host.activity
        if (linuxNativeOutput) {
            vkRenderer.requireDmaBufImport { message -> showFailure(message) }
        } else if (resolvedRendererDriverId != null && !"system".equals(resolvedRendererDriverId, ignoreCase = true)
            // Without a Turnip build the phone's own driver is a working renderer: fall back to it instead of ending the session.
            && RendererDriverCatalog.otherGpuEntry(activity) == null) {
            vkRenderer.requireSelectedDriver { message -> showFailure(message) }
        }

        val container = host.container
        val shortcut = host.shortcut
        val vulkanStartupVars = EnvVars()
        if (container != null) vulkanStartupVars.putAll(container.envVars)
        if (shortcut != null) vulkanStartupVars.putAll(shortcut.getExtra("envVars"))
        val validationValue = vulkanStartupVars.get("WINLATOR_VULKAN_VALIDATION")
        val validationEnabled = "1" == validationValue
                || "true".equals(validationValue, ignoreCase = true)
                || "yes".equals(validationValue, ignoreCase = true)
        vkRenderer.setValidationEnabled(validationEnabled, AppUtils.getNativeLibDir(activity))

        val rendererDriverId = selectedRendererDriverId()
        if (rendererDriverId != null && !rendererDriverId.isEmpty() && !rendererDriverId.equals("system", ignoreCase = true)) {
            try {
                val driverPath = activity.filesDir.absolutePath + "/contents/adrenotools/" + rendererDriverId + "/"
                val adrenotoolsManager = AdrenotoolsManager(activity)
                if (adrenotoolsManager.isFromResources(rendererDriverId) &&
                    !File(driverPath).isDirectory) {
                    adrenotoolsManager.extractDriverFromResources(rendererDriverId)
                }
                val libraryName = adrenotoolsManager.getLibraryName(rendererDriverId)
                val nativeLibDir = AppUtils.getNativeLibDir(activity)
                if (linuxNativeOutput || resolvedRendererDriverId != null || !libraryName.isEmpty())
                    vkRenderer.setDriverInfo(driverPath, libraryName, nativeLibDir)
            } catch (error: Exception) {
                if (linuxNativeOutput || resolvedRendererDriverId != null) {
                    vkRenderer.setDriverInfo(activity.filesDir.absolutePath + "/contents/adrenotools/" + rendererDriverId + "/", "", AppUtils.getNativeLibDir(activity))
                }
                Log.e("XServerDisplayActivity", "Unable to prepare renderer driver $rendererDriverId", error)
            }
        }

        val presentMode = if (shortcut != null) shortcut.rendererPresentMode
        else (if (container != null) container.rendererPresentMode else "fifo")
        vkRenderer.setVkPresentMode(RendererOptionsDialog.toVkPresentMode(presentMode))
        vkRenderer.setFilterMode(if (shortcut != null) shortcut.rendererFilterMode
        else (if (container != null) container.rendererFilterMode else 0))
    }

    /** The renderer could not start or stopped: log, report, tell the user, and leave the session. */
    fun showFailure(message: String?) {
        val activity = host.activity
        if (activity.isFinishing || activity.isDestroyed || host.exiting) return
        val selected = selectedRendererDriverId()
        val diagnostics = "rendererRequested=" + (if (resolvedRendererDriverId == null) selected else "auto") +
                " rendererSelected=" + selected
        Log.e("RendererDriver", "$diagnostics error=$message")
        val frameFailure = message!!.startsWith("The renderer ")
        val stalled = message.startsWith("The renderer stopped")
        Telemetry.event("skynet.error", "launch", "failure",
            "error.type", if (stalled) "renderer_stalled" else if (frameFailure) "renderer_frame_import_failed" else "renderer_initialization_failed", "error.message", message,
            "skynet.renderer.diagnostics", diagnostics)
        host.preloaderDialog!!.closeOnUiThread()
        android.app.AlertDialog.Builder(activity).setTitle(if (frameFailure) "Rendering failed" else "Renderer driver unavailable")
            .setMessage(message + "\n\nRenderer driver: " + selected +
                    (if (frameFailure) "\nThe game session must close. This error does not mean the controller disconnected."
                    else "\nChoose Auto or a compatible Android Turnip driver in the shortcut's Renderer driver setting."))
            .setPositiveButton(android.R.string.ok) { _, _ -> host.exit() }
            .setOnCancelListener { host.exit() }.show()
    }
}
