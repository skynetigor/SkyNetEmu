package com.winlator.cmod.telemetry

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SilentExitTest {
    private val schema = TelemetrySchema(JSONObject(File("src/main/assets/telemetry-schema.json").readText()))

    /** What the server gets of an event with these fields; a field the schema refuses is missing in it. */
    private fun sent(dataset: String, action: String, fields: JSONObject): JSONObject {
        val event = JSONObject(fields.toString()).put("event.dataset", dataset).put("event.action", action)
        return schema.clean(event)
    }

    private fun record(left: Boolean = false, exitKind: String = "user") = JSONObject()
        .put("start", 1_000_000L).put("elapsed", 20_000L).put("pid", 77).put("left", left)
        .put("session", "968656f3-3ef2-4513-91b7-e4c7ae9598bd").put("version", "0.3.0-stable+d3896b9")
        .put("fields", JSONObject().put("skynet.game.id", "beamng-drive").put("skynet.exit.kind", exitKind).put("skynet.time_to_window_ms", 1500))

    @Test
    fun `a game whose process went away is reported with the reason, for the run that started it`() {
        val event = sent("skynet.game_session", "session_ended", SessionRecord.ending(record(), SessionRecord.Exit("low_memory", "", 0, 1_023_500L)))
        assertEquals("killed", event.getString("skynet.exit.kind"))
        assertEquals("low_memory", event.getString("error.type"))
        assertEquals(23_500_000_000L, event.getLong("event.duration"))
        assertEquals(1_023_500L, event.getLong("skynet.error.occurred_at"))
        assertEquals("beamng-drive", event.getString("skynet.game.id"))
        assertEquals("968656f3-3ef2-4513-91b7-e4c7ae9598bd", event.getString("session.id"))
        assertEquals("0.3.0-stable+d3896b9", event.getString("service.version"))
        assertTrue(event.getString("error.message").contains("a window was shown"))
    }

    @Test
    fun `leaving is told apart from a failure`() {
        fun kind(record: JSONObject, exit: SessionRecord.Exit?) = SessionRecord.ending(record, exit).getString("skynet.exit.kind")
        assertEquals("user", kind(record(left = true), SessionRecord.Exit("signaled", "", 9, 1_005_000L)))
        assertEquals("user", kind(record(), SessionRecord.Exit("user_requested", "remove task", 0, 1_005_000L)))
        assertEquals("crash", kind(record(), SessionRecord.Exit("anr", "", 0, 1_005_000L)))
        assertEquals("killed", kind(record(), null))
        assertEquals("wine_exit", kind(record(exitKind = "wine_exit"), SessionRecord.Exit("user_requested", "", 0, 1_005_000L)))
    }

    @Test
    fun `without Android's record the last note says how long the game ran`() {
        val event = SessionRecord.ending(record(), null)
        assertEquals(20_000_000_000L, event.getLong("event.duration"))
        assertEquals("unknown", event.getString("error.type"))
        assertFalse(event.has("skynet.error.occurred_at"))
    }

    private val dump = """
        ----- pid 4039 at 2026-12-31 18:10:55.123456789+0100 -----
        Cmd line: com.skynetemu.dev
        DALVIK THREADS (61):
        "Signal Catcher" daemon prio=10 tid=6 Runnable
          native: #00 pc 0000000000611e58  /apex/com.android.art/lib64/libart.so (art::DumpNativeStack+108) (BuildId: aa)

        "main" prio=5 tid=1 Blocked
          | group="main" sCount=1 ucsCount=0 flags=1 obj=0x72c4a8b8 self=0xb400007d
          | state=S schedstat=( 2033 113 3021 ) utm=170 stm=32 core=5 HZ=100
          at com.winlator.cmod.contents.ContentsManager.syncContents(ContentsManager.java:120)
          - waiting to lock <0x0f2ab3c1> (a java.lang.Object) held by thread 23
          at com.winlator.cmod.ShortcutsFragment.loadShortcutsList(ShortcutsFragment.java:559)

        "Thread-9" prio=5 tid=12 Sleeping
          at java.lang.Thread.sleep(Native method)

        "game of Ihor" prio=5 tid=23 Native
          native: #00 pc 00000000000c1a2c  /data/app/~~x==/com.skynetemu.dev-1/lib/arm64/libwinlator.so (read_all+40) (BuildId: 0123)
          native: #01 pc 00000000000c1b00  /apex/com.android.runtime/lib64/bionic/libc.so
          at com.winlator.cmod.core.FileUtils.read(FileUtils.java:40)
          - locked <0x0f2ab3c1> (a java.lang.Object)

        "Later" prio=5 tid=24 Waiting
          at java.lang.Object.wait(Native method)
    """.trimIndent()

    @Test
    fun `a freeze is reported with the main thread and the one it waits for, and the server gets all of it`() {
        val text = AnrTrace.read(dump.byteInputStream())!!
        assertEquals(
            """
            main thread: Blocked
              at com.winlator.cmod.contents.ContentsManager.syncContents(ContentsManager.java:120)
              - waiting to lock <0x0f2ab3c1> (a java.lang.Object) held by thread 23
              at com.winlator.cmod.ShortcutsFragment.loadShortcutsList(ShortcutsFragment.java:559)
            thread 23, which holds the lock: Native
              #00 libwinlator.so (read_all+40)
              #01 libc.so
              at com.winlator.cmod.core.FileUtils.read(FileUtils.java:40)
              - locked <0x0f2ab3c1> (a java.lang.Object)

            """.trimIndent(), text
        )
        assertEquals(text, sent("skynet.error", "anr", JSONObject().put("error.stack_trace", text)).getString("error.stack_trace"))
    }

    @Test
    fun `a dump without a held lock ends with the main thread`() {
        val text = AnrTrace.read("\"main\" prio=5 tid=1 Native\n  at a.B.c(B.java:1)\n\n\"x\" prio=5 tid=2 Waiting\n  at d.E.f(E.java:2)\n".byteInputStream())!!
        assertEquals("main thread: Native\n  at a.B.c(B.java:1)\n", text)
        assertNull(AnrTrace.read("nothing here".byteInputStream()))
    }

    @Test
    fun `a Steam failure passes the schema with its step, reason and text`() {
        val event = sent("skynet.error", "steam_connect", JSONObject().put("skynet.error.stage", "steam_connect").put("error.type", "session_ended")
            .put("error.message", "Valve\u2019s server answered 503 and the game\u2019s files wait game=other internet=yes")
            .put("error.stack_trace", "java.lang.IllegalStateException\n  at com.skynetemu.app.Foo.bar(Foo.kt:12)"))
        assertEquals("steam_connect", event.getString("skynet.error.stage"))
        assertEquals("session_ended", event.getString("error.type"))
        assertEquals("Valve\u2019s server answered 503 and the game\u2019s files wait game=other internet=yes", event.getString("error.message"))
        assertTrue(event.getString("error.stack_trace").contains("Foo.kt:12"))
    }

    @Test
    fun `a path goes whole, also with spaces in its folders`() {
        fun scrub(text: String) = Scrub.text(text, 300)
        assertEquals("Cannot link <path>: symlink failed: EACCES", scrub("Cannot link /storage/emulated/0/BeamNG v0.28.2.part01/BeamNG.drive 0.28.2/icudtl.dat: symlink failed: EACCES"))
        assertEquals("Cannot link <path>: no", scrub("Cannot link /data/user/0/x/My Game (3)/snapshot_blob.bin: no"))
        assertEquals("open <path> failed", scrub("open D:\\Games\\My Great Game\\a.exe failed"))
        assertEquals("<path> is not a link (the game made it)", scrub("/data/a/b is not a link (the game made it)"))
        assertEquals("<path> then https://host.com/x", scrub("/data/a/b then https://host.com/x"))
    }
}
