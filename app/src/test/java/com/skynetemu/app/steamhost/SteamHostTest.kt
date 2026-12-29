package com.skynetemu.app.steamhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A package in Valve's format, made from [entries]: the zip, one LZMA stream, the 7 byte header and the 10 byte trailer. */
fun makeVz(entries: Map<String, ByteArray>): ByteArray {
    val zip = ByteArrayOutputStream()
    ZipOutputStream(zip).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
    val zipBytes = zip.toByteArray()
    val lzma = ByteArrayOutputStream()
    val options = LZMA2Options().apply { dictSize = 1 shl 20 }
    LZMAOutputStream(lzma, options, zipBytes.size.toLong()).use { it.write(zipBytes) }
    val alone = lzma.toByteArray()               // .lzma: props(1) dict(4) size(8) data
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf('V'.code.toByte(), 'Z'.code.toByte(), 'a'.code.toByte(), 1, 2, 3, 4))
    out.write(alone, 0, 5)
    out.write(alone, 13, alone.size - 13)
    out.write(byteArrayOf(0, 0, 0, 0))             // crc (not checked)
    val n = zipBytes.size
    out.write(byteArrayOf((n and 0xff).toByte(), ((n shr 8) and 0xff).toByte(), ((n shr 16) and 0xff).toByte(), ((n shr 24) and 0xff).toByte()))
    out.write(byteArrayOf('z'.code.toByte(), 'v'.code.toByte()))
    return out.toByteArray()
}

class SteamHostTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bytes(seed: Int, n: Int) = ByteArray(n) { ((it * 31 + seed) and 0xff).toByte() }

    private fun pinFor(vz: File, files: Map<String, ByteArray>) = PinnedPackage(
        url = "https://example.invalid/pkg", sha256 = SteamWindowsRuntime.sha256(vz), size = vz.length(), label = "test 1",
        files = files.map { (n, d) -> RuntimeFile(n, d.size.toLong(), java.security.MessageDigest.getInstance("SHA-256").digest(d).joinToString("") { "%02x".format(it) }) },
    )

    @Test
    fun theWantedEntriesAreExtractedAndTheOthersAreSkipped() {
        val a = bytes(1, 5000); val b = bytes(2, 70_000)
        val vz = File(tmp.root, "p.vz").also { it.writeBytes(makeVz(mapOf("junk.bin" to bytes(9, 100_000), "a.dll" to a, "sub/other.txt" to bytes(3, 10), "b.dll" to b))) }
        val out = File(tmp.root, "out")
        val found = VzPackage.extract(vz, mapOf("a.dll" to File(out, "a.dll"), "b.dll" to File(out, "b.dll"), "missing.dll" to File(out, "missing.dll")))
        assertEquals(setOf("a.dll", "b.dll"), found)
        assertTrue(File(out, "a.dll").readBytes().contentEquals(a))
        assertTrue(File(out, "b.dll").readBytes().contentEquals(b))
        assertFalse(File(out, "missing.dll").exists())
        assertFalse(File(out, "a.dll.part").exists())
    }

    @Test
    fun somethingThatIsNotAPackageIsRefused() {
        val f = File(tmp.root, "x").also { it.writeBytes(ByteArray(100) { 7 }) }
        try { VzPackage.readFormat(f); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("Not a Steam package")) }
        val short = File(tmp.root, "y").also { it.writeBytes(ByteArray(5)) }
        try { VzPackage.readFormat(short); fail() } catch (e: IOException) { }
    }

    @Test
    fun installDownloadsChecksUnpacksAndMarksTheInstallAndTheNextRunDownloadsNothing() {
        val files = mapOf("steamclient64.dll" to bytes(1, 40_000), "tier0_s64.dll" to bytes(2, 3_000))
        val vzBytes = makeVz(files + ("noise.bin" to bytes(5, 50_000)))
        val source = File(tmp.root, "source.vz").also { it.writeBytes(vzBytes) }
        val pinned = pinFor(source, files)
        var downloads = 0
        val folder = File(tmp.root, "runtime")
        val installer = SteamRuntimeInstaller(folder, pinned) { _, target, progress -> downloads++; source.copyTo(target, overwrite = true); progress(1, 1) }
        assertFalse(installer.isInstalled())
        val seen = ArrayList<Float>()
        installer.install { f, _ -> seen.add(f) }
        assertTrue(installer.isInstalled())
        assertEquals(1, downloads)
        assertEquals(1f, seen.last(), 0f)
        assertTrue(File(folder, "steamclient64.dll").readBytes().contentEquals(files["steamclient64.dll"]!!))
        assertEquals(0, folder.listFiles { f -> f.name.endsWith(".part") }!!.size)
        installer.install()
        assertEquals(1, downloads)
    }

    @Test
    fun aPackageThatIsNotTheOneExpectedInstallsNothing() {
        val files = mapOf("steamclient64.dll" to bytes(1, 4_000))
        val good = File(tmp.root, "good.vz").also { it.writeBytes(makeVz(files)) }
        val pinned = pinFor(good, files)
        val other = File(tmp.root, "other.vz").also { it.writeBytes(makeVz(mapOf("steamclient64.dll" to bytes(99, 4_000)))) }
        val folder = File(tmp.root, "runtime")
        val installer = SteamRuntimeInstaller(folder, pinned) { _, target, _ -> other.copyTo(target, overwrite = true) }
        try { installer.install(); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("not the one this app expects")) }
        assertFalse(installer.isInstalled())
        assertFalse(File(folder, "steamclient64.dll").exists())
        assertEquals(0, folder.listFiles { f -> f.name.endsWith(".part") }!!.size)
    }

    @Test
    fun aDamagedInstallIsNotCalledInstalled() {
        val files = mapOf("a.dll" to bytes(1, 4_000))
        val source = File(tmp.root, "s.vz").also { it.writeBytes(makeVz(files)) }
        val folder = File(tmp.root, "runtime")
        val installer = SteamRuntimeInstaller(folder, pinFor(source, files)) { _, t, _ -> source.copyTo(t, overwrite = true) }
        installer.install()
        File(folder, "a.dll").writeBytes(ByteArray(10))
        assertFalse(installer.isInstalled())
    }

    @Test
    fun stagingCopiesOnceAndClearsTheLeftoversOfTheSessionBefore() {
        val runtime = File(tmp.root, "rt").also { it.mkdirs() }
        val dll = File(runtime, "steamclient64.dll").also { it.writeBytes(bytes(1, 1000)) }
        val driveC = File(tmp.root, "drive_c")
        val folder = SteamHostFiles.folderIn(driveC)
        folder.mkdirs()
        for (stale in listOf("host.status", "ready", "failed", "stop.txt", "login.dat")) File(folder, stale).writeText("old")
        val staged = SteamHostFiles.stage(driveC, listOf(dll)) { "HOST".toByteArray() }
        assertEquals(folder, staged)
        assertEquals(1000L, File(folder, "steamclient64.dll").length())
        assertEquals("HOST", File(folder, "steamhost.exe").readText())
        for (stale in listOf("host.status", "ready", "failed", "stop.txt", "login.dat")) assertFalse(stale, File(folder, stale).exists())
        // A file that is already there with the same size is not copied again (it is 25 MB).
        val old = File(folder, "steamclient64.dll").lastModified() - 100_000
        File(folder, "steamclient64.dll").setLastModified(old)
        SteamHostFiles.stage(driveC, listOf(dll)) { "HOST".toByteArray() }
        assertEquals(old / 1000, File(folder, "steamclient64.dll").lastModified() / 1000)
    }

    @Test
    fun theLoginFileHasThreeLinesAndOnlyOneAccountMayReadIt() {
        val folder = File(tmp.root, "h").also { it.mkdirs() }
        SteamHostFiles.writeLogin(folder, "jdoe", 7656L, "tok.en.value")
        assertEquals(listOf("jdoe", "7656", "tok.en.value"), File(folder, "login.dat").readLines())
        try { SteamHostFiles.writeLogin(folder, "bad\nname", 1, "t"); fail() } catch (e: IllegalArgumentException) { }
    }

    @Test
    fun theHostsStateIsReadFromItsStatusFile() {
        val folder = File(tmp.root, "h").also { it.mkdirs() }
        assertNull(SteamHostFiles.readState(folder))
        File(folder, "host.status").writeText("state=logged_on\ndetail=\nsteamid=76561198000000000\npid=12\n")
        val s = SteamHostFiles.readState(folder)!!
        assertTrue(s.loggedOn); assertFalse(s.failed); assertEquals(76561198000000000L, s.steamId)
        File(folder, "host.status").writeText("state=failed\ndetail=eresult=15\nsteamid=0\n")
        assertTrue(SteamHostFiles.readState(folder)!!.failed)
        assertEquals("eresult=15", SteamHostFiles.readState(folder)!!.detail)
    }

    @Test
    fun theLaunchScriptStartsTheHostWaitsRunsTheGameAndStopsTheHost() {
        val bat = SteamLaunchScript.build("D:\\Games\\Detroit Become Human", "DetroitBecomeHuman.exe", "-windowed -w 100%", "1222140")
        assertTrue(bat.contains("\r\n") && !bat.contains("\n\n"))
        val lines = bat.trimEnd().split("\r\n")
        assertEquals("@echo off", lines.first())
        assertTrue(lines.any { it.startsWith("start \"\" /b \"%SKY%\\steamhost.exe\"") })
        assertTrue("the game waits for the host", lines.indexOfFirst { it.contains("--wait") } in lines.indexOfFirst { it.startsWith("start ") }..lines.indexOf(":play"))
        assertTrue(lines.contains("set \"SteamAppId=1222140\""))
        assertTrue(lines.contains("set \"SteamGameId=1222140\""))
        assertTrue(lines.contains("cd /d \"D:\\Games\\Detroit Become Human\""))
        assertTrue(lines.contains("\"DetroitBecomeHuman.exe\" -windowed -w 100%%"))
        assertTrue(lines.last().startsWith("echo stop>"))
        assertTrue(lines.indexOf("cd /d \"D:\\Games\\Detroit Become Human\"") < lines.size - 2)
    }

    @Test
    fun anOfflineLaunchStartsTheHostOfflineAndItsLoginFileHasNoToken() {
        val bat = SteamLaunchScript.build("D:\\g", "a.exe", "", "1", offline = true)
        assertTrue(bat.contains("steamhost.exe\" \"%SKY%\" --offline\r\n"))
        assertFalse(SteamLaunchScript.build("D:\\g", "a.exe", "", "1").contains("--offline\r\n"))
        val folder = File(tmp.root, "h").also { it.mkdirs() }
        SteamHostFiles.writeLogin(folder, "jdoe", 7656L, null)
        assertEquals(listOf("jdoe", "7656"), File(folder, "login.dat").readLines())
        File(folder, "host.status").writeText("state=offline\ndetail=\nsteamid=1\n")
        assertTrue(SteamHostFiles.readState(folder)!!.offline)
    }

    @Test
    fun aLaunchThatCannotReachSteamGoesOnOfflineOnce() {
        val lines = SteamLaunchScript.build("D:\\g", "a.exe", "", "1").split("\r\n")
        val again = lines.indexOfFirst { it.endsWith("--offline-no-connection") }
        assertTrue("only when the host left its mark", lines.indexOf("if not exist \"%SKY%\\noconnect\" goto play") in 1 until again)
        assertTrue("the mark is gone before the second start", lines.indexOfFirst { it.startsWith("del \"%SKY%\\noconnect\"") } < again)
        assertTrue(lines.indexOf(":play") > again && lines.indexOf(":play") < lines.indexOf("\"a.exe\""))
        assertTrue("the second start is waited for too", lines.indexOfLast { it.contains("--wait") } in again..lines.indexOf(":play"))
        assertFalse("no fixed wait before the game", lines.any { it.contains("ping") })
    }

    @Test
    fun aGameStartsOfflineWhenAskedOrWithoutANetworkButOnlyAfterAnOnlineStart() {
        assertEquals(SteamOffline.Start.ONLINE, SteamOffline.decide("", hasNetwork = true, savedLogin = false))
        assertEquals(SteamOffline.Start.ONLINE, SteamOffline.decide("0", hasNetwork = true, savedLogin = true))
        assertEquals(SteamOffline.Start.OFFLINE, SteamOffline.decide("1", hasNetwork = true, savedLogin = true))
        assertEquals(SteamOffline.Start.OFFLINE, SteamOffline.decide("0", hasNetwork = false, savedLogin = true))
        assertEquals(SteamOffline.Start.NEVER_ONLINE, SteamOffline.decide("1", hasNetwork = true, savedLogin = false))
        assertEquals(SteamOffline.Start.NEVER_ONLINE, SteamOffline.decide("", hasNetwork = false, savedLogin = false))

        val steam = File(tmp.root, "Steam")
        assertFalse(SteamOffline.savedLogin(steam, 76561198440318675L))
        for (path in listOf("config/config.vdf", "userdata/480052947/config/licensecache")) File(steam, path).apply { parentFile!!.mkdirs() }.writeText("x")
        assertTrue(SteamOffline.savedLogin(steam, 76561198440318675L))
        assertFalse("another account", SteamOffline.savedLogin(steam, 76561198440318676L))
    }

    @Test
    fun theLaunchScriptNeverTrustsTheAppIdOrQuotesInNames() {
        val bat = SteamLaunchScript.build("D:\\a\"b", "x\".exe", "", "12; calc")
        assertFalse(bat.contains("SteamAppId"))
        assertTrue(bat.contains("cd /d \"D:\\ab\""))
        assertTrue(bat.contains("\r\n\"x.exe\"\r\n"))
    }
}

class SteamLinuxHostTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun theLinuxRuntimeIsTwoPinnedPackagesOfOneManifestAndEveryFileHasAFolder() {
        val files = SteamLinuxRuntime.HOST.files + SteamLinuxRuntime.GAMES.files
        assertEquals(5, files.size)
        assertEquals(files.size, files.map { it.path }.toSet().size)
        assertEquals(
            setOf("arm64/steamclient.so", "arm64/libtier0_s.so", "arm64/libvstdlib_s.so", "x64/steamclient.so", "x86/steamclient.so"),
            files.map { it.path }.toSet(),
        )
        for (f in files) { assertEquals(64, f.sha256.length); assertTrue(f.size > 0) }
        assertTrue(SteamLinuxRuntime.HOST.url.startsWith("https://client-update.steamstatic.com/"))
        assertTrue(SteamLinuxRuntime.GAMES.url.startsWith("https://client-update.steamstatic.com/"))
    }

    @Test
    fun twoPackagesInstallIntoOneFolderEachWithItsOwnMarker() {
        val hostFiles = mapOf("steamrtarm64/steamclient.so" to ByteArray(3000) { it.toByte() }, "steamrtarm64/libtier0_s.so" to ByteArray(500) { 1 })
        val gameFiles = mapOf("linux64/steamclient.so" to ByteArray(4000) { 2 })
        val hostVz = File(tmp.root, "h.vz").also { it.writeBytes(makeVz(hostFiles)) }
        val gameVz = File(tmp.root, "g.vz").also { it.writeBytes(makeVz(gameFiles)) }
        fun pin(vz: File, files: Map<String, ByteArray>, to: (String) -> String) = PinnedPackage(
            url = "https://example.invalid/" + vz.name, sha256 = SteamWindowsRuntime.sha256(vz), size = vz.length(), label = files.keys.first(),
            files = files.map { (n, d) -> RuntimeFile(n, d.size.toLong(), java.security.MessageDigest.getInstance("SHA-256").digest(d).joinToString("") { "%02x".format(it) }, to(n)) },
        )
        val folder = File(tmp.root, "rt")
        var downloads = 0
        val one = SteamRuntimeInstaller(folder, pin(hostVz, hostFiles) { "arm64/" + it.substringAfter('/') }, ".installed-host") { url, t, _ -> downloads++; hostVz.copyTo(t, true) }
        val two = SteamRuntimeInstaller(folder, pin(gameVz, gameFiles) { "x64/" + it.substringAfter('/') }, ".installed-games") { url, t, _ -> downloads++; gameVz.copyTo(t, true) }
        one.install(); assertTrue(one.isInstalled()); assertFalse(two.isInstalled())
        two.install(); assertTrue(two.isInstalled()); assertTrue(one.isInstalled())
        assertEquals(2, downloads)
        assertTrue(File(folder, "arm64/steamclient.so").readBytes().contentEquals(hostFiles["steamrtarm64/steamclient.so"]!!))
        assertTrue(File(folder, "x64/steamclient.so").readBytes().contentEquals(gameFiles["linux64/steamclient.so"]!!))
        assertEquals(0, folder.listFiles { f -> f.name.endsWith(".part") }!!.size)
    }

    @Test
    fun stagingPutsTheHostAndTheLibrariesInTheContainersHomeAndClearsTheLastSession() {
        val installed = File(tmp.root, "installed").also { it.mkdirs() }
        val libs = mapOf("arm64/steamclient.so" to 2000, "x64/steamclient.so" to 3000, "x86/steamclient.so" to 4000)
            .mapValues { (p, n) -> File(installed, p.replace('/', '_')).also { it.writeBytes(ByteArray(n)) } }
        val home = File(tmp.root, "home")
        val folder = File(SteamLinuxHostFiles.folderIn(home).path).also { it.mkdirs() }
        for (stale in listOf("host.status", "ready", "failed", "stop.txt", "login.dat")) File(folder, stale).writeText("old")
        val staged = SteamLinuxHostFiles.stage(home, libs) { "ELF".toByteArray() }
        assertEquals(folder, staged)
        assertEquals(3000L, File(folder, "x64/steamclient.so").length())
        assertEquals("ELF", File(folder, "steamhost").readText())
        assertTrue(File(folder, "steamhost").canExecute())
        for (stale in listOf("host.status", "ready", "failed", "stop.txt", "login.dat")) assertFalse(stale, File(folder, stale).exists())
    }
}
