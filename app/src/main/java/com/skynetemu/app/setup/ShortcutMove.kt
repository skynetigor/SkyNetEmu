package com.skynetemu.app.setup

/**
 * The rules of moving a Windows shortcut to the container of another kind, without files: what changes in the shortcut's text, which of its settings belong to the runner,
 * and which programs cannot move because they live inside a prefix.
 */
object ShortcutMove {
    /**
     * Settings that belong to the kind of environment (not to the game): the emulator and its version and preset, the wrapper and the Windows components, and the container
     * config a profile chose. A move to another kind drops them so the new container's defaults apply; every other setting is the game's and is kept.
     */
    val WINDOWS_RUNNER_BOUND: Set<String> = linkedSetOf(
        "emulator", "box64Version", "box64Preset", "fexcoreVersion", "fexcorePreset",
        "dxwrapper", "dxwrapperConfig", "wincomponents", "containerConfig", WindowsRuntime.EXTRA,
    )

    /** The Linux counterpart: what is tied to the emulator a Linux shortcut runs on (changing Box64 to FEX takes the new emulator's defaults). */
    val LINUX_RUNNER_BOUND: Set<String> = linkedSetOf(
        "linuxEmulatorId", "linuxEmulatorPreset", "linuxFexPreset", "linuxFexThunks", "linuxFexGl32", "linuxRootfsId",
    )

    /** True when the program is inside the container's own files (the prefix or the Linux home): the shortcut belongs to that container and is not moved. */
    @JvmStatic
    fun isInsideContainer(programPath: String, containerRootDir: String): Boolean {
        val program = programPath.replace('\\', '/').trimEnd('/')
        val root = containerRootDir.replace('\\', '/').trimEnd('/')
        return root.isNotEmpty() && (program == root || program.startsWith("$root/"))
    }

    /**
     * The shortcut's text for the new container: the `WINEPREFIX` of the `Exec` line and the `container_id` line are replaced; with [kindChanges] the runner-bound
     * settings of [Extra Data] are removed (and `wineVersion` always: the build is the new environment's). Other lines are kept as they are, in order.
     */
    @JvmStatic
    fun rewrite(text: String, newWinePrefix: String, newContainerId: Int, kindChanges: Boolean, runnerBound: Set<String> = WINDOWS_RUNNER_BOUND): String {
        val out = StringBuilder()
        var inExtra = false
        var idWritten = false
        val lines = text.split("\n").let { if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it }
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) inExtra = trimmed == "[Extra Data]"
            when {
                line.startsWith("Exec=") -> out.append(replacePrefix(line, newWinePrefix)).append('\n')
                line.startsWith("container_id:") -> { out.append("container_id:").append(newContainerId).append('\n'); idWritten = true }
                // The build belongs to the environment the game moves to: a per-shortcut choice from before does not travel.
                inExtra && key(line) == WindowsRuntime.EXTRA -> Unit
                inExtra && kindChanges && key(line) in runnerBound -> Unit
                else -> out.append(line).append('\n')
            }
        }
        var result = out.toString()
        if (!idWritten) {
            val extra = result.indexOf("\n[Extra Data]")
            result = if (extra >= 0) result.substring(0, extra + 1) + "container_id:" + newContainerId + "\n" + result.substring(extra + 1)
            else result + "container_id:" + newContainerId + "\n"
        }
        return result
    }

    private fun key(line: String): String = line.substringBefore('=', "").trim()

    /** Replaces the value of `WINEPREFIX="..."` in an `Exec` line (quoted or not); the rest of the line is untouched. */
    @JvmStatic
    fun replacePrefix(execLine: String, newPrefix: String): String {
        val marker = "WINEPREFIX="
        val at = execLine.indexOf(marker)
        if (at < 0) return execLine
        val valueStart = at + marker.length
        return if (execLine.startsWith("\"", valueStart)) {
            val end = execLine.indexOf('"', valueStart + 1)
            if (end < 0) execLine else execLine.substring(0, valueStart) + "\"" + newPrefix + "\"" + execLine.substring(end + 1)
        } else {
            val end = execLine.indexOf(' ', valueStart).let { if (it < 0) execLine.length else it }
            execLine.substring(0, valueStart) + newPrefix + execLine.substring(end)
        }
    }
}
