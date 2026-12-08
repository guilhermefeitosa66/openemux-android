package com.openemux.mobile.data

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A game's play status in the library (issue 1177): set by the player, filled in by awards, kept in meta.json. */
class LibraryStatusTest {
    private lateinit var root: File
    private lateinit var paths: Paths

    @Before
    fun setUp() {
        root = Files.createTempDirectory("library-status").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)

    private fun rom(key: String) = Rom(key, Console.GBA, File(root, key), key)

    private fun stored(key: String): JSONObject = JSONObject(paths.meta.readText()).getJSONObject("roms").getJSONObject(key)

    @Test
    fun `the player sets, changes and clears a status on one game or many`() {
        val library = library()
        library.updateRom("GBA/a.gba") { it.copy(info = mapOf(GameInfo.RATING to "4"), statusAuto = true) }
        library.setStatus(listOf("GBA/a.gba", "GBA/b.gba"), PlayStatus.PLAYING)
        assertEquals(PlayStatus.PLAYING, library.romMeta("GBA/a.gba").status)
        assertEquals(PlayStatus.PLAYING, library.romMeta("GBA/b.gba").status)
        // The player's own: the automatic mark goes, the other fields stay.
        assertFalse(library.romMeta("GBA/a.gba").statusAuto)
        assertEquals("4", library.romMeta("GBA/a.gba").info[GameInfo.RATING])
        assertEquals("playing", stored("GBA/a.gba").getJSONObject("info").getString("status"))
        assertFalse(stored("GBA/a.gba").has("statusAuto"))

        library.setStatus(listOf("GBA/a.gba"), null)
        assertNull(library.romMeta("GBA/a.gba").status)
        assertFalse(GameInfo.STATUS in library.romMeta("GBA/a.gba").info)
        assertEquals(PlayStatus.PLAYING, library.romMeta("GBA/b.gba").status)

        // Nothing selected: nothing written.
        paths.meta.delete()
        library.setStatus(emptyList(), PlayStatus.DROPPED)
        assertFalse(paths.meta.exists())
    }

    @Test
    fun `awards fill in empty and automatic statuses and leave the player's alone`() {
        val library = library()
        val empty = rom("GBA/empty.gba")
        val auto = rom("GBA/auto.gba")
        val chosen = rom("GBA/chosen.gba")
        val none = rom("GBA/none.gba")
        library.setStatus(listOf(chosen.key), PlayStatus.PLAYING)
        library.suggestStatuses(listOf(auto)) { "beaten-softcore" }
        assertEquals(PlayStatus.BEATEN, library.romMeta(auto.key).status)
        assertTrue(library.romMeta(auto.key).statusAuto)
        assertTrue(stored(auto.key).getBoolean("statusAuto"))

        val awards = mapOf(empty.key to "completed", auto.key to "mastered", chosen.key to "mastered")
        library.suggestStatuses(listOf(empty, auto, chosen, none)) { awards[it.key] }
        assertEquals(PlayStatus.COMPLETED, library.romMeta(empty.key).status)
        assertEquals(PlayStatus.MASTERED, library.romMeta(auto.key).status)
        assertEquals(PlayStatus.PLAYING, library.romMeta(chosen.key).status)
        assertFalse(library.romMeta(chosen.key).statusAuto)
        assertNull(library.romMeta(none.key).status)

        // Nothing to change: nothing written.
        paths.meta.delete()
        library.suggestStatuses(listOf(empty, auto, chosen, none)) { awards[it.key] }
        assertFalse(paths.meta.exists())
    }

    @Test
    fun `a status the player cleared is not filled in again until they set one`() {
        val library = library()
        val game = rom("GBA/a.gba")
        library.suggestStatuses(listOf(game)) { "beaten-softcore" }
        library.setStatus(listOf(game.key), null)
        assertTrue(library.romMeta(game.key).statusCleared)
        assertTrue(stored(game.key).getBoolean("statusCleared"))
        library.suggestStatuses(listOf(game)) { "mastered" }
        assertNull(library.romMeta(game.key).status)
        assertTrue(library()
            .romMeta(game.key).statusCleared)
        library.setStatus(listOf(game.key), PlayStatus.PLAYING)
        assertFalse(library.romMeta(game.key).statusCleared)
        assertFalse(stored(game.key).has("statusCleared"))
    }

    @Test
    fun `the status and its automatic mark survive a restart`() {
        val library = library()
        library.suggestStatuses(listOf(rom("GBA/a.gba"))) { "mastered" }
        library.setStatus(listOf("GBA/b.gba"), PlayStatus.WANT_TO_PLAY)
        library.flushMeta()
        val again = library()
        assertEquals(PlayStatus.MASTERED, again.romMeta("GBA/a.gba").status)
        assertTrue(again.romMeta("GBA/a.gba").statusAuto)
        assertEquals(PlayStatus.WANT_TO_PLAY, again.romMeta("GBA/b.gba").status)
        assertFalse(again.romMeta("GBA/b.gba").statusAuto)
    }
}
