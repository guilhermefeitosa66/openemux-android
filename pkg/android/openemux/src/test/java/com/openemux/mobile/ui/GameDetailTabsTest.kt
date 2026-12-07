package com.openemux.mobile.ui

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.MetadataLookup
import com.openemux.mobile.data.Rom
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

    @Test fun lookUpMessages() {
        assertEquals(R.string.details_lookup_found, lookupMessage(MetadataLookup.Result.Found(mapOf("genre" to "RPG"))))
        assertEquals(R.string.details_lookup_nothing_new, lookupMessage(MetadataLookup.Result.Found(emptyMap())))
        assertEquals(R.string.details_lookup_not_found, lookupMessage(MetadataLookup.Result.NotFound))
        assertEquals(R.string.details_lookup_off, lookupMessage(MetadataLookup.Result.Off))
        assertEquals(R.string.artwork_msg_no_credentials, lookupMessage(MetadataLookup.Result.NoAccount))
        assertEquals(R.string.artwork_msg_quota, lookupMessage(MetadataLookup.Result.Quota))
        assertEquals(R.string.details_lookup_refused, lookupMessage(MetadataLookup.Result.Refused))
        assertEquals(R.string.details_lookup_unreachable, lookupMessage(MetadataLookup.Result.Unreachable(true)))
    }
}
