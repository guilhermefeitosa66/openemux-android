package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Arcade's names come from the list in the APK (issue 1146); its BIOS sets are not games. */
class ArcadeNamesTest {
    private fun gz(text: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()

    @After fun reset() = ArcadeNames.install { null }

    @Test fun parseReadsTabbedLinesAndSkipsComments() {
        val list = ArcadeNames.parse("# source\n\nsf2\tStreet Fighter II\t1991\tCapcom\nbad\nMSLUG\tMetal Slug\n\tNo set\n")
        assertEquals(setOf("sf2", "mslug"), list.keys)
        assertEquals(ArcadeNames.Entry("Street Fighter II", "1991", "Capcom"), list["sf2"])
        assertEquals(ArcadeNames.Entry("Metal Slug", "", ""), list["mslug"])
    }

    @Test fun titlesComeFromTheListAndOtherConsolesKeepTheFileName() {
        var opened = 0
        ArcadeNames.install { opened++; ByteArrayInputStream(gz("sf2\tStreet Fighter II\t1991\tCapcom\n")) }
        assertEquals("Street Fighter II", romTitle(Console.ARCADE, "SF2.zip"))
        assertEquals("Street Fighter II", ArcadeNames.title("sf2.7z"))
        // Unknown to the list: the zip's own name, cleaned as every other game's.
        assertEquals("mystery", romTitle(Console.ARCADE, "mystery.zip"))
        assertEquals("sf2", romTitle(Console.SFC, "sf2.sfc"))
        assertEquals(1, opened)
    }

    @Test fun biosSetsAreKnownButNotGames() {
        ArcadeNames.install { ByteArrayInputStream(gz("sf2\tStreet Fighter II\n")) }
        assertTrue(ArcadeNames.isBios("NeoGeo.zip"))
        assertTrue(ArcadeNames.isKnown("neogeo.zip") && ArcadeNames.isKnown("sf2.zip"))
        assertFalse(ArcadeNames.isKnown("Super Mario (USA).zip"))
        assertFalse(isGame(Console.ARCADE, "neogeo.zip"))
        assertTrue(isGame(Console.ARCADE, "sf2.zip"))
        // Only Arcade hides them: a file of that name elsewhere is that console's game.
        assertTrue(isGame(Console.MD, "pgm.md"))
    }

    @Test fun anUnreadableListLeavesTheFileNames() {
        assertNull(ArcadeNames.title("sf2.zip"))
        ArcadeNames.install { throw java.io.IOException("gone") }
        assertNull(ArcadeNames.title("sf2.zip"))
        assertEquals("sf2", romTitle(Console.ARCADE, "sf2.zip"))
    }

    @Test fun anArchiveIsAnArcadeSetByItsName() {
        ArcadeNames.install { ByteArrayInputStream(gz("tetris\tTetris (set 1)\n")) }
        assertTrue(isArcadeArchive("anything.7z"))
        assertTrue(isArcadeArchive("Tetris.ZIP"))
        assertFalse(isArcadeArchive("Tetris (World).zip"))
        assertFalse(isArcadeArchive("tetris.gb"))
        // A zip of that name holding a Game Boy game is the Game Boy's; one of chips and generic files is arcade.
        assertTrue(holdsConsoleGame(listOf("gb")))
        assertFalse(holdsConsoleGame(listOf("bin", "rom", "u1", "zip")))
        // A lone generic file a console takes is a dump ("sonic.zip" with "sonic.bin"); a lone chip is not.
        assertTrue(holdsConsoleGame(listOf("bin")))
        assertFalse(holdsConsoleGame(listOf("u1")))
        assertFalse(holdsConsoleGame(listOf("zip")))
    }

    @Test fun theShippedListIsReadableAndKnowsTheClassics() {
        val asset = listOf(File("src/main/assets/arcade/names.tsv.gz"), File("pkg/android/openemux/src/main/assets/arcade/names.tsv.gz")).first { it.isFile }
        val text = GZIPInputStream(asset.inputStream()).bufferedReader().readText()
        assertTrue(text.startsWith("#"))
        val list = ArcadeNames.parse(text)
        assertTrue(list.size > 5000)
        assertTrue("sf2" in list && "mslug" in list)
        assertTrue(asset.length() < 200 * 1024)
    }
}
