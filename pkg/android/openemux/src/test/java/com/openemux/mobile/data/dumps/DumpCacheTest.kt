package com.openemux.mobile.data.dumps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DumpCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hash = DumpHash(10, "0000ABCD", "FF")
    private val entries = mapOf(
        "/r/a.gb" to DumpEntry("1:10", DumpKind.FILE, "GB", hashes = listOf(hash, DumpHash(26, "00001234", null))),
        "/r/b.cue" to DumpEntry("2:3|1:10|-", DumpKind.DISC, "PS", tracks = listOf(hash, null)),
        "/r/c.m3u" to DumpEntry("3:5", DumpKind.SET, "PS", discs = listOf(listOf(hash), listOf(null))),
        "/r/d.gb" to DumpEntry("4:0", DumpKind.NONE, "GB", filled = true),
    )

    @Test
    fun `entries are saved and read back as they were`() {
        val file = File(tmp.root, "identity/checksums.json")
        val cache = DumpCache(file)
        entries.forEach { (path, entry) -> cache.put(path, entry) }
        cache.save()
        val again = DumpCache(file)
        entries.forEach { (path, entry) -> assertEquals(entry, again.get(path)) }
        assertNull(again.get("/r/none"))
    }

    @Test
    fun `filled, renamed and forgotten entries`() {
        val file = File(tmp.root, "checksums.json")
        val cache = DumpCache(file)
        cache.put("/r/a.gb", entries.getValue("/r/a.gb"))
        cache.markFilled("/r/a.gb")
        cache.markFilled("/r/none.gb")
        assertTrue(cache.get("/r/a.gb")!!.filled)
        cache.repath("/r/a.gb", "/r/b.gb")
        cache.repath("/r/none.gb", "/r/c.gb")
        assertNull(cache.get("/r/a.gb"))
        assertTrue(cache.get("/r/b.gb")!!.filled)
        cache.save()
        cache.forget("/r/b.gb")
        cache.forget("/r/none.gb")
        cache.save()
        assertNull(DumpCache(file).get("/r/b.gb"))
    }

    @Test
    fun `nothing changed, nothing written`() {
        val file = File(tmp.root, "checksums.json")
        DumpCache(file).save()
        assertFalse(file.exists())
    }

    @Test
    fun `a broken file starts over, a broken entry is skipped`() {
        val file = File(tmp.root, "checksums.json").apply { writeText("{not json") }
        assertNull(DumpCache(file).get("/r/a.gb"))
        file.writeText(
            """{"/r/a": {"stamp": 1, "kind": "file"}, "/r/b": {"stamp": "1", "kind": "what"}, "/r/c": {"stamp": "1", "kind": "file"},
               "/r/d": {"stamp": "1", "kind": "disc", "tracks": 3}, "/r/e": {"stamp": "1", "kind": "set"},
               "/r/f": {"stamp": "1", "kind": "set", "discs": [1]}, "/r/g": "text",
               "/r/h": {"stamp": "1", "kind": "file", "hashes": [[1, "AB"], ["x", "AB"], [2, 3], [4, "CD", "EF"]]}}""",
        )
        val cache = DumpCache(file)
        listOf("/r/a", "/r/b", "/r/c", "/r/d", "/r/e", "/r/f", "/r/g").forEach { assertNull(it, cache.get(it)) }
        assertEquals(listOf(DumpHash(1, "AB", null), DumpHash(4, "CD", "EF")), cache.get("/r/h")!!.hashes)
    }

    @Test
    fun `a cache that cannot be written stays dirty`() {
        val blocked = File(tmp.root, "blocked").apply { writeText("a file") }
        val cache = DumpCache(File(blocked, "checksums.json"))
        cache.put("/r/a.gb", entries.getValue("/r/a.gb"))
        cache.save()
        assertFalse(File(blocked, "checksums.json").exists())
    }
}
