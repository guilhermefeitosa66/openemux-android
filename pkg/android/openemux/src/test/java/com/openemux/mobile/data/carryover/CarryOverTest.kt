package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.RomMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Matching another app's entries to the library and what the preview counts (issue 1179). */
class CarryOverTest {
    private val zelda = rom(Console.SFC, "Zelda (USA).sfc")
    private val tetrisGb = rom(Console.GB, "Tetris.gb")
    private val tetrisNes = rom(Console.FC, "Tetris.nes")
    private val mario = rom(Console.FC, "Mario.zip")
    private val roms = listOf(zelda, tetrisGb, tetrisNes, mario)

    private fun game(console: Console?, vararg names: String, play: Long = 0, last: Long = 0, fav: Boolean = false, info: Map<String, String> = emptyMap()) =
        ImportedGame(Source.ESDE, console, names.toList(), play, last, fav, info)

    @Test
    fun `the file name first, then its stem, case aside, in the console it says`() {
        assertSame(zelda, CarryOver.match(game(Console.SFC, "zelda (usa).SFC"), roms))
        assertSame(zelda, CarryOver.match(game(Console.SFC, "Zelda (USA).smc"), roms))
        assertSame(zelda, CarryOver.match(game(Console.SFC, "Zelda (USA)"), roms))
        assertSame(tetrisGb, CarryOver.match(game(Console.GB, "Tetris.gb"), roms))
        assertNull(CarryOver.match(game(Console.GBA, "Zelda (USA).sfc"), roms))
        // An archive member: the archive is the game in the library.
        assertSame(mario, CarryOver.match(game(Console.FC, "Mario.zip", "Super Mario Bros (World).nes"), roms))
        assertSame(mario, CarryOver.match(game(Console.FC, "Other.zip", "Mario.nes"), roms))
    }

    @Test
    fun `without a console a name must point at one game`() {
        assertSame(zelda, CarryOver.match(game(null, "Zelda (USA)"), roms))
        assertNull(CarryOver.match(game(null, "Tetris"), roms))
        assertSame(tetrisNes, CarryOver.match(game(null, "Tetris.nes"), roms))
        assertNull(CarryOver.match(game(null, "Metroid"), roms))
    }

    @Test
    fun `entries of one game merge, and only what would change counts`() {
        val meta = mapOf(
            zelda.key to RomMeta(favorite = false, lastPlayed = 5_000, info = mapOf(GameInfo.RATING to "2", "genre" to "Adventure")),
            tetrisGb.key to RomMeta(favorite = true, lastPlayed = 9_000),
        )
        val read = ReadResult(
            listOf(
                game(Console.SFC, "Zelda (USA).sfc", last = 1_000, fav = true, info = mapOf(GameInfo.RATING to "4", "developer" to "Nintendo", "genre" to "Adventure")),
                game(null, "Zelda (USA)", play = 3_600, last = 8_000, info = mapOf("developer" to "Someone else", "publisher" to "Nintendo")),
                game(Console.GB, "Tetris.gb", play = 100, last = 2_000, fav = true),
                game(Console.FC, "Mario.zip", play = 50, info = mapOf("genre" to "Platform")),
                game(Console.GBA, "Unknown.gba", fav = true),
                game(Console.GBA, "unknown.GBA", fav = true),
                game(null, "Unknown.gba", play = 60),
                game(null, "Tetris", play = 10),
            ),
            setOf(Source.ESDE, Source.RETROARCH), unreadable = 2,
        )
        val p = CarryOver.preview(read, roms, { meta[it] ?: RomMeta() }, { if (it == tetrisGb) 500L else if (it == mario) 60L else 0L })

        assertEquals(
            GameChange(zelda.key, favorite = true, lastPlayed = 8_000, playSeconds = 3_600, info = mapOf("developer" to "Nintendo", "publisher" to "Nintendo")),
            p.changes.single { it.key == zelda.key },
        )
        // Tetris (GB) is a favorite already, played later and longer here: nothing to change. Mario only gets its genre.
        assertEquals(listOf(zelda.key, mario.key), p.changes.map { it.key })
        assertEquals(GameChange(mario.key, info = mapOf("genre" to "Platform")), p.changes[1])
        assertEquals(3, p.matched)
        assertEquals(5, p.found)
        assertEquals(listOf(Unmatched(Console.GBA, "Unknown.gba"), Unmatched(null, "Tetris")), p.unmatched)
        assertEquals(1, p.kept)
        assertEquals(2, p.unreadable)
        assertEquals(1, p.playTime)
        assertEquals(1, p.lastPlayed)
        assertEquals(1, p.favorites)
        assertEquals(0, p.ratings)
        assertEquals(2, p.details)
    }

    @Test
    fun `a rating fills an unrated game`() {
        val read = ReadResult(listOf(game(Console.SFC, "Zelda (USA).sfc", info = mapOf(GameInfo.RATING to "5"))), setOf(Source.ESDE), 0, truncated = true)
        val p = CarryOver.preview(read, roms, { RomMeta() }, { 0L })
        assertTrue(p.truncated)
        assertEquals(1, p.ratings)
        assertEquals(0, p.details)
        assertTrue(GameChange("x").isEmpty)
    }

    @Test
    fun `writing a change fills, never empties`() {
        val before = RomMeta(favorite = true, lastPlayed = 9_000, info = mapOf("genre" to "RPG"))
        val after = CarryOver.applied(before, GameChange("k", favorite = false, lastPlayed = 1_000, info = mapOf("genre" to "Action", "developer" to "Square")))
        assertEquals(RomMeta(favorite = true, lastPlayed = 9_000, info = mapOf("genre" to "RPG", "developer" to "Square")), after)
        assertEquals(2_000, CarryOver.applied(RomMeta(lastPlayed = 1_000), GameChange("k", lastPlayed = 2_000)).lastPlayed)
        assertTrue(CarryOver.applied(RomMeta(), GameChange("k", favorite = true)).favorite)
    }
}
