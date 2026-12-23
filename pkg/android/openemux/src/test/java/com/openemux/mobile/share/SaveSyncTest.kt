package com.openemux.mobile.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Saves compared by content against the copy both devices last agreed on (issue 1260). */
class SaveSyncTest {
    private val root = Files.createTempDirectory("savesync").toFile()
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)

    @Test
    fun `each case of a received save`() {
        assertEquals(SaveSync.Case.NEW, SaveSync.classify(null, a, null))
        assertEquals(SaveSync.Case.CONFLICT, SaveSync.classify(a, null, a))
        assertEquals(SaveSync.Case.IDENTICAL, SaveSync.classify(a, a, null))
        assertEquals(SaveSync.Case.RECEIVER_UNCHANGED, SaveSync.classify(a, b, a))
        assertEquals(SaveSync.Case.SENDER_UNCHANGED, SaveSync.classify(a, b, b))
        assertEquals(SaveSync.Case.CONFLICT, SaveSync.classify(a, b, c))
        assertEquals(SaveSync.Case.CONFLICT, SaveSync.classify(a, b, null))
    }

    @Test
    fun `a ROM is known by its content, a big one by name and size`() {
        val rom = File(root, "Game.SFC").put("rom")
        assertEquals("sha256:${sha256("rom".toByteArray())}", SaveSync.romIdentity(rom, 3))
        assertEquals("sha256:$a", SaveSync.romIdentity(rom, 3, a))
        assertEquals("name:game:${SaveSync.IDENTITY_HASH_LIMIT + 1}", SaveSync.romIdentity(rom, SaveSync.IDENTITY_HASH_LIMIT + 1))
        assertNull(SaveSync.romIdentity(File(root, "missing"), 3))
        assertEquals("SFC|sha256:$a|.srm", SaveSync.recordKey("SFC", "sha256:$a", ".srm"))
        assertTrue(SaveSync.isSha(a))
        assertFalse(SaveSync.isSha("xyz"))
        assertNull(SaveSync.hashOrNull(File(root, "missing")))
    }

    @Test
    fun `the record keeps what each peer agreed on`() {
        val store = SyncStore(File(root, "share/sync.json")) { 5_000 }
        assertNull(store.base("peer", "k"))
        store.record("peer", mapOf("k" to a))
        store.record("other", mapOf("k" to b))
        store.record(null, mapOf("k" to c))
        store.record("peer", emptyMap())
        assertEquals(a, SyncStore(File(root, "share/sync.json")).base("peer", "k"))
        assertEquals(b, store.base("other", "k"))
        assertNull(store.base(null, "k"))
        assertNull(store.base("peer", null))
        assertNull(store.base("third", "k"))
    }

    @Test
    fun `an unreadable or unwritable record is empty and only logged`() {
        val file = File(root, "share/sync.json").put("{broken")
        val store = SyncStore(file)
        assertNull(store.base("peer", "k"))
        file.writeText("""{"version":1,"saves":{"k":{"peer":{"sha256":"short"}}}}""")
        assertNull(store.base("peer", "k"))
        val blocked = File(root, "blocked").apply { mkdirs() }
        SyncStore(blocked).record("peer", mapOf("k" to a))
        assertTrue(blocked.isDirectory)
    }

    @Test
    fun `play time is whole seconds from 0 to a century`() {
        assertEquals(0L, SaveSync.playSeconds(0))
        assertEquals(5400L, SaveSync.playSeconds(5400))
        assertEquals(SaveSync.MAX_PLAY_SECONDS, SaveSync.playSeconds(SaveSync.MAX_PLAY_SECONDS))
        assertNull(SaveSync.playSeconds(SaveSync.MAX_PLAY_SECONDS + 1))
        assertNull(SaveSync.playSeconds(-1))
        assertNull(SaveSync.playSeconds(1.5))
        assertNull(SaveSync.playSeconds(true))
        assertNull(SaveSync.playSeconds("60"))
        assertNull(SaveSync.playSeconds(null))
        assertEquals("SFC|sha256:$a", SaveSync.playKey("SFC", "sha256:$a"))
    }

    @Test
    fun `play time adds what each side played since the agreed value, once`() {
        val h = 3600L
        // Never agreed, one side's record lost, or the bases differ: the larger, never a sum.
        assertEquals(8 * h, SaveSync.mergePlayTime(5 * h, 8 * h, null, null))
        assertEquals(8 * h, SaveSync.mergePlayTime(8 * h, 5 * h, 5 * h, null))
        assertEquals(8 * h, SaveSync.mergePlayTime(8 * h, 5 * h, null, 5 * h))
        assertEquals(8 * h, SaveSync.mergePlayTime(8 * h, 5 * h, 4 * h, 5 * h))
        // 5 h agreed, then 8 h here and 7 h there: 5 + 3 + 2.
        assertEquals(10 * h, SaveSync.mergePlayTime(8 * h, 7 * h, 5 * h, 5 * h))
        assertEquals(10 * h, SaveSync.mergePlayTime(7 * h, 8 * h, 5 * h, 5 * h))
        // A side whose count went below the agreed value adds nothing.
        assertEquals(6 * h, SaveSync.mergePlayTime(h, 6 * h, 5 * h, 5 * h))
    }

    @Test
    fun `merged play time keeps what was played since on top`() {
        val file = File(root, "playtime/SFC_Game.txt")
        assertEquals(600L, SaveSync.writePlayTime(file, 600, 100))
        assertEquals("600", file.readText())
        // 50 s played after the value was read.
        file.writeText("650")
        assertEquals(1050L, SaveSync.writePlayTime(file, 1000, 600))
        // A count that went down meanwhile adds nothing.
        file.writeText("garbage")
        assertEquals(1000L, SaveSync.writePlayTime(file, 1000, 600))
        assertTrue(File(root, "playtime").listFiles()!!.none { it.name.startsWith(".") })
        val blocked = File(root, "blocked-play.txt").apply { mkdirs() }
        assertThrows(IOException::class.java) { SaveSync.writePlayTime(blocked, 1, 0) }
        assertFalse(File(root, ".blocked-play.txt.tmp").exists())
    }

    @Test
    fun `the record keeps the agreed play time beside the saves, each section kept when the other is written`() {
        val file = File(root, "share/sync.json")
        val store = SyncStore(file) { 7_000 }
        assertNull(store.playBase("peer", "SFC|k"))
        store.record("peer", mapOf("save" to a))
        store.recordPlayTime("peer", mapOf("SFC|k" to 18_000L))
        store.recordPlayTime("other", mapOf("SFC|k" to 60L))
        store.recordPlayTime(null, mapOf("SFC|k" to 1L))
        store.recordPlayTime("peer", emptyMap())
        store.record("peer", mapOf("save2" to b))
        val again = SyncStore(file)
        assertEquals(18_000L, again.playBase("peer", "SFC|k"))
        assertEquals(60L, again.playBase("other", "SFC|k"))
        assertEquals(a, again.base("peer", "save"))
        assertEquals(b, again.base("peer", "save2"))
        assertNull(again.playBase(null, "SFC|k"))
        assertNull(again.playBase("peer", null))
        assertNull(again.playBase("peer", "save"))
        val json = org.json.JSONObject(file.readText())
        assertEquals(7L, json.getJSONObject("play_time").getJSONObject("SFC|k").getJSONObject("peer").getLong("time"))
        // A record written before play time (saves only) reads with none; a bad value is none.
        file.writeText("""{"version":1,"saves":{"s":{"peer":{"sha256":"$a"}}},"play_time":{"k":{"peer":{"seconds":-5}},"x":3}}""")
        assertEquals(a, store.base("peer", "s"))
        assertNull(store.playBase("peer", "k"))
        file.writeText("""{"version":1,"saves":{"s":{"peer":{"sha256":"$a"}}}}""")
        assertNull(store.playBase("peer", "k"))
        store.recordPlayTime("peer", mapOf("k" to 5L))
        assertEquals(a, store.base("peer", "s"))
        assertEquals(5L, store.playBase("peer", "k"))
        file.writeText("[]")
        assertNull(store.playBase("peer", "k"))
        assertNull(store.base("peer", "s"))
    }
}
