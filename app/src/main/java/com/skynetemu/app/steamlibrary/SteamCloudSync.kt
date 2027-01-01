package com.skynetemu.app.steamlibrary

import android.util.Log
import com.skynetemu.app.steam.SteamErrors
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One file Steam Cloud holds for a game (the Remote Storage kind: a name, no folder root). */
class CloudFile(val name: String, val sha1: String, val size: Int, val timeMillis: Long, val hasRoot: Boolean)

class CloudListing(val changeNumber: Long, val files: List<CloudFile>)

class CloudUpload(val name: String, val bytes: ByteArray, val sha1: String, val timeMillis: Long)

/** The calls Steam Cloud sync needs from Steam; [SteamLibrarySession] is the real one, tests use a fake. */
interface CloudEngine {
    @Throws(IOException::class) fun cloudList(appId: Int): CloudListing

    /** The file's content, checked against its SHA-1. */
    @Throws(IOException::class) fun cloudDownload(appId: Int, file: CloudFile): ByteArray

    @Throws(IOException::class) fun cloudUpload(appId: Int, files: List<CloudUpload>)
}

/** What to do with one file. */
enum class CloudAction { NONE, DOWNLOAD, DOWNLOAD_KEEPING_LOCAL, UPLOAD, UPLOAD_KEEPING_CLOUD, SKIP }

/**
 * The rules of the sync, as a pure function (the one place that decides whether a save is replaced, so it is tested hard). A file is described by its SHA-1 (null: not
 * there); [synced] is the SHA-1 the two sides had the last time they agreed (null: never synced here).
 * - equal: nothing. Only one side has it: it goes to the other (a file deleted on one side is not deleted on the other).
 * - both, different, and the local one is what was last synced: the cloud has the newer one, take it. The cloud one is what was last synced: the local one was
 *   played, send it.
 * - both, different, never synced here (a first sync, where the game has just made a new empty profile): the cloud wins, and the local file is kept in a backup.
 * - both, different, both changed since: the newer one wins, and the file it replaces is kept in a backup.
 * With [uploadsOnly] (after the game) nothing is ever taken from the cloud: what would be a download or a conflict is left for the next start.
 */
object CloudRules {
    fun decide(cloud: CloudFile?, localSha: String?, localMillis: Long, localSize: Long, synced: String?, uploadsOnly: Boolean): CloudAction {
        if (cloud == null && localSha == null) return CloudAction.NONE
        if (cloud != null && localSha == null) return if (uploadsOnly) CloudAction.NONE else CloudAction.DOWNLOAD
        if (cloud == null) return if (localSha == synced || localSize == 0L) CloudAction.NONE else CloudAction.UPLOAD
        if (cloud.sha1 == localSha) return CloudAction.NONE
        // both present, different
        if (synced != null && synced == localSha) return if (uploadsOnly) CloudAction.NONE else CloudAction.DOWNLOAD
        if (synced != null && synced == cloud.sha1) return if (localSize == 0L) CloudAction.SKIP else CloudAction.UPLOAD
        if (synced == null) return if (uploadsOnly) CloudAction.SKIP else CloudAction.DOWNLOAD_KEEPING_LOCAL
        // both changed since they agreed
        return if (localMillis > cloud.timeMillis && localSize > 0) CloudAction.UPLOAD_KEEPING_CLOUD
        else if (uploadsOnly) CloudAction.SKIP else CloudAction.DOWNLOAD_KEEPING_LOCAL
    }
}

/**
 * Steam Cloud sync of a game's Remote Storage files, done by the app because the app's Steam host runs no client's app-launch part (which is what downloads the saves
 * before a game and uploads them after it). [appFolder] is the game's `userdata/<account id>/<app id>` folder of the host's Steam folder: the game reads and writes
 * its files in `remote/`, and the host's library keeps its index in `remotecache.vdf` beside it. Files of the other kind (those the game stores under a folder
 * root such as Documents, "Auto-Cloud") are left alone for now. Nothing here deletes a file: whatever a download replaces is moved to `skynet-cloud-backup` first.
 */
class SteamCloudSync(private val engine: CloudEngine, private val appId: Int, private val appFolder: File, private val clock: () -> Long = { System.currentTimeMillis() }) {
    class Result(val downloaded: List<String>, val uploaded: List<String>, val backedUp: List<String>, val skipped: List<String>)

