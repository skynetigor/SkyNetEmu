package com.skynetemu.app.steamlibrary

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** What the app remembers about one Steam game. [programs] is by [SteamGames.filesKey]; [starts] is null until Steam's start options were read once. */
data class SteamGameRecord(
    val favourite: Boolean? = null, val version: String = "", val platforms: Map<String, String> = emptyMap(),
    val starts: List<SteamStart>? = null, val programs: Map<String, List<SteamProgram>> = emptyMap(),
    /** [SteamPlatforms.ownDepots], read together with [starts]. */
    val ownDepots: Map<String, Set<Long>> = emptyMap(),
)

/**
 * The person's choices for their Steam games (default version and platforms, favourite) and what was found out about the installed files, in one file. Not in the shortcuts:
 * two of them could both say they are the default, and a favourite would go with the version it was set on. A lost file is no harm: everything in it has a sensible first value.
 */
class SteamGameRecords(private val file: File) {
    private var records: MutableMap<Long, SteamGameRecord>? = null

    @Synchronized
    fun get(appId: Long): SteamGameRecord = loaded()[appId] ?: SteamGameRecord()

    /** Changes one game's record; writes the file only when something is different. */
    @Synchronized
    fun update(appId: Long, change: (SteamGameRecord) -> SteamGameRecord): SteamGameRecord {
        val before = get(appId)
        val after = change(before)
        if (after != before) {
            loaded()[appId] = after
            save()
        }
        return after
    }

    private fun loaded(): MutableMap<Long, SteamGameRecord> = records ?: read().also { records = it }

    private fun read(): MutableMap<Long, SteamGameRecord> {
        val map = HashMap<Long, SteamGameRecord>()
        val root = try { JSONObject(file.readText()) } catch (e: java.io.IOException) { return map } catch (e: JSONException) { return map }
        val games = root.optJSONObject("games") ?: return map
        for (id in games.keys()) {
            val o = games.optJSONObject(id) ?: continue
            map[id.toLongOrNull() ?: continue] = try { record(o) } catch (e: JSONException) { continue }
        }
        return map
    }

    private fun record(o: JSONObject) = SteamGameRecord(
        if (o.has("favourite")) o.getBoolean("favourite") else null, o.optString("version"),
        o.optJSONObject("platforms")?.let { p -> p.keys().asSequence().associateWith { p.getString(it) } }.orEmpty(),
        o.optJSONArray("starts")?.let { a -> a.objects().map { SteamStart(it.getString("exe"), it.optString("os"), it.optString("arch"), it.optString("branch"), it.optString("type")) } },
        o.optJSONObject("programs")?.let { p -> p.keys().asSequence().associateWith { k -> p.getJSONArray(k).objects().map { SteamProgram(it.getString("platform"), it.optString("path")) } } }.orEmpty(),
        o.optJSONObject("ownDepots")?.let { p -> p.keys().asSequence().associateWith { k -> p.getJSONArray(k).let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() } } }.orEmpty(),
    )

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun save() {
        val games = JSONObject()
        for ((id, r) in loaded()) {
            val o = JSONObject().put("version", r.version)
            r.favourite?.let { o.put("favourite", it) }
            o.put("platforms", JSONObject().also { p -> r.platforms.forEach { (k, v) -> p.put(k, v) } })
            r.starts?.let { starts -> o.put("starts", JSONArray().also { a -> starts.forEach { a.put(JSONObject().put("exe", it.executable).put("os", it.osList).put("arch", it.osArch).put("branch", it.branch).put("type", it.type)) } }) }
            o.put("programs", JSONObject().also { p -> r.programs.forEach { (k, list) -> p.put(k, JSONArray().also { a -> list.forEach { a.put(JSONObject().put("platform", it.platform).put("path", it.path)) } }) } })
            o.put("ownDepots", JSONObject().also { p -> r.ownDepots.forEach { (k, ids) -> p.put(k, JSONArray(ids.toList())) } })
            games.put(id.toString(), o)
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            file.parentFile?.mkdirs()
            tmp.writeText(JSONObject().put("schema", 1).put("games", games).toString())
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (e: java.io.IOException) {
            tmp.delete()
        }
    }
}
