package com.skynetemu.games.beamng

import com.skynetemu.app.games.LinuxGameAdapter
import com.skynetemu.app.games.WindowsGameAdapter
import com.skynetemu.app.games.WindowsGameLaunch
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.app.routing.RegistryProfiles
import com.skynetemu.core.api.LaunchContext
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.DataRouteRule
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.Route
import com.skynetemu.core.api.routing.RouteConditions
import com.skynetemu.core.api.routing.RouteRule
import com.skynetemu.core.api.routing.RuleName
import android.content.Context
import com.skynetemu.app.games.LiftedFacts
import com.skynetemu.games.beamng.earth.EarthFeature
import com.skynetemu.games.beamng.earth.EarthLinux
import com.skynetemu.games.beamng.earth.EarthWindows
import com.skynetemu.games.beamng.multiplayer.BeamMpFeature
import com.skynetemu.games.beamng.multiplayer.BeamMpLinux
import com.skynetemu.games.beamng.multiplayer.BeamMpWindows
import com.skynetemu.games.beamng.renderer.BeamNgRenderers
import com.winlator.cmod.gameprofile.GameProfileCatalog
import com.winlator.cmod.gameprofile.GameVersionMatcher
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.perf.PerformanceTuning
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.core.WindowsLaunchPlan
import com.winlator.cmod.linux.LinuxLaunchOptions
import java.io.File

/**
 * BeamNG.drive on Linux (the x86-64 build `BinLinux/BeamNG.drive.x64` under an emulator, and the statically translated AArch64 build
 * `BinLinuxArm64/BeamNG.drive.x64`), versions 0.39 to 0.41. Slice 3a moved here: the environment the lifted build needs, the Lua JIT
 * arguments under FEX, and how its executable routes.
 * Slice 3c moved here the rest of the Linux game: the lifted arguments and web UI extension, the working folder and game root rules, the internal UI (L9),
 * the shared-storage rule, `SKY_EXE_PATH`, and the Lua JIT, shader and UI classes.
 * The Windows builds (`Bin64`, `BinArm64` and the root program): how they start, and what they draw with ([BeamNgRenderers]).
 * Not moved: the Steam launcher script's BeamNG case.
 */
object BeamNgAdapter : LinuxGameAdapter, WindowsGameAdapter {
    override val id = AdapterId("beamng")

    /** The registry profile ids of the game: the x86-64 build and the translated build. */
    private val X86_PROFILE = GameId("beamng-drive")
    private val LIFTED_PROFILE = GameId("beamng-drive-arm64")

    /** BeamNG's x86-64 Linux executable, `BinLinux/BeamNG.drive.x64`. */
    @JvmStatic
    fun isLinuxX86Program(executable: File?): Boolean =
        executable != null && "BeamNG.drive.x64" == executable.name && executable.parentFile != null && "BinLinux" == executable.parentFile.name

    /** BeamNG's Linux executable or its translated build: `BinLinux/BeamNG.drive.x64` or `BinLinuxArm64/BeamNG.drive.x64`. */
    @JvmStatic
    fun isLinuxProgram(program: String): Boolean {
        val file = File(program)
        val folder = file.parentFile
        return "BeamNG.drive.x64" == file.name && folder != null && ("BinLinux" == folder.name || "BinLinuxArm64" == folder.name)
    }

    override fun matches(ref: GameRef): Boolean {
        if (ref.gameId == X86_PROFILE || ref.gameId == LIFTED_PROFILE) return true
        val program = ref.program ?: return false
        if (ref.platform == ProgramRoutes.WINDOWS) return isWindowsProgram(program)
        return ref.platform == ProgramRoutes.LINUX && isLinuxProgram(program)
    }

    /** BeamNG's Windows executables: the root program, and the x64 and ARM64 builds in `Bin64` and `BinArm64` (any Wine route). A Windows path may use `\\`. */
    @JvmStatic
    fun isWindowsProgram(program: String): Boolean =
        program.replace('\\', '/').substringAfterLast('/').lowercase() in WINDOWS_PROGRAMS

    /** BeamMP and BeamNG.Earth: the features of this game, in the order they start at launch (the same on both platforms; each has its own integration). */
    override fun featureDeclarations(platform: PlatformId): List<FeatureDeclaration> = when (platform) {
        ProgramRoutes.LINUX -> listOf(FeatureDeclaration(BeamMpFeature, BeamMpLinux), FeatureDeclaration(EarthFeature, EarthLinux))
        ProgramRoutes.WINDOWS -> listOf(FeatureDeclaration(BeamMpFeature, BeamMpWindows), FeatureDeclaration(EarthFeature, EarthWindows))
        else -> emptyList()
    }

