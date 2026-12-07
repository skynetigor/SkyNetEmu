package com.skynetemu.app.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.ExecutableInfo
import com.skynetemu.core.api.routing.LibcFlavor
import com.skynetemu.core.api.routing.RouteDecision
import com.winlator.cmod.testing.Golden
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterisation: for the routing examples, what the router would decide and what the code does today, written to a golden
 * file with a verdict per pair. "Today" is a model of the inventory (docs/inventory-runtime-emulator-matrix-2026-12-07.md, sections 2,
 * 3 and 6): the container type decides the platform; the ELF machine type, the interpreter and the container extras decide the variant.
 * The model is hand-written from the inventory (it does not call the launch code), so it documents, it does not prove.
 *
 * Verdicts: SAME (the router's route equals today's), DEFERRED (the router leaves runtime or emulator on "auto" where today the
 * container's settings decide it; nothing conflicts), DIFFERENT (a conflict: each one needs an entry in [documented] with the reason,
 * and the test fails on an undocumented or a stale entry). We do not try to make them equal.
 */
class RoutingCharacterisationTest {
    private class Container(
        val name: String,
        val type: String, // "wine" or "linux"
        val wineArm64ec: Boolean = false,
        val wineNativeArm64: Boolean = false,
        val emulator: String = "box64", // Windows: "fex" or "box64" (WOWBox64 counts as box64); Linux: the container's linuxEmulator
        val bionic: Boolean = false,
        val noProot: Boolean = false,
    )

    private sealed interface Today {
        /** A variant of the inventory; the three fields are in the router's vocabulary. */
        data class Variant(val code: String, val platform: String, val runtime: String, val emulator: String) : Today

        /** Today's code has no clean route for the pair (refused, throws late, or not handled). */
        data class Refused(val code: String, val why: String) : Today
    }

    private val wineX64 = Container("wine-x64", "wine")
    private val wineArm64ecFex = Container("wine-arm64ec-fex", "wine", wineArm64ec = true, wineNativeArm64 = true, emulator = "fex")
    private val wineArm64ecWow = Container("wine-arm64ec-wowbox64", "wine", wineArm64ec = true, wineNativeArm64 = true, emulator = "box64")
    private val linuxBox64Proot = Container("linux-box64-proot", "linux", emulator = "box64")
    private val linuxFexBionic = Container("linux-fex-bionic", "linux", emulator = "fex", bionic = true, noProot = true)
    private val linuxBox64Bionic = Container("linux-box64-bionic", "linux", emulator = "box64", bionic = true, noProot = true)
    private val linuxNoProotBox64 = Container("linux-noproot-box64", "linux", emulator = "box64", noProot = true)
    private val linuxLifted = Container("linux-lifted", "linux", emulator = "none", bionic = true, noProot = true)

