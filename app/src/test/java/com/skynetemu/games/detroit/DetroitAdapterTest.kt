package com.skynetemu.games.detroit

import com.skynetemu.app.games.GameAdapters
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.GameCorrections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DetroitAdapterTest {
    private val program = File("/sdcard/Games/Detroit Become Human/DetroitBecomeHuman.exe")
    private val library = File.createTempFile("corrections", ".so").apply { deleteOnExit() }

    private fun environment(text: String) = EnvVars(text).also {
        GameAdapters.forWindowsProgram(program)!!.windowsEnvironment(program, it)
        GameCorrections.configure(it, library)
    }

    @Test
    fun aNewEnvironmentKeepsTheShadersAndTheCorrectionComesAfterTheOtherPreloads() {
        val env = environment("MESA_SHADER_CACHE_MAX_SIZE=512MB LD_PRELOAD=/a.so")
        assertEquals("4G", env.get("MESA_SHADER_CACHE_MAX_SIZE"))
        assertEquals("/a.so:$library", env.get("LD_PRELOAD"))
    }

    @Test
    fun whatThePersonChoseStays() {
        val env = environment("MESA_SHADER_CACHE_MAX_SIZE=8G SKY_GAME_CORRECTIONS=0 LD_PRELOAD=/a.so")
        assertEquals("8G", env.get("MESA_SHADER_CACHE_MAX_SIZE"))
        assertEquals("/a.so", env.get("LD_PRELOAD"))
    }

    @Test
    fun anotherProgramIsNotTheGame() = assertNull(GameAdapters.forWindowsProgram(File("/sdcard/Games/Detroit Become Human/crashpad_handler.exe")))
}