    /** What the translated build needs unless the shortcut set it: no ALSA (FMOD's aserver plugin path crashes; PulseAudio output works) and its threads on the performance cores. */
    override fun environment(ctx: LaunchContext): Map<String, String> = linkedMapOf("SKY_DLOPEN_DENY" to "libasound", "SKY_PIN" to "auto")

    /** The x86-64 program of the game: the bionic runtime with FEX (the profile has no per-version route yet). */
    override fun routes(): List<RouteRule> = listOf(
        DataRouteRule(
            RuleName("game beamng-drive: linux x86-64 program"), ProgramRoutes.PRIORITY_GAME_RULE,
            RouteConditions(
                formats = setOf(ExecutableFormat.ELF), architectures = setOf(CpuArchitecture.X86_64),
                games = setOf(X86_PROFILE), groups = setOf(RegistryProfiles.LINUX_GROUP),
            ),
            Route(ProgramRoutes.LINUX, com.skynetemu.core.api.PlatformFlavor.DEFAULT, ProgramRoutes.BIONIC, ProgramRoutes.FEX, ProgramRoutes.X11, null),
            adapterFromGame = true,
        ),
    )

    /** Under FEX the Lua JIT is turned off by a small game extension (the JIT's endless x86 code translation costs about 4x the frame rate). */
    override fun emulatedArguments(container: Container, program: File?, runsOnFex: Boolean, options: LinuxLaunchOptions): List<String> {
        if (!isLinuxX86Program(program)) return options.args
        return BeamNgLuaJit.arguments(container, program, runsOnFex, options)
    }

    // ---- the translated build (BinLinuxArm64) ---------------------------------------------------------------------------------

    private const val LIFTED_FOLDER = "BinLinuxArm64"
    private const val X86_FOLDER = "BinLinux"

    /** The game's x86-64 `BinLinux` folder beside the translated build, and the same executable in it. */
    override fun liftedFacts(program: File): LiftedFacts {
        val folder = program.parentFile
        if (folder == null || folder.name != LIFTED_FOLDER) return LiftedFacts.NONE
        return LiftedFacts(File(folder.parentFile, X86_FOLDER).isDirectory, File(folder.parentFile, X86_FOLDER + "/" + program.name).isFile)
    }

    /** The extension that serves the game's own UI to the app's WebView, copied into the game unless the shortcut brings its own `-lua`. */
    override fun prepareLifted(context: Context, program: File, arguments: List<String>): Boolean? =
        if ("-lua" in arguments) null else BeamNgWebUi.install(context, program)

    /**
     * What a translated build needs and the shortcut did not give: no Steam, no bindless graphics, and the extension that serves the game's own
     * UI (installed by [prepareLifted]). A shortcut that brings its own `-lua` keeps it.
     */
    override fun liftedArguments(current: List<String>, extensionInstalled: Boolean?): List<String> {
        val added = ArrayList<String>()
        for (flag in listOf("-nosteam", "-nogfxbindless")) if (flag !in current) added.add(flag)
        if ("-lua" !in current && extensionInstalled == true) {
            added.add("-lua")
            added.add("extensions.load('skynetwebui')")
        }
        return added
    }

    /** The game knows its own folder by the name `BinLinux`: the translated build starts there when it exists. */
    override fun liftedWorkingFolder(program: String, facts: LiftedFacts): String? {
        val folder = File(program).parentFile
        return if (folder != null && folder.name == LIFTED_FOLDER && facts.twinFolderExists) File(folder.parentFile, X86_FOLDER).path else null
    }

    /** The game finds its folder from `/proc/self/exe` and knows only `BinLinux`: the translated build answers with the x86-64 twin. */
    override fun liftedExecutablePath(program: String, facts: LiftedFacts): String? {
        val file = File(program)
        val folder = file.parentFile
        return if (folder != null && folder.name == LIFTED_FOLDER && facts.twinExecutableExists) File(folder.parentFile, X86_FOLDER + "/" + file.name).path else null
    }

    // ---- working folder and shared storage ---------------------------------------------------------------------------------

    /** The x86-64 build runs from the game root, where its data lives. */
    override fun runsFromGameRoot(program: File): Boolean = isLinuxX86Program(program)

    override fun defaultProgram(gameRoot: String): File = File(gameRoot, "BinLinux/BeamNG.drive.x64")

    override fun gameRootUnavailable(gameRoot: String): String = "BeamNG game data root is unavailable: $gameRoot"

    /** The direct Android FEX session maps guest files without PROT_EXEC, so the game runs from shared storage as it is. */
    override fun runsOnFexFromSharedStorage(program: File): Boolean = isLinuxX86Program(program)

