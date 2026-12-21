package com.openemux.mobile.data

import com.openemux.mobile.data.BiosImportReport.Imported
import com.openemux.mobile.data.BiosImportReport.Reason
import com.openemux.mobile.data.BiosImportReport.Rejected
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

class BiosImportTest {
    private lateinit var dir: File
    private lateinit var system: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("bios-import").toFile()
        system = File(dir, "system")
    }

    @After
    fun tearDown() {
        dir.setWritable(true)
        system.setWritable(true)
        dir.deleteRecursively()
    }

    private var opens = 0

    private fun source(name: String, bytes: ByteArray = name.toByteArray(), size: Long = bytes.size.toLong()) =
        BiosSource(name, size) { opens++; ByteArrayInputStream(bytes) }

    private fun import(console: Console, vararg sources: BiosSource, max: Long = BIOS_MAX_BYTES, hashCap: Long = BIOS_HASH_CAP) =
        importBiosFiles(console, sources.toList(), system, max, hashCap)

    private fun md5(bytes: ByteArray) = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Nothing but the imported files: no `.part` left behind. */
    private fun onDisk() = system.list().orEmpty().sorted()

    @Test
    fun anExactNameIsImported() {
        val r = import(Console.PS, source("scph5501.bin", byteArrayOf(1, 2, 3)))
        assertEquals(listOf(Imported("scph5501.bin", "scph5501.bin", byContent = false, replaced = false)), r.imported)
        assertTrue(r.rejected.isEmpty())
        assertArrayEquals(byteArrayOf(1, 2, 3), File(system, "scph5501.bin").readBytes())
        assertEquals(listOf("scph5501.bin"), onDisk())
    }

    @Test
    fun anotherCaseIsSavedUnderTheCatalogSpelling() {
        val ps = import(Console.PS, source("SCPH1001.BIN"))
        assertEquals("scph1001.bin", ps.imported.single().savedAs)
        val atari = import(Console.A5200, source("ataribas.rom"))
        assertEquals("ATARIBAS.ROM", atari.imported.single().savedAs)
        assertEquals(listOf("ATARIBAS.ROM", "scph1001.bin"), onDisk())
    }

    @Test
    fun everyAlternativeOfAnEntryCounts() {
        val r = import(Console.MCD, source("bios_CD_U.bin"), source("bios_CD_E.bin"), source("bios_CD_J.bin"))
        assertEquals(3, r.imported.size)
        assertTrue(r.allImported)
    }

    @Test
    fun aNameOfAnotherConsoleOrOfNoneIsRejected() {
        val r = import(Console.PS, source("bios_CD_U.bin"), source("psx bios (copy).bin"))
        assertEquals(
            listOf(Rejected("bios_CD_U.bin", Reason.WRONG_NAME), Rejected("psx bios (copy).bin", Reason.WRONG_NAME)),
            r.rejected,
        )
        assertTrue(r.noneImported)
        assertEquals(0, opens)
        assertEquals(emptyList<String>(), onDisk())
    }

    @Test
    fun gbaIsRecognizedByNameOrByItsKnownHash() {
        // No real BIOS bytes here: the catalog's hash is swapped for the hash of these.
        val known = byteArrayOf(4, 2, 4, 2)
        val hashes = mapOf(md5(known) to "gba_bios.bin")
        val byName = import(Console.GBA, source("gba_bios.bin", byteArrayOf(9, 9)))
        assertEquals(Imported("gba_bios.bin", "gba_bios.bin", byContent = false, replaced = false), byName.imported.single())

        val byContent = importBiosFiles(Console.GBA, listOf(source("GBA BIOS.bin", known)), system, hashes = hashes)
        assertEquals(Imported("GBA BIOS.bin", "gba_bios.bin", byContent = true, replaced = true), byContent.imported.single())
        assertArrayEquals(known, File(system, "gba_bios.bin").readBytes())

        val unknown = importBiosFiles(Console.GBA, listOf(source("other.bin", byteArrayOf(7))), system, hashes = hashes)
        assertEquals(Rejected("other.bin", Reason.WRONG_NAME), unknown.rejected.single())
    }

    @Test
    fun aFileRecognizedByContentIsReadOnce() {
        // What is hashed is what is saved: no second read that could hand back other bytes.
        val known = byteArrayOf(4, 2, 4, 2)
        opens = 0
        val r = importBiosFiles(Console.GBA, listOf(source("GBA BIOS.bin", known)), system, hashes = mapOf(md5(known) to "gba_bios.bin"))
        assertTrue(r.imported.single().byContent)
        assertEquals(1, opens)
        assertEquals(listOf("gba_bios.bin"), onDisk())
    }

    @Test
    fun aFileTooLargeToHashIsNotHashed() {
        opens = 0
        val r = import(Console.GBA, source("big.bin", ByteArray(10)), hashCap = 4)
        assertEquals(Reason.WRONG_NAME, r.rejected.single().reason)
        assertEquals(0, opens)
    }

    @Test
    fun aStreamPastTheHashCapIsNotTheKnownFile() {
        // The provider said nothing about the size: the stream itself runs past the cap.
        val r = import(Console.GBA, source("big.bin", ByteArray(10), size = -1), hashCap = 4)
        assertEquals(Reason.WRONG_NAME, r.rejected.single().reason)
    }

    @Test
    fun hashingNeedsAStream() {
        val r = importBiosFiles(Console.GBA, listOf(BiosSource("other.bin", 4) { null }), system)
        assertEquals(Reason.IO, r.rejected.single().reason)
    }

    @Test
    fun aConsoleWithoutHashesNeverReadsAWrongName() {
        opens = 0
        import(Console.LYNX, source("random.bin"), source("5200.rom"))
        assertEquals(0, opens)
    }

    @Test
    fun replacingSaysSoOnlyWhenTheBytesDiffer() {
        File(system.apply { mkdirs() }, "lynxboot.img").writeBytes(byteArrayOf(1))
        val other = import(Console.LYNX, source("lynxboot.img", byteArrayOf(2)))
        assertTrue(other.imported.single().replaced)
        val sameSizeOtherBytes = import(Console.LYNX, source("lynxboot.img", byteArrayOf(3)))
        assertTrue(sameSizeOtherBytes.imported.single().replaced)
        val same = import(Console.LYNX, source("lynxboot.img", byteArrayOf(3)))
        assertFalse(same.imported.single().replaced)
        assertArrayEquals(byteArrayOf(3), File(system, "lynxboot.img").readBytes())
    }

    @Test
    fun aKnownSizeAboveTheCapIsRejectedWithoutOpening() {
        opens = 0
        val r = import(Console.NDS, source("dsi_nand.bin", ByteArray(8)), max = 4)
        assertEquals(Rejected("dsi_nand.bin", Reason.TOO_LARGE), r.rejected.single())
        assertEquals(0, opens)
    }

    @Test
    fun anUnknownSizeIsCappedWhileCopying() {
        val r = import(Console.NDS, source("dsi_nand.bin", ByteArray(8), size = -1), max = 4)
        assertEquals(Reason.TOO_LARGE, r.rejected.single().reason)
        assertEquals(emptyList<String>(), onDisk())
    }

    @Test
    fun aFailingFileOnlyFailsItself() {
        val failing = object : InputStream() {
            var sent = false
            override fun read(): Int = throw IOException("gone")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent) throw IOException("gone")
                sent = true
                b[off] = 1
                return 1
            }
        }
        val r = importBiosFiles(
            Console.INTV,
            listOf(
                BiosSource("exec.bin", -1) { null },
                BiosSource("grom.bin", -1) { failing },
                BiosSource("exec.bin", -1) { throw SecurityException("revoked") },
                source("exec.bin"),
            ),
            system,
        )
        assertEquals(listOf(Reason.IO, Reason.IO, Reason.IO), r.rejected.map { it.reason })
        assertEquals(listOf("exec.bin"), r.imported.map { it.savedAs })
        assertEquals(listOf("exec.bin"), onDisk())
        assertEquals(4, r.total)
        assertFalse(r.allImported)
        assertFalse(r.noneImported)
    }

    @Test
    fun anUnwritableSystemFolderIsAnIoFailure() {
        system.mkdirs()
        system.setWritable(false)
        val r = import(Console.LYNX, source("lynxboot.img"))
        assertEquals(Reason.IO, r.rejected.single().reason)
    }

    @Test
    fun anEmptyFolderInTheWayIsReplaced() {
        // rename(2) will not put a file over a directory: the import clears it and renames again.
        File(system, "lynxboot.img").mkdirs()
        val r = import(Console.LYNX, source("lynxboot.img", byteArrayOf(5)))
        assertTrue(r.imported.single().replaced)
        assertArrayEquals(byteArrayOf(5), File(system, "lynxboot.img").readBytes())
    }

    @Test
    fun aFolderThatCannotBeClearedIsAnIoFailure() {
        File(system, "lynxboot.img/keep").mkdirs()
        val r = import(Console.LYNX, source("lynxboot.img", byteArrayOf(5)))
        assertEquals(Reason.IO, r.rejected.single().reason)
        assertEquals(listOf("lynxboot.img"), onDisk())
    }

    @Test
    fun twoFilesForTheSameTargetReplaceInPickOrder() {
        val r = import(Console.PS, source("scph5501.bin", byteArrayOf(1)), source("SCPH5501.BIN", byteArrayOf(2)))
        assertEquals(listOf(false, true), r.imported.map { it.replaced })
        assertArrayEquals(byteArrayOf(2), File(system, "scph5501.bin").readBytes())
    }

    @Test
    fun theReportHelpers() {
        val none = BiosImportReport(Console.PS, emptyList(), emptyList())
        assertEquals(0, none.total)
        assertFalse(none.allImported)
        assertTrue(none.noneImported)
    }

    @Test
    fun namesAndHashesCoverTheCatalog() {
        for (console in Console.entries) {
            val defs = KNOWN_BIOS.filter { it.console == console }
            val names = biosNamesFor(console)
            assertEquals(defs.flatMap { it.files }.toSet(), names.values.toSet())
            assertTrue(names.keys.all { it == it.lowercase() })
            assertEquals(defs.flatMap { it.md5 }.toSet(), biosHashesFor(console).keys)
        }
        assertEquals(mapOf("a860e8c0b6d573d191e4ec7db1b1e4f6" to "gba_bios.bin"), biosHashesFor(Console.GBA))
    }

    @Test
    fun aDreamcastBiosGoesInItsFolderAndIsFoundThere() {
        val r = import(Console.DC, source("DC_BOOT.BIN", byteArrayOf(4, 5)))
        assertEquals(listOf(Imported("DC_BOOT.BIN", "dc/dc_boot.bin", byContent = false, replaced = false)), r.imported)
        assertArrayEquals(byteArrayOf(4, 5), File(system, "dc/dc_boot.bin").readBytes())
        assertEquals(listOf("dc/dc_boot.bin"), biosFilesIn(system, Console.DC).map { it.first })
        // The same name at the top of the system folder is not the one Flycast reads.
        File(system, "dc/dc_boot.bin").delete()
        File(system, "dc_boot.bin").writeBytes(byteArrayOf(1))
        assertTrue(biosFilesIn(system, Console.DC).isEmpty())
        assertEquals("dc_boot.bin", KNOWN_BIOS.single { it.console == Console.DC }.files.single().substringAfterLast('/'))
    }

    // --- A folder that takes any name (the PS2, issue 1414) ---

    /**
     * A placeholder with only what pcsx2 looks for: a 16-byte ROM directory entry named RESET, after [lead] bytes of
     * filler. [tag] tells two of them apart. No byte of a real BIOS.
     */
    private fun ps2Stub(tag: Int = 0, lead: Int = 32) =
        ByteArray(lead + 32).also { it[0] = tag.toByte(); "RESET".toByteArray().copyInto(it, lead) }

    @Test
    fun aPs2BiosIsKeptUnderItsOwnNameInItsFolder() {
        val bios = ps2Stub(4)
        val r = import(Console.PS2, source("My Console (USA).bin", bios))
        assertEquals(listOf(Imported("My Console (USA).bin", "pcsx2/bios/My Console (USA).bin", byContent = false, replaced = false)), r.imported)
        assertTrue(r.rejected.isEmpty())
        assertArrayEquals(bios, File(system, "pcsx2/bios/My Console (USA).bin").readBytes())
        assertEquals(listOf("My Console (USA).bin"), File(system, "pcsx2/bios").list()!!.toList())
        assertEquals(PS2_BIOS_FOLDER, biosFolderFor(Console.PS2))
        assertEquals(null, biosFolderFor(Console.PS))
        assertTrue(biosNamesFor(Console.PS2).isEmpty())
    }

    @Test
    fun thePs2EntryNamesItsRegionalDumpsWithoutMatchingOnThem() {
        val def = KNOWN_BIOS.single { it.console == Console.PS2 }
        assertEquals(PS2_BIOS_NAMES, def.names)
        assertEquals(listOf("ps2-0230a-20080220.bin", "ps2-0230e-20080220.bin", "ps2-0230j-20080220.bin", "ps2-0230h-20080220.bin"), def.names)
        // Shown only: what counts and what Share nearby carries still go by the folder's contents.
        assertTrue(def.files.isEmpty())
        assertTrue(biosNamesFor(Console.PS2).isEmpty())
        File(system, "pcsx2/bios").mkdirs()
        File(system, "pcsx2/bios/ps2-0230a-20080220.bin").writeBytes(ByteArray(64))
        assertFalse(def.presentIn(system))
        assertTrue(biosFilesIn(system, Console.PS2).isEmpty())
        // Every other entry shows its own files, folders dropped.
        assertEquals(listOf("dc_boot.bin"), KNOWN_BIOS.single { it.console == Console.DC }.names)
        assertEquals(listOf("bios_CD_U.bin", "bios_CD_E.bin", "bios_CD_J.bin"), KNOWN_BIOS.first { it.console == Console.MCD }.names)
        // A folder entry with no names shows none.
        assertTrue(BiosDef(Console.PS2, emptyList(), true, folder = PS2_BIOS_FOLDER).names.isEmpty())
    }

    @Test
    fun aPs2BiosTakesItsPathsLastSegmentAndReplacesOnlyADifferentFile() {
        import(Console.PS2, source("dumps/one.bin", ps2Stub(1)))
        val same = import(Console.PS2, source("one.bin", ps2Stub(1)))
        assertEquals(false, same.imported.single().replaced)
        val other = import(Console.PS2, source("one.bin", ps2Stub(2)))
        assertEquals(true, other.imported.single().replaced)
        assertArrayEquals(ps2Stub(2), File(system, "pcsx2/bios/one.bin").readBytes())
        val longer = import(Console.PS2, source("one.bin", ps2Stub(2) + byteArrayOf(3)))
        assertEquals(true, longer.imported.single().replaced)
    }

    @Test
    fun aPs2BiosWithNoRealNameOrTooLargeIsRefused() {
        val r = import(
            Console.PS2,
            source(".hidden.bin"), source("  "), source("--.."),
            source("big.bin", ByteArray(1), size = BIOS_FOLDER_MAX_BYTES + 1),
        )
        assertEquals(
            listOf(Reason.WRONG_NAME, Reason.WRONG_NAME, Reason.WRONG_NAME, Reason.TOO_LARGE),
            r.rejected.map { it.reason },
        )
        assertTrue(File(system, "pcsx2/bios").list().orEmpty().isEmpty())
    }

    @Test
    fun aPs2BiosLargerThanItSaidIsRefusedAndLeavesNothing() {
        val r = import(Console.PS2, source("lies.bin", ByteArray((BIOS_FOLDER_MAX_BYTES + 1).toInt()), size = 10))
        assertEquals(listOf(Rejected("lies.bin", Reason.TOO_LARGE)), r.rejected)
        assertEquals(emptyList<String>(), File(system, "pcsx2/bios").list()!!.toList())
    }

    @Test
    fun aPs2BiosThatCannotBeReadOrPlacedIsAnIoError() {
        val unreadable = BiosSource("a.bin", 3) { null }
        File(system, "pcsx2/bios/b.bin").mkdirs()
        val r = import(Console.PS2, unreadable, source("b.bin", ps2Stub()))
        assertEquals(listOf(Rejected("a.bin", Reason.IO), Rejected("b.bin", Reason.IO)), r.rejected)
    }

    @Test
    fun aFileWithNoRomDirectoryIsNotTakenForAPs2Bios() {
        // A zip of a BIOS, a text file, the RESET entry off its 16-byte step, or past where pcsx2 stops looking.
        val zip = byteArrayOf(0x50, 0x4b, 3, 4) + ByteArray(60)
        val offStep = ps2Stub(lead = 33)
        val r = import(
            Console.PS2,
            source("PS2 BIOS.zip", zip), source("readme.txt"), source("odd.bin", offStep), source("empty.bin", ByteArray(0)),
        )
        assertEquals(List(4) { Reason.NOT_BIOS }, r.rejected.map { it.reason })
        assertEquals(emptyList<String>(), File(system, "pcsx2/bios").list()!!.toList())
        assertTrue(looksLikePs2Bios(ByteArrayInputStream(ps2Stub(lead = 0))))
        assertFalse(looksLikePs2Bios(ByteArrayInputStream(ByteArray(8 * 1024 * 1024) + ps2Stub(lead = 0))))
        // Another console's file is not looked into.
        assertTrue(folderBiosLooksRight(Console.PS, File(system, "missing")))
        assertFalse(looksLikePs2Bios(File(system, "missing")))
    }

    @Test
    fun aPs2BiosFolderCountsOnlyARealLookingBios() {
        val def = KNOWN_BIOS.single { it.console == Console.PS2 }
        val folder = File(system, "pcsx2/bios").apply { mkdirs() }
        File(folder, "PS2 BIOS.zip").writeBytes(byteArrayOf(0x50, 0x4b, 3, 4))
        assertFalse(def.presentIn(system))
        File(folder, "mine.bin").writeBytes(ps2Stub(lead = 0x2700))
        assertTrue(def.presentIn(system))
    }
}
