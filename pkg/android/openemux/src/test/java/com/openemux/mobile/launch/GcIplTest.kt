package com.openemux.mobile.launch

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.random.Random

class GcIplTest {
    private lateinit var system: File

    @Before
    fun setUp() {
        system = Files.createTempDirectory("gc-ipl").toFile()
    }

    @After
    fun tearDown() {
        system.deleteRecursively()
    }

    private companion object {
        const val NTSC_1_0 = 0x6DAC1F2AL
        const val PAL_1_2 = 0xAD1B7F16L
        const val MPAL_1_1 = 0x667D0B64L
        const val TRIFORCE = 0xD1883221L
        const val POLY = 0xEDB88320L
    }

    /**
     * [size] bytes whose CRC32 over the first [GcIpl.HASHED_BYTES] is [crc]: random bytes with the four before that
     * point solved for it, so the tests need no real IPL. CRC32 is linear: run the wanted register back through 32
     * shifts and XOR it with the register the prefix leaves.
     */
    private fun dump(crc: Long, size: Int = 64, seed: Int = 1): ByteArray {
        val bytes = Random(seed).nextBytes(size)
        val end = minOf(size, GcIpl.HASHED_BYTES)
        val prefix = CRC32().apply { update(bytes, 0, end - 4) }.value xor 0xFFFFFFFFL
        var x = crc xor 0xFFFFFFFFL
        repeat(32) { x = if (x and 0x80000000L != 0L) (((x xor POLY) shl 1) or 1L) and 0xFFFFFFFFL else (x shl 1) and 0xFFFFFFFFL }
        val tail = x xor prefix
        for (i in 0 until 4) bytes[end - 4 + i] = (tail ushr (8 * i)).toByte()
        return bytes
    }

    private fun import(bytes: ByteArray, name: String = "IPL.bin") = File(system, name).apply { writeBytes(bytes) }

    private fun copy(folder: String) = GcIpl.target(system, folder)

    private fun placed() = GcIpl.FOLDERS.filter { copy(it).isFile }.toSet()

    private fun options(): Pair<String, List<String>> {
        val log = mutableListOf<String>()
        return GcIpl.launchOptions(system, log = { log += it }) to log
    }

    @Test
    fun theForgedDumpsHaveTheirCrc() {
        assertEquals(NTSC_1_0, GcIpl.crc(import(dump(NTSC_1_0))))
        assertEquals(PAL_1_2, GcIpl.crc(import(dump(PAL_1_2, seed = 7))))
    }

    @Test
    fun everyKnownDumpGoesToTheFoldersOfItsRegion() {
        val expected = mapOf(
            0x6DAC1F2AL to setOf("USA", "JAP"),
            0xD5E6FEEAL to setOf("USA", "JAP"),
            0xD235E3F9L to setOf("USA", "JAP"),
            0x86573808L to setOf("USA", "JAP"),
            MPAL_1_1 to setOf("USA"),
            0x4F319F43L to setOf("EUR"),
            PAL_1_2 to setOf("EUR"),
        )
        assertEquals(expected, GcIpl.KNOWN)
        for ((crc, folders) in expected) {
            val bytes = dump(crc)
            import(bytes)
            assertEquals(GcIpl.Sync(crc, folders), GcIpl.sync(system))
            assertEquals(folders, placed())
            for (folder in folders) assertArrayEquals(bytes, copy(folder).readBytes())
        }
    }

    @Test
    fun aPlacedIplTurnsTheSkipOff() {
        import(dump(NTSC_1_0))
        val (lines, log) = options()
        assertEquals("dolphin_skip_gc_bios = \"disabled\"\n", lines)
        assertEquals(listOf("IPL in dolphin-emu/Sys/GC/JAP, USA"), log)
        assertEquals(File(system, "dolphin-emu/Sys/GC/USA/IPL.bin"), copy("USA"))
    }

    @Test
    fun withNoIplNothingIsWrittenAndTheSkipStays() {
        val (lines, log) = options()
        assertEquals("", lines)
        assertEquals(listOf("no IPL imported"), log)
        assertFalse(File(system, "dolphin-emu").exists())
    }

    @Test
    fun anUnknownDumpIsNotUsed() {
        import(dump(TRIFORCE))
        val (lines, log) = options()
        assertEquals("", lines)
        assertEquals(listOf("IPL.bin is not a known dump (CRC32 d1883221), not used"), log)
        assertTrue(placed().isEmpty())
    }

    @Test
    fun aDeletedIplTakesItsCopiesAway() {
        val ipl = import(dump(NTSC_1_0))
        GcIpl.sync(system)
        assertEquals(setOf("USA", "JAP"), placed())
        ipl.delete()
        assertEquals(GcIpl.Sync(null, emptySet()), GcIpl.sync(system))
        assertTrue(placed().isEmpty())
    }

    @Test
    fun aReplacedIplMovesToItsOwnRegion() {
        import(dump(PAL_1_2))
        GcIpl.sync(system)
        assertEquals(setOf("EUR"), placed())
        val ntsc = dump(NTSC_1_0, seed = 3)
        import(ntsc)
        GcIpl.sync(system)
        assertEquals(setOf("USA", "JAP"), placed())
        assertArrayEquals(ntsc, copy("JAP").readBytes())
    }

    @Test
    fun anUnknownDumpTakesOldCopiesAway() {
        import(dump(MPAL_1_1))
        GcIpl.sync(system)
        assertEquals(setOf("USA"), placed())
        import(dump(TRIFORCE))
        GcIpl.sync(system)
        assertTrue(placed().isEmpty())
    }

