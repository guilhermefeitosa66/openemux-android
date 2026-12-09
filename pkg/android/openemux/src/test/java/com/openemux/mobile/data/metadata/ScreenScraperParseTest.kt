package com.openemux.mobile.data.metadata

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Look Up's reading of a jeuInfos `jeu` (issue 1146): the desktop's parse_game_metadata. */
class ScreenScraperParseTest {
    private fun named(vararg pairs: Pair<String, String>) = JSONArray().apply {
        pairs.forEach { (region, text) -> put(JSONObject().put("region", region).put("text", text)) }
    }

    private val jeu = JSONObject()
        .put("noms", named("jp" to "Ougon no Taiyou", "us" to "Golden Sun", "wor" to "Golden Sun World"))
        .put("developpeur", JSONObject().put("id", "1").put("text", "Camelot"))
        .put("editeur", JSONObject().put("text", "Nintendo"))
        .put("joueurs", JSONObject().put("text", "1"))
        .put("dates", named("jp" to "2001-08-01", "us" to "2001-11-11"))
        .put("genres", JSONArray().put(JSONObject().put("principale", "0").put("noms", JSONArray().put(JSONObject().put("langue", "en").put("text", "Action"))))
            .put(JSONObject().put("principale", "1").put("noms", JSONArray().put(JSONObject().put("langue", "fr").put("text", "Jeu de rôle")).put(JSONObject().put("langue", "en").put("text", "Role-playing")))))
        .put("familles", JSONArray().put(JSONObject().put("noms", JSONArray().put(JSONObject().put("langue", "de").put("text", "Golden Sun")))))
        .put("rom", JSONObject().put("romserial", "AGSE").put("romfilename", "Golden Sun (USA) (Rev 1).gba")
            .put("regions", JSONObject().put("regions_shortname", JSONArray().put("us").put("xx")))
            .put("langues", JSONObject().put("langues_shortname", JSONArray().put("en").put("FR"))).put("hack", "1"))

    @Test fun theFieldsOfAJeu() {
        val fields = ScreenScraperSource.parse(jeu, listOf("us", "wor", "eu", "jp"))
        assertEquals("Golden Sun", fields["title"])
        assertEquals("Camelot", fields["developer"])
        assertEquals("Nintendo", fields["publisher"])
        assertEquals("1", fields["players"])
        assertEquals("2001-11-11", fields["release_date"])
        assertEquals("Role-playing", fields["genre"])
        assertEquals("Golden Sun", fields["series"])
        assertEquals("AGSE", fields["product_code"])
        assertEquals("USA, XX", fields["region"])
        assertEquals("En, Fr", fields["languages"])
        assertEquals("Rev 1", fields["version"])
        assertEquals("1", fields["rom_hack"])
    }

    @Test fun englishRegionNamesWinAndARomsListIsRead() {
        val other = JSONObject().put("roms", JSONArray().put(JSONObject().put("regions", JSONObject()
            .put("regions_en", JSONArray().put("Europe")).put("regions_shortname", JSONArray().put("eu")))))
        assertEquals(mapOf("region" to "Europe"), ScreenScraperSource.parse(other, emptyList()))
        // Nothing known: nothing filled; a region not in the preference still counts.
        assertEquals(emptyMap<String, String>(), ScreenScraperSource.parse(JSONObject(), emptyList()))
        assertEquals("Ougon no Taiyou", ScreenScraperSource.parse(JSONObject().put("noms", named("jp" to "Ougon no Taiyou")), listOf("us"))["title"])
    }
}
