package com.skynetemu.app.steamlibrary

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The cover of a Steam game from Steam's CDN, kept on disk (the cache folder) so a list of 150 games is fetched once: the tall library cover when the game has one,
 * else the store header, else nothing (the tile shows the game's letters, as every game without art does). A missing cover is remembered for a week.
 */
object SteamArt {
    private const val CDN = "https://cdn.cloudflare.steamstatic.com/steam/apps"
    private const val RETRY_MILLIS = 7L * 24 * 3600 * 1000
    private val kinds = listOf("library_600x900", "header")
    private val memory = object : LruCache<Long, Bitmap>(48) {}
    private val gate = Semaphore(3)
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    /** The art of [appId], or null when there is none. Blocks (disk and network): call it off the main thread. */
    @JvmStatic
    fun cover(context: Context, appId: Long): Bitmap? {
        memory.get(appId)?.let { return it }
        val folder = File(context.applicationContext.cacheDir, "steam-art").apply { mkdirs() }
        val file = File(folder, "$appId.jpg")
        val none = File(folder, "$appId.none")
        if (!file.isFile) {
            if (none.isFile && System.currentTimeMillis() - none.lastModified() < RETRY_MILLIS) return null
            gate.acquireUninterruptibly()
            try {
                if (!file.isFile && !download(appId, file)) {
                    // Only a definite "no such art" is remembered; a network failure is tried again next time.
                    if (lastAnswerWasMissing) none.writeText("")
                    return null
                }
            } finally {
                gate.release()
            }
        }
        val decoded = decode(file) ?: run { file.delete(); null }
        if (decoded != null) memory.put(appId, decoded)
        return decoded
    }

    @Volatile private var lastAnswerWasMissing = false

    private fun download(appId: Long, target: File): Boolean {
        var missing = 0
        for (kind in kinds) {
            try {
                client.newCall(Request.Builder().url("$CDN/$appId/$kind.jpg").build()).execute().use { response ->
                    when {
                        response.isSuccessful -> {
                            val tmp = File(target.parentFile, target.name + ".tmp")
                            response.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                            if (tmp.length() > 0 && tmp.renameTo(target)) return true
                            tmp.delete()
                        }
                        response.code == 404 || response.code == 403 -> missing++
                    }
                }
            } catch (e: IOException) {
                lastAnswerWasMissing = false
                return false
            }
        }
        lastAnswerWasMissing = missing == kinds.size
        return false
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 400) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
