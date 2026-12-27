package com.skynetemu.app.steamlibrary

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One game of the account as the Steam tab lists it: what it needs to draw a tile and to open the game's page (the rest is asked from Steam then). */
class OwnedGame(val appId: Long, val name: String, val platforms: List<String>)

/** The account's games as they were last read from Steam, with every app id the account owns (DLC and tools too: the installer needs them to take owned DLC depots). */
class OwnedSnapshot(val steamId: Long, val updatedMillis: Long, val ownedIds: Set<Long>, val games: List<OwnedGame>)

/**
 * The last read of the account's library, kept on the device so the Steam tab opens at once and works without a connection. It belongs to one account
 * (another SteamID, or a file that cannot be read, is "nothing cached") and holds no secret.
 */
class SteamOwnedCache(private val file: File) {
    fun load(steamId: Long): OwnedSnapshot? {
        if (!file.isFile) return null
        return try {
            val root = JSONObject(file.readText())
            if (root.optInt("version") != VERSION || root.optLong("steamId") != steamId) return null
            val games = root.getJSONArray("games").let { array ->
                (0 until array.length()).map { i ->
                    val g = array.getJSONObject(i)
                    OwnedGame(g.getLong("id"), g.getString("name"), g.getJSONArray("platforms").let { p -> (0 until p.length()).map(p::getString) })
                }
            }
            val owned = root.getJSONArray("owned").let { a -> (0 until a.length()).map(a::getLong).toSet() }
            OwnedSnapshot(steamId, root.getLong("updated"), owned, games)
        } catch (e: Exception) {
            null
        }
    }

    @Throws(IOException::class)
    fun save(snapshot: OwnedSnapshot) {
        val root = JSONObject()
            .put("version", VERSION)
            .put("steamId", snapshot.steamId)
            .put("updated", snapshot.updatedMillis)
            .put("owned", JSONArray(snapshot.ownedIds.toList()))
            .put("games", JSONArray(snapshot.games.map { g ->
                JSONObject().put("id", g.appId).put("name", g.name).put("platforms", JSONArray(g.platforms))
            }))
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) throw IOException("Cannot write ${file.name}")
    }

    fun clear() {
        file.delete()
    }

    private companion object {
        const val VERSION = 1
    }
}
