package com.skynetemu.games.beamng.renderer

import com.skynetemu.app.games.DirectXSetup
import com.skynetemu.app.games.GameAdapters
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
    private val off = DirectXSetup("none")
    private val wine = DirectXSetup("wined3d", "2.3.1", "2.14.1")
    private val dxvk = DirectXSetup("dxvk+vkd3d", "2.3.1", "None")
    private val vkd3d = DirectXSetup("dxvk+vkd3d", "2.3.1", "2.14.1")

    private fun arm64(inline: String = "", directX: DirectXSetup = wine) =
        WindowsGameLaunch(null, null, null, File("/g/BeamNG.drive/BinArm64/BeamNG.drive.arm64.exe"), inline, directX)

    @Test
    fun theRendererFollowsTheDxWrapper() {
        for ((arm64, minor) in listOf(true to 41, false to 41, false to 39)) {
            fun pick(directX: DirectXSetup) = BeamNgRenderers.pick(arm64, minor, directX)
            assertEquals(listOf(VULKAN, VULKAN, DIRECTX_11, DIRECTX_12), listOf(off, wine, dxvk, vkd3d).map(::pick))
        }
    }

    @Test
    fun aVersionIsNotAskedForWhatItDoesNotHave() {
        assertEquals("DirectX 12 came with 0.39", DIRECTX_11, BeamNgRenderers.pick(false, 34, vkd3d))
        assertEquals("an unknown version", DIRECTX_11, BeamNgRenderers.pick(false, null, vkd3d))
        assertEquals("VKD3D needs DXVK 2", DIRECTX_11, BeamNgRenderers.pick(false, 41, DirectXSetup("dxvk+vkd3d", "1.10.3", "2.14.1")))
        assertEquals(VULKAN, BeamNgRenderers.pick(false, 34, off))
        assertEquals("no Vulkan yet", DIRECTX_11, BeamNgRenderers.pick(false, 20, off))
    }

    @Test
    fun theArgumentIsReadAsTheGameReadsIt() {
        assertNull(BeamNgRenderers.named("-nosteam -nogfxbindless -gfxfallback"))
        assertEquals(VULKAN, BeamNgRenderers.named("-nosteam -gfx vulkan"))
        assertEquals(DIRECTX_11, BeamNgRenderers.named("-gfx DX11 -nosteam"))
        assertNull(BeamNgRenderers.named("-nogfxbindless -gfx dx"))
        assertNull(BeamNgRenderers.named("-gfx -nosteam"))
    }

    @Test
    fun onlyTheRendererChangesInTheTypedText() {
        assertEquals("-level \"C:\\my maps\\a\"  -gfx dx11 -nosteam", BeamNgRenderers.withRenderer("-level \"C:\\my maps\\a\"  -gfx dx -nosteam", DIRECTX_11))
        assertEquals("-nosteam -gfx vk", BeamNgRenderers.withRenderer("-nosteam", VULKAN))
        assertEquals("-gfx vk", BeamNgRenderers.withRenderer("", VULKAN))
    }

    @Test
    fun aTypedRendererStaysWhenItCanStart() {
        fun start(typed: String, directX: DirectXSetup) = GameAdapters.windowsArguments(arm64(directX = directX), typed)
        assertEquals("-gfx vk -nosteam", start("", off))
        assertEquals("-gfx dx11 -nosteam", start("", dxvk))
        assertEquals("a person's own", "-nogfxbindless -gfx vk -nosteam", start("-nogfxbindless -gfx vk", dxvk))
        assertEquals("DXVK was switched off later", "-nogfxbindless -gfx vk -nosteam", start("-nogfxbindless -gfx dx11", off))
        assertEquals("the game does not know it", "-gfx dx11 -nosteam", start("-gfx dx", dxvk))
        assertEquals("what the app wrote up to 0.2.4", "-gfx dx11 -nosteam", start("-gfx vk -nosteam", dxvk))
        assertEquals("the command's own argument stays", "-nosteam", GameAdapters.windowsArguments(arm64("-gfx dx11"), ""))
        val other = WindowsGameLaunch(null, null, null, File("/g/other.exe"))
        assertEquals("-gfx dx", GameAdapters.windowsArguments(other, "-gfx dx"))
    }

    @Test
    fun anX64BuildMayBeStartedWithWinesOwnDirectX11ButNotWithNone() {
        fun start(directX: DirectXSetup) = GameAdapters.windowsArguments(WindowsGameLaunch(null, null, null, File("/g/Bin64/BeamNG.drive.x64.exe"), "", directX), "-gfx dx11")
        assertEquals("-gfx dx11", start(wine))
        assertEquals("-gfx vk", start(off))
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
    fun aNewShortcutOfTheArm64BuildNamesNoRenderer() {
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
