package com.skynetemu.app.setup

import com.winlator.cmod.core.ExecutableKind
import java.io.File

/**
 * A start script is not an architecture. Native Linux games start through a short shell script that changes into `bin/` and runs one program ({@code AlienIsolation.sh} runs
 * `bin/AlienIsolation`): what matters for the emulator is that program. This finds it by looking, in the script's folder, its `bin/` and the folders the script names, for the
 * programs (ELF files that are not libraries) the script names, then the one named like the script, then the only one there is.
 */
object ProgramResolver {
    class Resolved(val file: File, val kind: ExecutableKind)

    private val PROGRAM_KINDS = setOf(ExecutableKind.LINUX_X64, ExecutableKind.LINUX_X86, ExecutableKind.LINUX_ARM64)

    /** The program a script starts, or null when it cannot be told (the script then counts as an x86-64 program, as before). */
    @JvmStatic
    fun resolveScript(script: File): Resolved? {
        val folder = script.parentFile ?: return null
        val text = try { script.readText(Charsets.ISO_8859_1) } catch (e: Exception) { return null }
        fun names(word: String) = Regex("(^|[^A-Za-z0-9_.-])" + Regex.escape(word) + "($|[^A-Za-z0-9_.-])").containsMatchIn(text)
        val folders = folder.listFiles { file -> file.isDirectory && (file.name == "bin" || names(file.name)) }.orEmpty().sortedBy { it.name }
        val candidates = (listOf(folder) + folders).flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && !it.name.contains(".so") && !it.name.startsWith(".") }
            .mapNotNull { file -> ExecutableKind.of(file).takeIf { it in PROGRAM_KINDS }?.let { Resolved(file, it) } }
        if (candidates.isEmpty()) return null
        val named = candidates.filter { names(it.file.name) }
        if (named.size == 1) return named[0]
        // "linux_64_client", which the script puts together from the system's name, the machine's and "client".
        if (named.isEmpty()) candidates.filter { c -> c.file.name.replace(PLATFORM_START, "").let { it != c.file.name && it.isNotEmpty() && names(it) } }
            .let { if (it.size == 1) return it[0] }
        val stem = normal(script.name.substringBeforeLast('.'))
        (named.ifEmpty { candidates }).filter { normal(it.file.name) == stem }.let { if (it.size == 1) return it[0] }
        // "cstrike.sh" starts "cstrike_linux64", a name the script puts together.
        (named.ifEmpty { candidates }).filter { it.kind == ExecutableKind.LINUX_X64 && normal(it.file.name).replace(PLATFORM_ENDING, "") == stem }.let { if (it.size == 1) return it[0] }
        // Several programs named, or none that stands out: a 64-bit one is preferred, but only when it is the only one of its architecture.
        val pool = named.ifEmpty { candidates }
        pool.filter { it.kind == ExecutableKind.LINUX_X64 }.let { if (it.size == 1) return it[0] }
        return if (pool.size == 1) pool[0] else null
    }

    /** The kind of a picked Linux file: for a script the kind of the program it starts when that is found, else the script's own. */
    @JvmStatic
    fun refine(file: File, kind: ExecutableKind): ExecutableKind =
        if (kind == ExecutableKind.LINUX_SCRIPT) resolveScript(file)?.kind ?: kind else kind

    private val PLATFORM_START = Regex("^(linux[._-]?)?((x86_64|x64|amd64|x86|i[3-6]86|64|32)[._-]?)?", RegexOption.IGNORE_CASE)
    private val PLATFORM_ENDING = Regex("(linux)?(x8664|x64|amd64|64)?$")

    private fun normal(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
}
