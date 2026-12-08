package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GameInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ES-DE's game lists (issue 1179). */
class EsDeReaderTest {
    private fun read(vararg files: SourceFile) = EsDeReader.read(files.map { it to CarryOverFiles.readText(it)!! }, UTC)

    private val list = """<?xml version="1.0"?>
<alternativeEmulator>
	<label>Snes9x</label>
</alternativeEmulator>
<gameList>
	<game>
		<path>./Chrono Trigger (USA).sfc</path>
		<name>Chrono Trigger</name>
		<desc>A long story.</desc>
		<rating>0.8</rating>
		<releasedate>19950311T000000</releasedate>
		<developer>Square</developer>
		<publisher>Square</publisher>
		<genre>RPG</genre>
		<players>1</players>
		<favorite>true</favorite>
		<playcount>3</playcount>
		<lastplayed>20230102T131415</lastplayed>
	</game>
	<game>
		<path>./sub/Nothing.sfc</path>
		<name>Nothing</name>
	</game>
	<game>
		<name>No path</name>
		<favorite>true</favorite>
	</game>
	<folder><path>./sub</path><favorite>true</favorite></folder>
</gameList>
"""

    @Test
    fun `a game brings favorite, last played, rating and details, and nothing it has no place for`() {
        val r = read(file("ES-DE/gamelists/snes/gamelist.xml", list))
        assertTrue(r.found)
        assertEquals(0, r.unreadable)
        val game = r.games.single()
        assertEquals(Console.SFC, game.console)
        assertEquals(listOf("Chrono Trigger (USA).sfc"), game.names)
        assertTrue(game.favorite)
        assertEquals(1672665255000L, game.lastPlayed)
        assertEquals(0L, game.playSeconds)
        assertEquals(
            mapOf("genre" to "RPG", "players" to "1", "developer" to "Square", "publisher" to "Square", "release_date" to "1995-03-11", GameInfo.RATING to "4"),
            game.info,
        )
    }

    @Test
    fun `a list in a folder with no system name, or a self-closed one`() {
        val r = read(
            file("gamelist.xml", "<gameList><game><path>./A.gb</path><favorite>TRUE</favorite></game></gameList>"),
            file("gamelists/amiga/gamelist.xml", "<gameList/>"),
        )
        assertNull(r.games.single().console)
        assertEquals(0, r.unreadable)
    }

    @Test
    fun `broken lists and entities are refused and counted`() {
        val r = read(
            file("gamelists/nes/gamelist.xml", "<gameList><game>"),
            file("gamelists/gb/gamelist.xml", "<roms/>"),
            file("gamelists/gba/gamelist.xml", "<gameList><game><path>&xxe;</path><favorite>true</favorite></game></gameList>"),
        )
        assertEquals(3, r.unreadable)
        assertEquals(emptyList<ImportedGame>(), r.games)
        assertFalse(EsDeReader.read(emptyList()).found)
    }

    @Test
    fun `ratings become stars`() {
        assertEquals("1", EsDeReader.stars("0.1"))
        assertEquals("3", EsDeReader.stars("0.5"))
        assertEquals("5", EsDeReader.stars("1"))
        assertEquals("5", EsDeReader.stars("7"))
        listOf(null, "", "0", "-1", "NaN", "good").forEach { assertEquals(it, "", EsDeReader.stars(it)) }
    }

    @Test
    fun `dates are read or left empty`() {
        assertEquals("1991-08-21", EsDeReader.releaseDate("19910821T000000"))
        assertEquals("1991-08-21", EsDeReader.releaseDate("19910821"))
        listOf(null, "", "00000000T000000", "19911321T000000", "19910800T000000", "x19910821").forEach { assertEquals(it, "", EsDeReader.releaseDate(it)) }
        assertEquals(0L, EsDeReader.lastPlayed("20231345T990000", UTC))
        assertEquals(0L, EsDeReader.lastPlayed("not-a-date", UTC))
        assertEquals(0L, EsDeReader.lastPlayed(null, UTC))
    }
}
