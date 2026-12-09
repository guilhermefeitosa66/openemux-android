package com.openemux.mobile.data.dumps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiscSheetsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, text: String = "x") = File(tmp.root, name).apply { writeText(text) }

    @Test
    fun `a cue names its tracks, quoted or bare`() {
        val cue = file("Game.cue", "FILE \"Game (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\nfile track2.bin BINARY\n")
        assertEquals(listOf("Game (Track 1).bin", "track2.bin"), DiscSheets.references(cue))
        file("track2.bin")
        assertEquals(listOf(null, File(tmp.root, "track2.bin")), DiscSheets.listed(cue))
    }

    @Test
    fun `a gdi names the fifth field of each full track line`() {
        val gdi = file("Disc.gdi", "3\n1 0 4 2352 track01.bin 0\n2 600 0 2352 \"track 02.raw\" 0\nbroken line\n")
        assertEquals(listOf("track01.bin", "track 02.raw"), DiscSheets.references(gdi))
    }

    @Test
    fun `an m3u lists its discs, comments and blanks left out`() {
        val m3u = file("Set.m3u", "#EXTM3U\nDisc 1.cue\n\n  Disc 2.cue  \n")
        assertEquals(listOf("Disc 1.cue", "Disc 2.cue"), DiscSheets.references(m3u))
    }

    @Test
    fun `anything else is no sheet, and an unreadable one names nothing`() {
        assertTrue(DiscSheets.isSheet(File("a.GDI")))
        assertFalse(DiscSheets.isSheet(File("a.bin")))
        assertNull(DiscSheets.references(file("a.bin")))
        assertNull(DiscSheets.references(File(tmp.root, "missing.cue")))
        assertEquals(emptyList<File?>(), DiscSheets.listed(File(tmp.root, "missing.cue")))
        assertEquals(emptyList<File?>(), DiscSheets.listed(File("orphan.cue")))
    }
}
