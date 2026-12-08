package com.skynetemu.core.architecture

import java.io.File

data class Violation(val rule: String, val location: String, val detail: String) {
    override fun toString() = "[$rule] $location: $detail"
}

/**
 * Source-level checks for the dependency rules of the refactoring plan (3.1, rule 7). Plain text scanning, no Android and
 * no extra dependency, so it runs on the JVM in every unit-test run. The rules grow with the modules: add a module to
 * [ALLOWED_EDGES] when it is created.
 */
object ArchitectureScanner {
    /** Words that must not appear in `:core-api` and `:core` sources (matched case-insensitively, comments included). */
    val FORBIDDEN_WORDS = listOf("isLinux", "Linux", "Windows", "BeamNG", "CS2", "Steam")

    /** The only Gradle project dependencies each module may have. `null` means any (the composition root). */
    val ALLOWED_EDGES: Map<String, Set<String>?> = mapOf(
        "core-api" to emptySet(),
        "core" to setOf("core-api"),
        "steam" to setOf("core-api"),
        "app" to null,
    )

    private val importAndroid = Regex("""^\s*import\s+(android|androidx)\.""")
    private val projectRef = Regex("""project\(\s*['"]:([A-Za-z0-9_.:-]+)['"]\s*\)""")
    private val includeRef = Regex("""include\s+['"]:([A-Za-z0-9_.:-]+)['"]""")

    private fun sourceFiles(dir: File): List<File> =
        if (!dir.isDirectory) emptyList()
        else dir.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.sortedBy { it.path }.toList()

    fun androidImports(moduleSources: File, label: String): List<Violation> =
        sourceFiles(moduleSources).flatMap { file ->
            file.readLines().withIndex()
                .filter { importAndroid.containsMatchIn(it.value) }
                .map { Violation("no-android-in-core-api", "$label/${file.relativeTo(moduleSources).path}:${it.index + 1}", it.value.trim()) }
        }

    fun forbiddenWords(moduleSources: File, label: String): List<Violation> =
        sourceFiles(moduleSources).flatMap { file ->
            file.readLines().withIndex().flatMap { (index, line) ->
                FORBIDDEN_WORDS.filter { line.contains(it, ignoreCase = true) }
                    .map { Violation("no-platform-or-game-names", "$label/${file.relativeTo(moduleSources).path}:${index + 1}", "'$it' in: ${line.trim()}") }
            }
        }

    /** Project dependencies named in a module's `build.gradle`, comment lines excluded. */
    fun projectDependencies(buildFile: File): Set<String> =
        buildFile.readLines().filterNot { it.trimStart().startsWith("//") }
            .flatMap { projectRef.findAll(it).map { m -> m.groupValues[1] }.toList() }.toSet()

    fun includedModules(settingsFile: File): List<String> =
        settingsFile.readLines().flatMap { includeRef.findAll(it).map { m -> m.groupValues[1] }.toList() }

    fun edgeViolations(module: String, edges: Set<String>, allowed: Map<String, Set<String>?> = ALLOWED_EDGES): List<Violation> {
        if (module !in allowed) return listOf(Violation("module-not-in-table", ":$module", "add it to ALLOWED_EDGES with its permitted dependencies"))
        val permitted = allowed.getValue(module) ?: return emptyList()
        return edges.filter { it !in permitted }.sorted()
            .map { Violation("dependency-edge", ":$module", "depends on :$it, allowed: ${permitted.sorted().ifEmpty { listOf("nothing") }}") }
    }

    fun findRepoRoot(start: File): File? =
        generateSequence(start.absoluteFile) { it.parentFile }.firstOrNull { File(it, "settings.gradle").isFile }

    /** All violations in the repository rooted at [root]. */
    fun scanRepo(root: File): List<Violation> {
        val out = ArrayList<Violation>()
        out += androidImports(File(root, "core-api/src/main"), "core-api")
        for (module in listOf("core-api", "core")) out += forbiddenWords(File(root, "$module/src/main"), module)
        val modules = includedModules(File(root, "settings.gradle"))
        for (module in modules) {
            val gradle = File(root, "$module/build.gradle")
            if (gradle.isFile) out += edgeViolations(module, projectDependencies(gradle))
            else out += Violation("module-has-no-build-file", ":$module", "no build.gradle found")
        }
        return out
    }
}
