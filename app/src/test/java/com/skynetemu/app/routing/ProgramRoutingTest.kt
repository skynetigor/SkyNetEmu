package com.skynetemu.app.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.RouteDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Table-driven routing tests with real folder layouts built from synthetic headers and the real registry files.
 * First table: the routing examples of section 5a. Second table: every variant row of section 3 of the inventory.
 */
class ProgramRoutingTest {
    private val router = ProgramRoutes.router()

    /** One program: a path under the test root, its bytes (null: the file does not exist) and the expected decision text. */
    private class Row(val label: String, val path: String, val bytes: ByteArray?, val expected: String, val rule: String? = null)

    private fun decide(env: RoutingTestSupport, row: Row): RouteDecision {
        val file = env.put(row.path, row.bytes)
        return router.route(env.inspect(file))
    }

    private fun text(decision: RouteDecision): String = when (decision) {
        is RouteDecision.Chosen -> decision.route.toString()
        is RouteDecision.Ambiguous -> "AMBIGUOUS " + decision.candidates.joinToString(" | ")
        is RouteDecision.Unsupported -> "UNSUPPORTED"
    }

    private val x64 = H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64)
    private val x64Pe = H.pe(H.PE_X64)

    private val examples = listOf(
        Row("BeamNG.drive.exe (PE x86-64)", "BeamNG/BeamNG.drive.exe", x64Pe, "(windows, default, wine, auto, x11, beamng-drive)", "game: pe"),
        Row("native ARM64 PE in the BeamNG folder", "BeamNG/BinArm64/BeamNG.drive.arm64.exe", H.pe(H.PE_ARM64), "(windows, default, wine-arm64, none, x11, beamng-drive)", "game: pe-arm64"),
        Row("BinLinux/BeamNG.drive.x64 (ELF x86-64)", "BeamNG/BinLinux/BeamNG.drive.x64", x64, "(linux, default, bionic, fex, x11, beamng-drive)", "game beamng-drive: linux x86-64 program"),
        Row("BinLinuxArm64/BeamNG.drive.x64 (aarch64, bionic loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), "(linux, default, lifted, none, x11, beamng-drive-arm64)", "game: elf-arm64-bionic"),
        Row("BinLinuxArm64/BeamNG.drive.x64 (aarch64, glibc loader)", "BeamNG/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.GLIBC_LOADER_ARM64), "(linux, default, auto, none, x11, beamng-drive-arm64)", "game: elf-arm64-native"),
        Row("32-bit ELF", "tools/old32", H.elf(H.ELF_X86, 32, H.GLIBC_LOADER_X86), "(linux, default, auto, fex, x11, -)", "generic: elf-x86"),
        Row("script", "tools/run.sh", H.script(), "(linux, default, auto, auto, x11, -)", "generic: script"),
        Row("unknown file", "docs/readme.txt", H.text("hello"), "UNSUPPORTED"),
        Row("missing file", "gone/BeamNG.drive.exe", null, "UNSUPPORTED"),
        Row("same file name, other folder (aarch64 bionic)", "downloads/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), "(linux, default, lifted, none, x11, -)", "generic: elf-arm64-bionic"),
        Row("unknown ELF x86-64", "misc/prog", x64, "(linux, default, auto, auto, x11, -)", "generic: elf-x86-64"),
        Row("unknown PE x86", "misc/setup.exe", H.pe(H.PE_X86), "(windows, default, wine, auto, x11, -)", "generic: pe"),
        Row("Counter-Strike 2 program inside the managed library", "managed-library/steamapps/common/cs/game/bin/linuxsteamrt64/cs2", x64, "(linux, steam, bionic, fex, x11, counter-strike-2)", "managed-library: elf-x86-64"),
        Row("an unknown program inside the managed library", "managed-library/steamapps/common/other/run", x64, "(linux, steam, bionic, fex, x11, -)", "managed-library: elf-x86-64"),
    )

    @Test
    fun routingExamples() {
        RoutingTestSupport().use { env ->
            for (row in examples) {
                val decision = decide(env, row)
                assertEquals(row.label, row.expected, text(decision))
                if (decision is RouteDecision.Chosen) assertEquals(row.label + " rule", row.rule, decision.byRule.value)
            }
        }
    }

    @Test
    fun theSameFileNameGivesDifferentRoutesByFolderAndFormat() {
        RoutingTestSupport().use { env ->
            val a = decide(env, examples[2]) as RouteDecision.Chosen
            val b = decide(env, examples[3]) as RouteDecision.Chosen
            assertTrue(a.route != b.route)
            assertEquals("BeamNG.drive.x64", env.root.resolve("BeamNG/BinLinux/BeamNG.drive.x64").name)
            assertEquals("BeamNG.drive.x64", env.root.resolve("BeamNG/BinLinuxArm64/BeamNG.drive.x64").name)
        }
    }

    @Test
    fun alternativesAreOffered() {
        RoutingTestSupport().use { env ->
            val steamGame = decide(env, examples[12]) as RouteDecision.Chosen
            // The managed route is chosen; the plain Linux route stays available for the user.
            assertEquals(listOf("(linux, default, auto, auto, x11, counter-strike-2)"), steamGame.alternatives.map { it.toString() })
            val beamng = decide(env, examples[2]) as RouteDecision.Chosen
            assertEquals(listOf("(linux, default, auto, auto, x11, beamng-drive)"), beamng.alternatives.map { it.toString() })
        }
    }

    /** One variant of section 3 of the inventory, a program that reaches it and what the router says (the container, not the program, tells the variant apart). */
    private class Variant(val id: String, val path: String, val bytes: ByteArray?, val expected: String)

    private val variants = listOf(
        Variant("W1 x86-64 Wine under Box64", "m/w1.exe", x64Pe, "(windows, default, wine, auto, x11, -)"),
        Variant("W2 ARM64EC Wine, WOWBox64 or FEXCore", "m/w2.exe", x64Pe, "(windows, default, wine, auto, x11, -)"),
        Variant("W3 native ARM64 Wine", "m/w3.exe", H.pe(H.PE_ARM64), "(windows, default, wine-arm64, none, x11, -)"),
        Variant("L1 proot glibc Box64", "m/l1", x64, "(linux, default, auto, auto, x11, -)"),
        Variant("L2 proot glibc FEX", "m/l2", x64, "(linux, default, auto, auto, x11, -)"),
        Variant("L3 no-proot glibc loader", "m/l3", x64, "(linux, default, auto, auto, x11, -)"),
        Variant("L4 Box64 on bionic", "m/l4", x64, "(linux, default, auto, auto, x11, -)"),
        Variant("L5 FEX on bionic", "m/l5", x64, "(linux, default, auto, auto, x11, -)"),
        Variant("L6 lifted bionic", "m/l6", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), "(linux, default, lifted, none, x11, -)"),
        Variant("L7 direct FEX bridge (a game inside the managed library)", "managed-library/l7/game", x64, "(linux, steam, bionic, fex, x11, -)"),
        Variant("L8 store client (a steam:// target, not a file)", "steam://client", null, "UNSUPPORTED"),
        Variant("L9 internal UI companion (aarch64 bionic program, payload decided at launch)", "m/l9/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER), "(linux, default, lifted, none, x11, beamng-drive-arm64)"),
        Variant("L10 container desktop (no program picked)", "m/desktop", null, "UNSUPPORTED"),
    )

    @Test
    fun everyVariantRowOfTheInventory() {
        RoutingTestSupport().use { env ->
            for (v in variants) {
                val decision = router.route(env.inspect(env.put(v.path, v.bytes)))
                assertEquals(v.id, v.expected, text(decision))
            }
        }
    }

    /** The format and architecture columns of the matrix of section 5 (G25): what the router makes of each kind of program. */
    @Test
    fun everyFormatColumnOfTheMatrix() {
        val columns = listOf(
            "PE x86" to (H.pe(H.PE_X86) to "(windows, default, wine, auto, x11, -)"),
            "PE x86-64" to (x64Pe to "(windows, default, wine, auto, x11, -)"),
            "PE ARM64" to (H.pe(H.PE_ARM64) to "(windows, default, wine-arm64, none, x11, -)"),
            "PE ARM64EC" to (H.pe(H.PE_ARM64EC) to "(windows, default, wine, auto, x11, -)"),
            "ELF x86" to (H.elf(H.ELF_X86, 32, H.GLIBC_LOADER_X86) to "(linux, default, auto, fex, x11, -)"),
            "ELF x86-64" to (x64 to "(linux, default, auto, auto, x11, -)"),
            "ELF aarch64 glibc" to (H.elf(H.ELF_AARCH64, 64, H.GLIBC_LOADER_ARM64) to "(linux, default, auto, none, x11, -)"),
            "ELF aarch64 bionic" to (H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER) to "(linux, default, lifted, none, x11, -)"),
            "ELF aarch64 static" to (H.elf(H.ELF_AARCH64, 64, null) to "(linux, default, auto, none, x11, -)"),
            "script" to (H.script() to "(linux, default, auto, auto, x11, -)"),
        )
        RoutingTestSupport().use { env ->
            for ((i, c) in columns.withIndex()) {
                val decision = router.route(env.inspect(env.put("col$i/${c.first.replace(' ', '-')}", c.second.first)))
                assertEquals(c.first, c.second.second, text(decision))
            }
            // Installers and scripts by extension (today's ExecutableKind): not recognisable from the header.
            assertEquals("(windows, default, wine, auto, x11, -)", text(router.route(env.inspect(env.put("x/setup.msi", H.text("junk"))))))
            assertEquals("(windows, default, wine, auto, x11, -)", text(router.route(env.inspect(env.put("x/run.bat", H.text("@echo off"))))))
            assertEquals("(linux, default, auto, auto, x11, -)", text(router.route(env.inspect(env.put("x/start.sh", H.text("echo no shebang"))))))
        }
    }
}
