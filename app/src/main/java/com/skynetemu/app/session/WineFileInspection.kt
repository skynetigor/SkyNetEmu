package com.skynetemu.app.session

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.regex.Pattern

/** Stateless checks on Wine and DXVK files used while a Windows session is prepared. */
object WineFileInspection {
    private val SEMVER_LOOSE: Pattern = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?")

    /** Orders two version strings like "2.4" or "v1.10.3-x" by major, minor, patch; unparsable text counts as 0.0.0. */
    @JvmStatic
    fun compareVersion(varA: String?, varB: String?): Int {
        val a = parseSemverLoose(varA)
        val b = parseSemverLoose(varB)
        if (a[0] != b[0]) return a[0] - b[0]
        if (a[1] != b[1]) return a[1] - b[1]
        return a[2] - b[2]
    }

    private fun parseSemverLoose(s: String?): IntArray {
        if (s == null) return intArrayOf(0, 0, 0)
        val m = SEMVER_LOOSE.matcher(s)
        var g1: String? = null
        var g2: String? = null
        var g3: String? = null
        while (m.find()) {
            g1 = m.group(1)
            g2 = m.group(2)
            g3 = m.group(3)
        }
        if (g1 == null || g2 == null) return intArrayOf(0, 0, 0)
        return intArrayOf(safeParseInt(g1), safeParseInt(g2), safeParseInt(g3))
    }

    private fun safeParseInt(s: String?): Int {
        if (s.isNullOrEmpty()) return 0
        return try {
            s.toInt()
        } catch (ignored: NumberFormatException) {
            0
        }
    }

    /** True when the file contains any of the ASCII markers; an unreadable file contains none. */
    @JvmStatic
    fun fileContainsAny(file: File, vararg markers: String): Boolean {
        val needles = Array(markers.size) { markers[it].toByteArray(StandardCharsets.US_ASCII) }
        var maxNeedle = 0
        for (needle in needles) maxNeedle = maxOf(maxNeedle, needle.size)

        val chunkSize = 64 * 1024
        val buffer = ByteArray(chunkSize + maxNeedle)
        try {
            FileInputStream(file).use { input ->
                var carry = 0
                while (true) {
                    val read = input.read(buffer, carry, chunkSize)
                    if (read == -1) break
                    val length = carry + read
                    for (needle in needles) {
                        if (indexOfBytes(buffer, length, needle) >= 0) return true
                    }
                    carry = minOf(length, maxNeedle - 1)
                    System.arraycopy(buffer, length - carry, buffer, 0, carry)
                }
            }
        } catch (e: IOException) {
            return false
        }
        return false
    }

    private fun indexOfBytes(haystack: ByteArray, haystackLength: Int, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystackLength) return -1
        for (i in 0..haystackLength - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return i
        }
        return -1
    }
}
