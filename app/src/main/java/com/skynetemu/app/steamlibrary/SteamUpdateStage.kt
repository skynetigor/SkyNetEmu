package com.skynetemu.app.steamlibrary

import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import com.winlator.cmod.linux.DepotSelection
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** The person stopped the update. */
class SteamUpdateStopped : IOException("Cancelled.")

/**
 * The folder beside a game where its next build is put together (`steamapps/downloading/<appid>/`). The game is not touched until everything is there and checked; then the
 * new files are renamed into it. Every step can be done again after it was cut off, also the last one.
 *
 * `lists/` has Steam's file lists of the new build; `files/` the changed files, first filled with what the installed game has of them and then completed by the downloader, which
 * gets a list of only these files; `swap.json`, written when all of it is checked, says what the swap does.
 */
class SteamUpdateStage(val plan: SteamInstallPlan, private val stopped: () -> Boolean = { false }, val folder: File = folder(plan)) {
    private val game: File = plan.folder
    private val lists = File(folder, "lists/$LISTS")
    private val files = File(folder, "files")
    private val prepared = File(folder, "prepared")
    private val swap = File(folder, "swap.json")
    private val swapping = File(folder, "swapping")

    /** Everything is there and checked: only the swap is left. */
    val ready: Boolean get() = swap.isFile
    /** The swap has begun: the game is neither the old build nor the new one until it is finished. */
    val begun: Boolean get() = ready && swapping.isFile

    private fun name(depot: Long, manifest: String) = "${depot}_$manifest.manifest"

    private fun listFile(depot: Long, manifest: String): File =
        File(File(game, LISTS), name(depot, manifest)).takeIf { it.isFile } ?: File(lists, name(depot, manifest))

    /** The depots whose new file list is not here yet, as a request that fetches only those; null when nothing is missing. */
    fun missingLists(): DepotEngine.DepotRequest? {
        val missing = plan.picks.filter { read(listFile(it.depot, it.manifest)) == null }
        return if (missing.isEmpty()) null else request(missing, lists.parentFile!!, 0)
    }

    private fun request(picks: List<DepotSelection.Pick>, target: File, bytes: Long) = DepotEngine.DepotRequest(
        plan.appId.toInt(), plan.platform, plan.branch, plan.language, picks.map { it.depot.toInt() }, picks.map { java.lang.Long.parseUnsignedLong(it.manifest) }, target, bytes)

    private fun read(file: File): DepotManifest? = if (!file.isFile) null else try { DepotManifest.loadFromFile(file.path) } catch (e: Exception) { null }

    /** Whether the lists of the installed build are there; without them [compare] reads the installed files. */
    val quick: Boolean get() = plan.update!!.manifests.all { (depot, manifest) -> File(File(game, LISTS), name(depot, manifest)).isFile }

    /** Compares the new build's lists with the installed one's. All lists of the new build have to be here. */
    fun compare(): SteamUpdateDiff {
        val old = plan.update!!.manifests.map { (depot, manifest) -> depot to read(File(File(game, LISTS), name(depot, manifest))) }
        val new = plan.picks.map { it.depot to (read(listFile(it.depot, it.manifest)) ?: throw IOException("Steam did not send the list of the new files.")) }
        return SteamUpdateDiff(old.mapNotNull { (depot, list) -> list?.let { depot to it } }, new, game, oldComplete = old.all { it.second != null }) { right(File(game, it.path), it) { } }
    }

    /** Whether [here] has the content of [file], by Steam's checksums. */
    private fun right(here: File, file: SteamBuildFile, read: (Int) -> Unit): Boolean = here.isFile && here.length() == file.size && RandomAccessFile(here, "r").use { input ->
        file.data.chunks.all { chunk ->
            if (stopped()) throw SteamUpdateStopped()
            val bytes = ByteArray(chunk.uncompressedLength)
            input.seek(chunk.offset)
            input.readFully(bytes)
            read(bytes.size)
            MessageDigest.isEqual(sha1(bytes), chunk.chunkID)
        }
    }

    /** Bytes the update still needs on the storage: what of the new files is not there yet, and room for the chunks on their way. */
    fun roomNeeded(diff: SteamUpdateDiff): Long = diff.changed.sumOf { f -> (f.size - File(files, f.path).length()).coerceAtLeast(0) } + SPOOL

