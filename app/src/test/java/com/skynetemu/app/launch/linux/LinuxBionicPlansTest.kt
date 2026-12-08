package com.skynetemu.app.launch.linux

import com.skynetemu.core.api.Contribution
import com.skynetemu.core.api.LaunchPhase
import com.skynetemu.core.api.LaunchPlanBuilder
import com.skynetemu.core.api.PlanEffect
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.Writer
import com.winlator.cmod.testing.Golden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Golden files and rules of the L4 (Box64 on Android's C library) and L6 (lifted program on Android's C library) plans and of the pure
 * helpers they share. The inputs are literal: planning reads nothing, so these tests touch no file and need no Android. The equality with the
 * old builders, file by file, is in `LinuxBox64BionicOracleTest` and `LinuxLiftedBionicOracleTest`.
 */
class LinuxBionicPlansTest {
    private val files = "/data/user/0/com.winlator.cmod.dev/files"
    private val home = "$files/containers/1/linux-home"
    private val imagefs = "$files/imagefs"
    private val external = "/storage/emulated/0"
    private val rootfs = "$files/linux-rootfs/rootfs-a"
    private val x86Lib = "$rootfs/usr/lib/x86_64-linux-gnu"

    private fun native(graphics: Map<String, String> = mapOf("version" to "System"), driver: AdrenotoolsDriverFacts? = null, system: Boolean = false) =
        NativeEnvironmentFacts(
            home = home, imageFsRoot = imagefs, imageFsLibDir = "$imagefs/usr/lib", displayNumber = 135,
            sysvshmLibrary = "$imagefs/usr/lib/libandroid-sysvshm.so", wrapperIcd = "$files/linux-bionic/wrapper_icd.json",
            graphics = graphics, systemDriver = system, driver = driver,
        )

    private val turnip = AdrenotoolsDriverFacts("$files/contents/adrenotools/turnip-a/", "$imagefs/usr/lib", "libvulkan_freedreno.so", "$external/Winlator/")

    private fun gpu(budget: String = "0", bionic: Boolean = true, activate: Boolean = true) = GpuMemoryLayerFacts(
        megabytes = budget, layerRoot = "$files/linux-gpu-memory", script = "$files/linux-shim/skynet-gpu-memory.sh",
        variant = "bionic", bionic = bionic, activate = activate,
        libraries = if (budget == "0") emptyMap() else mapOf("bionic" to "$files/linux-shim/libVkLayer_skynet_gpu_memory_bionic.so"),
    )

    private fun lsfgOff() = LsfgHostFacts(false, true, 0, "", 0f, false, 0, "", "winlator-lsfg", "$home/.config/lsfg-vk/conf.toml")
    private fun lsfgArmed(multiplier: Int) = LsfgHostFacts(
        true, true, multiplier, "$files/lsfg-vk/Lossless.dll", 0.8f, false, 60, "mailbox", "winlator-lsfg", "$home/.config/lsfg-vk/conf.toml",
    )

    // ---- L4 ----------------------------------------------------------------------------------------------------------------

    private val x86Names = listOf("libc.so.6", "libz.so.1", "libGL.so.1", "libgtk-3.so.0", "libLLVM-15.so", "libdrm.so.2", "libvulkan.so.1", "libglib-2.0.so.0")

