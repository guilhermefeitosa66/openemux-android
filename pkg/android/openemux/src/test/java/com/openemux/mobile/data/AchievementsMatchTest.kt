package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which RetroAchievements game an unrecognized file looks like (issue 1178): strict, and silent when unsure. */
class AchievementsMatchTest {
    @Test
    fun `names are cleaned the same way on both sides`() {
        assertEquals("sonicthehedgehog", AchievementsMatch.clean("Sonic The Hedgehog (Europe) (Rev 1)"))
        assertEquals("thelegendofzelda", AchievementsMatch.clean("Legend of Zelda, The (USA) [!]"))
        assertEquals("aboyandhisblob", AchievementsMatch.clean("Boy and His Blob, A"))
        assertEquals("pokemonblueversion", AchievementsMatch.clean("Pokémon - Blue Version"))
        assertEquals("tomandjerry", AchievementsMatch.clean("Tom & Jerry"))
        assertEquals("", AchievementsMatch.clean("(Japan)"))
    }

    @Test
    fun `retroachievements titles split on bars and skip tagged ones`() {
        assertEquals(listOf("pokemonredversion", "pokemonblueversion"), AchievementsMatch.raNames("Pokémon Red Version | Pokémon Blue Version"))
        assertEquals(listOf("game"), AchievementsMatch.raNames("Game | Game"))
        assertTrue(AchievementsMatch.raNames("~Hack~ Super Mario World Kaizo").isEmpty())
        assertTrue(AchievementsMatch.raNames("~Homebrew~ Thing").isEmpty())
        assertTrue(AchievementsMatch.raNames("Super Mario World [Subset - Bonus]").isEmpty())
        assertTrue(AchievementsMatch.raNames("!!!").isEmpty())
    }

    @Test
    fun `one game with achievements, by title first and file name second`() {
        val titles = mapOf(
            1 to "Sonic the Hedgehog",
            2 to "Pokémon Red Version | Pokémon Blue Version",
            3 to "Tetris",
            4 to "Tetris",
            5 to "No Set Game",
            6 to "~Hack~ Sonic the Hedgehog",
        )
        val totals = mapOf(1 to 20, 2 to 50, 3 to 10, 4 to 12, 5 to 0, 6 to 5)
        assertEquals(1, AchievementsMatch.match("Sonic the Hedgehog", "x", titles, totals))
        assertEquals(1, AchievementsMatch.match("", "Sonic The Hedgehog (Europe) (Rev 1)", titles, totals))
        assertEquals(1, AchievementsMatch.match("Unknown title", "Sonic The Hedgehog (Europe)", titles, totals))
        assertEquals(2, AchievementsMatch.match("Pokemon - Blue Version", "x", titles, totals))
        // Two games with the same name: no guess, even when the file name would match something else.
        assertNull(AchievementsMatch.match("Tetris", "Sonic the Hedgehog", titles, totals))
        // No achievements, no title known, no match.
        assertNull(AchievementsMatch.match("No Set Game", "No Set Game", titles, totals))
        assertNull(AchievementsMatch.match("Other", "Other", titles, mapOf()))
        assertNull(AchievementsMatch.match("Other", "Other", titles, totals))
    }

    @Test
    fun `the verified dump name is tried before the title and the file name`() {
        val titles = mapOf(1 to "Test Quest", 2 to "Renamed Thing")
        val totals = mapOf(1 to 10, 2 to 5)
        // The player retitled the game and renamed its file: the dump check still knows what it is (issue 1279).
        assertEquals(1, AchievementsMatch.match("Renamed Thing", "renamed thing", titles, totals, knownName = "Test Quest (USA) (Rev 1)"))
        assertEquals(2, AchievementsMatch.match("Renamed Thing", "x", titles, totals, knownName = "Unknown (USA)"))
        assertEquals(2, AchievementsMatch.match("Renamed Thing", "x", titles, totals))
        // A verified name naming two games says nothing: the title still finds the one.
        val twins = mapOf(1 to "Test Quest", 2 to "Test Quest", 3 to "Renamed Thing")
        assertEquals(3, AchievementsMatch.match("Renamed Thing", "x", twins, mapOf(1 to 1, 2 to 1, 3 to 1), knownName = "Test Quest (USA)"))
    }
}
