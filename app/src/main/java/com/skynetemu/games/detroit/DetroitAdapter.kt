package com.skynetemu.games.detroit

import com.skynetemu.app.games.WindowsGameAdapter
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.api.routing.AdapterId
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.GameCorrections
import java.io.File

/** Detroit: Become Human (Windows, Vulkan). */
object DetroitAdapter : WindowsGameAdapter {
    override val id = AdapterId("detroit-become-human")

    private const val CACHE_SIZE = "MESA_SHADER_CACHE_MAX_SIZE"

    override fun matches(ref: GameRef): Boolean =
        ref.platform == ProgramRoutes.WINDOWS && ref.program?.replace('\\', '/')?.substringAfterLast('/').equals("DetroitBecomeHuman.exe", ignoreCase = true)

    override fun windowsEnvironment(program: File, env: EnvVars) {
        // The game compiles about 99,500 pipelines at the first start, 15 minutes or more. All of them should stay: an environment's own limit is 512 MB.
        if (!env.has(CACHE_SIZE) || env.get(CACHE_SIZE) == "512MB") env.put(CACHE_SIZE, "4G")
        // A start could stop on a black screen: see winlator/game_corrections.c.
        if (!env.has(GameCorrections.SWITCH)) env.put(GameCorrections.SWITCH, "1")
    }
}
