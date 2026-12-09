package com.openemux.mobile.ui

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.metadata.LookupStatus
import com.openemux.mobile.data.metadata.MatchBy
import com.openemux.mobile.data.metadata.SourceId
import com.openemux.mobile.data.metadata.SourceOutcome
import com.openemux.mobile.data.metadata.Unavailable
import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Game details' pure parts (issue 1146): the Summary's lines, the stars, the name from metadata, Look Up's messages. */
class GameDetailTabsTest {
    private fun rom(console: Console, name: String) = Rom("${console.id}/$name", console, File("/roms/${console.id}/$name"), name.substringBeforeLast('.'))

    @Test fun summaryLines() {
        assertEquals("2001 · USA · Rev 1" to "Camelot · Nintendo", summaryLines(mapOf("release_date" to "2001-11-11", "region" to "USA", "version" to "Rev 1", "developer" to "Camelot", "publisher" to "Nintendo")))
        assertEquals("" to "Nintendo", summaryLines(mapOf("developer" to "Nintendo", "publisher" to "Nintendo")))
        assertEquals("", releaseYear("sometime"))
        assertEquals("1998", releaseYear("12/1998"))
    }

    @Test fun tappingTheSameStarClears() {
        assertEquals("3", ratingAfterTap(null, 3))
        assertEquals("5", ratingAfterTap("3", 5))
        assertEquals("", ratingAfterTap("3", 3))
    }

    @Test fun theNameFromMetadata() {
        val contra = rom(Console.FC, "Contra (USA).nes")
        assertEquals("Contra (Japan)", metadataName(contra, mapOf("region" to "Japan")))
        // Nothing to build from, the same name, or a console that keeps its names: none.
        assertNull(metadataName(contra, emptyMap()))
        assertNull(metadataName(contra, mapOf("region" to "USA")))
        assertNull(metadataName(rom(Console.ARCADE, "sf2.zip"), mapOf("title" to "Street Fighter II")))
    }

    @Test fun aLookupAsksOnlyAboutWhatThePlayerTyped() {
        val incoming = mapOf("developer" to "Camelot", "genre" to "RPG", "publisher" to "Nintendo", "players" to "1")
        val form = mapOf("developer" to "Me", "genre" to "Action", "publisher" to "Nintendo", "players" to "")
        // Genre holds what the offline database gave: the source's to update, not the player's.
        val sourceOf = { f: String -> if (f == "genre") SourceId.LIBRETRO else null }
        assertEquals(listOf("developer"), typedFields(incoming, form, sourceOf))
        // Kept: the empty field and the source's field are filled, the typed one stays (and the same value is no question).
        assertEquals(mapOf("genre" to "RPG", "players" to "1"), lookupFills(incoming, form, replace = false, sourceOf))
        assertEquals(incoming, lookupFills(incoming, form, replace = true, sourceOf))
        // Blank values never count, either way.
        assertEquals(emptyList<String>(), typedFields(mapOf("developer" to ""), form, sourceOf))
        assertEquals(emptyMap<String, String>(), lookupFills(mapOf("developer" to ""), form, replace = true, sourceOf))
    }

    @Test fun lookUpLines() {
        assertEquals(R.string.details_lookup_source_found, outcomeLine(SourceOutcome(LookupStatus.FOUND, MatchBy.CHECKSUM)))
        assertEquals(R.string.details_lookup_source_found, outcomeLine(SourceOutcome(LookupStatus.FOUND)))
        assertEquals(R.string.details_lookup_source_by_id, outcomeLine(SourceOutcome(LookupStatus.FOUND, MatchBy.ID)))
        assertEquals(R.string.details_lookup_source_by_name, outcomeLine(SourceOutcome(LookupStatus.FOUND, MatchBy.NAME)))
        assertEquals(R.string.details_lookup_source_not_found, outcomeLine(SourceOutcome(LookupStatus.NOT_FOUND)))
        assertEquals(R.string.details_lookup_source_error, outcomeLine(SourceOutcome(LookupStatus.ERROR)))
        assertEquals(R.string.details_lookup_source_refused, outcomeLine(SourceOutcome(LookupStatus.REFUSED)))
        assertEquals(R.string.details_lookup_source_quota, outcomeLine(SourceOutcome(LookupStatus.QUOTA)))
        assertEquals(R.string.details_lookup_off, unavailableMessage(Unavailable.OFF))
        assertEquals(R.string.details_lookup_no_account, unavailableMessage(Unavailable.NO_ACCOUNT))
        assertEquals(R.string.details_lookup_no_data, unavailableMessage(Unavailable.NO_DATA))
        assertEquals(R.string.details_lookup_signed_out, unavailableMessage(Unavailable.SIGNED_OUT))
        assertEquals(Routes.GAME_INFO, unavailablePlace(Unavailable.OFF))
        assertEquals(Routes.GAME_INFO, unavailablePlace(Unavailable.NO_DATA))
        assertEquals(Routes.ACCOUNTS, unavailablePlace(Unavailable.NO_ACCOUNT))
        assertEquals(Routes.ACCOUNTS, unavailablePlace(Unavailable.SIGNED_OUT))
        assertEquals(
            listOf(R.string.metadata_source_screenscraper, R.string.metadata_source_libretro, R.string.metadata_source_retroachievements),
            SourceId.entries.map(::sourceName),
        )
        assertEquals(
            listOf(R.string.metadata_from_screenscraper, R.string.metadata_from_libretro, R.string.metadata_from_retroachievements),
            SourceId.entries.map(::fromSource),
        )
        assertEquals(
            listOf(R.string.game_info_screenscraper_subtitle, R.string.game_info_libretro_subtitle, R.string.game_info_retroachievements_subtitle),
            SourceId.entries.map(::sourceSubtitle),
        )
    }
}
