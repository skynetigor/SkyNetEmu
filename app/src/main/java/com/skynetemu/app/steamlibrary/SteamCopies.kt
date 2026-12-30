package com.skynetemu.app.steamlibrary

import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.linux.SteamPaths
import java.io.File
import java.security.MessageDigest

/**
 * The installed versions ("copies") of one Steam game. The main copy is where Steam has it (`steamapps/`), and has the empty id. Every other one is a small Steam
 * library of its own, `copies/<id>/steamapps/`, so the game's folder keeps its real name and everything that reads a Steam library can read it.
 */
object SteamCopies {
    /** The extra of a shortcut that names the copy it starts; missing or empty is the main copy. */
    const val EXTRA = "steamCopy"
    const val FOLDER = "copies"
    private val VALID = Regex("[0-9]{1,10}-[A-Za-z0-9._-]{1,120}")

    @JvmStatic
    fun valid(id: String): Boolean = VALID.matches(id) && !id.contains("..")

    /** The same choice always gives the same id, so a download that is started again goes on with its own files. */
    @JvmStatic
    fun id(appId: Long, platform: String, branch: String, buildId: Long, versionId: String = ""): String =
        if (versionId.isNotEmpty()) "$appId-$platform-v-${safe(versionId)}" else "$appId-$platform-${safe(branch)}-$buildId"

    /** [id], or with a number when an installed copy has that place: an updated copy keeps the folder that is named after its first build. */
    fun free(library: File, appId: Long, id: String): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) id else "$id-$it" }.first { !File(root(library, it), "steamapps/appmanifest_$appId.acf").exists() }

    /** The name with only plain characters; when that changed anything, a few digits of its hash keep two different names apart. */
    private fun safe(name: String): String {
        val plain = name.replace(Regex("[^A-Za-z0-9._]+"), "_").take(40)
        if (plain == name && !plain.contains("..")) return plain
        val hash = MessageDigest.getInstance("SHA-1").digest(name.toByteArray()).take(3).joinToString("") { "%02x".format(it) }
        return plain.replace("..", "_") + "_" + hash
    }

    /** The Steam library a copy is in: [library] itself for the main copy. */
    @JvmStatic
    fun root(library: File, copyId: String): File = if (copyId.isEmpty()) library else File(library, "$FOLDER/$copyId")

    /** The same, as a Linux guest names it. */
    @JvmStatic
    fun guestRoot(copyId: String): String = SteamPaths.APP_LIBRARY_GUEST + if (copyId.isEmpty()) "" else "/$FOLDER/$copyId"

    /** The ids of the copies that have a folder in [library] (finished or not); the main one is not among them. */
    @JvmStatic
    fun ids(library: File): List<String> =
        File(library, FOLDER).listFiles { f -> f.isDirectory && valid(f.name) }?.map { it.name }?.sorted().orEmpty()

    /** The copy a shortcut starts: "" for the main one. An id that is no id at all counts as the main copy. */
    @JvmStatic
    fun of(shortcut: Shortcut): String = shortcut.getExtra(EXTRA).takeIf { valid(it) }.orEmpty()

    /** What names one copy of one game, also among several games. */
    @JvmStatic
    fun key(appId: Long, copyId: String): String = "$appId|$copyId"

    /**
     * The name of a further copy: the game's name and the shortest thing that tells it from the [others] (the copies there already): the platform, the branch or version,
     * else the build.
     */
    fun title(game: String, platform: String, branch: String, versionLabel: String, buildId: Long, others: List<InstalledSteamGame>): String {
        val what = when {
            versionLabel.isNotEmpty() -> versionLabel
            others.none { it.platform == platform } -> if (platform == "linux") "Linux" else "Windows"
            branch != "public" && others.none { it.branch == branch && it.platform == platform } -> branch
            else -> "build $buildId"
        }
        return "$game ($what)"
    }
}