    private fun box64(
        program: String,
        guestEnv: List<String> = listOf("HOME=/root", "DISPLAY=:0", "LD_LIBRARY_PATH=/root/lib:/usr/lib"),
        commandEnv: List<String> = emptyList(),
        arguments: List<String> = emptyList(),
        gpu: GpuMemoryLayerFacts = gpu(),
        lsfg: LsfgHostFacts = lsfgOff(),
        debug: String? = null,
        x86: X86LibsFacts? = X86LibsFacts(x86Lib, x86Names, 1_700_000_000_000L, emptySet()),
        platformTls: String? = "$files/linux-bionic/platform-tls",
        alsa: AlsaPulseFacts? = AlsaPulseFacts("$files/linux-bionic/alsa-pulse.conf", "$x86Lib/alsa-lib"),
        cef: Boolean = false,
    ) = Box64BionicInputs(
        hostProgram = program, arguments = arguments, guestEnv = guestEnv, commandEnv = commandEnv, home = home, filesDir = files,
        box64 = "$files/linux-bionic/box64-bionic", launchParent = "$files/linux-bionic/bionic-launch-parent",
        native = native(), lsfg = lsfg, platformTls = platformTls, gpuMemory = gpu, alsa = alsa, x86Libs = x86,
        noGlLibrary = "$files/linux-bionic/libskynogl_x64.so", noGlExisting = setOf("libEGL.so.1"),
        sessionShmDir = "$files/linux-session/shm",
        cefProgramFiles = if (cef) setOf("icudtl.dat", "resources.pak", "v8_context_snapshot.bin") else emptySet(),
        cefGameFolderExisting = if (cef) setOf("resources.pak") else emptySet(),
        programHasLibcef = cef, debugEnvironment = debug, externalStorage = external,
    )

    private val beamng034 = "$home/games/BeamNG.drive-0.34/BinLinux/BeamNG.drive.x64"
    private val cefGame = "$home/games/cefgame/bin/game"

    private fun section(title: String, text: String) = "######## $title\n$text\n"

    @Test
    fun box64GoldenShapes() {
        val out = StringBuilder()
        // BeamNG 0.34 Linux (the x86-64 build) on Box64: the session's Box64 settings, a 4096 MiB budget, no frame generation
        val beam = box64(
            beamng034,
            guestEnv = listOf("HOME=/root", "DISPLAY=:0", "PATH=/usr/bin:/bin", "LD_LIBRARY_PATH=/root/lib:/usr/lib", "BOX64_DYNAREC_SAFEFLAGS=1", "BOX64_MAXCPU=8",
                "BOX64_LD_LIBRARY_PATH=/root/games/BeamNG.drive-0.34/BinLinux", "BOX64_LD_PRELOAD=::$files/linux-shim/libskyshim_x64.so:", "TU_DEBUG=noconform",
                "MESA_VK_WSI_PRESENT_MODE=mailbox", "SKY_UP=1", "SKY_ROOT=/r", "FEX_TSO=1"),
            arguments = listOf("-nosteam", "-gfx", "vk"), gpu = gpu("4096"),
        )
        out.append(section("BeamNG 0.34 Linux on Box64, 4096 MiB budget, no frame generation", PlanText.render(Box64BionicPlanner.plan(beam))))
        // an embedded Chromium game: resource links, frame generation 2x, a debugging pipe and file, and the shortcut's own overrides
        val cef = box64(
            cefGame, commandEnv = listOf("BOX64_NOBANNER=0", "SKY_X=/root/y", "BADENTRY"), arguments = listOf("-novid", "/root/save"),
            lsfg = lsfgArmed(2), debug = "# c\nSKY_BIONIC_PIPE=grep -B3 foo\nBOX64_LOG=1\n", cef = true,
        )
        out.append(section("embedded Chromium game, frame generation 2x, debugging file and pipe, shortcut overrides", PlanText.render(Box64BionicPlanner.plan(cef))))
        // nothing installed: no root filesystem, the platform TLS links failed, the program's own libraries only
        val bare = box64(cefGame, x86 = null, platformTls = null, alsa = null)
        out.append(section("no root filesystem, platform TLS links failed", PlanText.render(Box64BionicPlanner.plan(bare))))
        // the folder of x86-64 links is already built for this listing: nothing is rebuilt
        val marker = ".done-${x86Names.size}-1700000000000-${X86LibsStep.SKIP.joinToString(",").hashCode()}"
        val built = box64(beamng034, x86 = X86LibsFacts(x86Lib, x86Names, 1_700_000_000_000L, setOf(marker, "libc.so.6")))
        out.append(section("the x86-64 library links are up to date", PlanText.render(Box64BionicPlanner.plan(built))))
        Golden.check("Box64BionicPlan.shapes", out.toString())
    }

