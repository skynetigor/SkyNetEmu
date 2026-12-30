package com.skynetemu.app.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.ExecutableInfo
import com.skynetemu.core.api.routing.LibcFlavor
import com.skynetemu.core.api.routing.RouteDecision
import com.winlator.cmod.testing.Golden
import com.winlator.cmod.linux.LinuxRuntimeSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterisation: for the routing examples, what the router would decide and what the code does today, written to a golden
 * file with a verdict per pair. The container type decides the platform; for a
 * Linux container the launch code's own [LinuxRuntimeSelector] is asked, for a Windows one the model is hand-written (it documents, it does not prove).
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
    private val linuxFex = Container("linux-fex", "linux", emulator = "fex")
    private val linuxBox64 = Container("linux-box64", "linux", emulator = "box64")

    /** Today's behaviour, for a program in a container (not the store client). */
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
        val script = info.format == ExecutableFormat.SCRIPT || (info.format == ExecutableFormat.OTHER && info.extension == "sh")
        if (info.format == ExecutableFormat.PE || installer) return Today.Refused("none", "a Windows program in a Linux container is not handled (the add flow filters it)")
        if (info.format == ExecutableFormat.OTHER && !script) return Today.Refused("none", "ExecutableKind.NONE: not a program")
        val machine = if (info.format != ExecutableFormat.ELF) -1 else when (info.architecture) {
            CpuArchitecture.ARM64 -> 183
            CpuArchitecture.X86_64 -> 62
            CpuArchitecture.X86 -> 3
            else -> -1
        }
        val route = LinuxRuntimeSelector.select(true, machine, if (info.libc == LibcFlavor.BIONIC) "/system/bin/linker64" else "/lib/ld-linux-aarch64.so.1", c.emulator)
        return Today.Variant(route.name, "linux", route.runtime, route.emulator)
    }

    private class Example(val id: String, val path: String, val bytes: ByteArray?, val containers: List<Container>)

    private val x64 = H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64)

    private val examples = listOf(
        Example("BeamNG.drive.exe (PE x86-64)", "BeamNG/BeamNG.drive.exe", H.pe(H.PE_X64), listOf(wineX64, wineArm64ecFex, wineArm64ecWow, linuxBox64)),
        Example("native ARM64 PE (BinArm64/BeamNG.drive.arm64.exe)", "BeamNG/BinArm64/BeamNG.drive.arm64.exe", H.pe(H.PE_ARM64), listOf(wineX64, wineArm64ecFex)),
        Example("BinLinux/BeamNG.drive.x64 (ELF x86-64)", "BeamNG/BinLinux/BeamNG.drive.x64", x64, listOf(linuxFex, linuxBox64, wineX64)),
        Example("BinLinuxArm64/BeamNG.drive.x64 (aarch64, bionic loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), listOf(linuxFex, linuxBox64)),
        Example("BinLinuxArm64/BeamNG.drive.x64 (aarch64, glibc loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.GLIBC_LOADER_ARM64), listOf(linuxFex, linuxBox64)),
        Example("32-bit ELF", "tools/old32", H.elf(H.ELF_X86, 32, H.GLIBC_LOADER_X86), listOf(linuxBox64, linuxFex)),
        Example("script", "tools/run.sh", H.script(), listOf(linuxBox64, linuxFex)),
        Example("unknown file", "docs/readme.txt", H.text("hello"), listOf(linuxBox64)),
        Example("missing file", "gone/BeamNG.drive.exe", null, listOf(wineX64)),
        Example("same file name, other folder (aarch64 bionic)", "downloads/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), listOf(linuxBox64)),
    )

    /** Every DIFFERENT pair and why. Keys are "example | container". */
    private val documented = mapOf(
        "BeamNG.drive.exe (PE x86-64) | linux-box64" to
            "platform: today the container type decides, so a PE in a Linux container is not handled; the router decides by the program (Windows)",
        "native ARM64 PE (BinArm64/BeamNG.drive.arm64.exe) | wine-x64" to
            "today the ARM64 PE is refused late (toast) in a Wine without native ARM64 support; the router names the native route and the container service must then offer a compatible container",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | linux-box64" to
            "the container's emulator decides today (Box64, the 0.34 presets); the router's game rule says FEX (the presets for 0.39 and later). The profile has no per-version route, so the router cannot tell them apart yet",
        "BinLinux/BeamNG.drive.x64 (ELF x86-64) | wine-x64" to
            "platform: today the container type decides, so a Linux program in a Wine container is handed to Wine; the router decides by the program (Linux)",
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