    /** Today's behaviour per the inventory, for a program in a container (no Venus, not the store client). */
    private fun today(info: ExecutableInfo, c: Container): Today {
        val arm64Pe = info.format == ExecutableFormat.PE && info.architecture == CpuArchitecture.ARM64
        val installer = info.format == ExecutableFormat.OTHER && info.extension in setOf("msi", "bat")
        if (info.format == ExecutableFormat.MISSING) return Today.Refused("none", "ExecutableKind.NONE: the file is not there")
        if (c.type == "wine") {
            if (info.format != ExecutableFormat.PE && !installer) return Today.Refused("none", "not a Windows program; Wine would be asked to run it (the add flow keeps it out, AddGameFragment.kt:164-181)")
            if (arm64Pe) {
                return if (c.wineNativeArm64) Today.Variant("W3", "windows", "wine-arm64", "none")
                else Today.Refused("W1", "WindowsLaunchPlan.java:65-66: an ARM64 PE on a Wine without native ARM64 support is refused with a toast")
            }
            return if (c.wineArm64ec) Today.Variant("W2", "windows", "wine", c.emulator) else Today.Variant("W1", "windows", "wine", "box64")
        }
        // Linux container: LinuxSession.build chain (LinuxSession.java:584-619).
        val script = info.format == ExecutableFormat.SCRIPT || (info.format == ExecutableFormat.OTHER && info.extension == "sh")
        if (info.format == ExecutableFormat.PE || installer) return Today.Refused("none", "a Windows program in a Linux container is not handled (the add flow filters it)")
        if (info.format == ExecutableFormat.OTHER && !script) return Today.Refused("none", "ExecutableKind.NONE: not a program")
        val elf = info.format == ExecutableFormat.ELF
        val aarch64 = elf && info.architecture == CpuArchitecture.ARM64
        val x64 = elf && info.architecture == CpuArchitecture.X86_64
        val x86 = elf && info.architecture == CpuArchitecture.X86
        if (aarch64 && info.libc == LibcFlavor.BIONIC) return Today.Variant("L6", "linux", "lifted", "none")
        val choice = if (x86) "fex" else c.emulator // a 32-bit ELF silently takes FEX (LinuxSession.java:242-263)
        if (c.bionic && choice == "fex" && !x64) {
            return Today.Refused("L5", "LinuxFexBionicSession.java:169-170: FEX on bionic throws for a program that is not an x86-64 ELF")
        }
        if (c.bionic && x64) return if (choice == "fex") Today.Variant("L5", "linux", "bionic", "fex") else Today.Variant("L4", "linux", "bionic", "box64")
        if (c.noProot && choice != "fex") {
            return Today.Variant("L3", "linux", "direct", if (aarch64 || script) "none" else choice)
        }
        return Today.Variant(if (choice == "fex") "L2" else "L1", "linux", "proot", if (aarch64) "none" else choice)
    }

    private class Example(val id: String, val path: String, val bytes: ByteArray?, val containers: List<Container>)