    @Test
    fun box64StepOrderGolden() {
        val order = Box64BionicPlanner.contributions(box64(beamng034)).sortedWith(Contribution.ORDER)
            .joinToString("\n") { "${it.extension.phase} ${it.extension.order} ${it.plugin}" }
        Golden.check("Box64BionicPlan.steps", order)
    }

    @Test
    fun box64PlanIsPureHasNoConflictsAndFailsNothing() {
        val ghost = "/nonexistent-skynet-test-root"
        val i = box64(beamng034, gpu = gpu("2048"), lsfg = lsfgArmed(3), debug = "BOX64_LOG=1\n", cef = true).copy(filesDir = ghost, sessionShmDir = "$ghost/shm")
        val one = Box64BionicPlanner.plan(i)
        assertEquals(one, Box64BionicPlanner.plan(i))
        assertFalse(File(ghost).exists())
        one.requireNoConflicts()
        assertTrue(one.effects.all { it.effect is PlanEffect })
        assertEquals("bionic", one.mode)
        assertEquals("$home/games/BeamNG.drive-0.34/BinLinux", one.workingDirectory)
        // the only effect that may fail the launch is the GPU layer's manifest; everything the old builder tolerated is best effort
        val strict = one.effects.filter { it.effect !is PlanEffect.BestEffort }
        assertTrue(strict.isNotEmpty() && strict.all { it.writer.plugin.value == "gpu-memory-layer" })
        assertEquals(listOf("lsfg-host-renderer"), one.hooks.map { it.name })
    }

    @Test
    fun box64SessionVariablesAreFilteredAsTheOldBuilderFiltered() {
        val plan = Box64BionicPlanner.plan(
            box64(
                beamng034,
                guestEnv = listOf("SKY_ROOT=/r", "SKY_PATHMAP=p", "SKY_FEX_X=1", "SKY_X86_EMULATOR=box64", "SKY_OWN=/root/x", "TZ=UTC", "GDK_X=1", "QT_QPA_PLATFORM=xcb",
                    "SDL_A=1", "FOO=1", "MESA_A=1", "BOX64_LD_LIBRARY_PATH=/root/l", "BOX64_LD_PRELOAD=::a.so::b.so:", "NOEQ", "=x"),
            ),
        )
        val env = plan.environment
        assertNull(env["SKY_ROOT"]); assertNull(env["SKY_PATHMAP"]); assertNull(env["SKY_FEX_X"]); assertNull(env["SKY_X86_EMULATOR"]); assertNull(env["FOO"])
        assertEquals("$home/x", env["SKY_OWN"])
        assertEquals("UTC", env["TZ"]); assertEquals("1", env["GDK_X"]); assertEquals("xcb", env["QT_QPA_PLATFORM"]); assertEquals("1", env["MESA_A"])
        assertEquals("a.so:b.so", env["BOX64_LD_PRELOAD"])
        // the program's own BOX64_LD_LIBRARY_PATH is only an input of the final one
        assertTrue(env["BOX64_LD_LIBRARY_PATH"]!!.contains("$home/l"))
        assertTrue(env["BOX64_LD_LIBRARY_PATH"]!!.startsWith("$files/linux-bionic/nogl:$home/l:$files/linux-bionic/x86libs:"))
    }

    @Test
    fun theDebuggingPipeWrapsTheCommandInAShell() {
        val plan = Box64BionicPlanner.plan(box64(beamng034, debug = "SKY_BIONIC_PIPE=grep -B3 foo\n", arguments = listOf("-a")))
        assertEquals(listOf("/system/bin/sh", "-c", "\"\$@\" 2>&1 | grep -B3 foo; echo \"piped\" >&2", "sh"), plan.arguments.take(4))
        assertEquals("-a", plan.arguments.last())
    }

    // ---- L6 ----------------------------------------------------------------------------------------------------------------

