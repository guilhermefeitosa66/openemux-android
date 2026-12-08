package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class RomIntakeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun importableIsEveryConsoleExtensionPlusZip() {
        // Plus a Dreamcast .gdi's .raw tracks (issue 1146) and patch files (issue 1175).
        val expected = Console.entries.flatMap { it.extensions }.toSet() + "zip" + "raw" + setOf("ips", "bps", "ups", "xdelta")
        assertEquals(expected, RomIntake.importableExtensions())
        assertTrue("nes" in expected && "cue" in expected && "chd" in expected)
    }

    @Test fun nameFilterLeavesOutGenericExtensions() {
        val path = RomIntake.pathFilterExtensions()
        RomIntake.GENERIC.forEach { assertFalse(it, it in path) }
        assertTrue("gba" in path && "sfc" in path && "cue" in path && "bps" in path)
        assertEquals(RomIntake.importableExtensions() - RomIntake.GENERIC, path)
        // Markdown is a document; the Mega Drive's .md only comes in by MIME type or the in-app import.
        assertFalse("md" in path)
    }

    @Test fun pathPatternsCoverEveryDotDepth() {
        assertEquals(
            listOf(".*\\\\.nes", ".*\\\\..*\\\\.nes", ".*\\\\..*\\\\..*\\\\.nes", ".*\\\\..*\\\\..*\\\\..*\\\\.nes", ".*\\\\..*\\\\..*\\\\..*\\\\..*\\\\.nes"),
            RomIntake.pathPatterns("nes"),
        )
        assertEquals(RomIntake.PATH_DEPTH + 1, RomIntake.pathPatterns("gb").size)
    }

    @Test fun extensionAndImportableIgnoreCase() {
        assertEquals("nes", RomIntake.extensionOf("Super Mario Bros. 3 (USA).NES"))
        assertEquals("", RomIntake.extensionOf("README"))
        assertTrue(RomIntake.isImportable("Game.GBA"))
        assertTrue(RomIntake.isImportable("pack.zip"))
        assertTrue(RomIntake.isImportable("disc.bin"))
        assertFalse(RomIntake.isImportable("report.pdf"))
        assertFalse(RomIntake.isImportable("photo.jpg"))
        assertFalse(RomIntake.isImportable("app.apk"))
        assertFalse(RomIntake.isImportable("noextension"))
    }

    @Test fun placeCopiesANewGame() {
        val dir = File(tmp.root, "roms/GBA")
        assertEquals(RomIntake.Placed.COPIED, RomIntake.place(dir, "game.gba", "abc".byteInputStream()))
        assertEquals("abc", File(dir, "game.gba").readText())
        assertEquals(listOf("game.gba"), dir.list()!!.toList())
    }

    @Test fun placeKeepsAGameAlreadyThere() {
        val dir = tmp.newFolder("GBA")
        File(dir, "game.gba").writeText("old")
        assertEquals(RomIntake.Placed.DUPLICATE, RomIntake.place(dir, "game.gba", "new".byteInputStream()))
        assertEquals("old", File(dir, "game.gba").readText())
        assertEquals(listOf("game.gba"), dir.list()!!.toList())
    }

    @Test fun placeFlattensSlashesInNames() {
        val dir = tmp.newFolder("NES")
        RomIntake.place(dir, "a/b.nes", ByteArrayInputStream(byteArrayOf(1)))
        assertTrue(File(dir, "a_b.nes").isFile)
    }

    @Test fun aBrokenCopyLeavesNothingBehind() {
        val dir = tmp.newFolder("SFC")
        val failing = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 10) 1 else throw IOException("gone")
        }
        val error = runCatching { RomIntake.place(dir, "game.sfc", failing) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test fun aGdiAndACueAreSheetsWithTheirTracks() {
        assertTrue(RomIntake.isSheet("Game.GDI") && RomIntake.isSheet("game.cue"))
        assertFalse(RomIntake.isSheet("game.chd"))
        val gdi = "3\n1 0 4 2352 track01.bin 0\n2 756 0 2352 \"track 02.raw\" 0\n3 45000 4 2352 track03.bin 0\n"
        assertEquals(listOf("track01.bin", "track 02.raw", "track03.bin"), RomIntake.sheetTracks("game.gdi", gdi))
        val cue = "FILE \"Game (Track 1).bin\" BINARY\n  TRACK 01 MODE1/2352\n"
        assertEquals(listOf("Game (Track 1).bin"), RomIntake.sheetTracks("game.cue", cue))
        assertEquals(emptyList<String>(), RomIntake.sheetTracks("game.chd", cue))
    }

    @Test fun tracksFollowTheirSheetOnlyWhereTheConsoleTakesOne() {
        assertTrue(RomIntake.isTrackOf("raw", Console.DC.extensions))
        assertTrue(RomIntake.isTrackOf("bin", Console.DC.extensions))
        assertTrue(RomIntake.isTrackOf("bin", Console.PS.extensions))
        assertFalse(RomIntake.isTrackOf("raw", Console.PS.extensions))
        assertFalse(RomIntake.isTrackOf("bin", Console.GBA.extensions))
    }
}