    private val x64 = H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64)

    private val examples = listOf(
        Example("BeamNG.drive.exe (PE x86-64)", "BeamNG/BeamNG.drive.exe", H.pe(H.PE_X64), listOf(wineX64, wineArm64ecFex, wineArm64ecWow, linuxBox64Proot)),
        Example("native ARM64 PE (BinArm64/BeamNG.drive.arm64.exe)", "BeamNG/BinArm64/BeamNG.drive.arm64.exe", H.pe(H.PE_ARM64), listOf(wineX64, wineArm64ecFex)),
        Example("BinLinux/BeamNG.drive.x64 (ELF x86-64)", "BeamNG/BinLinux/BeamNG.drive.x64", x64, listOf(linuxFexBionic, linuxBox64Bionic, linuxNoProotBox64, linuxBox64Proot, wineX64)),
        Example("BinLinuxArm64/BeamNG.drive.x64 (aarch64, bionic loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), listOf(linuxLifted, linuxBox64Proot)),
        Example("BinLinuxArm64/BeamNG.drive.x64 (aarch64, glibc loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.GLIBC_LOADER_ARM64), listOf(linuxLifted, linuxBox64Proot, linuxNoProotBox64)),
        Example("32-bit ELF", "tools/old32", H.elf(H.ELF_X86, 32, H.GLIBC_LOADER_X86), listOf(linuxBox64Proot, linuxFexBionic)),
        Example("script", "tools/run.sh", H.script(), listOf(linuxBox64Proot, linuxFexBionic)),
        Example("unknown file", "docs/readme.txt", H.text("hello"), listOf(linuxBox64Proot)),
        Example("missing file", "gone/BeamNG.drive.exe", null, listOf(wineX64)),
        Example("same file name, other folder (aarch64 bionic)", "downloads/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), listOf(linuxLifted)),
    )

    /** Every DIFFERENT pair and why. Keys are "example | container". */
    private val documented = mapOf(
        "BeamNG.drive.exe (PE x86-64) | linux-box64-proot" to
            "platform: today the container type decides, so a PE in a Linux container is not handled; the router decides by the program (Windows)",
        "native ARM64 PE (BinArm64/BeamNG.drive.arm64.exe) | wine-x64" to
            "today the ARM64 PE is refused late (toast) in a Wine without native ARM64 support; the router names the native route and the container service must then offer a compatible container",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | linux-box64-bionic" to
            "emulator and runtime follow the container's extras today (Box64 on bionic); the router's game rule says FEX on bionic (the plan's example, the registry's presets for 0.39 and 0.40)",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | linux-noproot-box64" to
            "the router's game rule says FEX on bionic; today this container runs the program with Box64 through the no-proot glibc loader",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | linux-box64-proot" to
            "the router's game rule says FEX on bionic; today this container (the 0.34 Box64 presets) runs it under proot with Box64. The profile has no per-version route, so the router cannot tell 0.34 from 0.40 yet",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | wine-x64" to
            "platform: today the container type decides, so a Linux program in a Wine container is handed to Wine; the router decides by the program (Linux)",
        "32-bit ELF | linux-fex-bionic" to
            "today FEX on bionic throws for anything but an x86-64 ELF (a late failure); the router offers the route and expects the runtime backend to refuse it cleanly (backend.supports)",
        "script | linux-fex-bionic" to
            "today FEX on bionic throws for a script (a late failure); the router leaves the runtime and emulator to the container and does not foresee it",
    )

    private fun line(example: Example, container: Container, decision: RouteDecision, today: Today, verdict: String): String {
        val router = when (decision) {
            is RouteDecision.Chosen -> "${decision.route} by '${decision.byRule}'"
            is RouteDecision.Ambiguous -> "ambiguous ${decision.candidates}"
            is RouteDecision.Unsupported -> "unsupported"
        }
        val todayText = when (today) {
            is Today.Variant -> "${today.code} (${today.platform}, ${today.runtime}, ${today.emulator})"
            is Today.Refused -> "no clean route [${today.code}]: ${today.why}"
        }
        return "${example.id} | ${container.name}\n  router: $router\n  today:  $todayText\n  verdict: $verdict"
    }

    @Test
    fun routerVersusToday() {
        val router = ProgramRoutes.router()
        val out = StringBuilder()
        val seen = HashSet<String>()
        RoutingTestSupport().use { env ->
            for (example in examples) {
                val ref = env.inspect(env.put(example.path, example.bytes))
                val decision = router.route(ref)
                for (container in example.containers) {
                    val today = today(ref.info, container)
                    val key = "${example.id} | ${container.name}"
                    val verdict = when {
                        decision !is RouteDecision.Chosen -> if (today is Today.Refused) "SAME (both have no route)" else "DIFFERENT: ${documented[key] ?: "UNDOCUMENTED"}"
                        today is Today.Refused -> "DIFFERENT: ${documented[key] ?: "UNDOCUMENTED"}"
                        else -> compare(decision, today as Today.Variant, documented[key])
                    }
                    if (verdict.startsWith("DIFFERENT")) {
                        seen += key
                        assertTrue("undocumented difference: $key", documented.containsKey(key))
                    }
                    out.append(line(example, container, decision, today, verdict)).append("\n\n")
                }
            }
        }
        assertEquals("documented differences that no longer occur", emptySet<String>(), documented.keys - seen)
        Golden.check("ProgramRouting.characterisation", out.toString().trimEnd())
    }

    private fun compare(decision: RouteDecision.Chosen, today: Today.Variant, reason: String?): String {
        val route = decision.route
        if (route.platform.value != today.platform) return "DIFFERENT: ${reason ?: "UNDOCUMENTED"}"
        val deferred = ArrayList<String>()
        val conflicts = ArrayList<String>()
        fun field(name: String, router: String, now: String) {
            when {
                router == "auto" -> deferred += name
                router != now -> conflicts += name
            }
        }
        field("runtime", route.runtime.value, today.runtime)
        field("emulator", route.emulator.value, today.emulator)
        return when {
            conflicts.isNotEmpty() -> "DIFFERENT: ${reason ?: "UNDOCUMENTED"}"
            deferred.isNotEmpty() -> "DEFERRED (the container decides ${deferred.joinToString()} today; the router says auto)"
            else -> "SAME"
        }
    }
}
