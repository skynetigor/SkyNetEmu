package com.skynetemu.app.session

import android.app.Activity
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import com.skynetemu.app.display.DisplayServers
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.GameFeatureHost
import com.skynetemu.app.games.DirectXSetup
import com.skynetemu.app.games.WindowsGameLaunch
import com.skynetemu.app.launch.WrapperEnvironment
import com.skynetemu.app.launch.WrapperEnvironmentFacts
import com.skynetemu.app.launch.sidecar.SidecarStartException
import com.winlator.cmod.SettingsFragment
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contentdialog.DXVKConfigDialog
import com.winlator.cmod.contentdialog.WineD3DConfigDialog
import com.winlator.cmod.contents.AdrenotoolsManager
import com.winlator.cmod.contents.RendererDriverCatalog
import com.winlator.cmod.contents.ContentProfile
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.AppUtils
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.core.KeyValueSet
import com.winlator.cmod.core.NativeArm64Wrappers
import com.winlator.cmod.core.OnExtractFileListener
import com.winlator.cmod.core.PreloaderDialog
import com.winlator.cmod.core.StringUtils
import com.winlator.cmod.core.TarCompressorUtils
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.core.WindowsProfileLaunch
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRegistryEditor
import com.winlator.cmod.core.WineRequestHandler
import com.winlator.cmod.core.WineStartMenuCreator
import com.winlator.cmod.core.WineThemeManager
import com.winlator.cmod.core.WineUtils
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.telemetry.GameSessionRecorder
import com.winlator.cmod.winhandler.WinHandler
import com.winlator.cmod.xconnector.UnixSocketConfig
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.xenvironment.XEnvironment
import com.winlator.cmod.xenvironment.components.ALSAServerComponent
import com.winlator.cmod.xenvironment.components.GuestProgramLauncherComponent
import com.winlator.cmod.xenvironment.components.PulseAudioComponent
import com.winlator.cmod.xenvironment.components.SysVSharedMemoryComponent
import com.winlator.cmod.xserver.Drawable
import com.winlator.cmod.xserver.XServer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The Windows-only part of the session's environment setup (Wine system files, file cache, DirectX wrappers, Windows components,
 * graphics driver files and variables, the Wine command, audio and refresh-rate registry tweaks, the guest launcher and the
 * environment components). Moved out of XServerDisplayActivity as it was; Windows behaviour is unchanged.
 */
class WindowsEnvironmentSetup(private val host: Host) {

    /** The activity's state this setup reads and the few things it writes back. Values are read when needed (they are set in onCreate). */
    interface Host {
        val activity: Activity
        val container: Container
        val shortcut: Shortcut?
        val imageFs: ImageFs
        val xServer: XServer
        val winHandler: WinHandler
        val contentsManager: ContentsManager
        val preferences: SharedPreferences
        val wineInfo: WineInfo?
        val windowsLaunchPlan: WindowsLaunchPlan?
        val dxwrapper: String
        val dxwrapperConfig: KeyValueSet
        val graphicsDriverConfig: HashMap<String, String?>
        val graphicsDriver: String
        val audioDriver: String
        val lcAll: String
        val vkbasaltConfig: String
        val firstTimeBoot: Boolean
        val onExtractFileListener: OnExtractFileListener?
        val wineCpuTopologyValue: String
        val envVars: EnvVars
        /** The activity's override variables, created on first use. */
        val overrideEnvVars: EnvVars
        /** The activity's override variables as they are now (null when nothing created them). */
        val rawOverrideEnvVars: EnvVars?
        val preloaderDialog: PreloaderDialog
        val wineRequestHandler: WineRequestHandler?
        val linuxSession: Boolean

        fun setEnvironment(environment: XEnvironment)
        fun clearDxwrapperConfig()
        fun startGameSessionRecording()
        fun setPerformanceGuestRoot(pid: Int)
        fun onWineProgramExit(launcher: GuestProgramLauncherComponent, status: Int)
        fun showProgramExitDialog(message: String?)
        /** Closes the session. */
        fun exit()
    }

    private var startupSelection: String? = null

    /** The arguments the game is started with (the game's features read them: a user folder, say). */
    private var gameArguments: List<String> = emptyList()

    /** The shortcut's own arguments with what the game's adapter changed in them. */
    private var shortcutArguments = ""

    private val activity: Activity get() = host.activity
    private val container: Container get() = host.container
    private val shortcut: Shortcut? get() = host.shortcut
    private val imageFs: ImageFs get() = host.imageFs
    private val envVars: EnvVars get() = host.envVars

