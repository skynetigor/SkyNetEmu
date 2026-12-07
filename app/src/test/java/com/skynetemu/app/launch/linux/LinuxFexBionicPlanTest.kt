package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.Extension
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchStep
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.PlanSlot
import com.skynetemu.core.api.PluginId
import com.winlator.cmod.fexcore.FEXCorePreset
import com.winlator.cmod.fexcore.FEXCorePresetManager
import com.winlator.cmod.testing.Golden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Golden files and rules of the L5 plan (FEX on Android's C library). The inputs are literal: the planner reads nothing, so these tests
 * touch no file and need no Android. The file-by-file equality with the old builder is in `LinuxFexBionicOracleTest`.
 */
class LinuxFexBionicPlanTest {
    private val files = "/data/user/0/com.winlator.cmod.dev/files"
    private val home = "$files/containers/1/linux-home"
    private val imagefs = "$files/imagefs"
    private val fexDir = "$files/linux-fex-bionic"
    private val external = "/storage/emulated/0"

    private val hostBase = linkedMapOf(
        "HOME" to home, "USER" to "xuser", "LANG" to "C.UTF-8", "TMPDIR" to "$imagefs/usr/tmp", "XDG_RUNTIME_DIR" to "$imagefs/usr/tmp",
        "XDG_DATA_DIRS" to "$imagefs/usr/share", "XDG_CONFIG_DIRS" to "$imagefs/usr/etc/xdg", "PATH" to "$imagefs/usr/bin:/system/bin",
        "DISPLAY" to ":0", "LD_LIBRARY_PATH" to "$imagefs/usr/lib:/system/lib64", "FONTCONFIG_PATH" to "$imagefs/usr/etc/fonts",
        "ALSA_CONFIG_PATH" to "$imagefs/usr/share/alsa/alsa.conf", "ALSA_PLUGIN_DIR" to "$imagefs/usr/lib/alsa-lib",
        "SSL_CERT_FILE" to "$imagefs/usr/etc/tls/cert.pem", "SSL_CERT_DIR" to "$imagefs/usr/etc/tls/certs",
        "PULSE_SERVER" to "$imagefs/tmp/.sound/PA0", "ANDROID_SYSVSHM_SERVER" to "$imagefs/tmp/.sysvshm/SM0",
        "LD_PRELOAD" to "$imagefs/usr/lib/libandroid-sysvshm.so", "VK_ICD_FILENAMES" to "$files/linux-bionic/wrapper_icd.json",
        "VK_LAYER_PATH" to "$imagefs/usr/share/vulkan/implicit_layer.d:$imagefs/usr/share/vulkan/explicit_layer.d",
        "WRAPPER_LAYER_PATH" to "$imagefs/usr/lib", "WRAPPER_CACHE_PATH" to "$imagefs/usr/var/cache", "WRAPPER_VK_VERSION" to "1.3.289",
        "WRAPPER_RESOURCE_TYPE" to "auto", "WRAPPER_DISABLE_PRESENT_WAIT" to "0", "WRAPPER_EMULATE_BCN" to "1",
        "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
    )

    private val config = "{\n  \"Config\": {\n    \"RootFS\": \"$files/linux-rootfs/rootfs-a\",\n    \"Env\": [\"LD_PRELOAD=$files/linux-shim/libskyshim_x64.so\"]\n  },\n" +
        "  \"ThunksDB\": { \"Vulkan\": 1, \"GL\": 0, \"drm\": 0, \"asound\": 0, \"WaylandClient\": 0, \"cuda\": 0 }\n}\n"

    private fun preset(id: String): List<String> =
        FEXCorePresetManager.getEnvVars(null, id).toStringArray().toList()

    /** The session's own environment (what `LinuxSession.build` hands over) plus the container's FEX preset. */
    private fun sessionEnv(preset: String, extras: List<String> = emptyList()): Map<String, String> {
        val entries = listOf(
            "HOME=/root", "DISPLAY=:0", "PATH=/usr/bin:/bin", "LANG=C.UTF-8", "LD_LIBRARY_PATH=/root/lib:/usr/lib",
            "MESA_VK_WSI_PRESENT_MODE=mailbox", "TU_DEBUG=noconform", "tu_allow_concurrent_binning=true", "FEX_SILENTLOG=1",
        ) + preset(preset) + extras
        return entries.associateTo(LinkedHashMap()) { it.substringBefore('=') to it.substringAfter('=') }
    }

    private fun inputs(
        executable: String,
        guestEnv: Map<String, String>,
        arguments: List<String> = emptyList(),
        cpuList: String? = null,
        gpuMemory: String = "0",
        upscale: Boolean = false,
        gameRoot: String = "",
        resolvedGameRoot: String? = null,
        existing: Set<String> = emptySet(),
        devHostEnv: String? = null,
    ) = FexBionicInputs(
        executable = executable,
        arguments = arguments,
        guestEnv = guestEnv,
        home = home,
        directHome = home,
        appId = null,
        filesDir = files,
        imageFsRoot = imagefs,
        rootfsDir = "$files/linux-rootfs/rootfs-a",
        fexBinary = "$fexDir/FEX",
        launchParent = "$files/linux-bionic/bionic-launch-parent",
        guestThunksDir = "$files/linux-emulators/fex-2610/share/fex-emu/GuestThunks",
        thunksDb = "$files/linux-emulators/fex-2610/share/fex-emu/ThunksDB.json",
        configJson = config,
        hostBaseEnv = hostBase,
        libraries = FexBionicInputs.librariesFor(executable, guestEnv, home),
        guestShims = listOf("libskyplatform_x64.so", "libskysysv_x64.so", "libskysockets_x64.so", "libskyshim_x64.so", "libcefnosb_x64.so", "libskyshm_x64.so")
            .map { "$files/linux-shim/$it" },
        upscaleShim = if (upscale) "$files/linux-shim/libskyup_x64.so" else null,
        sigsysLibrary = "$files/linux-shim/libskysigsys.so",
        externalStorage = external,
        steamThunksJson = null,
        devHostEnv = devHostEnv,
        gpuMemory = GpuMemoryFacts(gpuMemory, "$files/linux-gpu-memory", "$files/linux-shim/skynet-gpu-memory.sh"),
        cpuList = cpuList,
        gameRoot = gameRoot,
        resolvedGameRoot = resolvedGameRoot,
        existingDirectories = existing,
    )

    private val beamngHome = "$home/games/BeamNG.drive/BinLinux/BeamNG.drive.x64"
    private val beamngShared = "$external/Winlator/Games/BeamNG.drive/BinLinux/BeamNG.drive.x64"
    private val cs2 = "$home/steam/steamapps/common/Counter-Strike Global Offensive/game/bin/linuxsteamrt64/cs2"

    private fun section(title: String, text: String) = "######## $title\n$text\n"

    @Test
    fun goldenShapes() {
        val out = StringBuilder()
        // BeamNG 0.40 BinLinux FEX shortcut, game folder in the container, preset PERFORMANCE, no FEX_* extras
        val a = inputs(beamngHome, sessionEnv(FEXCorePreset.PERFORMANCE), existing = setOf("$home/games/BeamNG.drive"))
        out.append(section("BeamNG 0.40 BinLinux, container storage, PERFORMANCE, no extras", PlanText.render(LinuxFexBionicPlanner.plan(a))))
        // the same game on shared storage with its own game root, COMPATIBILITY, FEX_* extras, cores, budget, upscaler
        val extras = listOf("FEX_TSOENABLED=0", "FEX_MULTIBLOCK=0", "SKY_UP=1", "MESA_GLTHREAD=true", "SKY_HOST_PRELOAD=/host/libextra.so")
        val b = inputs(
            beamngShared, sessionEnv(FEXCorePreset.COMPATIBILITY, extras), listOf("-nosplash"), cpuList = "4,5,6,7", gpuMemory = "4096",
            upscale = true, gameRoot = "$external/Winlator/Games/BeamNG.drive", resolvedGameRoot = "$external/Winlator/Games/BeamNG.drive",
            existing = setOf("$external/Winlator/Games/BeamNG.drive"),
        )
        out.append(section("BeamNG 0.40 BinLinux, shared storage, COMPATIBILITY, FEX_* extras, cores 4-7, 4096 MiB budget, upscaler", PlanText.render(LinuxFexBionicPlanner.plan(b))))
        // CS2 without the bridge: a direct shortcut, TSO on for it
        val c = inputs(cs2, sessionEnv(FEXCorePreset.COMPATIBILITY, listOf("FEX_TSOENABLED=1")), listOf("-novid", "+map", "de_dust2"))
        out.append(section("CS2 bridge-free direct FEX, COMPATIBILITY, FEX_TSOENABLED=1", PlanText.render(LinuxFexBionicPlanner.plan(c))))
        // the Steam form (the bridge's use of the same planner): ids and the client's folders
        val steam = c.copy(
            appId = "730", guestEnv = c.guestEnv + mapOf("SKY_PATHMAP_TMP" to "$home/.steam/tmp"),
            steamThunksJson = "{\"ThunksDB\": {\"Vulkan\": 1, \"GL\": 1}}",
        )
        out.append(section("CS2 Steam form (appId 730, client tmp, the game's own thunk selection)", PlanText.render(LinuxFexBionicPlanner.plan(steam))))
        // a development host env file
        val d = inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE), devHostEnv = "MESA_GPU_TRACES=1\nLD_PRELOAD=/extra/libdev.so\n#c=1\nFEX_APP_CONFIG=/dev/config\n")
        out.append(section("development fex-host.env (host only; LD_PRELOAD appended, FEX_APP_CONFIG overridden by FEX itself afterwards)", PlanText.render(LinuxFexBionicPlanner.plan(d))))
        Golden.check("LinuxFexBionicPlan.shapes", out.toString())
    }

    @Test
    fun stepOrderGolden() {
        val order = LinuxFexBionicPlanner.contributions().sortedWith(Contribution.ORDER)
            .joinToString("\n") { "${it.extension.phase} ${it.extension.order} ${it.plugin}" }
        Golden.check("LinuxFexBionicPlan.steps", order)
    }

    @Test
    fun presetsAreDifferentInputsToTheSamePlan() {
        val perf = LinuxFexBionicPlanner.plan(inputs(beamngHome, sessionEnv(FEXCorePreset.PERFORMANCE), existing = setOf("$home/games/BeamNG.drive")))
        val comp = LinuxFexBionicPlanner.plan(inputs(beamngHome, sessionEnv(FEXCorePreset.COMPATIBILITY), existing = setOf("$home/games/BeamNG.drive")))
        // only the values of the preset's variables differ, in both environments, and with the same writers
        val changed = perf.environment.filter { (k, v) -> comp.environment[k] != v }.keys
        assertTrue(changed.all { it.startsWith("FEX_") })
        assertEquals("0", perf.environment["FEX_TSOENABLED"])
        assertEquals("1", comp.environment["FEX_TSOENABLED"])
        assertEquals(perf.provenance.environment["FEX_TSOENABLED"]!!.plugin, comp.provenance.environment["FEX_TSOENABLED"]!!.plugin)
        assertEquals(PluginId("host-forwarded-env"), perf.provenance.environment["FEX_TSOENABLED"]!!.plugin)
        // the same variable also reaches the program through the configuration file's Env
        assertEquals("0", perf.childEnvironment["FEX_TSOENABLED"])
    }

    @Test
    fun theRealPlanHasNoConflictsOnlyDeclaredOverrides() {
        val plan = LinuxFexBionicPlanner.plan(
            inputs(cs2, sessionEnv(FEXCorePreset.COMPATIBILITY, listOf("SKY_UP=1", "SKY_HOST_PRELOAD=/h.so")), upscale = true, gpuMemory = "2048"),
        )
        assertTrue(plan.conflicts.isEmpty())
        plan.requireNoConflicts()
        assertTrue(plan.overrides.isNotEmpty())
        assertTrue(plan.overrides.any { it.slot == PlanSlot.ENVIRONMENT && it.name == "LD_LIBRARY_PATH" })
    }

    @Test
    fun twoStepsWritingTheSameVariableAreReported() {
        val rival = Contribution(
            PluginId("rival-step"),
            Extension.LaunchContribution(
                LaunchPhase.ENVIRONMENT, 150,
                LaunchStep { _, plan -> plan.setEnv("FEX_ROOTFS", "/elsewhere"); plan.setChildEnv("HOME", "/rival") }, critical = false,
            ),
        )
        val plan = LinuxFexBionicPlanner.plan(inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE)), listOf(rival))
        assertEquals(listOf("ENVIRONMENT FEX_ROOTFS", "CHILD_ENVIRONMENT HOME").sorted(), plan.conflicts.map { "${it.slot} ${it.name}" }.sorted())
        val fex = plan.conflicts.first { it.name == "FEX_ROOTFS" }
        assertEquals(listOf("fex-host-env", "rival-step"), fex.writes.map { it.writer.plugin.value })
        assertEquals("/elsewhere", plan.environment["FEX_ROOTFS"])   // visible, not silent
        assertEquals(PluginId("rival-step"), plan.provenance.environment["FEX_ROOTFS"]!!.plugin)
        val error = assertThrows(IllegalStateException::class.java) { plan.requireNoConflicts() }
        assertTrue(error.message!!.contains("FEX_ROOTFS") && error.message!!.contains("rival-step"))
    }

    @Test
    fun planningIsPure() {
        // inputs naming folders that do not exist: planning twice gives equal plans and creates nothing
        val ghost = "/nonexistent-skynet-test-root"
        val i = inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE)).copy(filesDir = ghost, fexBinary = "$ghost/linux-fex-bionic/FEX", rootfsDir = "$ghost/rootfs")
        val one = LinuxFexBionicPlanner.plan(i)
        val two = LinuxFexBionicPlanner.plan(i)
        assertEquals(one, two)
        assertFalse(File(ghost).exists())
        // every effect is data: nothing in the plan is a file handle
        assertTrue(one.effects.all { it.effect is PlanEffect })
        assertEquals("fex_bionic", one.mode)
    }

    @Test
    fun theEnvironmentOrderIsTheOldBuildersOrder() {
        val plan = LinuxFexBionicPlanner.plan(inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE, listOf("FEX_TSOENABLED=1"))))
        val keys = plan.environment.keys.toList()
        // LD_PRELOAD was removed from the base and put again after the shims: it comes after the base's last variable
        assertTrue(keys.indexOf("LD_PRELOAD") > keys.indexOf("MESA_VK_WSI_PRESENT_MODE"))
        assertTrue(keys.indexOf("SKY_SIGSYS_LOG") < keys.indexOf("LD_PRELOAD"))
        assertTrue(keys.indexOf("LD_PRELOAD") < keys.indexOf("FEX_APP_CONFIG"))
        assertTrue(keys.indexOf("FEX_NEEDSSECCOMP") < keys.indexOf("XDG_DATA_HOME") || "XDG_DATA_HOME" !in keys)
        assertEquals(PluginId("host-preload"), plan.provenance.environment["LD_PRELOAD"]!!.plugin)
    }

    @Test
    fun launchesThatCannotRunFailWhilePlanning() {
        val missing = inputs(beamngHome, sessionEnv(FEXCorePreset.PERFORMANCE), gameRoot = "/root/missing", resolvedGameRoot = null)
        assertEquals("BeamNG game data root is unavailable: /root/missing",
            assertThrows(IOException::class.java) { LinuxFexBionicPlanner.plan(missing) }.message)
        val noCores = inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE), cpuList = "-1")
        assertEquals("Android FEX CPU affinity selects no cores", assertThrows(IOException::class.java) { LinuxFexBionicPlanner.plan(noCores) }.message)
        // a program that is not BeamNG ignores the game root
        val other = inputs(cs2, sessionEnv(FEXCorePreset.PERFORMANCE), gameRoot = "/root/missing")
        assertEquals("$home/steam/steamapps/common/Counter-Strike Global Offensive/game/bin/linuxsteamrt64", LinuxFexBionicPlanner.plan(other).workingDirectory)
    }
}
