package com.openemux.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A game's metadata (issue 1028): the desktop's keys and limits, kept in meta.json, searched, through rename. */
class GameInfoTest {
    private val root: File = Files.createTempDirectory("game-info").toFile()
    private val paths = Paths(File(root, "external"), File(root, "internal"))

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun theFieldsAreTheDesktopsInItsOrder() {
        assertEquals(
            listOf(
                "title", "subtitle", "genre", "series", "players", "developer", "publisher", "version", "region", "languages",
                "release_date", "product_code", "rom_hack", "hack_author", "hack_version", "base_game", "base_rom_version", "status", "rating", "notes",
            ),
            GameInfo.FIELDS,
        )
        assertFalse(GameInfo.NOTES in GameInfo.TABLE_FIELDS)
        assertFalse(GameInfo.TITLE in GameInfo.TABLE_FIELDS)
        assertEquals(16, GameInfo.TABLE_FIELDS.size)
        assertEquals(GameInfo.RATING, GameInfo.TABLE_FIELDS.first())
        assertEquals(listOf("rom_hack", "hack_author", "hack_version", "base_game", "base_rom_version"), GameInfo.fieldsOf(GameInfo.Group.HACK))
        assertEquals(listOf("hack_author", "hack_version", "base_game", "base_rom_version"), GameInfo.HACK_FIELDS)
        assertEquals(listOf("status", "rating", "notes"), GameInfo.fieldsOf(GameInfo.Group.PERSONAL))
        // The status is a fixed id, not text for a column.
        assertFalse(GameInfo.STATUS in GameInfo.TABLE_FIELDS)
        assertEquals(listOf("title", "subtitle"), GameInfo.fieldsOf(GameInfo.Group.TITLE))
    }

    @Test
    fun aStatusIsKeptOnlyAsAKnownIdAndIsNotSearched() {
        assertEquals("beaten", GameInfo.cleanValue("status", " beaten "))
        assertEquals("", GameInfo.cleanValue("status", "Beaten"))
        assertEquals("", GameInfo.cleanValue("status", "paused"))
        assertEquals("", GameInfo.cleanValue("status", null))
        assertEquals(mapOf("status" to "want_to_play"), GameInfo.fromJson(org.json.JSONObject("""{"status":"want_to_play","statusAuto":true}""")))
        assertEquals(emptyMap<String, String>(), GameInfo.fromJson(org.json.JSONObject("""{"status":"later"}""")))
        // Its id is not what the player reads: "playing" finds the games named so, not the ones being played.
        assertFalse(GameInfo.matches("Tetris", mapOf("status" to "playing"), "playing"))
        // A status shared from another device fills only an empty one.
        assertEquals("dropped", GameInfo.fillEmpty(mapOf("status" to "dropped"), mapOf("status" to "beaten"))["status"])
        assertEquals("beaten", GameInfo.fillEmpty(emptyMap(), mapOf("status" to "beaten"))["status"])
    }

    @Test
    fun ratingAndHackFlagAreCleanedLikeTheDesktop() {
        assertEquals("4", GameInfo.cleanValue("rating", " 4 "))
        assertEquals("", GameInfo.cleanValue("rating", "6"))
        assertEquals("", GameInfo.cleanValue("rating", "four"))
        for (yes in listOf("1", "true", "YES")) assertEquals("1", GameInfo.cleanValue("rom_hack", yes))
        assertEquals("", GameInfo.cleanValue("rom_hack", "0"))
        assertEquals("★★★★☆", GameInfo.stars("4"))
        assertEquals("", GameInfo.stars("9"))
        assertEquals("", GameInfo.stars(null))
    }

    @Test
    fun aHackIsTheFlagOrAHackField() {
        assertTrue(GameInfo.isRomHack(mapOf("rom_hack" to "1")))
        assertTrue(GameInfo.isRomHack(mapOf("hack_author" to "Someone")))
        assertFalse(GameInfo.isRomHack(mapOf("version" to "1.2")))
    }

    @Test
    fun aHacksVersionGoesToHackVersion() {
        assertEquals(mapOf("hack_version" to "1.2"), GameInfo.routeHackVersion(mapOf("version" to "1.2"), hack = true))
        assertEquals(mapOf("rom_hack" to "1", "hack_version" to "1.2"), GameInfo.routeHackVersion(mapOf("rom_hack" to "1", "version" to "1.2"), hack = false))
        // The game's revision stays, and a Hack version already there wins.
        assertEquals(mapOf("version" to "Rev 1"), GameInfo.routeHackVersion(mapOf("version" to "Rev 1"), hack = true))
        assertEquals(mapOf("hack_version" to "2.0"), GameInfo.routeHackVersion(mapOf("version" to "1.2", "hack_version" to "2.0"), hack = true))
        // Not a hack, or no version: unchanged.
        assertEquals(mapOf("version" to "1.2"), GameInfo.routeHackVersion(mapOf("version" to "1.2"), hack = false))
        assertEquals(mapOf("region" to "USA"), GameInfo.routeHackVersion(mapOf("region" to "USA"), hack = true))
    }

