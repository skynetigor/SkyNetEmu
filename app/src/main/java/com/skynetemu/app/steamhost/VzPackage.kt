package com.skynetemu.app.steamhost

import org.tukaani.xz.LZMAInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Valve's client package format (`name.zip.vz.<sha1>_<size>` on client-update.steamstatic.com): `"VZa"` and four bytes, five bytes of LZMA properties (the
 * properties byte and the dictionary size), one LZMA stream that holds a zip file, and a trailer of ten bytes (a CRC-32, the size of the zip as four
 * little-endian bytes, and `"zv"`). The package is read once, front to back; the entries asked for are written out, the rest is skipped.
 */
object VzPackage {
    private const val HEADER = 7
    private const val PROPS = 5
    private const val TRAILER = 10

    class Format(val propsByte: Int, val dictSize: Int, val uncompressedSize: Long)

    @Throws(IOException::class)
    fun readFormat(file: File): Format {
        val length = file.length()
        if (length < HEADER + PROPS + TRAILER) throw IOException("The Steam package is too short")
        java.io.RandomAccessFile(file, "r").use { raf ->
            val head = ByteArray(HEADER + PROPS)
            raf.readFully(head)
            if (head[0] != 'V'.code.toByte() || head[1] != 'Z'.code.toByte() || head[2] != 'a'.code.toByte()) throw IOException("Not a Steam package")
            raf.seek(length - TRAILER)
            val tail = ByteArray(TRAILER)
            raf.readFully(tail)
            if (tail[8] != 'z'.code.toByte() || tail[9] != 'v'.code.toByte()) throw IOException("The Steam package is cut short")
            val size = (tail[4].toLong() and 0xff) or ((tail[5].toLong() and 0xff) shl 8) or ((tail[6].toLong() and 0xff) shl 16) or ((tail[7].toLong() and 0xff) shl 24)
            val dict = (head[HEADER + 1].toInt() and 0xff) or ((head[HEADER + 2].toInt() and 0xff) shl 8) or
                ((head[HEADER + 3].toInt() and 0xff) shl 16) or ((head[HEADER + 4].toInt() and 0xff) shl 24)
            if (dict <= 0 || dict > 256 * 1024 * 1024) throw IOException("The Steam package has an unusual dictionary size")
            return Format(head[HEADER].toInt() and 0xff, dict, size)
        }
    }

    /**
     * Writes each zip entry named in [wanted] (entry name to the file to write) and returns the names that were found. Each file is written under a
     * temporary name and renamed when complete.
     */
    @Throws(IOException::class)
    fun extract(file: File, wanted: Map<String, File>): Set<String> {
        val format = readFormat(file)
        val found = HashSet<String>()
        file.inputStream().use { raw ->
            var skipped = 0L
            while (skipped < HEADER + PROPS) {
                val n = raw.skip(HEADER + PROPS - skipped)
                if (n <= 0) throw IOException("The Steam package is cut short")
                skipped += n
            }
            val lzma = LZMAInputStream(BufferedInputStream(raw, 1 shl 16), format.uncompressedSize, format.propsByte.toByte(), format.dictSize)
            ZipInputStream(lzma).use { zip ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = wanted[entry.name] ?: continue
                    target.parentFile?.mkdirs()
                    val temp = File(target.parentFile, target.name + ".part")
                    FileOutputStream(temp).use { out ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                        }
                    }
                    if (!temp.renameTo(target)) {
                        temp.delete()
                        throw IOException("Cannot write " + target.name)
                    }
                    found.add(entry.name)
                    if (found.size == wanted.size) return found
                }
            }
        }
        return found
    }
}