    @Test
    fun theSameBytesAreNotWrittenAgain() {
        import(dump(PAL_1_2))
        GcIpl.sync(system)
        copy("EUR").setLastModified(1_000_000_000_000L)
        GcIpl.sync(system)
        assertEquals(1_000_000_000_000L, copy("EUR").lastModified())
    }

    @Test
    fun aCopyThatDiffersIsRewritten() {
        val bytes = dump(PAL_1_2)
        import(bytes)
        GcIpl.sync(system)
        // Same length, other bytes.
        copy("EUR").writeBytes(ByteArray(bytes.size))
        GcIpl.sync(system)
        assertArrayEquals(bytes, copy("EUR").readBytes())
        // Another length.
        copy("EUR").writeBytes(byteArrayOf(1))
        GcIpl.sync(system)
        assertArrayEquals(bytes, copy("EUR").readBytes())
        assertFalse(File(copy("EUR").path + ".part").exists())
    }

    @Test
    fun anotherCaseOfTheNameIsFound() {
        import(dump(NTSC_1_0), "ipl.BIN")
        assertEquals(setOf("USA", "JAP"), GcIpl.sync(system).folders)
    }

    @Test
    fun onlyTheFirstTwoMibAreHashed() {
        val bytes = dump(PAL_1_2, size = GcIpl.HASHED_BYTES + 10)
        import(bytes)
        assertEquals(PAL_1_2, GcIpl.crc(File(system, "IPL.bin")))
        assertEquals(setOf("EUR"), GcIpl.sync(system).folders)
        assertArrayEquals(bytes, copy("EUR").readBytes())
    }

    @Test
    fun dolphinsOtherFilesStayWhereTheyAre() {
        val font = File(system, "dolphin-emu/Sys/GC/font_western.bin").apply { parentFile!!.mkdirs(); writeText("font") }
        val other = File(system, "dolphin-emu/Sys/GC/USA/notes.txt").apply { parentFile!!.mkdirs(); writeText("x") }
        // A folder in a region's place is not an IPL: left alone.
        File(system, "dolphin-emu/Sys/GC/EUR/IPL.bin").mkdirs()
        import(dump(TRIFORCE))
        GcIpl.sync(system)
        assertEquals("font", font.readText())
        assertEquals("x", other.readText())
        assertTrue(copy("EUR").isDirectory)
    }

    @Test
    fun aCopyThatCannotBeWrittenLeavesTheLaunchAsBefore() {
        import(dump(PAL_1_2))
        GcIpl.sync(system)
        // A non-empty folder where the copy went: the rename fails.
        copy("EUR").delete()
        File(copy("EUR"), "keep").apply { parentFile!!.mkdirs(); writeText("x") }
        val (lines, log) = options()
        assertEquals("", lines)
        assertEquals(listOf("IPL not placed: could not write ${copy("EUR").path}"), log)
        assertFalse(File(copy("EUR").path + ".part").exists())
    }

    @Test
    fun aCopyThatCannotBeRemovedFailsTheSync() {
        val ipl = import(dump(PAL_1_2))
        GcIpl.sync(system)
        ipl.delete()
        val folder = copy("EUR").parentFile!!
        folder.setWritable(false)
        try {
            val (lines, log) = options()
            assertEquals("", lines)
            assertEquals(listOf("IPL not placed: could not remove ${copy("EUR").path}"), log)
            assertTrue(copy("EUR").isFile)
        } finally {
            folder.setWritable(true)
        }
    }

    @Test
    fun anIplPutThereByHandIsNeverRemoved() {
        val mine = dump(PAL_1_2, seed = 9)
        copy("EUR").apply { parentFile!!.mkdirs(); writeBytes(mine) }
        // Nothing imported: kept, and the skip stays (the app did not place it).
        assertEquals(GcIpl.Sync(null, emptySet()), GcIpl.sync(system))
        assertArrayEquals(mine, copy("EUR").readBytes())
        // Another region imported: kept beside the copies.
        import(dump(NTSC_1_0))
        GcIpl.sync(system)
        assertEquals(setOf("USA", "JAP", "EUR"), placed())
        assertEquals("JAP\nUSA\n", GcIpl.record(system).readText())
        // Its own region imported: not overwritten, and Dolphin boots it.
        import(dump(PAL_1_2))
        assertEquals(setOf("EUR"), GcIpl.sync(system).folders)
        assertArrayEquals(mine, copy("EUR").readBytes())
        assertEquals(setOf("EUR"), placed())
        assertFalse(GcIpl.record(system).exists())
    }

    @Test
    fun theRecordKeepsOnlyRegionFolders() {
        val ipl = import(dump(PAL_1_2))
        GcIpl.record(system).apply { parentFile!!.mkdirs(); writeText("EUR\n../../x\nUSA\n") }
        copy("USA").apply { parentFile!!.mkdirs(); writeText("old copy") }
        GcIpl.sync(system)
        assertEquals("EUR\n", GcIpl.record(system).readText())
        assertEquals(setOf("EUR"), placed())
        ipl.delete()
        GcIpl.sync(system)
        assertTrue(placed().isEmpty())
        assertFalse(GcIpl.record(system).exists())
    }

    @Test
    fun aRefusedReadLeavesTheLaunchAsBefore() {
        val log = mutableListOf<String>()
        assertEquals("", GcIpl.launchOptions(system, { log += it }) { throw SecurityException("denied") })
        assertEquals("", GcIpl.launchOptions(system, { log += it }) { throw SecurityException() })
        assertEquals("", GcIpl.launchOptions(system, { log += it }) { throw java.io.IOException() })
        assertEquals(listOf("IPL not placed: denied", "IPL not placed: SecurityException", "IPL not placed: IOException"), log)
    }

    @Test
    fun theLogIsOptional() {
        assertEquals("", GcIpl.launchOptions(system))
    }
}
