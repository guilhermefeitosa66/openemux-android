package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.FileNotFoundException

class CoversTitlesTest {
    @Test
    fun `a console's list is read, blank lines dropped`() {
        val titles = Covers.readTitles(Console.GB) { "Tetris (World)\n\nZelda (USA)\n".byteInputStream() }
        assertEquals(listOf("Tetris (World)", "Zelda (USA)"), titles)
    }

    @Test
    fun `a list the APK lacks is no title, not a crash`() {
        // 1.27.0: Dreamcast and Arcade had no list, and the app closed on every start.
        assertEquals(emptyList<String>(), Covers.readTitles(Console.DC) { throw FileNotFoundException("covers/covers_dc.txt") })
    }
}
