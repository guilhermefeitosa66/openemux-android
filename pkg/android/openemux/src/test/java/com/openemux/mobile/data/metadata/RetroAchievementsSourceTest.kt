package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.RaGameFacts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** RetroAchievements as a game info source (issue 1280): the game the library matched, its API_GetGame summary. */
class RetroAchievementsSourceTest {
    private val file = File("/roms/GBA/Sun.gba")
    private val game = GameQuery(Console.GBA, "Sun", file)

    private fun source(signedIn: Boolean = true, id: Int? = 42, facts: RaGameFacts? = RaGameFacts("Camelot", "Nintendo", "RPG", "2001-08-01 00:00:00", "month")) =
        RetroAchievementsSource({ signedIn }, { path -> id.takeIf { path == file.path } }, { if (it == 42) facts else null })

    @Test
    fun `a matched game gets its developer, publisher, genre and release date`() = runBlocking {
        val answer = source().lookUp(game, emptyMap(), SourceRun())
        assertEquals(LookupStatus.FOUND, answer.status)
        assertEquals(MatchBy.CHECKSUM, answer.by)
        assertEquals(mapOf("developer" to "Camelot", "publisher" to "Nintendo", "genre" to "RPG", "release_date" to "2001-08"), answer.fields)
    }

    @Test
    fun `unmatched, unanswered or empty`() = runBlocking {
        assertEquals(LookupStatus.NOT_FOUND, source(id = null).lookUp(game, emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source().lookUp(GameQuery(Console.GBA, "Sun", null), emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.ERROR, source(facts = null).lookUp(game, emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source(facts = RaGameFacts()).lookUp(game, emptyMap(), SourceRun()).status)
        assertNull(source().unavailable())
        assertEquals(Unavailable.SIGNED_OUT, source(signedIn = false).unavailable())
    }

    @Test
    fun `the release date is as precise as RetroAchievements says`() {
        assertEquals("1992-06-02", RetroAchievementsSource.releaseDate("1992-06-02 00:00:00", "day"))
        assertEquals("1992-06-02", RetroAchievementsSource.releaseDate("1992-06-02", ""))
        assertEquals("1992-06", RetroAchievementsSource.releaseDate("1992-06-02", "month"))
        assertEquals("1992", RetroAchievementsSource.releaseDate("1992-06-02", "year"))
        assertEquals("", RetroAchievementsSource.releaseDate("June 1992", "year"))
    }
}