    private val remote = File(appFolder, "remote")
    private val manifestFile = File(appFolder, "skynet-cloud.json")

    /** Before the game: takes what the cloud has newer, sends what only the local side has (never replacing a newer cloud file). */
    @Throws(IOException::class)
    fun beforeGame(): Result = run(uploadsOnly = false)

    /** After the game: sends what was played. Takes nothing. */
    @Throws(IOException::class)
    fun afterGame(): Result = run(uploadsOnly = true)

    private fun run(uploadsOnly: Boolean): Result {
        val listing = engine.cloudList(appId)
        val synced = readManifest()
        val downloaded = ArrayList<String>(); val uploaded = ArrayList<String>(); val backedUp = ArrayList<String>(); val skipped = ArrayList<String>()
        val toUpload = ArrayList<CloudUpload>()
        val newSynced = HashMap(synced)
        val usable = listing.files.filter { !it.hasRoot && safeName(it.name) }
        for (cloudFile in listing.files.filter { it.hasRoot }) skipped.add(cloudFile.name + " (stored under a folder root: not synced yet)")
        val names = LinkedHashSet<String>()
        usable.forEach { names.add(it.name) }
        // local files the cloud does not know
        remote.walkTopDown().filter { it.isFile }.forEach { f -> names.add(f.relativeTo(remote).path.replace('\\', '/')) }
        for (name in names) {
            if (!safeName(name)) continue
            val cloudFile = usable.firstOrNull { it.name == name }
            val local = File(remote, name)
            val localSha = if (local.isFile) sha1(local.readBytes()) else null
            val action = CloudRules.decide(cloudFile, localSha, local.lastModified(), local.length(), synced[name], uploadsOnly)
            when (action) {
                CloudAction.NONE -> if (cloudFile != null && localSha == cloudFile.sha1) newSynced[name] = localSha!!
                CloudAction.SKIP -> skipped.add("$name (left as it is: both sides changed)")
                CloudAction.DOWNLOAD, CloudAction.DOWNLOAD_KEEPING_LOCAL -> {
                    val bytes = engine.cloudDownload(appId, cloudFile!!)
                    if (action == CloudAction.DOWNLOAD_KEEPING_LOCAL && local.isFile) { backup(local, name); backedUp.add(name) }
                    local.parentFile?.mkdirs()
                    local.writeBytes(bytes)
                    if (cloudFile.timeMillis > 0) local.setLastModified(cloudFile.timeMillis)
                    newSynced[name] = cloudFile.sha1
                    downloaded.add(name)
                }
                CloudAction.UPLOAD, CloudAction.UPLOAD_KEEPING_CLOUD -> {
                    if (action == CloudAction.UPLOAD_KEEPING_CLOUD && cloudFile != null) {
                        // the cloud's copy is about to be replaced: kept first
                        val copy = File(backupFolder(), name); copy.parentFile?.mkdirs(); copy.writeBytes(engine.cloudDownload(appId, cloudFile)); backedUp.add("$name (cloud copy)")
                    }
                    toUpload.add(CloudUpload(name, local.readBytes(), localSha!!, local.lastModified()))
                }
            }
        }
        if (toUpload.isNotEmpty()) {
            engine.cloudUpload(appId, toUpload)
            for (u in toUpload) { newSynced[u.name] = u.sha1; uploaded.add(u.name) }
        }
        writeManifest(newSynced)
        if (!uploadsOnly) updateIndex(listing.changeNumber, newSynced)
        return Result(downloaded, uploaded, backedUp, skipped)
    }

    private fun safeName(name: String) = name.isNotEmpty() && !name.startsWith("/") && !name.contains("..") && !name.contains('\\') && !name.contains('\u0000')

