package com.skynetemu.games.beamng.renderer

import com.skynetemu.app.games.DxvkNeed
import com.skynetemu.app.games.GameAdapters
import com.skynetemu.app.games.RendererChoice
import com.skynetemu.app.games.WindowsGameLaunch
import com.skynetemu.games.beamng.renderer.BeamNgRenderers.DIRECTX_11
import com.skynetemu.games.beamng.renderer.BeamNgRenderers.DIRECTX_12
import com.skynetemu.games.beamng.renderer.BeamNgRenderers.VULKAN
import com.winlator.cmod.core.EnvVars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BeamNgRenderersTest {
    private fun arm64(inline: String = "") = WindowsGameLaunch(null, null, null, File("/g/BeamNG.drive/BinArm64/BeamNG.drive.arm64.exe"), inline)

    @Test
    fun theRenderersFollowTheBuildAndItsVersion() {
        assertEquals(listOf(VULKAN, DIRECTX_11, DIRECTX_12), BeamNgRenderers.ids(arm64 = true, minor = 41))
        assertEquals(listOf(VULKAN, DIRECTX_11, DIRECTX_12), BeamNgRenderers.ids(arm64 = false, minor = 39))
        assertEquals(listOf(VULKAN, DIRECTX_11), BeamNgRenderers.ids(arm64 = false, minor = 34))
        assertEquals("one renderer: nothing to choose", listOf(DIRECTX_11), BeamNgRenderers.ids(arm64 = false, minor = 20))
        assertEquals(listOf(VULKAN, DIRECTX_11), BeamNgRenderers.ids(arm64 = false, minor = null))
    }

    @Test
    fun autoNeverPicksDirectX12() {
        assertEquals(VULKAN, BeamNgRenderers.autoId(arm64 = true, minor = 41, dxvk = true))
        assertEquals(DIRECTX_11, BeamNgRenderers.autoId(arm64 = false, minor = 41, dxvk = true))
        assertEquals(VULKAN, BeamNgRenderers.autoId(arm64 = false, minor = 41, dxvk = false))
        assertEquals(DIRECTX_11, BeamNgRenderers.autoId(arm64 = false, minor = 34, dxvk = false))
    }

    @Test
    fun theArgumentIsReadAsTheGameReadsIt() {
        assertEquals(RendererChoice.Auto, BeamNgRenderers.chosen("-nosteam -nogfxbindless -gfxfallback"))
        assertEquals(RendererChoice.Chosen(VULKAN), BeamNgRenderers.chosen("-nosteam -gfx vulkan"))
        assertEquals(RendererChoice.Chosen(DIRECTX_11), BeamNgRenderers.chosen("-gfx DX11 -nosteam"))
        assertEquals(RendererChoice.Invalid("-gfx dx"), BeamNgRenderers.chosen("-nogfxbindless -gfx dx"))
        assertEquals(RendererChoice.Invalid("-gfx"), BeamNgRenderers.chosen("-gfx -nosteam"))
    }

    @Test
    fun choosingChangesOnlyTheRendererInTheTypedText() {
        val typed = "-level \"C:\\my maps\\a\"  -gfx dx -nosteam"
        assertEquals("-level \"C:\\my maps\\a\"  -gfx dx11 -nosteam", BeamNgRenderers.withRenderer(typed, DIRECTX_11))
        assertEquals("-level \"C:\\my maps\\a\" -nosteam", BeamNgRenderers.withRenderer(typed, null))
        assertEquals("-nosteam -gfx vk", BeamNgRenderers.withRenderer("-nosteam", VULKAN))
        assertEquals("-gfx vk", BeamNgRenderers.withRenderer("", VULKAN))
        assertEquals("", BeamNgRenderers.withRenderer("-gfx vk", null))
    }

    @Test
    fun aStartUsesTheChoiceAndReplacesWhatTheGameWouldStopAt() {
        assertEquals("-gfx vk -nosteam", GameAdapters.windowsArguments(arm64(), ""))
        assertEquals("-gfx dx11 -nosteam", GameAdapters.windowsArguments(arm64(), "-gfx dx11"))
        assertEquals("-nogfxbindless -gfx vk -nosteam", GameAdapters.windowsArguments(arm64(), "-nogfxbindless -gfx dx"))
        assertEquals("the command's own argument stays", "-nosteam", GameAdapters.windowsArguments(arm64("-gfx dx11"), ""))
        val other = WindowsGameLaunch(null, null, null, File("/g/other.exe"))
        assertEquals("-gfx dx", GameAdapters.windowsArguments(other, "-gfx dx"))
    }

    @Test
    fun theVrVariableIsSetForEveryWindowsBuildAndAPersonsOwnStays() {
        for (program in listOf("BeamNG.drive.exe", "Bin64/BeamNG.drive.x64.exe", "BinArm64/BeamNG.drive.arm64.exe")) {
            val file = File("/g/$program")
            val env = EnvVars()
            GameAdapters.forWindowsProgram(file)!!.windowsEnvironment(file, env)
            assertEquals(program, "VK_KHR_image_format_list", env.get("__WINE_OPENXR_VK_DEVICE_EXTENSIONS"))
            assertEquals(program, program.startsWith("BinArm64"), env.has("WINEESYNC"))
            val own = EnvVars("__WINE_OPENXR_VK_DEVICE_EXTENSIONS=VK_KHR_multiview")
            GameAdapters.forWindowsProgram(file)!!.windowsEnvironment(file, own)
            assertEquals(program, "VK_KHR_multiview", own.get("__WINE_OPENXR_VK_DEVICE_EXTENSIONS"))
        }
    }

    @Test
    fun theArm64BuildsDllOverrideYieldsToAPersonsOwn() {
        val file = arm64().program
        fun overrides(own: String) = EnvVars("WINEDLLOVERRIDES=$own").also { GameAdapters.forWindowsProgram(file)!!.windowsEnvironment(file, it) }.get("WINEDLLOVERRIDES")
        assertEquals("custom=n,b;browseui=", overrides("custom=n,b"))
        assertEquals("other,browseui=n,b", overrides("other,browseui=n,b"))
    }

    @Test
    fun theArm64BuildStartsInTheGamesRootFolder() {
        assertEquals(File("/g/BeamNG.drive"), GameAdapters.windowsWorkingFolder(arm64().program))
        assertEquals(File("/g/OtherBin"), GameAdapters.windowsWorkingFolder(File("/g/OtherBin/BeamNG.drive.arm64.exe")))
        assertEquals(File("/g/BinArm64"), GameAdapters.windowsWorkingFolder(File("/g/BinArm64/Other.exe")))
    }

    @Test
    fun aNewShortcutOfTheArm64BuildLeavesTheRendererToAuto() {
        val folder = java.nio.file.Files.createTempDirectory("shortcut").toFile()
        try {
            fun extras(machine: Int, vararg own: Pair<String, String>) = linkedMapOf(*own).also { extras ->
                val exe = com.winlator.cmod.testing.Fixtures.pe(File(folder, "BeamNG.drive.arm64.exe"), machine)
                GameAdapters.forWindowsProgram(exe)!!.newWindowsShortcut(exe, extras)
            }
            val made = extras(0xaa64)
            assertEquals("-nosteam", made["execArgs"])
            assertEquals("beamng-drive", made["gameProfile"])
            assertEquals("WINEESYNC=0 WINEFSYNC=0 WINEDLLOVERRIDES=browseui=;windows.ui=d", made["envVars"])
            val own = extras(0xaa64, "execArgs" to "-gfx vk", "envVars" to "WINEESYNC=1", "gameProfile" to "none")
            assertEquals(listOf("-gfx vk", "none"), listOf(own["execArgs"], own["gameProfile"]))
            assertTrue(own["envVars"]!!.startsWith("WINEESYNC=1 "))
            assertTrue("an x64 program with that name", extras(0x8664).isEmpty())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun aDxvkMadeForAnotherProcessorIsNotPicked() {
        val all = listOf("1.14.1-sarek-arm64", "3.1.1-cbd2206-arm64-sm8850")
        assertEquals(all[1], DxvkNeed.pick(all, emptySet(), "SM8850P"))
        assertEquals(all[0], DxvkNeed.pick(all, emptySet(), "SM8650"))
        assertEquals("an installed one saves the download", all[0], DxvkNeed.pick(all, setOf(all[0]), "SM8850"))
        assertNull(DxvkNeed.pick(all.drop(1), emptySet(), "SM8650"))
    }

    @Test
    fun winesOwnCompilerIsNotMicrosofts() {
        val folder = java.nio.file.Files.createTempDirectory("compiler").toFile()
        try {
            fun file(name: String, mark: String) = File(folder, name).also { f ->
                com.winlator.cmod.testing.Fixtures.pe(f, 0xaa64)
                f.writeBytes(f.readBytes().also { mark.toByteArray().copyInto(it, 0x40) })
            }
            val wine = file("wine.dll", "Wine builtin DLL")
            assertFalse(MicrosoftShaderCompiler.isMicrosofts(wine))
            assertTrue(MicrosoftShaderCompiler.isMicrosofts(file("microsoft.dll", "\u000e\u001f")))
            assertFalse(MicrosoftShaderCompiler.isMicrosofts(File(folder, "none.dll")))
        } finally {
            folder.deleteRecursively()
        }
    }
}
