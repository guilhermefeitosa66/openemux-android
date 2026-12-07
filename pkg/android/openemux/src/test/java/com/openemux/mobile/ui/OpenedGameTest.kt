package com.openemux.mobile.ui

import com.openemux.mobile.data.ImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A ROM opened from a file manager opens its Game details (issue 1146). */
class OpenedGameTest {
    @Test fun oneListedGameIsOpened() {
        assertEquals("GBA/Golden Sun.gba", openedGame(ImportResult(1, 0, games = listOf("GBA/Golden Sun.gba")), setOf("GBA/Golden Sun.gba")))
    }

    @Test fun severalGamesOrAnUnlistedOneOpenTheLibrary() {
        assertNull(openedGame(ImportResult(2, 0, games = listOf("GBA/a.gba", "GBA/b.gba")), setOf("GBA/a.gba", "GBA/b.gba")))
        // An arcade BIOS set is placed but never listed.
        assertNull(openedGame(ImportResult(1, 0, games = listOf("ARCADE/neogeo.zip")), emptySet()))
        assertNull(openedGame(ImportResult(0, 1), emptySet()))
    }
}
