package com.winlator.cmod.linux

/**
 * The presets of the Cross86 loader (its `CROSS86_PRESET` variable). The names are the loader's own; the editors offer them like the FEX and
 * Box64 presets. An empty choice leaves the variable out, so the loader uses its default.
 */
object Cross86Presets {
    /** The editors' choices by id; the empty id is the loader's default. */
    @JvmField
    val CHOICES: Map<String, String> = linkedMapOf(
        "" to "Default",
        "performance" to "Performance (fastest, relaxed exactness)",
        "compat" to "Compatibility (closer to x86, slower)",
        "strict" to "Strict (strictest x86 behaviour, slowest)",
    )

    /** [value] when it names a preset the loader knows, otherwise empty (a stored value from another version must not reach the loader). */
    @JvmStatic
    fun valid(value: String?): String = if (value != null && value in CHOICES) value else ""
}
