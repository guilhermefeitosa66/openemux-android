package com.openemux.mobile.data.metadata

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A game's lookup record (issue 1280): outcomes, kept ids and the source of each field. */
class LookupRecordTest {
    private val found = SourceOutcome(LookupStatus.FOUND, MatchBy.CHECKSUM, 10L)

    @Test
    fun `a lookup replaces the outcomes, keeps its ids, and an empty id drops the kept one`() {
        val first = LookupRecord().withLookup(mapOf(SourceId.SCREENSCRAPER to found), mapOf("screenscraper" to "1234", "nobody" to "9"))
        assertEquals(mapOf("screenscraper" to "1234"), first.idsById)
        val again = first.withLookup(mapOf(SourceId.LIBRETRO to SourceOutcome(LookupStatus.NOT_FOUND)), emptyMap())
        // A source this lookup did not ask shows no old line.
        assertEquals(setOf(SourceId.LIBRETRO), again.outcomes.keys)
        assertEquals("1234", again.ids[SourceId.SCREENSCRAPER])
        assertTrue(again.withLookup(emptyMap(), mapOf("screenscraper" to "")).ids.isEmpty())
        // An id longer than any source gives is not kept, cut or whole; the kept one stays.
        assertTrue(LookupRecord().withLookup(emptyMap(), mapOf("screenscraper" to "9".repeat(80))).ids.isEmpty())
        assertEquals("1234", first.withLookup(emptyMap(), mapOf("screenscraper" to "9".repeat(80))).ids[SourceId.SCREENSCRAPER])
    }

    @Test
    fun `a field is the source's only while it holds the source's value`() {
        val record = LookupRecord().withFields(
            mapOf("genre" to FieldSource(SourceId.LIBRETRO, "RPG"), "developer" to FieldSource(SourceId.SCREENSCRAPER, "Camelot")),
            mapOf("genre" to "RPG", "developer" to "Camelot"),
        )
        assertEquals(mapOf("genre" to SourceId.LIBRETRO, "developer" to SourceId.SCREENSCRAPER), record.given(mapOf("genre" to "RPG", "developer" to "Camelot")))
        // The player changed the developer: theirs now, and the next save forgets the source.
        assertEquals(mapOf("genre" to SourceId.LIBRETRO), record.given(mapOf("genre" to "RPG", "developer" to "Me")))
        assertEquals(setOf("genre"), record.withFields(emptyMap(), mapOf("genre" to "RPG", "developer" to "Me")).fields.keys)
    }

    @Test
    fun `json round trip, and anything malformed is dropped`() {
        val record = LookupRecord(
            mapOf(SourceId.SCREENSCRAPER to found, SourceId.LIBRETRO to SourceOutcome(LookupStatus.NOT_FOUND, null, 11L)),
            mapOf(SourceId.SCREENSCRAPER to "1234"),
            mapOf("genre" to FieldSource(SourceId.LIBRETRO, "RPG")),
        )
        assertEquals(record, LookupRecord.fromJson(JSONObject(record.toJson().toString())))
        assertTrue(LookupRecord.fromJson(null).isEmpty)
        assertEquals(JSONObject().toString(), LookupRecord().toJson().toString())
        val bad = JSONObject("""{"sources":{"screenscraper":{"status":"maybe"},"x":{"status":"found"},"libretro":3},
            "ids":{"screenscraper":12,"retroachievements":"  ","x":"1","libretro":"${"1".repeat(50)}"},
            "fields":{"genre":{"source":"x","value":"a"},"developer":{"source":"libretro","value":""},"players":{"source":"libretro"},"series":4}}""")
        assertTrue(LookupRecord.fromJson(bad).isEmpty)
    }
}