    /** The Windows startup that used to be inline in the startup worker (moved, not changed). */
    fun start() {
        try {
            val plan = host.windowsLaunchPlan!!
            if (plan.nativeArm64) {
                val components = if (shortcut != null) shortcut!!.getExtra("wincomponents", container.winComponents) else container.winComponents
                // WineD3D is always fine. DXVK/VKD3D only when installed native ARM64 builds are chosen: the bundled
                // x86_64 and ARM64EC builds cannot be loaded by a pure ARM64 process.
                NativeArm64Wrappers.launchProblem(
                        host.dxwrapper,
                        host.dxwrapperConfig.get("version"),
                        host.dxwrapperConfig.get("vkd3dVersion"),
                        components.contains("=1")
                ) { type, version ->
                    NativeArm64Wrappers.isInstalledNative(activity, host.contentsManager,
                            ContentProfile.ContentType.getTypeByName(type)!!, version)
                }?.let { throw IllegalArgumentException(it) }
            }
            setupWineSystemFiles()
            prepareGame(plan)
            plan.installHelper(activity, container)
            extractGraphicsDriverFiles()
            changeWineAudioDriver()
            applyGameRefreshRateUnlock()
            setupXEnvironment()
        } catch (e: PackageManager.NameNotFoundException) {
            failed(e)
        } catch (e: IOException) {
            failed(e)
        } catch (e: IllegalArgumentException) {
            failed(e)
        }
    }

    /** What the game's adapter says about its start: the arguments, and what has to be in place for them. */
    private fun prepareGame(plan: WindowsLaunchPlan) {
        val own = shortcut?.getExtra("execArgs").orEmpty()
        shortcutArguments = own
        val launch = WindowsGameLaunch(activity, container, shortcut ?: return, plan.executable ?: return, plan.inlineArguments,
                DirectXSetup(host.dxwrapper, host.dxwrapperConfig.get("version"), host.dxwrapperConfig.get("vkd3dVersion")))
        shortcutArguments = GameAdapters.prepareWindowsStart(launch, GameAdapters.windowsArguments(launch, own), object : WindowsGameLaunch.Screen {
            override fun status(text: String) = host.preloaderDialog.setStatusText(text)
            override fun note(text: String) {
                Log.i("WindowsLaunch", text)
                activity.runOnUiThread { android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show() }
            }
        })
        Log.i("WindowsLaunch", "dxwrapper=${host.dxwrapper} arguments=$shortcutArguments")
    }

    private fun failed(e: Exception) {
        Log.e("WindowsLaunch", "Unable to prepare Windows game", e)
        activity.runOnUiThread { host.showProgramExitDialog(e.message) }
    }

    private fun setupWineSystemFiles() {
        val imgVersion = imageFs.version.toString()
        var containerDataChanged = false

        if (container.getExtra("imgVersion") != imgVersion) {
            applyGeneralPatches(container)
            container.putExtra("imgVersion", imgVersion)
            containerDataChanged = true
        }

        var dxwrapper = host.dxwrapper

        if (dxwrapper.contains("dxvk")) {
            val dxvkWrapper = "dxvk-" + host.dxwrapperConfig.get("version")
            val vkd3dWrapper = "vkd3d-" + host.dxwrapperConfig.get("vkd3dVersion")
            // The DDraw wrappers are x86 DLLs: a native ARM64 game never gets one.
            val ddrawrapper = if (host.windowsLaunchPlan?.nativeArm64 == true) "None" else host.dxwrapperConfig.get("ddrawrapper")
            dxwrapper = "$dxvkWrapper;$vkd3dWrapper;$ddrawrapper"
        }

        if (dxwrapper != container.getExtra("dxwrapper")) {
            extractDXWrapperFiles(dxwrapper)
            container.putExtra("dxwrapper", dxwrapper)
            containerDataChanged = true
        }

        val wincomponents = if (shortcut != null) shortcut!!.getExtra("wincomponents", container.winComponents)
        else container.winComponents
        if (wincomponents != container.getExtra("wincomponents")) {
            extractWinComponentFiles()
            container.putExtra("wincomponents", wincomponents)
            containerDataChanged = true
        }

        val desktopTheme = container.desktopTheme
        if ((desktopTheme + "," + host.xServer.screenInfo) != container.getExtra("desktopTheme")) {
            WineThemeManager.apply(activity, WineThemeManager.ThemeInfo(desktopTheme), host.xServer.screenInfo)
            container.putExtra("desktopTheme", desktopTheme + "," + host.xServer.screenInfo)
            containerDataChanged = true
        }

        WineStartMenuCreator.create(activity, container)
        WineUtils.createDosdevicesSymlinks(container)

        var inputType = container.inputType.toInt()
        if (shortcut != null) {
            val shortcutInputType = shortcut!!.getExtra("inputType")
            if (shortcutInputType.isNotEmpty()) {
                inputType = java.lang.Byte.parseByte(shortcutInputType).toInt()
            }
        }
        val dinputEnabled = (inputType and WinHandler.FLAG_INPUT_TYPE_DINPUT.toInt()) == WinHandler.FLAG_INPUT_TYPE_DINPUT.toInt()

        var exclusiveXInput = container.isExclusiveXInput
        if (shortcut != null) {
            val extra = shortcut!!.getExtra("exclusiveXInput")
            if (extra.isNotEmpty())
                exclusiveXInput = extra == "1"
        }

        WineUtils.setJoystickRegistryKeys(container, dinputEnabled, exclusiveXInput)

        startupSelection = if (shortcut != null)
            shortcut!!.getExtra("startupSelection", container.startupSelection.toString())
        else
            container.startupSelection.toString()

        if (startupSelection != container.getExtra("startupSelection")) {
            WineUtils.changeServicesStatus(container, startupSelection)
            container.putExtra("startupSelection", startupSelection)
            containerDataChanged = true
        }
        if (containerDataChanged)
            container.saveData()
    }