    private val bng040 = "$home/games/BeamNG.drive/BinLinuxArm64/BeamNG.drive.x64"
    private val bng0394 = "$home/games/BeamNG.drive-0.39.4/BinLinuxArm64/BeamNG.drive.x64"
    private val liftedApp = "$home/games/lifted/app"

    private fun lifted(
        program: String,
        guestEnv: List<String> = listOf("HOME=/root", "DISPLAY=:0", "LD_LIBRARY_PATH=/root/lib:/usr/lib"),
        commandEnv: List<String> = emptyList(),
        arguments: List<String> = emptyList(),
        gpu: GpuMemoryLayerFacts = gpu(),
        lsfg: LsfgHostFacts = lsfgOff(),
        debug: String? = null,
        binLinux: Boolean = false,
        binLinuxExe: Boolean = false,
        webUi: Boolean? = null,
        shim: String? = "$files/linux-bionic/libskyshim_bionic.so",
        transport: Boolean = false,
    ) = LiftedBionicInputs(
        program = program, arguments = arguments, guestEnv = guestEnv, commandEnv = commandEnv, home = home,
        launchParent = "$files/linux-bionic/bionic-launch-parent", native = native(), platformTls = "$files/linux-bionic/platform-tls",
        gpuMemory = gpu, lsfg = lsfg, debugEnvironment = debug, bionicShim = shim, inputDir = "$files/imagefs/dev/input", nativeInputTransport = transport,
        sessionShmDir = "$files/linux-session/shm", externalStorage = external, binLinuxFolderExists = binLinux, binLinuxExecutableExists = binLinuxExe,
        webUiExtensionInstalled = webUi,
    )

    private val upscaler = listOf("SKY_UP=1", "SKY_UP_SCALE=0.7", "SKY_UP_MODE=fsr")
    private val internalUi = listOf(
        "SKY_CEF_NATIVE_TOUCH=1", "SDL_TOUCH_MOUSE_EVENTS=0", "SDL_VIDEO_X11_XINPUT2=1", "FONTCONFIG_FILE=/root/cef040/fonts.conf", "SKY_CEF_LIB=/root/cef040/cef/libcef.so",
        "SKY_CEF_DIR=/root/cef040/cef", "SKY_EXE_PATH=/root/cef040/game/BinLinux/BeamNG.drive.x64", "TMPDIR=/data/cache", "SKY_CEF_CACHE=/data/cache/bi040",
        "SKY_CEF_ARGS=--disable-gpu,--disable-in-process-stack-traces",
    )
    private val base = listOf("HOME=/root", "DISPLAY=:0", "LD_LIBRARY_PATH=/root/lib:/usr/lib")

    @Test
    fun liftedGoldenShapes() {
        val out = StringBuilder()
        val a = lifted(bng040, guestEnv = base + upscaler + internalUi, binLinux = true, binLinuxExe = true, webUi = true, lsfg = lsfgArmed(2), gpu = gpu("4096"), transport = true)
        out.append(section("lifted BeamNG 0.40 (BinLinuxArm64, BinLinux beside it), internal UI and upscaler environment, UI extension installed, 2x, 4096 MiB", PlanText.render(LiftedBionicPlanner.plan(a))))
        val b = lifted(bng0394, webUi = true, arguments = listOf("-nosfx"))
        out.append(section("lifted BeamNG 0.39.4 (no BinLinux folder), UI extension installed", PlanText.render(LiftedBionicPlanner.plan(b))))
        val c = lifted(bng040, guestEnv = base + upscaler, binLinux = true, webUi = false, arguments = listOf("-lua", "mine()"), commandEnv = listOf("SKY_PIN=2", "SKY_LIFTED_CWD=/root/games/BeamNG.drive/Content"))
        out.append(section("lifted BeamNG 0.40, upscaler, the shortcut brings its own -lua and SKY_LIFTED_CWD and SKY_PIN", PlanText.render(LiftedBionicPlanner.plan(c))))
        val d = lifted(liftedApp, guestEnv = base + listOf("SKY_LIFTED_CWD=/root/games/lifted/bin", "TZ=UTC", "WRAPPER_X=y", "FEX_NOT_THIS=1", "FEX_OTHER=1"), shim = null, debug = "BOX64_LOG=1\nSKY_PIN=0\n")
        out.append(section("any other lifted program: SKY_LIFTED_CWD, no gamepad shim, a debugging file", PlanText.render(LiftedBionicPlanner.plan(d))))
        Golden.check("LiftedBionicPlan.shapes", out.toString())
    }