    // ---- what the game offers its companions (BeamMP's launcher, BeamNG.Earth's server) -----------------------------------------

    /**
     * BeamMP's own rule is in its mod: it accepts one BeamNG minor version only (`compatibleVersion` in its `modScript.lua`; 41 since BeamMP 4.23.2,
     * the mod the launcher downloads today), so the switch is for the stock x86-64 Linux build of a game folder of that version ([BeamMpGameVersion]). The version is read from the game's `integrity.json` by the registry profile's own detector (the same
     * read that recognises the version of a shortcut). Reads files: call off the UI thread.
     */
    @JvmStatic
    fun linuxMultiplayerSupport(context: Context, program: File): BeamNgSupport =
        linuxCompanionSupport(context, program, "BeamMP", BeamMpGameVersion::unsupportedReason)

    /** The streamed real-world map (BeamNG.Earth) works with BeamNG 0.40.x and 0.41.x ([EarthGameVersion]): the same stock x86-64 build rule as BeamMP's. */
    @JvmStatic
    fun linuxStreamedWorldSupport(context: Context, program: File): BeamNgSupport =
        linuxCompanionSupport(context, program, "BeamNG.Earth", EarthGameVersion::unsupportedReason)

    private fun linuxCompanionSupport(context: Context, program: File, companion: String, rule: (String) -> String?): BeamNgSupport {
        val folder = program.parentFile
        if (program.name != "BeamNG.drive.x64" || folder == null) return BeamNgSupport.NotOffered
        if (folder.name == LIFTED_FOLDER)
            return BeamNgSupport.Unavailable("$companion does not work with the lifted ARM64 build; it needs the stock x86-64 game (BinLinux).")
        if (folder.name != X86_FOLDER) return BeamNgSupport.NotOffered
        val root = folder.parentFile ?: return BeamNgSupport.NotOffered
        return versionSupport(context, root, companion, rule)
    }

    /** BeamNG's Windows executables: the root program, and the x64 and ARM64 builds in `Bin64` and `BinArm64` (any Wine route). */
    private val WINDOWS_PROGRAMS = setOf("beamng.drive.exe", "beamng.drive.x64.exe", ARM64_PROGRAM)

    /**
     * The same rule for the Windows build of the game: the BeamMP launcher is an Android program that runs beside the Wine session, so only the
     * game version matters ([BeamMpGameVersion], read from the game folder's `integrity.json`). The game folder is the one that holds `integrity.json`: the
     * program's own folder (the root program) or the one above it (`Bin64`, `BinArm64` and their variants). Reads files: call off the UI thread.
     */
    @JvmStatic
    fun windowsMultiplayerSupport(context: Context, program: File): BeamNgSupport =
        windowsCompanionSupport(context, program, "BeamMP", BeamMpGameVersion::unsupportedReason)

    /**
     * The same for BeamNG.Earth on a Windows build ([EarthGameVersion]): its world server is a Linux program that runs beside the Wine session
     * (through FEX), so again only the game version matters. Reads files: call off the UI thread.
     */
    @JvmStatic
    fun windowsStreamedWorldSupport(context: Context, program: File): BeamNgSupport =
        windowsCompanionSupport(context, program, "BeamNG.Earth", EarthGameVersion::unsupportedReason)

    private fun windowsCompanionSupport(context: Context, program: File, companion: String, rule: (String) -> String?): BeamNgSupport {
        if (program.name.lowercase() !in WINDOWS_PROGRAMS || program.parentFile == null) return BeamNgSupport.NotOffered
        val root = windowsRoot(program)
            ?: return BeamNgSupport.Unavailable("The game version could not be read (integrity.json), so $companion cannot be offered.")
        return versionSupport(context, root, companion, rule)
    }

    /** The game folder of a Windows program: the program's own folder (the root program) or the one above it. */
    private fun windowsRoot(program: File): File? =
        listOfNotNull(program.parentFile, program.parentFile?.parentFile).firstOrNull { File(it, "integrity.json").isFile }

    private fun installedVersion(context: Context, root: File): String =
        GameProfileCatalog.game(context, X86_PROFILE.value, false)?.let { GameVersionMatcher.installedLabel(it, root, -1) }.orEmpty()

