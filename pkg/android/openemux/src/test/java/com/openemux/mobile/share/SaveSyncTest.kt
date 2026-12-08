package com.openemux.mobile.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
}