    @Test
    fun liftedStepOrderGolden() {
        val order = LiftedBionicPlanner.contributions(lifted(bng040)).sortedWith(Contribution.ORDER)
            .joinToString("\n") { "${it.extension.phase} ${it.extension.order} ${it.plugin}" }
        Golden.check("LiftedBionicPlan.steps", order)
    }

    @Test
    fun liftedPlanIsPureAndHasNoConflicts() {
        val i = lifted(bng040, guestEnv = base + upscaler + internalUi, binLinux = true, binLinuxExe = true, webUi = true, gpu = gpu("512"), lsfg = lsfgArmed(4))
            .copy(sessionShmDir = "/nonexistent-skynet-test-root/shm")
        val one = LiftedBionicPlanner.plan(i)
        assertEquals(one, LiftedBionicPlanner.plan(i))
        assertFalse(File("/nonexistent-skynet-test-root").exists())
        one.requireNoConflicts()
        assertEquals("bionic", one.mode)
        assertEquals("$home/games/BeamNG.drive/BinLinux", one.workingDirectory)
    }

    @Test
    fun theBeamNgSpecialCasesAreTheirOwnSteps() {
        val plan = LiftedBionicPlanner.plan(lifted(bng040, binLinux = true, binLinuxExe = true, webUi = true))
        val env = plan.provenance.environment
        assertEquals(PluginId("beamng-environment"), env["SKY_DLOPEN_DENY"]!!.plugin)
        assertEquals(PluginId("beamng-environment"), env["SKY_PIN"]!!.plugin)
        assertEquals(PluginId("lifted-paths-env"), env["SKY_EXE_PATH"]!!.plugin)
        assertEquals("$home/games/BeamNG.drive/BinLinux/BeamNG.drive.x64", plan.environment["SKY_EXE_PATH"])
        assertEquals(listOf("-nosteam", "-nogfxbindless", "-lua", "extensions.load('skynetwebui')"), plan.arguments.drop(2))
        assertEquals(PluginId("beamng-arguments"), plan.provenance.arguments.last().plugin)
        // a program that is not BeamNG gets none of it
        val other = LiftedBionicPlanner.plan(lifted(liftedApp))
        assertNull(other.environment["SKY_PIN"]); assertNull(other.environment["SKY_DLOPEN_DENY"])
        assertEquals(listOf(File(liftedApp).path), other.arguments.drop(1))
        assertEquals("$home/games/lifted", other.workingDirectory)
        // the shortcut's values are kept
        val own = LiftedBionicPlanner.plan(lifted(bng0394, commandEnv = listOf("SKY_PIN=2", "SKY_DLOPEN_DENY=")))
        assertEquals("2", own.environment["SKY_PIN"]); assertEquals("", own.environment["SKY_DLOPEN_DENY"])
        assertEquals("$home/games/BeamNG.drive-0.39.4/BinLinuxArm64", own.workingDirectory)
        assertEquals(bng0394, own.environment["SKY_EXE_PATH"])
    }

    // ---- the shared helpers --------------------------------------------------------------------------------------------------

