package com.openemux.mobile.ui

import com.openemux.mobile.data.Cheat
import com.openemux.mobile.data.Cheats
import com.openemux.mobile.data.DbEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The codes screen's rules (issue 1261): the search, what is already added, and adding a code. */
class CheatCodesViewTest {
    private val group = DbEntry("Player", "", heading = true, fits = false)
    private val lives = DbEntry("Infinite Lives", "7E0DBE63", heading = false, fits = true)
    private val bombs = DbEntry("Start with 9 bombs", "DD6E-1F07+3C6E-1F07", heading = false, fits = true)
    private val long = DbEntry("Moon jump", "x".repeat(2000), heading = false, fits = false)
    private val all = listOf(group, lives, bombs, long)

    @Test
    fun noWordsShowsEverythingAndASearchHidesTheHeadings() {
        assertEquals(all, CheatCodesView.visible(all, "  "))
        assertEquals(listOf(lives), CheatCodesView.visible(all, "INFINITE  lives"))
        assertEquals(emptyList<DbEntry>(), CheatCodesView.visible(all, "player"))
    }

    @Test
    fun aCodeIsAddedOnceSwitchedOn() {
        val (list, left) = CheatCodesView.add(emptyList(), bombs)
        assertEquals(listOf(Cheat("Start with 9 bombs", listOf("DD6E-1F07", "3C6E-1F07"), true)), list)
        assertEquals(0, left)
        assertTrue(CheatCodesView.added(list, bombs))
        assertFalse(CheatCodesView.added(list, lives))
        assertEquals(list to 0, CheatCodesView.add(list, bombs))
    }

    @Test
    fun aCodeTooLongOrAFullListAddsNothing() {
        assertEquals(emptyList<Cheat>() to 0, CheatCodesView.add(emptyList(), long))
        val full = (0 until Cheats.MAX_CHEATS_PER_GAME).map { Cheat("C$it", listOf("$it")) }
        assertEquals(full to 1, CheatCodesView.add(full, lives))
    }
}