    /**
     * Makes the changed files from what the installed game has of them, wherever in it. Returns how much is left to download (compressed). Done once: what the downloader
     * added later is not touched by a second call.
     */
    fun prepare(diff: SteamUpdateDiff, progress: (done: Long, total: Long) -> Unit): Long {
        prepared.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()?.let { return it }
        files.deleteRecursively()
        files.mkdirs()
        var left = 0L
        var done = 0L
        val total = diff.newBytes
        val sources = Sources(game)
        try {
            for (file in diff.changed) {
                val target = File(files, file.path)
                target.parentFile?.mkdirs()
                RandomAccessFile(target, "rw").use { out ->
                    out.setLength(file.size)
                    for (chunk in file.data.chunks.sortedBy { it.offset }) {
                        if (stopped()) throw SteamUpdateStopped()
                        val id = chunk.chunkID ?: ByteArray(0)
                        // Without the old build's lists the same place of the same file is all there is to try.
                        val place = diff.chunksHere[SteamUpdateDiff.hex(id)] ?: if (diff.unsure) SteamUpdateDiff.Place(file.path, chunk.offset, chunk.uncompressedLength) else null
                        val bytes = place?.takeIf { it.length == chunk.uncompressedLength }?.let { sources.read(it) }?.takeIf { MessageDigest.isEqual(sha1(it), id) }
                        if (bytes == null) left += chunk.compressedLength else { out.seek(chunk.offset); out.write(bytes) }
                        done += chunk.uncompressedLength
                        progress(done, total)
                    }
                }
            }
        } finally {
            sources.close()
        }
        write(prepared, left.toString())
        return left
    }

    /** What the downloader has to do: the changed files only. Null when there is nothing for it. */
    fun download(diff: SteamUpdateDiff, bytes: Long): DepotEngine.DepotRequest? {
        if (diff.changed.isEmpty() || (bytes == 0L && diff.changed.all { File(files, it.path).length() == it.size })) return null
        val own = File(files, LISTS)
        // Its notes about earlier runs would make it delete files by its own rules.
        File(own, "depot.config").delete()
        own.mkdirs()
        val picks = ArrayList<DepotSelection.Pick>()
        for (pick in plan.picks) {
            val wanted = diff.changed.filter { it.depot == pick.depot }
            if (wanted.isEmpty()) continue
            val list = read(listFile(pick.depot, pick.manifest)) ?: throw IOException("Steam did not send the list of the new files.")
            list.files = ArrayList(wanted.map { it.data })
            val target = File(own, name(pick.depot, pick.manifest))
            list.saveToFile(target.path)
            File(target.path + ".sha").writeBytes(sha1(target.readBytes()))
            picks.add(pick)
        }
        return request(picks, files, bytes)
    }

    /**
     * Checks every new file against Steam's checksums and writes down what the swap does. A file that is not right is deleted, so it is fetched again.
     * @throws IOException when something is not right
     */
    fun check(diff: SteamUpdateDiff, progress: (done: Long, total: Long) -> Unit) {
        var done = 0L
        val total = diff.newBytes
        val bad = ArrayList<String>()
        for (file in diff.changed) {
            val here = File(files, file.path)
            if (!right(here, file) { done += it; progress(done, total) }) { here.delete(); bad.add(file.path) }
        }
        if (bad.isNotEmpty()) throw IOException("${bad.size} of the new files did not arrive as they should (${bad.first()}). Continue to fetch them again.")
        if (stopped()) throw SteamUpdateStopped()
        fun array(list: List<SteamBuildFile>) = JSONArray().also { a -> list.forEach { a.put(it.path) } }
        val move = JSONArray()
        for (file in diff.changed) move.put(JSONObject().put("path", file.path).put("size", file.size).put("executable", EDepotFileFlag.Executable in file.data.flags))
        write(swap, JSONObject().put("move", move).put("empty", array(diff.empty)).put("remove", array(diff.removed)).put("directories", array(diff.directories)).toString())
    }

