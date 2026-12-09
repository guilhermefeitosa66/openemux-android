package com.openemux.mobile.data.dumps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DumpListTest {
    @get:Rule val tmp = TemporaryFolder()

    private val game = DumpFixtures.hashOf(DumpFixtures.filler(1000))
    private val dump = DumpFixtures.Dump(7, "GB", "Test Game (World) (Rev 1)", listOf(game), "World", "En", "Rev 1")

    @Test
    fun `the shipped list is extracted, read and asked`() {
        val list = DumpFixtures.list(tmp.root, listOf(dump))
        assertNull(list.loadedVersion())
        assertEquals("test-1", list.version())
        assertEquals("test-1", list.loadedVersion())
        assertTrue(list.available())
        assertEquals(listOf(7L to game.sha1), list.dumpsWithFile("GB", game.size, game.crc32.lowercase(), 1))
        assertEquals(emptyList<Pair<Long, String?>>(), list.dumpsWithFile("GB", game.size, game.crc32, 2))
        assertEquals(emptyList<Pair<Long, String?>>(), list.dumpsWithFile("GBC", game.size, game.crc32, 1))
        assertEquals(listOf(game), list.filesOf(7))
        assertEquals(Identification(Identification.Status.VERIFIED, "Test Game (World) (Rev 1)", "World", "En", "Rev 1", "no-intro"), list.describe(7))
        assertEquals(Identification(Identification.Status.UNKNOWN), list.describe(8))
        // A failing query answers nothing.
        assertEquals(emptyList<List<String?>>(), list.query("SELECT nothing FROM nowhere"))
    }

    @Test
    fun `an unchanged list is not extracted again, a changed one is`() {
        val db = DumpFixtures.database(File(tmp.root, "src.db"), listOf(dump))
        var shipped = stored(db)
        val target = File(tmp.root, "identity/identity.db")
        assertEquals("test-1", DumpList(target, { shipped.inputStream() }, ::JdbcSql).version())
        val first = target.lastModified()
        target.setLastModified(first - 10_000)
        // Same member: the copy stays (CRC known before the data).
        assertEquals("test-1", DumpList(target, { shipped.inputStream() }, ::JdbcSql).version())
        assertEquals(first - 10_000, target.lastModified())
        // Same member, streamed (CRC only after the data): read through, the copy still stays.
        assertEquals("test-1", DumpList(target, { DumpFixtures.zipped(db).inputStream() }, ::JdbcSql).version())
        assertEquals(first - 10_000, target.lastModified())
        // A newer list.
        shipped = stored(DumpFixtures.database(File(tmp.root, "src2.db"), listOf(dump), version = "test-2"))
        assertEquals("test-2", DumpList(target, { shipped.inputStream() }, ::JdbcSql).version())
    }

    @Test
    fun `no shipped list keeps the copy there is, or none`() {
        val target = File(tmp.root, "identity/identity.db")
        assertEquals("", DumpList(target, { null }, ::JdbcSql).version())
        assertEquals("", DumpList(target, { throw IOException("no asset") }, ::JdbcSql).version())
        DumpFixtures.database(target.apply { parentFile.mkdirs() }, listOf(dump))
        assertEquals("test-1", DumpList(target, { null }, ::JdbcSql).version())
        // A zip without the member: the copy there is.
        val other = DumpFixtures.zipped(target, member = "other.db")
        assertEquals("test-1", DumpList(target, { other.inputStream() }, ::JdbcSql).version())
    }

    @Test
    fun `a list of another format, a broken one or a failed extraction is no list`() {
        val other = DumpFixtures.list(File(tmp.root, "a").apply { mkdirs() }, listOf(dump), format = "2")
        assertEquals("", other.version())
        assertFalse(other.available())
        assertEquals(emptyList<List<String?>>(), other.query("SELECT 1"))
        val junk = DumpFixtures.zipped(File(tmp.root, "junk.db").apply { writeText("not sqlite") })
        assertEquals("", DumpList(File(tmp.root, "b/identity.db"), { junk.inputStream() }, ::JdbcSql).version())
        // The target folder cannot be made: a file stands where it should be.
        val blocked = File(tmp.root, "c").apply { writeText("file") }
        val shipped = stored(DumpFixtures.database(File(tmp.root, "src.db"), listOf(dump)))
        assertEquals("", DumpList(File(blocked, "identity.db"), { shipped.inputStream() }, ::JdbcSql).version())
    }

    @Test
    fun `a failed extraction is tried again on the next use`() {
        val shipped = stored(DumpFixtures.database(File(tmp.root, "src.db"), listOf(dump)))
        val dir = File(tmp.root, "later").apply { writeText("a file where the folder goes") }
        val list = DumpList(File(dir, "identity.db"), { shipped.inputStream() }, ::JdbcSql)
        assertEquals("", list.version())
        assertNull(list.loadedVersion())
        dir.delete()
        assertEquals("test-1", list.version())
    }

    @Test
    fun `a list without a version is unversioned`() {
        val db = DumpFixtures.database(File(tmp.root, "src.db"), listOf(dump), version = "")
        assertEquals("unversioned", DumpList(File(tmp.root, "x/identity.db"), { stored(db).inputStream() }, ::JdbcSql).version())
    }

    @Test
    fun `the list the APK ships opens with the schema this reads`() {
        val asset = File("src/main/dumplist/identity.db.zip")
        assertTrue("the dump list is missing from src/main/dumplist", asset.isFile)
        val list = DumpList(File(tmp.root, "apk/identity.db"), { asset.inputStream() }, ::JdbcSql)
        assertTrue(list.version().isNotEmpty())
        val systems = list.query("SELECT DISTINCT system FROM dumps").mapNotNull { it[0] }.toSet()
        val consoles = com.openemux.mobile.data.Console.entries.map { it.id }.toSet()
        assertTrue("systems the app lacks: ${systems - consoles}", (systems - consoles).isEmpty())
    }

    /** [db] as Python writes it: stored, CRC and size before the data. */
    private fun stored(db: File): ByteArray {
        val bytes = db.readBytes()
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(DumpList.DB_FILENAME).apply {
                method = ZipEntry.STORED; size = bytes.size.toLong(); compressedSize = size; crc = CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}
