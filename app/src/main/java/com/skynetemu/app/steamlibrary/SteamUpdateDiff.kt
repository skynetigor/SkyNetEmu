package com.skynetemu.app.steamlibrary

import `in`.dragonbra.javasteam.enums.EDepotFileFlag
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import java.io.File
import java.io.IOException

/** One file of a build, from the depot that has the last word about it. */
class SteamBuildFile(val depot: Long, val data: FileData) {
    /** Relative to the game's folder, with "/". */
    val path: String = data.fileName.replace('\\', '/')
    /** Shared storage ignores case: two names that differ only in it are the same file. */
    val key: String get() = path.lowercase()
    val size: Long get() = data.totalSize
    val directory: Boolean get() = EDepotFileFlag.Directory in data.flags
    /** The person's settings: Steam never replaces such a file. */
    val usersOwn: Boolean get() = EDepotFileFlag.UserConfig in data.flags
}

/**
 * What has to change in an installed build ([old]) to become another one ([new]). Only file lists and the sizes of the installed files are looked at, so it is quick also for
 * a big game.
 */
class SteamUpdateDiff(
    old: List<Pair<Long, DepotManifest>>, new: List<Pair<Long, DepotManifest>>, installed: File,
    /** Whether every list of the installed build is there. If not, [isRight] looks into the installed file: its size alone would let two builds be mixed. */
    private val oldComplete: Boolean = true, isRight: (SteamBuildFile) -> Boolean = { false },
) {
    private val before = merge(old)
    private val after = merge(new)

    /** Files to put in place, all of them longer than nothing. */
    val changed: List<SteamBuildFile>
    /** Files without content that are not there or have some. */
    val empty: List<SteamBuildFile>
    val removed: List<SteamBuildFile>
    val directories: List<SteamBuildFile> = after.values.filter { it.directory }

    /** Installed files whose content is as the old build's list says, for taking chunks from them. */
    private val intact: List<SteamBuildFile>

    init {
        val changed = ArrayList<SteamBuildFile>()
        val empty = ArrayList<SteamBuildFile>()
        fun there(file: SteamBuildFile, size: Long) = File(installed, file.path).let { it.isFile && it.length() == size }
        for (file in after.values) {
            if (file.directory) continue
            if (file.usersOwn && File(installed, file.path).isFile) continue
            if (file.size == 0L) { if (!there(file, 0)) empty.add(file); continue }
            val was = before[file.key]
            val same = there(file, file.size) && if (was != null) was.size == file.size && sameContent(was, file) else !oldComplete && isRight(file)
            if (!same) changed.add(file)
        }
        this.changed = changed
        this.empty = empty
        removed = before.values.filter { !it.directory && !it.usersOwn && it.key !in after }
        intact = before.values.filter { !it.directory && it.size > 0 && there(it, it.size) }
    }

    /** The full size of the files to put in place. */
    val newBytes: Long get() = changed.sumOf { it.size }

    /** Where the installed game has a chunk: by its SHA-1 as text. */
    class Place(val path: String, val offset: Long, val length: Int)

    val chunksHere: Map<String, Place> by lazy {
        val map = HashMap<String, Place>()
        for (file in intact) for (chunk in file.data.chunks) chunk.chunkID?.let { map.putIfAbsent(hex(it), Place(file.path, chunk.offset, chunk.uncompressedLength)) }
        map
    }

    /** What has to be downloaded (compressed), when the installed files are as they should be. */
    val downloadBytes: Long by lazy { changed.sumOf { f -> f.data.chunks.filter { c -> c.chunkID?.let { hex(it) in chunksHere } != true }.sumOf { it.compressedLength.toLong() } } }

    /** True when the files are only partly known and have to be looked into. */
    val unsure: Boolean get() = !oldComplete

    companion object {
        /** Later depots win, as the downloader and Steam do it. */
        fun merge(lists: List<Pair<Long, DepotManifest>>): Map<String, SteamBuildFile> {
            val map = LinkedHashMap<String, SteamBuildFile>()
            for ((depot, list) in lists) for (data in list.files) {
                val file = SteamBuildFile(depot, data)
                if (file.path.split('/').any { it == ".." } || file.path.startsWith("/")) throw IOException("Steam's file list has a name that leaves the game's folder.")
                map[file.key] = file
            }
            return map
        }

        private fun sameContent(a: SteamBuildFile, b: SteamBuildFile): Boolean {
            val x = a.data.fileHash
            val y = b.data.fileHash
            if (x.isNotEmpty() && y.isNotEmpty() && x.any { it != 0.toByte() }) return x.contentEquals(y)
            fun chunks(f: SteamBuildFile) = f.data.chunks.sortedBy { it.offset }.map { hex(it.chunkID ?: ByteArray(0)) }
            return chunks(a) == chunks(b)
        }

        private val DIGITS = "0123456789abcdef".toCharArray()

        fun hex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for ((i, b) in bytes.withIndex()) { out[2 * i] = DIGITS[b.toInt() shr 4 and 15]; out[2 * i + 1] = DIGITS[b.toInt() and 15] }
            return String(out)
        }
    }
}
