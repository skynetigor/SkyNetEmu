package com.winlator.cmod.ui.settings

/** The Rendering Mode choices of the Turnip driver, as the Windows and the Linux shortcut editors show them. */
internal val RENDERING_MODES = listOf("None", "Sysmem", "Gmem", "Autotuner Profiled")

private fun tuDebugFlags(env: String): List<String> =
    envValue(env, "TU_DEBUG")?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()

/** The mode an environment variable string stands for (`TU_AUTOTUNE_ALGO`, `TU_DEBUG`). */
internal fun renderingModeOf(env: String): String = when {
    envValue(env, "TU_AUTOTUNE_ALGO").equals("profiled", true) -> "Autotuner Profiled"
    tuDebugFlags(env).any { it.equals("gmem", true) } -> "Gmem"
    tuDebugFlags(env).any { it.equals("sysmem", true) } -> "Sysmem"
    else -> "None"
}

/** [env] with the mode written the way the Windows editor stores it: the mode's variable set, the other flags of `TU_DEBUG` kept. */
internal fun withRenderingMode(env: String, mode: String): String {
    val others = tuDebugFlags(env).filterNot { it.equals("gmem", true) || it.equals("sysmem", true) }
    val flags = when (mode) {
        "Sysmem" -> others + "sysmem"
        "Gmem" -> others + "gmem"
        else -> others
    }
    var next = envPut(env, "TU_DEBUG", flags.joinToString(",").ifEmpty { null })
    next = envPut(next, "TU_AUTOTUNE_ALGO", if (mode == "Autotuner Profiled") "profiled" else null)
    return next
}
