package com.openemux.mobile.data.dumps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class IdentifierTest {
    @get:Rule val tmp = TemporaryFolder()

    private val nesBody = DumpFixtures.filler(40_000, seed = 2)
    private val gbBody = DumpFixtures.filler(32_768, seed = 3)
    private val track1 = DumpFixtures.filler(9_000, seed = 4)
    private val track2 = DumpFixtures.filler(5_000, seed = 5)
    private val disc2 = DumpFixtures.filler(7_000, seed = 6)
    private val iso = DumpFixtures.filler(8_000, seed = 7)
    private lateinit var roms: File
    private lateinit var identifier: Identifier

    private val dumps = listOf(
        DumpFixtures.Dump(1, "FC", "Test Quest (USA) (Rev 1)", listOf(DumpFixtures.hashOf(nesBody)), "USA", "En", "Rev 1"),
        DumpFixtures.Dump(2, "GB", "Test Blocks (World)", listOf(DumpFixtures.hashOf(gbBody)), "World"),
        DumpFixtures.Dump(3, "PS", "Test Disc (Europe) (Disc 1)", listOf(DumpFixtures.hashOf(track1), DumpFixtures.hashOf(track2)), "Europe", source = "redump"),
        DumpFixtures.Dump(4, "PS", "Test Disc (Europe) (Disc 2)", listOf(DumpFixtures.hashOf(disc2)), "Europe", source = "redump"),
        DumpFixtures.Dump(5, "PSP", "Test Portable (Japan)", listOf(DumpFixtures.hashOf(iso)), "Japan", source = "redump"),
        // Same first track, a different second: never mistaken for dump 3.
        DumpFixtures.Dump(6, "PS", "Test Disc (Europe) (Alt)", listOf(DumpFixtures.hashOf(track1), DumpFixtures.hashOf(disc2)), source = "redump"),
    )

    @Before
    fun setUp() {
        roms = tmp.newFolder("roms")
        identifier = Identifier(DumpFixtures.list(tmp.newFolder("app"), dumps), DumpCache(File(tmp.root, "checksums.json")))
    }

    private fun rom(name: String, bytes: ByteArray) = File(roms, name).apply { writeBytes(bytes) }
    private fun sheet(name: String, text: String) = File(roms, name).apply { writeText(text) }
    private val nesHeader = byteArrayOf(0x4E, 0x45, 0x53, 0x1A) + ByteArray(12)

    @Test
    fun `a headered NES dump is verified with its name, region and revision`() {
        val answer = identifier.identify(rom("Quest.nes", nesHeader + nesBody), "FC", setOf("nes"))!!
        assertEquals(Identification(Identification.Status.VERIFIED, "Test Quest (USA) (Rev 1)", "USA", "En", "Rev 1", "no-intro"), answer)
        assertEquals(mapOf("region" to "USA", "languages" to "En", "version" to "Rev 1"), answer.metadataFields())
    }

    @Test
    fun `an unknown file is not recognized, and gives no metadata`() {
        val answer = identifier.identify(rom("Hack.gb", DumpFixtures.filler(32_768, seed = 99)), "GB", setOf("gb"))!!
        assertEquals(Identification.Status.UNKNOWN, answer.status)
        assertEquals(emptyMap<String, String>(), answer.metadataFields())
    }

    @Test
    fun `a dump of another console or with another SHA-1 is not that dump`() {
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(rom("Blocks.gbc", gbBody), "GBC", setOf("gbc"))!!.status)
        val list = DumpFixtures.list(tmp.newFolder("other"), listOf(DumpFixtures.Dump(9, "GB", "X", listOf(DumpFixtures.hashOf(gbBody).copy(sha1 = "00")))))
        val other = Identifier(list, DumpCache(File(tmp.root, "other.json")))
        assertEquals(Identification.Status.UNKNOWN, other.identify(rom("Blocks.gb", gbBody), "GB", setOf("gb"))!!.status)
    }

    @Test
    fun `arcade is not identified, compressed images and a missing list are not checked`() {
        assertNull(identifier.identify(rom("sf.zip", ByteArray(4)), "ARCADE", setOf("zip")))
        assertNull(identifier.identify(rom("sf.zip", ByteArray(4)), "", setOf("zip")))
        assertEquals(Identification.Status.NOT_CHECKED, identifier.identify(rom("Disc.chd", ByteArray(4)), "PS", setOf("chd"))!!.status)
        assertFalse(identifier.needsReading(File(roms, "Disc.chd"), "PS"))
        val none = Identifier(DumpList(File(tmp.root, "none/identity.db"), { null }, ::JdbcSql), DumpCache(File(tmp.root, "none.json")))
        assertFalse(none.available())
        assertEquals(Identification.Status.NOT_CHECKED, none.identify(rom("Blocks.gb", gbBody), "GB", setOf("gb"))!!.status)
        assertEquals(Identification.Status.NOT_CHECKED, none.knownAnswer(File(roms, "Blocks.gb"), "GB")!!.status)
    }

    @Test
    fun `a file that is gone is pending, and a file read as nothing is not checked`() {
        assertEquals(Identification.Status.PENDING, identifier.identify(File(roms, "gone.gb"), "GB", setOf("gb"))!!.status)
        val zip = File(roms, "empty.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("a.txt")); z.closeEntry() }
        assertEquals(Identification.Status.NOT_CHECKED, identifier.identify(zip, "GB", setOf("gb"))!!.status)
    }

    @Test
    fun `a cue disc is verified track by track, a missing or extra track is not`() {
        rom("t1.bin", track1); rom("t2.bin", track2); rom("t3.bin", disc2)
        val good = sheet("Disc.cue", "FILE \"t1.bin\" BINARY\nFILE \"t2.bin\" BINARY\n")
        assertEquals("Test Disc (Europe) (Disc 1)", identifier.identify(good, "PS", setOf("cue"))!!.name)
        val missing = sheet("Missing.cue", "FILE \"t1.bin\" BINARY\nFILE \"gone.bin\" BINARY\n")
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(missing, "PS", setOf("cue"))!!.status)
        val wrong = sheet("Wrong.cue", "FILE \"t1.bin\" BINARY\nFILE \"t1.bin\" BINARY\n")
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(wrong, "PS", setOf("cue"))!!.status)
        val alt = sheet("Alt.cue", "FILE \"t1.bin\" BINARY\nFILE \"t3.bin\" BINARY\n")
        assertEquals("Test Disc (Europe) (Alt)", identifier.identify(alt, "PS", setOf("cue"))!!.name)
        val empty = sheet("Empty.cue", "REM nothing\n")
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(empty, "PS", setOf("cue"))!!.status)
    }

    @Test
    fun `an m3u is verified when every disc is, by sheet or by image`() {
        rom("t1.bin", track1); rom("t2.bin", track2); rom("d2.bin", disc2)
        sheet("Disc 1.cue", "FILE \"t1.bin\" BINARY\nFILE \"t2.bin\" BINARY\n")
        val set = sheet("Set.m3u", "Disc 1.cue\nd2.bin\n")
        assertEquals("Test Disc (Europe) (Disc 1)", identifier.identify(set, "PS", setOf("m3u"))!!.name)
        rom("bad.bin", DumpFixtures.filler(7_000, seed = 50))
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(sheet("Bad.m3u", "Disc 1.cue\nbad.bin\n"), "PS", setOf("m3u"))!!.status)
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(sheet("Empty.m3u", "# none\n"), "PS", setOf("m3u"))!!.status)
        rom("d.chd", ByteArray(3))
        assertEquals(Identification.Status.NOT_CHECKED, identifier.identify(sheet("Chd.m3u", "d.chd\n"), "PS", setOf("m3u"))!!.status)
        assertEquals(Identification.Status.NOT_CHECKED, identifier.identify(sheet("Gone.m3u", "gone.cue\n"), "PS", setOf("m3u"))!!.status)
    }

    @Test
    fun `a disc image is matched as a one-track dump`() {
        assertEquals("Test Portable (Japan)", identifier.identify(rom("Portable.iso", iso), "PSP", setOf("iso"))!!.name)
    }

    @Test
    fun `an unchanged file is never read again, a changed one is`() {
        val file = rom("Blocks.gb", gbBody)
        assertTrue(identifier.needsReading(file, "GB"))
        assertEquals(Identification.Status.VERIFIED, identifier.identify(file, "GB", setOf("gb"))!!.status)
        assertFalse(identifier.needsReading(file, "GB"))
        val time = file.lastModified()
        // Same size and time, other bytes: the cached checksums stand, nothing is read.
        file.writeBytes(DumpFixtures.filler(32_768, seed = 77))
        file.setLastModified(time)
        assertFalse(identifier.needsReading(file, "GB"))
        assertEquals(Identification.Status.VERIFIED, identifier.identify(file, "GB", setOf("gb"))!!.status)
        // A new time: read again.
        file.setLastModified(time - 60_000)
        assertTrue(identifier.needsReading(file, "GB"))
        assertEquals(Identification.Status.UNKNOWN, identifier.identify(file, "GB", setOf("gb"))!!.status)
        assertFalse(identifier.needsReading(File(roms, "gone.gb"), "GB"))
        assertFalse(identifier.needsReading(file, "ARCADE"))
    }

    @Test
    fun `without reading, or over the limit, a missing entry stays pending`() {
        val file = rom("Blocks.gb", gbBody)
        assertEquals(Identification.Status.PENDING, identifier.identify(file, "GB", setOf("gb"), read = false)!!.status)
        assertEquals(Identification.Status.PENDING, identifier.identify(file, "GB", setOf("gb"), readLimit = 100)!!.status)
        rom("t1.bin", track1)
        assertEquals(0L, Identifier.readSize(File(roms, "gone.bin")))
        assertEquals(track1.size.toLong(), Identifier.readSize(sheet("One.cue", "FILE \"t1.bin\" BINARY\nFILE \"x.bin\" BINARY\n")))
        assertEquals(Identification.Status.VERIFIED, identifier.identify(file, "GB", setOf("gb"), readLimit = 1_000_000)!!.status)
    }

    @Test
    fun `answers are known only once matched, and follow a rename or a deletion`() {
        val file = rom("Blocks.gb", gbBody)
        assertNull(identifier.knownAnswer(file, "GB"))
        identifier.list.version()
        assertNull(identifier.knownAnswer(file, "GB"))
        assertNull(identifier.knownAnswer(file, "ARCADE"))
        identifier.identify(file, "GB", setOf("gb"))
        assertEquals(Identification.Status.VERIFIED, identifier.knownAnswer(file, "GB")!!.status)
        assertEquals(Identification.Status.NOT_CHECKED, identifier.knownAnswer(File(roms, "x.rvz"), "GC")!!.status)
        val renamed = File(roms, "Renamed.gb")
        file.renameTo(renamed)
        identifier.repath(file, renamed)
        identifier.repath(File(roms, "never.gb"), File(roms, "still-never.gb"))
        assertEquals(Identification.Status.VERIFIED, identifier.knownAnswer(renamed, "GB")!!.status)
        assertFalse(identifier.needsReading(renamed, "GB"))
        identifier.markFilled(renamed)
        assertTrue(identifier.isFilled(renamed))
        // Read again after a change, it stays filled: a field the player emptied is not filled twice.
        renamed.setLastModified(renamed.lastModified() - 60_000)
        identifier.identify(renamed, "GB", setOf("gb"))
        assertTrue(identifier.isFilled(renamed))
        identifier.forget(renamed)
        assertNull(identifier.knownAnswer(renamed, "GB"))
        assertFalse(identifier.isFilled(renamed))
    }

    @Test
    fun `a sheet's stamp follows its tracks`() {
        val track = rom("t1.bin", track1)
        val cue = sheet("Disc.cue", "FILE \"t1.bin\" BINARY\nFILE \"gone.bin\" BINARY\n")
        val before = Identifier.stamp(cue)!!
        assertTrue(before.endsWith("|-"))
        track.setLastModified(track.lastModified() - 60_000)
        assertFalse(before == Identifier.stamp(cue))
        assertNull(Identifier.stamp(File(roms, "none.cue")))
    }
}