    private var backupDir: File? = null
    private fun backupFolder(): File = backupDir ?: File(appFolder, "skynet-cloud-backup/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(clock()))).also { backupDir = it }

    private fun backup(local: File, name: String) {
        val to = File(backupFolder(), name)
        to.parentFile?.mkdirs()
        local.copyTo(to, overwrite = true)
    }

    private fun readManifest(): Map<String, String> = try {
        if (!manifestFile.isFile) emptyMap() else JSONObject(manifestFile.readText()).optJSONObject("files")?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap()
    } catch (e: Exception) {
        emptyMap()
    }

    private fun writeManifest(files: Map<String, String>) {
        appFolder.mkdirs()
        val o = JSONObject(); files.forEach { (k, v) -> o.put(k, v) }
        val tmp = File(appFolder, "skynet-cloud.json.tmp")
        tmp.writeText(JSONObject().put("version", 1).put("files", o).toString())
        tmp.renameTo(manifestFile)
    }

    /**
     * The host's library keeps an index of the game's Remote Storage files (remotecache.vdf) and answers the game's file calls from it: a file that was put in remote/
     * without an entry would not exist for the game. Each file that is now the same on both sides gets its entry (marked as synced).
     */
    private fun updateIndex(changeNumber: Long, synced: Map<String, String>) {
        val file = File(appFolder, "remotecache.vdf")
        val cache = RemoteCacheVdf.read(file)
        cache.changeNumber = changeNumber.toString()
        for ((name, sha) in synced) {
            val local = File(remote, name)
            if (!local.isFile || sha1(local.readBytes()) != sha) continue
            val seconds = (local.lastModified() / 1000).toString()
            cache.entries[name] = linkedMapOf(
                "root" to "0", "size" to local.length().toString(), "localtime" to seconds, "time" to seconds, "remotetime" to seconds, "sha" to sha,
                "syncstate" to "1", "persiststate" to "0", "platformstosync2" to "-1",
            )
        }
        RemoteCacheVdf.write(file, appId, cache)
    }

    companion object {
        private const val TAG = "SteamCloudSync"

        fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

        /** The game's folder in a host's Steam folder (the one that holds `userdata`). */
        fun appFolder(steamFolder: File, accountId: Long, appId: Int) = File(steamFolder, "userdata/$accountId/$appId")

        /** Runs [work] and logs the outcome; a failure never stops the game (the saves stay as they were). */
        fun logged(what: String, appId: Long = 0, work: () -> Result): Result? = try {
            work().also { Log.i(TAG, "$what: downloaded ${it.downloaded}, uploaded ${it.uploaded}, backed up ${it.backedUp}, skipped ${it.skipped}") }
        } catch (e: Exception) {
            Log.w(TAG, "$what failed: $e")
            SteamErrors.report(SteamErrors.CLOUD, e, appId)
            null
        }
    }
}

/** The index file of a game's Remote Storage (`remotecache.vdf`): the change number and one entry per file. */
class RemoteCacheVdf(var changeNumber: String, var osType: String?, val entries: LinkedHashMap<String, LinkedHashMap<String, String>>) {
    companion object {
        fun read(file: File): RemoteCacheVdf {
            val cache = RemoteCacheVdf("0", null, LinkedHashMap())
            if (!file.isFile) return cache
            val tokens = Regex("\"((?:\\\\.|[^\"\\\\])*)\"|([{}])").findAll(file.readText()).map { it.groupValues[1].ifEmpty { it.groupValues[2] } to (it.groupValues[2].isNotEmpty()) }.toList()
            var i = 0
            // "<app id>" { ...
            if (tokens.size < 3 || tokens[1].first != "{") return cache
            i = 2
            while (i < tokens.size && tokens[i].first != "}") {
                val key = tokens[i].first
                if (i + 1 < tokens.size && tokens[i + 1].first == "{" && tokens[i + 1].second) {
                    val attrs = LinkedHashMap<String, String>(); i += 2
                    while (i < tokens.size && tokens[i].first != "}") { if (i + 1 < tokens.size) attrs[tokens[i].first] = tokens[i + 1].first; i += 2 }
                    i++
                    cache.entries[key] = attrs
                } else {
                    val value = tokens.getOrNull(i + 1)?.first ?: ""
                    if (key == "ChangeNumber") cache.changeNumber = value else if (key == "OSType") cache.osType = value
                    i += 2
                }
            }
            return cache
        }

        fun write(file: File, appId: Int, cache: RemoteCacheVdf) {
            val out = StringBuilder("\"$appId\"\n{\n\t\"ChangeNumber\"\t\t\"${cache.changeNumber}\"\n")
            cache.osType?.let { out.append("\t\"OSType\"\t\t\"$it\"\n") }
            for ((name, attrs) in cache.entries) {
                out.append("\t\"").append(name.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n\t{\n")
                for ((k, v) in attrs) out.append("\t\t\"$k\"\t\t\"$v\"\n")
                out.append("\t}\n")
            }
            out.append("}\n")
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(out.toString())
            tmp.renameTo(file)
        }
    }
}