    @Test
    fun nativeEnvironmentDriverAndSystemRules() {
        val config = mapOf("version" to "turnip-a", "bcnEmulation" to "full", "presentMode" to "fifo", "resourceType" to "cpu", "disablePresentWait" to "1")
        val withDriver = NativeEnvironment.environment(native(config, turnip))
        assertEquals("$files/contents/adrenotools/turnip-a/", withDriver["ADRENOTOOLS_DRIVER_PATH"])
        assertEquals("libvulkan_freedreno.so", withDriver["ADRENOTOOLS_DRIVER_NAME"])
        assertEquals("$external/Winlator/", withDriver["ADRENOTOOLS_REDIRECT_DIR"])
        assertEquals("2", withDriver["WRAPPER_EMULATE_BCN"]); assertEquals("fifo", withDriver["MESA_VK_WSI_PRESENT_MODE"])
        assertEquals("cpu", withDriver["WRAPPER_RESOURCE_TYPE"]); assertEquals("1", withDriver["WRAPPER_DISABLE_PRESENT_WAIT"])
        // the device has no Adreno GPU: the choice is ignored whatever the config says
        assertNull(NativeEnvironment.environment(native(config, turnip, system = true))["ADRENOTOOLS_DRIVER_PATH"])
        assertNull(NativeEnvironment.environment(native(mapOf("version" to "System"), turnip))["ADRENOTOOLS_DRIVER_PATH"])
        assertNull(NativeEnvironment.environment(native(mapOf(), turnip))["ADRENOTOOLS_DRIVER_PATH"])
        assertNull(NativeEnvironment.environment(native(config, null))["ADRENOTOOLS_DRIVER_PATH"])
        // no wrapper ICD, no SysV shared memory library
        val bare = NativeEnvironment.environment(native().copy(wrapperIcd = null, sysvshmLibrary = null))
        assertNull(bare["VK_ICD_FILENAMES"]); assertNull(bare["LD_PRELOAD"])
        assertEquals("1", NativeEnvironment.environment(native(mapOf("bcnEmulation" to "auto")))["WRAPPER_EMULATE_BCN"])
        assertEquals("0", NativeEnvironment.environment(native(mapOf("bcnEmulation" to "none")))["WRAPPER_EMULATE_BCN"])
        assertEquals(":135", NativeEnvironment.environment(native())["DISPLAY"])
    }

    @Test
    fun gpuMemoryLayerKeepsPositionsAndWritesOnlyWhatChanged() {
        val builder = LaunchPlanBuilder()
        builder.asWriter(Writer(PluginId("base"), LaunchPhase.ENVIRONMENT, 0)) {
            setEnv("A", "1"); setEnv("VK_LAYER_PATH", "/x:/y"); setEnv("B", "2")
        }
        builder.asWriter(Writer(PluginId("gpu-memory-layer"), LaunchPhase.ENVIRONMENT, 10)) { GpuMemoryLayer.reconcile(gpu("4096"), this) }
        val plan = builder.build()
        assertEquals(listOf("A", "VK_LAYER_PATH", "B"), plan.environment.keys.take(3))
        assertEquals("/x:/y:$files/linux-gpu-memory/bionic", plan.environment["VK_LAYER_PATH"])
        assertEquals("VK_LAYER_SKYNET_gpu_memory", plan.environment["VK_INSTANCE_LAYERS"])
        assertEquals(PluginId("base"), plan.provenance.environment["A"]!!.plugin)
        assertEquals(PluginId("gpu-memory-layer"), plan.provenance.environment["VK_LAYER_PATH"]!!.plugin)
        assertEquals(listOf<PlanEffect>(
            PlanEffect.CreateDirectory("$files/linux-gpu-memory/bionic"),
            PlanEffect.WriteFile("$files/linux-gpu-memory/bionic/VkLayer_skynet_gpu_memory.json", plan.effects[1].effect.let { (it as PlanEffect.WriteFile).text }),
        ), plan.effects.map { it.effect })
        // without a budget the layer is left out and no file is written
        val none = LaunchPlanBuilder()
        none.asWriter(Writer(PluginId("gpu-memory-layer"), LaunchPhase.ENVIRONMENT, 10)) { GpuMemoryLayer.reconcile(gpu("0"), this) }
        assertTrue(none.build().effects.isEmpty())
        assertNull(none.build().environment["VK_INSTANCE_LAYERS"])
        assertEquals("0", none.build().environment["SKY_GPU_MEMORY_MB"])
    }