    /** The 34 of a Windows game that is 0.34.2; null when its version cannot be read. */
    fun windowsMinorVersion(context: Context, program: File): Int? =
        windowsRoot(program)?.let { Regex("^0\\.(\\d+)").find(installedVersion(context, it))?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * The game folder [root]'s version, read from `integrity.json`, checked by [rule] (null accepts, a line is the reason it does not): available,
     * or unavailable with the reason; an unreadable version is unavailable too. [companion] names the program in the reasons.
     */
    private fun versionSupport(context: Context, root: File, companion: String, rule: (String) -> String?): BeamNgSupport {
        val version = installedVersion(context, root)
        if (version.isEmpty()) return BeamNgSupport.Unavailable("The game version could not be read (integrity.json), so $companion cannot be offered.")
        rule(version)?.let { return BeamNgSupport.Unavailable(it) }
        return BeamNgSupport.Available(root)
    }

    // ---- the Windows builds ---------------------------------------------------------------------------------------------------

    /** The native ARM64 build, `BinArm64/BeamNG.drive.arm64.exe` (lower case: Windows names are compared like that). */
    const val ARM64_PROGRAM = "beamng.drive.arm64.exe"

    private fun isArm64Program(program: File) = program.name.lowercase() == ARM64_PROGRAM

    /** The ARM64 build looks for its data from the game's root folder. */
    override fun windowsWorkingFolder(program: File): File? =
        program.parentFile?.takeIf { isArm64Program(program) && it.name.equals("BinArm64", ignoreCase = true) }?.parentFile

    override fun windowsArguments(launch: WindowsGameLaunch, arguments: String): String {
        val result = BeamNgRenderers.launchArguments(launch, arguments)
        // The ARM64 build has no Steam library. The x64 builds get this from the game's profile, where it can be switched off.
        if (!isArm64Program(launch.program) || "-nosteam" in WindowsLaunchPlan.parseArguments(launch.inlineArguments + " " + result)) return result
        return "$result -nosteam".trimStart()
    }

    override fun prepareWindowsStart(launch: WindowsGameLaunch, arguments: String, screen: WindowsGameLaunch.Screen): String =
        BeamNgRenderers.prepare(launch, arguments, screen)

    override fun windowsEnvironment(program: File, env: EnvVars) {
        // The x64 builds ask Vulkan for the extensions of Wine's VR support. Proton reads their list from this variable without checking that there is one, and
        // only a running VR session sets it: the game died while it created the Vulkan device. One harmless extension, which the game asks for anyway.
        if (!env.has(WINE_VR_EXTENSIONS)) env.put(WINE_VR_EXTENSIONS, "VK_KHR_image_format_list")
        if (!isArm64Program(program)) return
        val overrides = env.get("WINEDLLOVERRIDES")
        val libraries = overrides.split(';').filter { '=' in it }.flatMap { it.substringBefore('=').split(',') }.map { it.trim().lowercase() }
        if ("browseui" !in libraries) env.put("WINEDLLOVERRIDES", if (overrides.isEmpty()) "browseui=" else "$overrides;browseui=")
        for (sync in listOf("WINEESYNC", "WINEFSYNC")) if (!env.has(sync)) env.put(sync, "0")
    }

    private const val WINE_VR_EXTENSIONS = "__WINE_OPENXR_VK_DEVICE_EXTENSIONS"

    override fun newWindowsShortcut(program: File, extras: MutableMap<String, String>) {
        // The file decides, not its name alone: these are for a program that really is ARM64.
        if (!isArm64Program(program) || WindowsExecutable.detect(program) != WindowsExecutable.Architecture.ARM64) return
        if (extras["execArgs"].isNullOrEmpty()) extras["execArgs"] = "-nosteam"
        if (extras["gameProfile"].isNullOrEmpty()) extras["gameProfile"] = X86_PROFILE.value
        // Without the prime cores the game draws slightly faster for less power: the graphics chip is the limit, and they share its heat and power budget. (Measured with 0.41.)
        if (extras["cpuList"].isNullOrEmpty()) PerformanceTuning.withoutPrimeCores().takeIf { it.isNotEmpty() }?.let { extras["cpuList"] = it }
        val env = EnvVars("WINEESYNC=0 WINEFSYNC=0 WINEDLLOVERRIDES=browseui=;windows.ui=d")
        env.putAll(extras["envVars"])
        extras["envVars"] = env.toString()
    }

    // ---- the internal UI (L9) --------------------------------------------------------------------------------------------------

    override fun selectProgram(context: Context, container: Container, path: String, options: LinuxLaunchOptions): String =
        BeamNgInternalUi.select(context, container, path, options)

    override fun usesAlternateRuntime(command: Array<String>): Boolean = BeamNgInternalUi.selected(command)

    override fun alternateRuntime(container: Container): Container = BeamNgInternalUi.runtimeFor(container)

    /** The native Windows ARM64 preset has an explicit cache choice; it is kept over the game's generic Windows default. */
    override fun presetExtrasKept(ref: GameRef): List<String> = if (ref.gameId == X86_PROFILE) listOf("fileCache") else emptyList()
}