    @Test
    fun ratingAndHackFlagAreNotSearched() {
        assertFalse(GameInfo.matches("Zelda", mapOf("rating" to "4", "rom_hack" to "1"), "4"))
        assertFalse(GameInfo.matches("Zelda", mapOf("rom_hack" to "1"), "1"))
    }

    @Test
    fun valuesAreTrimmedCappedAndEmptyOnesLeftOut() {
        val long = "x".repeat(5000)
        val clean = GameInfo.cleanFields(mapOf("developer" to "  Game Freak ", "region" to "   ", "genre" to null, "version" to long, "notes" to long))
        assertEquals(listOf("developer", "version", "notes"), clean.keys.toList())
        assertEquals("Game Freak", clean["developer"])
        assertEquals(GameInfo.MAX_FIELD_LENGTH, clean.getValue("version").length)
        assertEquals(GameInfo.MAX_NOTES_LENGTH, clean.getValue("notes").length)
        assertEquals("", GameInfo.cleanValue("genre", null))
    }

    @Test
    fun jsonKeepsOnlyKnownTextFields() {
        val json = JSONObject().put("developer", "Nintendo").put("players", 2).put("region", JSONObject().put("a", 1))
            .put("genre", JSONArray().put("RPG")).put("_lookup", JSONObject().put("status", "found")).put("unknown", "x")
            .put("rating", "5").put("rom_hack", "1")
        assertEquals(mapOf("developer" to "Nintendo", "rom_hack" to "1", "rating" to "5"), GameInfo.fromJson(json))
        assertEquals(emptyMap<String, String>(), GameInfo.fromJson(null))
        val out = GameInfo.toJson(mapOf("region" to " Europe ", "series" to ""))
        assertEquals("Europe", out.getString("region"))
        assertEquals(1, out.length())
    }

    @Test
    fun fillEmptyNeverReplacesWhatIsThere() {
        val mine = mapOf("developer" to "Mine")
        val theirs = mapOf("developer" to "Theirs", "region" to "Japan", "junk" to "x")
        assertEquals(mapOf("region" to "Japan", "developer" to "Mine"), GameInfo.fillEmpty(mine, theirs))
        assertEquals(mine, GameInfo.fillEmpty(mine, emptyMap()))
    }

    @Test
    fun searchMatchesTheTitleAndEveryFieldCaseAndAccentsAside() {
        val info = mapOf("developer" to "Game Freak", "notes" to "Café edition")
        assertTrue(GameInfo.matches("Pokémon", info, "  pokemon "))
        assertTrue(GameInfo.matches("Pokémon", info, "GAME FREAK"))
        assertTrue(GameInfo.matches("Pokémon", info, "cafe"))
        assertTrue(GameInfo.matches("Anything", emptyMap(), "   "))
        assertFalse(GameInfo.matches("Pokémon", info, "nintendo"))
        assertEquals("pokemon", GameInfo.fold("PoKéMoN"))
    }

    @Test
    fun theFieldsAreSavedInMetaJsonAndReadBack() {
        val library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        library.updateRom("GBA/Leaf.gba") { it.copy(favorite = true, info = mapOf("developer" to "Game Freak", "version" to "Rev 1")) }
        library.updateRom("GBA/Plain.gba") { it.copy(favorite = true) }
        val roms = JSONObject(paths.meta.readText()).getJSONObject("roms")
        assertEquals("Game Freak", roms.getJSONObject("GBA/Leaf.gba").getJSONObject("info").getString("developer"))
        // A game with nothing to say writes no info at all.
        assertFalse(roms.getJSONObject("GBA/Plain.gba").has("info"))
        val reopened = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        assertEquals(mapOf("version" to "Rev 1", "developer" to "Game Freak"), reopened.romMeta("GBA/Leaf.gba").info)
        assertEquals(emptyMap<String, String>(), reopened.romMeta("GBA/Plain.gba").info)
    }

    @Test
    fun aMetaJsonFromBeforeOrWithJunkInItOpensIntact() {
        paths.meta.parentFile!!.mkdirs()
        paths.meta.writeText(
            """{"roms": {"SFC/Old.sfc": {"fav": true, "color": "red", "lastPlayed": 7},
               "SFC/Odd.sfc": {"fav": false, "info": {"developer": 3, "region": " USA ", "notes": ["x"]}}}, "consoles": {}}""",
        )
        val library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        assertEquals(RomMeta(favorite = true, color = "red", lastPlayed = 7), library.romMeta("SFC/Old.sfc"))
        assertEquals(mapOf("region" to "USA"), library.romMeta("SFC/Odd.sfc").info)
    }

    @Test
    fun theFieldsFollowARenameAndGoWithARemoval() {
        val meta = Meta(roms = mapOf("FC/a.nes" to RomMeta(info = mapOf("region" to "Japan"))))
        assertEquals(mapOf("region" to "Japan"), meta.renamedRom("FC/a.nes", "FC/b.nes").roms.getValue("FC/b.nes").info)
        assertTrue(meta.withoutRoms(setOf("FC/a.nes")).roms.isEmpty())
    }
}
