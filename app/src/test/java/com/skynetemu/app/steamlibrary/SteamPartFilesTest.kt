package com.skynetemu.app.steamlibrary

import okio.Path
import okio.Path.Companion.toOkioPath
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class SteamPartFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun part(name: String): Path = File(folder.root, ".DepotDownloader/staging/chunks/maps/a_pak/$name.chunk").toOkioPath()
    private fun SteamPartFiles.put(name: String, size: Int) = sink(part(name), false).buffer().use { it.write(ByteArray(size) { i -> i.toByte() }) }
    private fun SteamPartFiles.take(name: String) = source(part(name)).buffer().use { it.readByteArray() }

    @Test
    fun `a part comes back as it was, and never touches the storage`() {
        val files = SteamPartFiles(1000)
        files.createDirectories(part("0_ab").parent!!)
        files.put("0_ab", 300)
        assertEquals(300, files.held())
        assertArrayEquals(ByteArray(300) { it.toByte() }, files.take("0_ab"))
        files.delete(part("0_ab"))
        files.deleteRecursively(part("0_ab").parent!!)
        assertEquals(0, files.held())
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test
    fun `other files are real ones`() {
        val files = SteamPartFiles(1000)
        val list = File(folder.root, ".DepotDownloader/731_1.manifest").toOkioPath()
        files.createDirectories(list.parent!!)
        files.sink(list).buffer().use { it.writeUtf8("list") }
        assertEquals("list", list.toFile().readText())
        files.delete(list)
        assertFalse(files.exists(list))
    }

    @Test
    fun `at the limit the next part waits until one was read`() {
        val files = SteamPartFiles(1000)
        files.put("0_a", 600)
        val stored = CountDownLatch(1)
        thread(isDaemon = true) { files.put("1_b", 600); stored.countDown() }
        assertFalse(stored.await(200, TimeUnit.MILLISECONDS))
        assertEquals(600, files.held())
        files.take("0_a")
        assertTrue(stored.await(5, TimeUnit.SECONDS))
        assertEquals(600, files.take("1_b").size)
    }

    @Test
    fun `a part larger than the limit still gets in, alone`() {
        val files = SteamPartFiles(100)
        files.put("0_a", 600)
        assertEquals(600, files.take("0_a").size)
    }

    @Test
    fun `closing the downloader lets a waiting part go`() {
        val files = SteamPartFiles(1000)
        files.put("0_a", 900)
        val ended = CountDownLatch(1)
        thread(isDaemon = true) { files.put("1_b", 900); ended.countDown() }
        Thread.sleep(50)
        files.clearAllCaches()
        assertTrue(ended.await(5, TimeUnit.SECONDS))
        assertEquals(0, files.held())
    }

    @Test
    fun `the same part of two files the library cannot tell apart is there for both`() {
        val files = SteamPartFiles(1000)
        files.put("0_a", 200)
        files.put("0_a", 200)
        assertEquals(200, files.take("0_a").size)
        files.delete(part("0_a"))
        assertEquals(200, files.take("0_a").size)
    }

    @Test
    fun `the folders of a game are made, and a deleted one is made again`() {
        val files = SteamPartFiles(1000)
        val maps = File(folder.root, "data/maps").toOkioPath()
        files.createDirectories(maps)
        assertTrue(maps.toFile().isDirectory)
        files.delete(maps)
        files.createDirectories(maps)
        assertTrue(maps.toFile().isDirectory)
    }
}