    @Test
    fun gpuMemoryVariantRules() {
        assertEquals("bionic", GpuMemoryLayer.variant(true, false, 183, false))
        assertEquals("x86_64", GpuMemoryLayer.variant(false, true, 0, false))
        assertEquals("aarch64", GpuMemoryLayer.variant(false, true, 183, false))
        assertEquals("i686", GpuMemoryLayer.variant(false, false, 3, false))
        assertEquals("aarch64", GpuMemoryLayer.variant(false, false, 3, true))
    }

    @Test
    fun frameGenerationHostRendererPlan() {
        val off = LsfgHostRenderer.plan(LsfgHostFacts(false, false, 0, "", 0f, false, 0, "", "winlator-lsfg", "/c"))
        assertEquals("i" to "LSFG layer switched off; not loaded", off.logLevel to off.logLine)
        assertFalse(off.armed)
        val noDll = LsfgHostRenderer.plan(LsfgHostFacts(false, true, 2, "", 0f, false, 0, "", "winlator-lsfg", "/c"))
        assertEquals("w" to "LSFG multiplier set but no Lossless.dll imported; skipping", noDll.logLevel to noDll.logLine)
        val quiet = LsfgHostRenderer.plan(LsfgHostFacts(false, true, 0, "", 0f, false, 0, "", "winlator-lsfg", "/c"))
        assertNull(quiet.logLine)
        val armed = LsfgHostRenderer.plan(lsfgArmed(3))
        assertTrue(armed.armed)
        assertEquals(
            "version = 1\n\n[global]\ndll = \"$files/lsfg-vk/Lossless.dll\"\nno_fp16 = false\n\n[[game]]\nexe = \"winlator-lsfg\"\nmultiplier = 3\nflow_scale = 0.80\n" +
                "performance_mode = false\nhdr_mode = false\nfps_limit = 60\nexperimental_present_mode = \"mailbox\"\n",
            armed.configToml,
        )
        // the multiplier is clamped in the file and the flow scale too
        assertTrue(LsfgHostRenderer.toml("d", "p", 9, 7f, true, 0, "fifo").contains("multiplier = 4\nflow_scale = 1.00\nperformance_mode = true"))
        assertThrows(IllegalArgumentException::class.java) { LaunchPlanBuilder().asWriter(Writer(PluginId("x"), LaunchPhase.RESOLVE, 0)) { setEnv("", "v") } }
    }

    @Test
    fun theLinksTheOldBuilderWarnedAboutCarryTheirDiagnosticAndTheRestStaySilent() {
        val plan = Box64BionicPlanner.plan(box64(beamng034, cef = true))
        val links = plan.effects.map { it.effect }.filterIsInstance<PlanEffect.BestEffort>()
            .filter { it.effect is PlanEffect.CreateSymlink }
        val reported = links.filter { it.diagnostic != null }
        // the "no OpenGL" links (7 of the 8 names: libEGL.so.1 exists) and the Chromium links (icudtl.dat, v8_context_snapshot.bin)
        assertEquals(9, reported.size)
        for (e in reported) assertEquals("Cannot link " + (e.effect as PlanEffect.CreateSymlink).link, e.diagnostic)
        assertTrue(reported.any { (it.effect as PlanEffect.CreateSymlink).link.endsWith("/icudtl.dat") })
        // the x86-64 library links (and every other tolerated effect) were never warned about
        assertTrue(links.filter { it.diagnostic == null }.all { (it.effect as PlanEffect.CreateSymlink).link.contains("/x86libs/") })
        assertTrue(plan.effects.map { it.effect }.filterIsInstance<PlanEffect.BestEffort>().filter { it.effect !is PlanEffect.CreateSymlink }.all { it.diagnostic == null })
    }
}