    /**
     * The experimental file-system cache (libfscache.so, see winlator/fscache.c): a switch on the container that a shortcut can
     * override (its "fileCache" extra is "" to follow the container, "1" for on, "0" for off). It becomes the SKY_FSCACHE
     * variables the launcher reads; a SKY_FSCACHE the user typed among the environment variables is left alone unless the
     * shortcut says off.
     */
    private fun applyFileCache() {
        val own = if (shortcut != null) shortcut!!.getExtra("fileCache") else ""
        val on = if (own.isEmpty()) "1" == container.getExtra("fileCache") else "1" == own
        if (own.isNotEmpty() && !on) {
            envVars.remove("SKY_FSCACHE")
            envVars.remove("SKY_FSCACHE_PROBE")
        } else if (on && !envVars.has("SKY_FSCACHE")) {
            envVars.put("SKY_FSCACHE", "1")
            if (!envVars.has("SKY_FSCACHE_PROBE")) envVars.put("SKY_FSCACHE_PROBE", "1")
        }
    }

    @Throws(PackageManager.NameNotFoundException::class)
    private fun setupXEnvironment() {
        envVars.put("LC_ALL", host.lcAll)
        envVars.put("WINEPREFIX", imageFs.wineprefix)

        val enableWineDebug = host.preferences.getBoolean("enable_wine_debug", AppUtils.isDebugBuild(activity))
        val wineDebugChannels = host.preferences.getString("wine_debug_channels",
                SettingsFragment.DEFAULT_WINE_DEBUG_CHANNELS)!!
        envVars.put("WINEDEBUG", if (enableWineDebug && wineDebugChannels.isNotEmpty())
            "+" + wineDebugChannels.replace(",", ",+")
        else
            "-all")

        val rootPath = imageFs.rootDir.path
        FileUtils.clear(imageFs.tmpDir)

        val launcher = GuestProgramLauncherComponent(
                host.contentsManager,
                host.contentsManager.getProfileByEntryName(container.wineVersion),
                shortcut)

        run {
            if (java.lang.Byte.parseByte(startupSelection) == Container.STARTUP_SELECTION_AGGRESSIVE) {
            }
            launcher.setContainer(container)
            launcher.setWineInfo(host.wineInfo)

            val plan = host.windowsLaunchPlan!!
            if (plan.nativeArm64) {
                val arguments = ArrayList<String>(plan.wineArguments(host.xServer.screenInfo.toString(), shortcutArguments).toList())
                appendWindowsProfileArguments(arguments)
                launcher.setNativeArm64Arguments(arguments.toTypedArray())
                gameArguments = arguments
            } else {
                val startCommand = getWineStartCommand()
                launcher.setGuestExecutable("wine explorer /desktop=shell," + host.xServer.screenInfo + " " + startCommand)
                gameArguments = WindowsLaunchPlan.parseArguments(startCommand)
            }

            envVars.putAll(container.envVars)
            if (shortcut != null && !container.isLinux) {
                val windowsProfile = GameProfiles.resolve(activity, container, shortcut)
                if (windowsProfile != null) envVars.putAll(windowsProfile.env)
            }
            if (shortcut != null)
                envVars.putAll(shortcut!!.getExtra("envVars"))

            applyFileCache()

            applyOpenGLDriverEnvVars()
            plan.applyEnvironment(envVars)
            plan.executable?.let { GameAdapters.forWindowsProgram(it)?.windowsEnvironment(it, envVars) }

            if (host.wineCpuTopologyValue.isNotEmpty()) {
                envVars.put("WINE_CPU_TOPOLOGY", host.wineCpuTopologyValue)
            }

            if (!envVars.has("WINEESYNC")) {
                envVars.put("WINEESYNC", "1")
            }
            if (!envVars.has("WINE_FAST_YIELD")) {
                envVars.put("WINE_FAST_YIELD", "1")
            }

            val bindingPaths = ArrayList<String>()
            for (drive in container.drivesIterator()) {
                bindingPaths.add(drive[1])
            }

            launcher.setBindingPaths(bindingPaths.toTypedArray())

            launcher.setBox64Preset(
                    if (shortcut != null)
                        shortcut!!.getExtra("box64Preset", container.box64Preset)
                    else
                        container.box64Preset)

            launcher.setFEXCorePreset(
                    if (shortcut != null)
                        shortcut!!.getExtra("fexcorePreset", container.fexCorePreset)
                    else
                        container.fexCorePreset)
        }

        val overrideEnvVars = host.rawOverrideEnvVars
        if (overrideEnvVars != null) {
            envVars.putAll(overrideEnvVars)
            overrideEnvVars.clear()
        }

        val environment = XEnvironment(activity, imageFs)
        host.setEnvironment(environment)
        environment.addComponent(
                SysVSharedMemoryComponent(
                        host.xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)))
        environment.addComponent(
                DisplayServers.forSession(host.linuxSession).createConnector(
                        host.xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)))

        val audioDriver = host.audioDriver
        if (audioDriver == "alsa") {
            envVars.put("ANDROID_ALSA_SERVER", rootPath + UnixSocketConfig.ALSA_SERVER_PATH)
            envVars.put("ANDROID_ASERVER_USE_SHM", "true")
            environment.addComponent(
                    ALSAServerComponent(
                            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.ALSA_SERVER_PATH)))
        } else if (audioDriver == "pulseaudio" || audioDriver == "pulse-audio-gn") {
            envVars.put("PULSE_SERVER", rootPath + UnixSocketConfig.PULSE_SERVER_PATH)
            environment.addComponent(
                    PulseAudioComponent(
                            UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH),
                            audioDriver == "pulse-audio-gn"))
        }

        launcher.setEnvVars(envVars)
        launcher.setTerminationCallback { status ->
            GameSessionRecorder.onGuestExit(status)
            activity.runOnUiThread { host.onWineProgramExit(launcher, status) }
        }

        // The companions of the game (a game's own features, such as a multiplayer launcher or a world server) start first, so each listens before the
        // game looks for it; one that cannot start ends the launch before the game does. Each runs only for a shortcut that switched it on.
        val gameShortcut = host.shortcut
        if (gameShortcut != null && !host.container.isLinux) {
            val companions = GameFeatureHost.prepareWindows(activity, host.imageFs, host.container, gameShortcut, host.windowsLaunchPlan?.executable, gameArguments)
            for (skip in companions.skipped) {
                // The switch is on but cannot apply now (for example the game was updated): the game starts without it.
                Log.w("GameFeature", skip.name + " is on but not started: " + skip.reason)
                activity.runOnUiThread {
                    android.widget.Toast.makeText(activity, skip.name + " not started: " + skip.reason, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            for (notice in companions.retireNotices()) {
                Log.i("GameFeature", notice)
                activity.runOnUiThread { android.widget.Toast.makeText(activity, notice, android.widget.Toast.LENGTH_LONG).show() }
            }
            companions.failure?.let {
                companionFailed(it.title, it.lead, it.message)
                return
            }
            companions.components.forEach { environment.addComponent(it) }
        }
        environment.addComponent(launcher)

        val devInputDir = File(imageFs.rootDir, "dev/input")
        if (devInputDir.exists() || devInputDir.mkdirs()) {
        }

        host.startGameSessionRecording()
        try {
            environment.startEnvironmentComponents()
        } catch (e: SidecarStartException) {
            // The environment has been stopped by now; the game was never started.
            // The exception carries the dialog's title and first sentence of the companion that did not start.
            companionFailed(e.title, e.lead, e.message ?: "A companion program did not start.")
            return
        }
        host.setPerformanceGuestRoot(launcher.pid)

        host.winHandler.start()

        host.wineRequestHandler?.start()

        host.clearDxwrapperConfig()
    }

    /** A companion program of the game could not be started: the game does not start, one dialog says why, and closing it closes the session. */
    private fun companionFailed(title: String, lead: String, message: String) {
        Log.e("GameFeature", "$title: $message")
        host.preloaderDialog.closeOnUiThread()
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage("$lead\n\n$message")
                .setPositiveButton(android.R.string.ok) { _, _ -> host.exit() }
                .setOnCancelListener { host.exit() }
                .show()
        }
    }

    private fun getSelectedOpenGLDriver(): String {
        return if ("freedreno".equals(host.graphicsDriver, ignoreCase = true)) "freedreno" else "zink"
    }

    private fun extractOpenGLDriver(rootDir: File) {
        val selectedDriver = getSelectedOpenGLDriver()
        val installedDriver = container.getExtra("installedOpenGLDriver", "")

        if (!host.firstTimeBoot && selectedDriver == installedDriver)
            return

        Log.d("XServerDisplayActivity", "Installing OpenGL driver " + selectedDriver
                + " (installed: '" + installedDriver + "')")

        val extracted = TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity,
                "graphics_driver/opengl_$selectedDriver.tzst", rootDir)
        if (!extracted) {
            Log.e("XServerDisplayActivity", "Failed to extract OpenGL driver $selectedDriver")
            return
        }

        container.putExtra("installedOpenGLDriver", selectedDriver)
        container.saveData()
    }

    private fun isMesaGlVersionOverrideManual(): Boolean {
        if (shortcut != null) {
            val shortcutEnvironment = shortcut!!.getExtra("envVars", "")
            val shortcutEnvVars = EnvVars(shortcutEnvironment)
            if (shortcutEnvVars.has("MESA_GL_VERSION_OVERRIDE")) {
                return "1" != shortcut!!.getExtra("autoMesaGlVersionOverride", "0")
            }
        }

        val containerEnvVars = EnvVars(container.envVars)
        return containerEnvVars.has("MESA_GL_VERSION_OVERRIDE")
                && "1" != container.getExtra("autoMesaGlVersionOverride", "0")
    }

    private fun applyOpenGLDriverEnvVars() {
        val freedreno = "freedreno" == getSelectedOpenGLDriver()

        envVars.put("GALLIUM_DRIVER", if (freedreno) "freedreno" else "zink")
        envVars.put("MESA_LOADER_DRIVER_OVERRIDE", if (freedreno) "kgsl" else "zink")

        if (freedreno) {
            if (!envVars.has("MESA_GL_VERSION_OVERRIDE")) envVars.put("MESA_GL_VERSION_OVERRIDE", "3.3")
            envVars.remove("ZINK_DESCRIPTORS")
            envVars.remove("ZINK_DEBUG")
            envVars.remove("ZINK_INLINE_UNIFORMS")
            if (!envVars.has("FD_MESA_DEBUG")) envVars.put("FD_MESA_DEBUG", "hiprio")
            if (!envVars.has("vblank_mode")) envVars.put("vblank_mode", "0")
        } else {
            if (!isMesaGlVersionOverrideManual()
                    && "3.3" == envVars.get("MESA_GL_VERSION_OVERRIDE")) {
                envVars.remove("MESA_GL_VERSION_OVERRIDE")
            }
            if (!envVars.has("ZINK_DESCRIPTORS")) envVars.put("ZINK_DESCRIPTORS", "lazy")
            if (!envVars.has("ZINK_DEBUG")) envVars.put("ZINK_DEBUG", "compact")
        }
    }

    private fun extractGraphicsDriverFiles() {
        val graphicsDriverConfig = host.graphicsDriverConfig
        var adrenoToolsDriverId = graphicsDriverConfig["version"]
        // "auto": the AdrenoTools driver the renderer catalog maps to this device's GPU (System when none is mapped), so one
        // container config suits every phone. Turnip builds are for Adreno only: on a GPU without one every choice goes through the
        // catalog, which answers with a driver for that GPU or System.
        val requested = adrenoToolsDriverId.orEmpty().ifEmpty { RendererDriverCatalog.AUTO }
        val otherGpu = com.winlator.cmod.core.GpuDriverType.forDevice(activity) == com.winlator.cmod.core.GpuDriverType.SYSTEM
        if (otherGpu || RendererDriverCatalog.AUTO.equals(adrenoToolsDriverId, ignoreCase = true)) {
            val resolved = RendererDriverCatalog.resolve(activity.applicationContext, requested, RendererDriverCatalog.Use.GAME) { text -> host.preloaderDialog.setStatusText(text) }
            adrenoToolsDriverId = if ("system".equals(resolved, ignoreCase = true)) "System" else resolved
            graphicsDriverConfig["version"] = adrenoToolsDriverId
            Log.i("GraphicsDriverExtraction", "requested=$requested selected=$adrenoToolsDriverId")
        }

        Log.d("GraphicsDriverExtraction", "Adrenotools DriverID: $adrenoToolsDriverId")

        val rootDir = imageFs.rootDir
        val dxwrapperConfig = host.dxwrapperConfig

        if (host.dxwrapper.contains("dxvk")) {
            DXVKConfigDialog.setEnvVars(activity, dxwrapperConfig, envVars)
            val version = dxwrapperConfig.get("version")
            if (version == "1.11.1-sarek") {
                Log.d("GraphicsDriverExtraction", "Disabling Wrapper PATCH_OPCONSTCOMP SPIR-V pass")
                envVars.put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1")
            }
        } else if (DirectXSetup(host.dxwrapper).none) {
            // The libraries stay loadable, many games link to them; Wine only gives them no graphics.
            envVars.put("WINE_D3D_CONFIG", "renderer=no3d")
        } else {
            WineD3DConfigDialog.setEnvVars(activity, dxwrapperConfig, envVars)
        }

        envVars.put("VK_ICD_FILENAMES", imageFs.shareDir.toString() + "/vulkan/icd.d/wrapper_icd.aarch64.json")

        val graphicsRuntimeMarker = File(rootDir,
                "usr/lib/.winlator-graphics-runtime-c7474f7e-25b50a11-v2")
        if (host.firstTimeBoot || !graphicsRuntimeMarker.isFile) {
            Log.d("XServerDisplayActivity", "Installing paired Pipetto wrapper and common graphics runtime")
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "graphics_driver/wrapper" + ".tzst",
                    rootDir)
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "layers" + ".tzst", rootDir)
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "graphics_driver/extra_libs" + ".tzst",
                    rootDir)
            FileUtils.writeString(graphicsRuntimeMarker,
                    "wrapper=c7474f7e;extra_libs=25b50a11;layers=9d57736d;opengl=split-v1")
        }

        extractOpenGLDriver(rootDir)

        if ("System" != adrenoToolsDriverId) {
            val adrenotoolsManager = AdrenotoolsManager(activity)
            adrenotoolsManager.setDriverById(envVars, imageFs, adrenoToolsDriverId)
        }

        // The wrapper's environment from the driver config: one mapping for Windows and Linux (WrapperEnvironment).
        // Guard the patch lookup: an unavailable driver id makes getVulkanVersion() return a
        // non-x.y.z string, and a bare [2] would crash the whole activity.
        val vulkanVersionParts = GPUInformation.getVulkanVersion(adrenoToolsDriverId, activity).split("\\.".toRegex()).toTypedArray()
        val vulkanVersionPatch = if (vulkanVersionParts.size > 2) vulkanVersionParts[2] else "0"
        val driverEntry = RendererDriverCatalog.otherGpuEntry(activity, adrenoToolsDriverId)
        // A build the user installed that the catalog does not know is treated as the catalog's first one for this GPU.
        val gpuEntry = if ("System" == adrenoToolsDriverId) null else driverEntry ?: RendererDriverCatalog.otherGpuEntry(activity)
        val wrapperEntries = WrapperEnvironment.entries(WrapperEnvironmentFacts(
            config = graphicsDriverConfig,
            vulkanPatch = vulkanVersionPatch,
            spoofGpuName = dxwrapperConfig.get("version") != "1.11.1-sarek",
            limitMemory = true,
            dri3Disabled = !host.preferences.getBoolean("use_dri3", true),
            qualcomm = { GPUInformation.getVendorID(null, null) == 0x5143 },
            gpuIdentity = { name ->
                WineD3DConfigDialog.getDeviceIdFromGPUName(activity, name) to WineD3DConfigDialog.getVendorIdFromGPUName(activity, name)
            },
            nativeBcn = gpuEntry?.nativeBcn == true,
            disabledExtensions = gpuEntry?.disabledExtensions.orEmpty(),
            driverVariables = driverEntry?.env.orEmpty(),
        ))
        for ((name, value) in wrapperEntries) envVars.put(name, value)

        if (host.xServer.surfaceFormat == Drawable.HAL_PIXEL_FORMAT_RGBA_8888) {
            envVars.put("WRAPPER_SURFACE_FORMAT", "rgba8")
        }

        if (host.vkbasaltConfig.isNotEmpty()) {
            envVars.put("ENABLE_VKBASALT", "1")
            envVars.put("VKBASALT_CONFIG", host.vkbasaltConfig)
        }
    }

    private fun extractDXWrapperFiles(dxwrapper: String) {
        val dlls = arrayOf("d3d10.dll", "d3d10_1.dll", "d3d10core.dll", "d3d11.dll", "d3d12.dll", "d3d12core.dll",
                "d3d8.dll", "d3d9.dll", "dxgi.dll", "ddraw.dll", "d3dimm.dll")

        val rootDir = imageFs.rootDir
        val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
        val contentsManager = host.contentsManager
        val onExtractFileListener = host.onExtractFileListener

        if (dxwrapper.contains("dxvk")) {
            Log.d(TAG, "Extracting DXVK wrapper files, version: $dxwrapper")

            val dxvkWrapper = dxwrapper.split(";")[0]
            val vkd3dWrapper = dxwrapper.split(";")[1]
            val ddrawrapper = dxwrapper.split(";")[2]

            val dxvkProfile = contentsManager.getProfileByEntryName(dxvkWrapper)
            if (dxvkProfile != null) {
                Log.d(TAG, "Applying user-defined DXVK content profile: $dxvkWrapper")
                contentsManager.applyContent(dxvkProfile)
            } else {
                Log.d(TAG, "Extracting fallback DXVK .tzst archive: $dxvkWrapper")
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "dxwrapper/$dxvkWrapper.tzst",
                        windowsDir, onExtractFileListener)

                if (WineFileInspection.compareVersion(dxvkWrapper, "2.4") < 0) {
                    Log.d(TAG, "Extracting d8vk as part of DXVK version $dxvkWrapper")
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity,
                            "dxwrapper/d8vk-" + DefaultVersion.D8VK + ".tzst", windowsDir, onExtractFileListener)
                }
            }

            if (vkd3dWrapper.contains("None")) {
                Log.d(TAG, "No VKD3D has been selected, restoring original d3d12")
                restoreOriginalDllFiles("d3d12.dll", "d3d12core.dll")
            } else {
                val vkd3dProfile = contentsManager.getProfileByEntryName(vkd3dWrapper)
                if (vkd3dProfile != null) {
                    Log.d(TAG, "Applying user-defined VKD3D content profile: $vkd3dWrapper")
                    contentsManager.applyContent(vkd3dProfile)
                } else {
                    Log.d(TAG, "Extracting fallback VKD3D .tzst archive: $vkd3dWrapper")
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity,
                            "dxwrapper/$vkd3dWrapper.tzst", windowsDir, onExtractFileListener)
                }
            }

            if (host.windowsLaunchPlan?.nativeArm64 != true) {
                Log.d(TAG, "Extracting nglide wrapper")
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "ddrawrapper/nglide.tzst", windowsDir,
                        onExtractFileListener)
            }

            if (ddrawrapper.contains("None")) {
                Log.d(TAG, "No DDRaw wrapper has been selected, restoring original ddraw files")
                restoreOriginalDllFiles("ddraw.dll", "d3dimm.dll")
            } else {
                if (ddrawrapper == "cnc-ddraw")
                    envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\windows\\syswow64\\ddraw.ini")

                Log.d(TAG, "Extracting ddrawrapper $ddrawrapper")
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "ddrawrapper/$ddrawrapper.tzst",
                        windowsDir, onExtractFileListener)
            }

            Log.d(TAG, "Finished extraction of DXVK wrapper files, version: $dxwrapper")
        } else if (dxwrapper.contains("wined3d") || DirectXSetup(dxwrapper).none) {
            Log.d(TAG, "Restoring original DLL files for $dxwrapper.")
            restoreOriginalDllFiles(*dlls)
        }
    }

    private fun extractWinComponentFiles() {
        Log.d("XServerDisplayActivity", "Extracting WinComponents")
        val rootDir = imageFs.rootDir
        val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
        val systemRegFile = File(rootDir, ImageFs.WINEPREFIX + "/system.reg")

        try {
            val wincomponentsJSONObject = JSONObject(
                    FileUtils.readString(activity, "wincomponents/wincomponents.json"))
            val dlls = ArrayList<String>()
            val wincomponents = if (shortcut != null) shortcut!!.getExtra("wincomponents", container.winComponents)
            else container.winComponents

            val oldWinComponentsIter = KeyValueSet(
                    container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)).iterator()

            for (wincomponent in KeyValueSet(wincomponents)) {
                if (wincomponent[1] == oldWinComponentsIter.next()[1] && !host.firstTimeBoot)
                    continue
                val identifier = wincomponent[0]
                val useNative = wincomponent[1] == "1"

                if (useNative) {
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity,
                            "wincomponents/$identifier.tzst", windowsDir, host.onExtractFileListener)
                } else {
                    val dlnames: JSONArray = wincomponentsJSONObject.getJSONArray(identifier)
                    for (i in 0 until dlnames.length()) {
                        val dlname = dlnames.getString(i)
                        dlls.add(if (!dlname.endsWith(".exe")) "$dlname.dll" else dlname)
                    }
                }
                Log.d("XServerDisplayActivity",
                        "Setting wincomponent $identifier to $useNative")
                WineUtils.overrideWinComponentDlls(activity, container, identifier, useNative)
                WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative, activity)
            }

            if (dlls.isNotEmpty())
                restoreOriginalDllFiles(*dlls.toTypedArray())
        } catch (e: JSONException) {
        }
    }

    private fun restoreOriginalDllFiles(vararg dlls: String) {
        val rootDir = imageFs.rootDir
        val windowsDir = File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows")
        val system32dlls: File
        val plan = host.windowsLaunchPlan

        if (host.wineInfo!!.isArm64EC || (plan != null && plan.nativeArm64))
            system32dlls = File(imageFs.winePath + "/lib/wine/aarch64-windows")
        else
            system32dlls = File(imageFs.winePath + "/lib/wine/x86_64-windows")

        val syswow64dlls = File(imageFs.winePath + "/lib/wine/i386-windows")

        for (dll in dlls) {
            var srcFile = File(system32dlls, dll)
            var dstFile = File(windowsDir, "system32/$dll")
            FileUtils.copy(srcFile, dstFile)
            srcFile = File(syswow64dlls, dll)
            dstFile = File(windowsDir, "syswow64/$dll")
            FileUtils.copy(srcFile, dstFile)
        }
    }

    /** Profile launch options, including userdata, for a Windows shortcut. The shortcut's own arguments win. */
    private fun appendWindowsProfileArguments(args: MutableList<String>) {
        if (container.isLinux || shortcut == null) return
        val profile = GameProfiles.resolve(activity, container, shortcut) ?: return
        for (arg in profile.programArgs()) if (!args.contains(arg)) args.add(arg)
        if (profile.userData == null) return
        try {
            args.addAll(WindowsProfileLaunch.userDataArguments(imageFs, container, args, profile.profile.id, profile.rootHost,
                    profile.userData.arg, profile.userData.links))
        } catch (e: IOException) {
            Log.w("WindowsProfileLaunch", "Profile user data was not applied; the game keeps its default user folder", e)
        }
    }

    private fun windowsProfileArgumentSuffix(existing: String): String {
        val args = WindowsLaunchPlan.parseArguments(existing)
        val before = args.size
        appendWindowsProfileArguments(args)
        if (args.size == before) return ""
        return " " + WindowsLaunchPlan.serializeArguments(args.subList(before, args.size))
    }

    /** The game's folder as Windows names it: [exeDir] when it already is a DOS path, else the plan's executable mapped onto the container's drives; null when it is on none. */
    private fun dosFolderOf(exeDir: String): String? {
        if (Regex("^[A-Za-z]:\\\\.*").matches(exeDir)) return exeDir
        val exe = host.windowsLaunchPlan?.executable?.parentFile ?: return null
        return try {
            WindowsLaunchPlan.reverseHostPath(imageFs, container, exe).trimEnd('\\')
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun getWineStartCommand(): String {
        val envVars = host.overrideEnvVars

        var args = ""

        if (shortcut != null) {
            val sc = shortcut!!
            var execArgs = if (shortcutArguments.isNotEmpty()) " $shortcutArguments" else ""

            if (!container.isLinux) execArgs += windowsProfileArgumentSuffix(execArgs)
            if (sc.path.endsWith(".lnk")) {
                args += "\"" + sc.path + "\"" + execArgs
            } else {
                val fullPath = sc.path.replace("\"", "")
                var exeDir: String
                var filename: String

                if (fullPath.contains("\\")) {
                    val lastSlash = fullPath.lastIndexOf("\\")
                    if (lastSlash != -1) {
                        exeDir = fullPath.substring(0, lastSlash)
                        filename = fullPath.substring(lastSlash + 1)
                    } else {
                        exeDir = "D:\\"
                        filename = fullPath
                    }
                } else {
                    exeDir = FileUtils.getDirname(fullPath)
                    filename = FileUtils.getName(fullPath)
                }

                val dotIndex = filename.lastIndexOf(".")
                val spaceIndex = if (dotIndex != -1) filename.indexOf(" ", dotIndex) else -1

                if (spaceIndex != -1) {
                    execArgs = filename.substring(spaceIndex + 1) + execArgs
                    filename = filename.substring(0, spaceIndex)
                }

                args += "/dir " + StringUtils.escapeDOSPath(exeDir) + " \"" + filename + "\"" + execArgs
                // A game that uses the app's own Steam sign-in starts through a batch file that starts the Steam host first (see SteamAppClientLaunch).
                if (com.skynetemu.app.steamhost.SteamAppClientLaunch.enabled(sc)) {
                    val dosDir = dosFolderOf(exeDir)
                    val prepared = if (dosDir == null) com.skynetemu.app.steamhost.SteamAppClientLaunch.Refusal("The game's folder has no drive letter in this container.")
                    else com.skynetemu.app.steamhost.SteamAppClientLaunch.prepare(activity, container, sc, dosDir, filename, execArgs.trim())
                    when (prepared) {
                        is com.skynetemu.app.steamhost.SteamAppClientLaunch.Prepared -> return "winhandler.exe " + prepared.winhandlerArguments
                        is com.skynetemu.app.steamhost.SteamAppClientLaunch.Refusal -> {
                            Log.w("SteamAppClient", prepared.message)
                            activity.runOnUiThread { android.widget.Toast.makeText(activity, "Steam sign-in not used: " + prepared.message, android.widget.Toast.LENGTH_LONG).show() }
                        }
                    }
                }
            }
        } else {
            if (envVars.has("EXTRA_EXEC_ARGS")) {
                args += " " + envVars.get("EXTRA_EXEC_ARGS")
                envVars.remove("EXTRA_EXEC_ARGS")
            } else {
                args += "\"wfm.exe\""
            }
        }

        return "winhandler.exe $args"
    }

    private fun changeWineAudioDriver() {
        val audioDriver = host.audioDriver
        if (audioDriver != container.getExtra("audioDriver")) {
            val rootDir = imageFs.rootDir
            val userRegFile = File(rootDir, ImageFs.WINEPREFIX + "/user.reg")
            WineRegistryEditor(userRegFile).use { registryEditor ->
                if (audioDriver == "alsa") {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa")
                } else if (audioDriver == "pulseaudio" || audioDriver == "pulse-audio-gn") {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse")
                }
            }
            container.putExtra("audioDriver", audioDriver)
            container.saveData()
        }
    }

    private fun applyGameRefreshRateUnlock() {
        val x11DriverKey = "Software\\Wine\\X11 Driver"
        val xrandrCapable = isSelectedWineXrandrCapable()
        val userRegFile = File(imageFs.rootDir, ImageFs.WINEPREFIX + "/user.reg")

        WineRegistryEditor(userRegFile).use { registryEditor ->
            if (xrandrCapable) {
                registryEditor.setStringValue(x11DriverKey, "EmulateModelist", "Y")
                registryEditor.setStringValue(x11DriverKey, "EmulateModeset", "Y")
            } else {
                registryEditor.removeValue(x11DriverKey, "EmulateModelist")
                registryEditor.removeValue(x11DriverKey, "EmulateModeset")
            }
        }

        Log.d("XServerDisplayActivity", "RandR Wine mode emulation: "
                + (if (xrandrCapable) "disabled" else "unchanged (layer has no XRandR)"))
    }

    private fun isSelectedWineXrandrCapable(): Boolean {
        val wineInfo = host.wineInfo
        if (wineInfo == null || wineInfo.path == null || wineInfo.path.isEmpty()) return false

        val cacheKey = wineInfo.identifier() + "@" + wineInfo.path
        synchronized(WINE_XRANDR_SUPPORT_CACHE) {
            val cached = WINE_XRANDR_SUPPORT_CACHE[cacheKey]
            if (cached != null) return cached
        }

        var winex11 = File(wineInfo.path, "lib/wine/aarch64-unix/winex11.so")
        if (!winex11.isFile) {
            winex11 = File(wineInfo.path, "lib/wine/x86_64-unix/winex11.so")
        }

        val capable = winex11.isFile
                && WineFileInspection.fileContainsAny(winex11, "libXrandr.so", "RRQueryVersion")
                && !WineFileInspection.fileContainsAny(winex11, "XRandR support not compiled in.")

        synchronized(WINE_XRANDR_SUPPORT_CACHE) {
            WINE_XRANDR_SUPPORT_CACHE[cacheKey] = capable
        }
        return capable
    }

    private fun applyGeneralPatches(container: Container) {
        val rootDir = imageFs.rootDir
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, activity, "container_pattern_common.tzst", rootDir)
        WineUtils.applySystemTweaks(activity, host.wineInfo)
        container.putExtra("graphicsDriver", null)
        container.putExtra("desktopTheme", null)
    }

    private companion object {
        const val TAG = "DXWrapperExtraction"
        val WINE_XRANDR_SUPPORT_CACHE = HashMap<String, Boolean>()
    }
}
