package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** RetroArch's playlists and runtime logs (issue 1179). */
class RetroArchReaderTest {
    private fun playlist(vararg items: Pair<String, String?>) = """{"version":"1.5","items":[${
        items.joinToString(",") { (path, db) -> """{"path":${org.json.JSONObject.quote(path)},"label":"x"${db?.let { ""","db_name":"$it"""" } ?: ""}}""" }
    }]}"""

    private fun log(runtime: String, last: String = "2023-01-02 13:14:15") = """{"version":"1.0","runtime":"$runtime","last_played":"$last"}"""

    private fun read(vararg files: SourceFile) = RetroArchReader.read(files.map { it to CarryOverFiles.readText(it)!! }, UTC)

    @Test
    fun `a playlist or db_name names its console`() {
        assertEquals(Console.SFC, RetroArchReader.consoleOf("Nintendo - Super Nintendo Entertainment System.lpl"))
        assertEquals(Console.MD, RetroArchReader.consoleOf("Sega - Mega Drive - Genesis"))
        assertEquals(Console.MCD, RetroArchReader.consoleOf("Sega - Mega-CD - Sega CD.lpl"))
        assertEquals(Console.ARCADE, RetroArchReader.consoleOf("MAME 2003-Plus.lpl"))
        assertNull(RetroArchReader.consoleOf("My games.lpl"))
        assertNull(RetroArchReader.consoleOf(null))
    }

    @Test
    fun `an archive member gives both names, a plain path its file`() {
        assertEquals(listOf("Mario.zip", "Mario (USA).sfc"), RetroArchReader.namesOf("/sdcard/roms/Mario.zip#Mario (USA).sfc"))
        assertEquals(listOf("Zelda.sfc"), RetroArchReader.namesOf("C:\\roms\\snes\\Zelda.sfc"))
        assertEquals(listOf("Track #1.cue"), RetroArchReader.namesOf("/roms/Track #1.cue"))
        assertEquals(emptyList<String>(), RetroArchReader.namesOf(""))
    }

    @Test
    fun `runtime and last played are read, anything else is nothing`() {
        assertEquals(3723L, RetroArchReader.runtimeSeconds("1:02:03"))
        assertEquals(360000L, RetroArchReader.runtimeSeconds("100:00:00"))
        listOf(null, "", "1:02", "a:b:c", "1:60:00", "1:00:60", "-1:00:00").forEach { assertNull(it, RetroArchReader.runtimeSeconds(it)) }
        assertEquals(1672665255000L, RetroArchReader.lastPlayed("2023-01-02 13:14:15", UTC))
        assertEquals(0L, RetroArchReader.lastPlayed("2023-13-45 99:00:00", UTC))
        assertEquals(0L, RetroArchReader.lastPlayed("yesterday", UTC))
        assertEquals(0L, RetroArchReader.lastPlayed(null, UTC))
    }

    @Test
    fun `favorites come from content_favorites, with their console`() {
        val r = read(
            file("playlists/content_favorites.lpl", playlist("/roms/Zelda.sfc" to "Nintendo - Super Nintendo Entertainment System.lpl", "/roms/odd.bin" to null)),
        )
        assertTrue(r.found)
        assertEquals(
            listOf(
                ImportedGame(Source.RETROARCH, Console.SFC, listOf("Zelda.sfc"), favorite = true),
                ImportedGame(Source.RETROARCH, null, listOf("odd.bin"), favorite = true),
            ),
            r.games,
        )
    }

    @Test
    fun `a playlist alone brings nothing, and history is skipped`() {
        val r = read(
            file("playlists/Nintendo - Game Boy.lpl", playlist("/roms/Tetris.gb" to null)),
            file("playlists/content_history.lpl", "not json at all"),
            file("playlists/content_music_history.lpl", "not json either"),
        )
        assertTrue(r.found)
        assertEquals(emptyList<ImportedGame>(), r.games)
        assertEquals(0, r.unreadable)
    }

    @Test
    fun `per-core logs add up, take the console of the playlist and the latest date`() {
        val r = read(
            file("playlists/Nintendo - Game Boy.lpl", playlist("/roms/Tetris (World).gb" to "Nintendo - Game Boy.lpl")),
            file("playlists/logs/Gambatte/Tetris (World).lrtl", log("1:00:00", "2023-01-01 10:00:00")),
            file("playlists/logs/SameBoy/Tetris (World).lrtl", log("0:30:00", "2023-02-01 10:00:00")),
        )
        val game = r.games.single()
        assertEquals(Console.GB, game.console)
        assertEquals(listOf("Tetris (World)", "Tetris (World).gb"), game.names)
        assertEquals(5400L, game.playSeconds)
        assertEquals(RetroArchReader.lastPlayed("2023-02-01 10:00:00", UTC), game.lastPlayed)
    }

    @Test
    fun `the aggregate log wins over the per-core ones`() {
        val r = read(
            file("logs/Doom.lrtl", log("2:00:00")),
            file("logs/PrBoom/Doom.lrtl", log("1:00:00")),
            file("logs/Other/Doom.lrtl", log("1:00:00")),
        )
        assertEquals(7200L, r.games.single().playSeconds)
        assertNull(r.games.single().console)
    }

    @Test
    fun `the Runtime Logs folder picked itself has the aggregate logs at its top`() {
        val r = read(
            file("Doom.lrtl", log("2:00:00")),
            file("PrBoom/Doom.lrtl", log("1:00:00")),
            file("Other/Doom.lrtl", log("1:00:00")),
        )
        assertEquals(7200L, r.games.single().playSeconds)
    }

    @Test
    fun `a log of an archive's member also carries the archive's name`() {
        val r = read(
            file("playlists/snes.lpl", playlist("/roms/smw.zip#Super Mario World (USA).sfc" to "Nintendo - Super Nintendo Entertainment System.lpl")),
            file("playlists/logs/Snes9x/Super Mario World (USA).lrtl", log("1:00:00")),
        )
        val game = r.games.single()
        assertEquals(listOf("Super Mario World (USA)", "smw.zip", "Super Mario World (USA).sfc"), game.names)
        assertEquals(Console.SFC, game.console)
    }

    @Test
    fun `a stem two consoles share gives no console`() {
        val r = read(
            file("playlists/a.lpl", playlist("/roms/Tetris.gb" to "Nintendo - Game Boy.lpl", "/roms/Tetris.nes" to "Nintendo - Nintendo Entertainment System.lpl")),
            file("playlists/logs/Tetris.lrtl", log("0:10:00")),
        )
        assertNull(r.games.single().console)
    }

    @Test
    fun `broken files are counted, empty logs dropped, nothing at all is not found`() {
        val r = read(
            file("playlists/bad.lpl", "{"),
            file("playlists/logs/bad.lrtl", "{\"runtime\":\"soon\"}"),
            file("playlists/logs/zero.lrtl", log("0:00:00", "never")),
            file("playlists/odd.lpl", """{"items":[1, {"path":""}]}"""),
        )
        assertEquals(2, r.unreadable)
        assertEquals(emptyList<ImportedGame>(), r.games)
        assertFalse(RetroArchReader.read(emptyList(), UTC).found)
    }
}
