package com.skynetemu.app.steamlibrary

import com.winlator.cmod.linux.DepotSelection
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * A download that has begun and is not complete, as its record on the storage says (`steamapps/skynet_download_<appid>.json` beside the game's future manifest). The
 * folder alone does not say what is in it; with the record the download can go on with exactly the same files, also after the app was gone. The record is written when the
 * download is queued and removed when the game is complete or its files were deleted.
 */
class SteamUnfinished(val plan: SteamInstallPlan, val done: Long, val total: Long, /** Why it stopped by itself; empty when it was paused or the app went away. */ val error: String) {
    companion object {
        private fun file(root: File, appId: Long) = File(root, "steamapps/skynet_download_$appId.json")

        fun write(plan: SteamInstallPlan, done: Long = 0, total: Long = 0, error: String = "") {
            val json = json(plan).put("done", done).put("total", total).put("error", error)
            val target = file(plan.root, plan.appId)
            try {
                target.parentFile?.mkdirs()
                val tmp = File(target.path + ".tmp")
                tmp.writeText(json.toString())
                tmp.renameTo(target)
            } catch (e: IOException) {
                // Without a record the download still runs; it only cannot be continued after the app was closed.
            }
        }

        /** A plan as text, and back with [plan]: this record and the list of known updates keep it so. */
        fun json(plan: SteamInstallPlan): JSONObject {
            val picks = JSONArray()
            for (p in plan.picks) picks.put(JSONObject().put("depot", p.depot).put("manifest", p.manifest).put("size", p.size).put("download", p.download))
            val json = JSONObject().put("version", 1).put("appId", plan.appId).put("name", plan.name).put("installDir", plan.installDir).put("buildId", plan.buildId)
                .put("platform", plan.platform).put("branch", plan.branch).put("language", plan.language).put("copyId", plan.copyId).put("title", plan.title)
                .put("versionId", plan.versionId).put("versionLabel", plan.versionLabel).put("picks", picks)
            plan.update?.let { from ->
                val manifests = JSONObject().also { m -> from.manifests.forEach { (depot, id) -> m.put(depot.toString(), id) } }
                json.put("update", JSONObject().put("buildId", from.buildId).put("manifests", manifests).put("downloadBytes", from.downloadBytes))
            }
            return json
        }

        /** Null when it is no usable plan. */
        fun plan(j: JSONObject, library: File, copyId: String): SteamInstallPlan? {
            val list = j.getJSONArray("picks")
            val picks = (0 until list.length()).map { i ->
                val p = list.getJSONObject(i)
                DepotSelection.pick(p.getLong("depot"), p.getString("manifest"), p.optLong("size"), p.optLong("download"))
            }
            val dir = j.getString("installDir")
            if (picks.isEmpty() || dir.isEmpty() || dir.contains('/') || dir.contains("..")) return null
            val update = j.optJSONObject("update")?.let { u ->
                val m = u.getJSONObject("manifests")
                SteamUpdateBase(u.optLong("buildId"), m.keys().asSequence().associate { it.toLong() to m.getString(it) }, u.optLong("downloadBytes"))
            }
            return SteamInstallPlan(j.getLong("appId"), j.getString("name"), dir, j.optLong("buildId"), j.getString("platform"), j.getString("branch"), j.getString("language"),
                picks, library, copyId, j.getString("title"), j.optString("versionId"), j.optString("versionLabel"), update)
        }

        fun remove(plan: SteamInstallPlan) {
            file(plan.root, plan.appId).delete()
        }

        fun read(library: File, copyId: String, appId: Long): SteamUnfinished? = parse(library, copyId, file(SteamCopies.root(library, copyId), appId))

        private fun parse(library: File, copyId: String, file: File): SteamUnfinished? = try {
            if (!file.isFile) null else {
                val j = JSONObject(file.readText())
                plan(j, library, copyId)?.let { SteamUnfinished(it, j.optLong("done"), j.optLong("total"), j.optString("error")) }
            }
        } catch (e: JSONException) { null } catch (e: IOException) { null } catch (e: NumberFormatException) { null }

        /**
         * An update's record that is of no use any more: it is in place (the app went away right after), or the game it was for is gone or is another build now. What is left
         * of it is deleted. An update that is half in place always stays.
         */
        private fun over(plan: SteamInstallPlan): Boolean {
            val stage = SteamUpdateStage(plan)
            val installed = SteamUninstaller.find(plan.library, plan.appId, plan.copyId)
            if (installed != null && installed.manifests == plan.files) { stage.clean(); remove(plan); return true }
            if (stage.begun || (installed != null && installed.manifests == plan.update!!.manifests)) return false
            stage.folder.deleteRecursively()
            remove(plan)
            return true
        }

        /**
         * Every unfinished download in [library], updates too. One whose game is complete is no longer one (the app went away between the two): its record is removed.
         */
        fun all(library: File): List<SteamUnfinished> = (listOf("") + SteamCopies.ids(library)).flatMap { copy ->
            val files = File(SteamCopies.root(library, copy), "steamapps").listFiles { f -> f.name.startsWith("skynet_download_") && f.name.endsWith(".json") }.orEmpty()
            files.mapNotNull { file ->
                val found = parse(library, copy, file)
                if (found == null) null
                else if (found.plan.update != null) found.takeIf { !over(it.plan) }
                else if (found.plan.manifestFile.exists()) { file.delete(); null } else found
            }
        }

        fun of(library: File, appId: Long): List<SteamUnfinished> = all(library).filter { it.plan.appId == appId }

        /**
         * Whether a folder left by a download from before there were records can be used for [plan]: there is none, or every manifest its downloader noted is one of the plan's.
         * Files of another version would otherwise be mixed in.
         */
        fun leftoverFits(plan: SteamInstallPlan): Boolean {
            val noted = File(plan.folder, ".DepotDownloader").listFiles { f -> f.name.endsWith(".manifest") } ?: return true
            val wanted = plan.files.map { "${it.key}_${it.value}.manifest" }.toSet()
            return noted.all { it.name in wanted }
        }

        /** The main place's folder when it holds files of a download from before there were records (nothing says which version), or null. */
        fun leftover(library: File, appId: Long, installDir: String): File? {
            if (installDir.isEmpty() || installDir.contains('/') || installDir.contains("..")) return null
            val folder = File(library, "steamapps/common/$installDir")
            return folder.takeIf {
                File(it, ".DepotDownloader").isDirectory && !File(library, "steamapps/appmanifest_$appId.acf").exists() && read(library, "", appId) == null &&
                    !SteamUninstaller.folderUsedByOther(library, appId, installDir)
            }
        }

        /**
         * Deletes what was fetched for [plan] and its record. A game that is complete (its manifest is there) is never touched, nor a folder that another installed game
         * uses. False when files could not be deleted. Of an update only what is beside the game goes, and nothing when it is half in place.
         */
        fun discard(plan: SteamInstallPlan): Boolean {
            if (plan.update != null) {
                val stage = SteamUpdateStage(plan)
                if (stage.begun) return false
                for (attempt in 0 until 4) if (!stage.folder.exists() || stage.folder.deleteRecursively()) break else Thread.sleep(700)
                stage.folder.parentFile?.delete()
                remove(plan)
                return true
            }
            if (plan.manifestFile.exists()) { remove(plan); return true }
            if (plan.copyId.isEmpty() && SteamUninstaller.folderUsedByOther(plan.library, plan.appId, plan.installDir)) { remove(plan); return true }
            val folder = if (plan.copyId.isEmpty()) plan.folder else plan.root
            // The downloader's last writes can still arrive: a few tries.
            for (attempt in 0 until 4) {
                if (!folder.exists() || folder.deleteRecursively()) break
                Thread.sleep(700)
            }
            if (folder.exists()) return false
            remove(plan)
            return true
        }
    }
}
