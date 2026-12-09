package com.openemux.mobile.data

import com.openemux.mobile.data.metadata.Answer
import com.openemux.mobile.data.metadata.GameQuery
import com.openemux.mobile.data.metadata.LookupStatus
import com.openemux.mobile.data.metadata.MatchBy
import com.openemux.mobile.data.metadata.MetadataSource
import com.openemux.mobile.data.metadata.SourceId
import com.openemux.mobile.data.metadata.SourceRun
import com.openemux.mobile.data.metadata.SourceSettings
import com.openemux.mobile.data.metadata.Unavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Look Up across the sources (issue 1280, the desktop's `fetch_fields`): order, first value wins, what is kept. */
class MetadataLookupTest {
    private class Fake(
        override val id: SourceId,
        override val fields: Set<String>,
        var answer: Answer = Answer(),
        var reason: Unavailable? = null,
        var fail: Exception? = null,
    ) : MetadataSource {
        val asked = mutableListOf<Pair<GameQuery, Map<String, String>>>()
        override fun unavailable() = reason
        override suspend fun lookUp(game: GameQuery, ids: Map<String, String>, run: SourceRun): Answer {
            asked += game to ids
            fail?.let { throw it }
            return answer
        }
    }

    private val ss = Fake(SourceId.SCREENSCRAPER, setOf("developer", "publisher", "genre", "version", GameInfo.ROM_HACK))
    private val offline = Fake(SourceId.LIBRETRO, setOf("developer", "genre", "players"))
    private val ra = Fake(SourceId.RETROACHIEVEMENTS, setOf("developer", "genre"))
    private var settings = SourceSettings()
    private fun lookup() = MetadataLookup(listOf(ss, offline, ra), { settings }) { 7L }

    private fun rom(name: String) = Rom("GBA/$name", Console.GBA, File("/roms/GBA/$name"), name.substringBeforeLast('.'))

    @Test
    fun `the first source with a value fills each field, and its source is recorded`() = runBlocking {
        ss.answer = Answer(mapOf("developer" to "Camelot", "title" to "Golden Sun"), mapOf("screenscraper" to "5678"), MatchBy.CHECKSUM, LookupStatus.FOUND)
        offline.answer = Answer(mapOf("developer" to "Other", "genre" to "RPG", "players" to "1"), by = MatchBy.CHECKSUM, status = LookupStatus.FOUND)
        val result = lookup().lookUp(rom("Sun.gba"), emptyMap(), mapOf("screenscraper" to "5678"))
        assertEquals(mapOf("genre" to "RPG", "players" to "1", "developer" to "Camelot"), result.fields)
        assertEquals(mapOf("developer" to SourceId.SCREENSCRAPER, "genre" to SourceId.LIBRETRO, "players" to SourceId.LIBRETRO), result.sources)
        assertEquals("RPG", result.fieldSources.getValue("genre").value)
        assertEquals(mapOf("screenscraper" to "5678"), result.ids)
        assertEquals(mapOf("screenscraper" to "5678"), ss.asked.single().second)
        assertEquals(File("/roms/GBA/Sun.gba"), ss.asked.single().first.file)
        // RetroAchievements could only give what is filled already: not asked.
        assertTrue(ra.asked.isEmpty())
        assertEquals(setOf(SourceId.SCREENSCRAPER, SourceId.LIBRETRO), result.outcomes.keys)
        assertEquals(7L, result.outcomes.getValue(SourceId.LIBRETRO).at)
    }

    @Test
    fun `the order and the switches of Settings decide who is asked`() = runBlocking {
        ss.answer = Answer(mapOf("developer" to "Camelot"), status = LookupStatus.FOUND, by = MatchBy.NAME)
        offline.answer = Answer(mapOf("developer" to "Other"), status = LookupStatus.FOUND, by = MatchBy.CHECKSUM)
        settings = SourceSettings().move(SourceId.LIBRETRO, -1)
        assertEquals("Other", lookup().lookUp(rom("Sun.gba"), emptyMap()).fields["developer"])
        settings = SourceSettings().setEnabled(SourceId.LIBRETRO, false)
        ra.reason = Unavailable.SIGNED_OUT
        val result = lookup().lookUp(rom("Sun.gba"), emptyMap())
        assertEquals("Camelot", result.fields["developer"])
        assertEquals(setOf(SourceId.SCREENSCRAPER), result.outcomes.keys)
    }

    @Test
    fun `a source that throws says no answer, and cancelling goes through`() = runBlocking {
        ss.fail = IllegalStateException("boom")
        offline.answer = Answer(mapOf("genre" to "RPG"), status = LookupStatus.FOUND)
        val result = lookup().lookUp(rom("Sun.gba"), emptyMap())
        assertEquals(LookupStatus.ERROR, result.outcomes.getValue(SourceId.SCREENSCRAPER).status)
        assertEquals("RPG", result.fields["genre"])
        ss.fail = CancellationException("left")
        try {
            lookup().lookUp(rom("Sun.gba"), emptyMap())
            fail("not cancelled")
        } catch (_: CancellationException) {
        }
    }

    @Test
    fun `a hack's version is the hack's, and a patch is asked by name`() = runBlocking {
        ss.answer = Answer(mapOf("version" to "1.2"), status = LookupStatus.FOUND, by = MatchBy.NAME)
        val hack = lookup().lookUp(rom("Sun (Hack).gba"), emptyMap())
        assertEquals("1", hack.fields[GameInfo.ROM_HACK])
        assertEquals("1.2", hack.fields["hack_version"])
        assertNull(hack.fields["version"])
        assertEquals(SourceId.SCREENSCRAPER, hack.sources["hack_version"])
        assertEquals(SourceId.SCREENSCRAPER, hack.sources[GameInfo.ROM_HACK])

        ss.asked.clear()
        val patch = lookup().lookUp(rom("Sun.ips"), emptyMap())
        assertNull(ss.asked.single().first.file)
        assertEquals("1", patch.fields[GameInfo.ROM_HACK])
        // Not a hack and not found by ScreenScraper: the version stays the game's.
        ss.answer = Answer(mapOf("version" to "Rev 1"), status = LookupStatus.FOUND, by = MatchBy.CHECKSUM)
        assertEquals("Rev 1", lookup().lookUp(rom("Sun.gba"), emptyMap()).fields["version"])
        ss.answer = Answer(status = LookupStatus.NOT_FOUND)
        assertNull(lookup().lookUp(rom("Sun (Hack).gba"), emptyMap()).fields[GameInfo.ROM_HACK])
    }

    @Test
    fun `why a lookup cannot run`() {
        assertNull(lookup().unavailable())
        settings = SourceSettings(SourceSettings.DEFAULT.map { it.copy(enabled = false) })
        assertEquals(Unavailable.OFF, lookup().unavailable())
        settings = SourceSettings()
        ss.reason = Unavailable.NO_ACCOUNT
        offline.reason = Unavailable.NO_DATA
        ra.reason = Unavailable.SIGNED_OUT
        assertEquals(Unavailable.NO_ACCOUNT, lookup().unavailable())
        settings = SourceSettings().setEnabled(SourceId.SCREENSCRAPER, false)
        assertEquals(Unavailable.SIGNED_OUT, lookup().unavailable())
        settings = SourceSettings().setEnabled(SourceId.SCREENSCRAPER, false).setEnabled(SourceId.RETROACHIEVEMENTS, false)
        assertEquals(Unavailable.NO_DATA, lookup().unavailable())
        assertTrue(lookup().usable().isEmpty())
    }
}
