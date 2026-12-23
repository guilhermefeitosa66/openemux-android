package com.openemux.mobile.share

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.RomMeta
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SendSelectionTest {
    private val lib = FakeLibrary()
    private val paths = lib.paths

    /** Two SFC games: the first with everything, the second a bare ROM; and a broken cue left out. */
    private fun built(): Pair<BuiltManifest, SendSelection> {
        val full = lib.rom(Console.SFC, "Full.sfc", ByteArray(1000))
        File(paths.saves(Console.SFC), "Full.srm").put(ByteArray(200))
        File(paths.states(Console.SFC), "Full.state1").put(ByteArray(30))
        File(paths.states(Console.SFC), "Full.state2").put(ByteArray(20))
        File(paths.covers(Console.SFC), "Full.png").put(PNG)
        File(paths.labels(Console.SFC), "Full.png").put(PNG)
        lib.installCore(Console.SFC.core("snes9x"), "Snes9x", "1.62.3")
        lib.meta[full.key] = RomMeta(favorite = true)
        val bare = lib.rom(Console.SFC, "Bare.sfc", ByteArray(500))
        val broken = lib.rom(Console.PS, "Broken.cue", "FILE \"Missing.bin\" BINARY".toByteArray())
        val roms = listOf(full, bare, broken)
        val manifest = ManifestBuilder(lib).build(roms)
        return manifest to SendSelection.from(manifest, roms)
    }

    @Test
    fun `everything the games have is checked, and only what they have is listed`() {
        val (_, s) = built()
        assertEquals(2, s.games.size)
        val full = s.games[0]
        assertEquals("Full", full.title)
        assertEquals("SFC", full.console)
        // A skin is an entry of its own, never one of a game's parts.
        assertEquals(SendPart.entries - SendPart.BIOS - SendPart.SKIN, full.parts.map { it.part })
        assertEquals(2, full.parts.single { it.part == SendPart.STATES }.count)
        assertEquals(50L, full.parts.single { it.part == SendPart.STATES }.bytes)
        assertEquals(listOf(SendPart.GAME), s.games[1].parts.map { it.part })
        assertTrue(s.games.all { s.state(it.id) == Tri.CHECKED })
        assertEquals(2, s.gameCount)
        assertEquals(7, s.fileCount)
        assertEquals(1000L + 200 + 50 + PNG.size * 2 + 500, s.totalBytes)
        assertFalse(s.isEmpty)
        assertTrue(s.unchecked().isEmpty())
    }

    @Test
    fun `a game the builder left out is listed with its reason`() {
        val (_, s) = built()
        val ex = s.excluded.single()
        assertEquals("PS/Broken.cue", ex.romKey)
        assertEquals("PS", ex.console)
        assertEquals("Broken", ex.title)
        assertEquals(SkipReason.UNIT_INCOMPLETE, ex.reason)
    }

    @Test
    fun `an excluded game the roms do not name falls back to its key`() {
        val built = BuiltManifest(org.json.JSONObject().put("games", org.json.JSONArray()), emptyMap(), listOf(Excluded("GBA/Lost.gba", SkipReason.INVALID_ITEM)))
        val ex = SendSelection.from(built, emptyList()).excluded.single()
        assertEquals("GBA", ex.console)
        assertEquals("Lost.gba", ex.title)
    }

    @Test
    fun `unchecking an item makes the game mixed and drops its size`() {
        val (_, s) = built()
        val id = s.games[0].id
        val before = s.totalBytes
        val next = s.toggle(id, SendPart.COVER)
        assertEquals(Tri.MIXED, next.state(id))
        assertFalse(next.isChecked(id, SendPart.COVER))
        assertEquals(before - PNG.size, next.totalBytes)
        assertEquals(6, next.fileCount)
        assertEquals(Tri.CHECKED, next.toggle(id, SendPart.COVER).state(id))
    }

    @Test
    fun `the game's own box toggles all of it`() {
        val (_, s) = built()
        val id = s.games[0].id
        val off = s.toggleGame(id)
        assertEquals(Tri.UNCHECKED, off.state(id))
        assertEquals(1, off.gameCount)
        assertEquals(0L, off.gameBytes(id))
        // From mixed, the box checks everything.
        val mixed = s.toggle(id, SendPart.SAVE)
        assertEquals(Tri.CHECKED, mixed.toggleGame(id).state(id))
        assertEquals(Tri.CHECKED, off.toggleGame(id).state(id))
        assertSame(s, s.toggleGame("nope"))
        assertEquals(Tri.UNCHECKED, s.state("nope"))
        assertEquals(0L, s.gameBytes("nope"))
    }

    @Test
    fun `nothing checked is empty`() {
        val (_, s) = built()
        val none = s.games.fold(s) { acc, g -> acc.toggleGame(g.id) }
        assertTrue(none.isEmpty)
        assertEquals(0, none.gameCount)
        assertEquals(7, none.unchecked().size)
    }

    @Test
    fun `details only is not a file, so a game with only them checked sends nothing`() {
        val (_, s) = built()
        val id = s.games[0].id
        val detailsOnly = SendPart.entries.filter { it != SendPart.DETAILS }.fold(s) { acc, p -> acc.toggle(id, p) }
        assertEquals(Tri.MIXED, detailsOnly.state(id))
        assertEquals(1, detailsOnly.gameCount)
    }

    @Test
    fun `the filtered manifest leaves out what was unchecked and recounts`() {
        val (built, s) = built()
        val full = s.games[0].id
        val bare = s.games[1].id
        val next = s.toggle(full, SendPart.STATES).toggle(full, SendPart.DETAILS).toggleGame(bare)
        val out = next.filter(built)
        val games = out.json.getJSONArray("games")
        assertEquals(1, games.length())
        val game = games.getJSONObject(0)
        assertEquals(full, game.getString("id"))
        // Library Details off leaves the play time in (issue 1417): it is merged, not a detail.
        assertEquals(setOf("playtime_seconds"), game.getJSONObject("metadata").keys().asSequence().toSet())
        val kinds = (0 until game.getJSONArray("items").length()).map { game.getJSONArray("items").getJSONObject(it).getString("kind") }
        assertEquals(listOf(Item.ROM, Item.BATTERY_SAVE, Item.COVER, Item.LABEL), kinds)
        assertEquals(4, out.json.getInt("file_count"))
        assertEquals(1000L + 200 + PNG.size * 2, out.json.getLong("total_size"))
        assertEquals(next.unchecked(), built.sources.keys - out.sources.keys)
        assertEquals(built.excluded, out.excluded)
        // The original is untouched.
        assertTrue(built.json.getJSONArray("games").getJSONObject(0).has("metadata"))
        // The result parses as the receiver would.
        assertEquals(4L, ManifestParser.parse(out.json).fileCount)
    }

    @Test
    fun `details kept keep the metadata`() {
        val (built, s) = built()
        assertTrue(s.filter(built).json.getJSONArray("games").getJSONObject(0).has("metadata"))
    }

    @Test
    fun `a game with its ROM unticked and a save ticked sends its saves alone, with a match for the ROM (issue 1260)`() {
        val (manifest, s) = built()
        val full = s.games[0]
        assertFalse(s.isSavesOnly(full.id))
        val only = s.toggle(full.id, SendPart.GAME)
        assertTrue(only.isSavesOnly(full.id))
        assertFalse(only.isSavesOnly("nope"))
        // The art and the details stay out even though they are ticked.
        assertEquals(200L + 50, only.gameBytes(full.id))
        val filtered = only.filter(manifest)
        val game = filtered.json.getJSONArray("games").getJSONObject(0)
        assertEquals(setOf(Item.BATTERY_SAVE, Item.STATE), (0 until game.getJSONArray("items").length()).map {
            game.getJSONArray("items").getJSONObject(it).getString("kind")
        }.toSet())
        assertFalse(game.has("metadata"))
        val match = game.getJSONObject("match")
        assertEquals("Full.sfc", match.getString("name"))
        assertEquals(1000L, match.getLong("size"))
        assertEquals(sha256(ByteArray(1000)), match.getString("sha256"))
        // Nothing of the saves ticked: not saves-only, and the game is left with its art.
        val none = only.toggle(full.id, SendPart.SAVE).toggle(full.id, SendPart.STATES)
        assertFalse(none.isSavesOnly(full.id))
    }

    @Test
    fun `play time alone lists no details, travels with Library Details off, and the games stay named (issue 1417)`() {
        val (built, s) = built()
        val bare = s.games[1]
        assertTrue(SendPart.DETAILS !in bare.parts.map { it.part })
        assertEquals(setOf("playtime_seconds"), built.json.getJSONArray("games").getJSONObject(1).getJSONObject("metadata").keys().asSequence().toSet())
        val out = s.toggle(bare.id, SendPart.DETAILS).filter(built)
        assertEquals(0L, out.json.getJSONArray("games").getJSONObject(1).getJSONObject("metadata").getLong("playtime_seconds"))
        assertEquals(built.roms, out.roms)
        // A game with no play time (running here) and Library Details off sends no metadata at all.
        lib.playingFiles = setOf(File(paths.roms(Console.SFC), "Full.sfc"))
        val (runningBuilt, rs) = built()
        val game = rs.toggle(rs.games[0].id, SendPart.DETAILS).filter(runningBuilt).json.getJSONArray("games").getJSONObject(0)
        assertFalse(game.has("metadata"))
        val noMeta = BuiltManifest(JSONObject(runningBuilt.json.toString()).apply {
            getJSONArray("games").getJSONObject(1).remove("metadata")
        }, runningBuilt.sources, emptyList())
        assertFalse(rs.toggle(rs.games[1].id, SendPart.DETAILS).filter(noMeta).json.getJSONArray("games").getJSONObject(1).has("metadata"))
    }
}