    /**
     * Puts the new build in the game's place. Can be called again after it was cut off anywhere; the install record is written when all files are there. Nothing may run the
     * game meanwhile.
     */
    fun swap(ownerSteamId: Long, nowSeconds: Long) {
        val todo = try { JSONObject(swap.readText()) } catch (e: JSONException) { swap.delete(); throw IOException("The update has to be checked again. Press Continue.") }
        write(swapping, "")
        fun paths(name: String) = todo.getJSONArray(name).let { a -> (0 until a.length()).map { a.getString(it) } }
        val directories = paths("directories")
        val removed = paths("remove")
        for (path in removed) File(game, path).let { if (it.isFile && !it.delete()) throw IOException("$path could not be removed.") }
        for (path in directories) makeFolder(File(game, path))
        val move = todo.getJSONArray("move")
        for (i in 0 until move.length()) {
            val entry = move.getJSONObject(i)
            val path = entry.getString("path")
            val from = File(files, path)
            val to = File(game, path)
            // It was moved before the swap was cut off.
            if (!from.isFile) { if (to.isFile && to.length() == entry.getLong("size")) continue else throw IOException("$path is missing in the update.") }
            to.parentFile?.let { makeFolder(it) }
            if (to.isDirectory) to.deleteRecursively()
            if (!from.renameTo(to)) throw IOException("$path could not be put in place.")
            if (entry.optBoolean("executable")) to.setExecutable(true)
        }
        for (path in paths("empty")) File(game, path).let { it.parentFile?.let(::makeFolder); it.writeBytes(ByteArray(0)) }
        val kept = directories.map { it.lowercase() }.toSet()
        for (path in removed) {
            var parent = path.substringBeforeLast('/', "")
            // Only a folder that is empty can be deleted.
            while (parent.isNotEmpty() && parent.lowercase() !in kept && File(game, parent).delete()) parent = parent.substringBeforeLast('/', "")
        }
        val own = File(game, LISTS)
        own.mkdirs()
        for (pick in plan.picks) for (end in listOf("", ".sha")) File(lists, name(pick.depot, pick.manifest) + end).let { if (it.isFile) it.copyTo(File(own, it.name), overwrite = true) }
        SteamInstaller.writeRecord(plan, InstalledProgramCheck.check(plan.platform, game).platform, ownerSteamId, nowSeconds)
        clean()
    }

    /** After the record says the new build is installed: takes away what only the update and the old build needed. */
    fun clean() {
        val wanted = plan.picks.map { name(it.depot, it.manifest) }.toSet()
        File(game, LISTS).listFiles().orEmpty().filter { it.name == "depot.config" || (it.name.endsWith(".manifest") && it.name !in wanted) || (it.name.endsWith(".manifest.sha") && it.name.removeSuffix(".sha") !in wanted) }
            .forEach { it.delete() }
        folder.deleteRecursively()
        folder.parentFile?.delete()
    }

    private fun makeFolder(folder: File) {
        if (folder.isDirectory) return
        // A file of the old build can have the name of a folder of the new one.
        var at: File? = folder
        while (at != null && at != game) { if (at.isFile) at.delete(); at = at.parentFile }
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("${folder.name} could not be made.")
    }

    private fun write(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        file.parentFile?.mkdirs()
        tmp.writeText(text)
        if (!tmp.renameTo(file)) throw IOException("${file.name} could not be written.")
    }

    /** Reads pieces of the installed files; the few used last stay open. */
    private class Sources(private val root: File) {
        private val open = object : LinkedHashMap<String, RandomAccessFile>(8, .75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, RandomAccessFile>): Boolean = (size > 6).also { if (it) eldest.value.close() }
        }

        fun read(place: SteamUpdateDiff.Place): ByteArray? = try {
            val file = open[place.path] ?: RandomAccessFile(File(root, place.path), "r").also { open[place.path] = it }
            ByteArray(place.length).also { file.seek(place.offset); file.readFully(it) }
        } catch (e: IOException) {
            null
        }

        fun close() = open.values.forEach { it.close() }
    }

    companion object {
        private const val LISTS = ".DepotDownloader"
        /** The downloader keeps the chunks it is working on as files of their own for a moment. */
        private const val SPOOL = 256L shl 20

        fun folder(plan: SteamInstallPlan) = File(plan.root, "steamapps/downloading/${plan.appId}")

        fun sha1(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(bytes)
    }
}
