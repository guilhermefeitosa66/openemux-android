package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.Paths
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Writing an import into the library and taking it back (issue 1179). */
class CarryOverStoreTest {
    private lateinit var root: File
    private lateinit var paths: Paths
    private lateinit var library: Library

    @Before
    fun setUp() {
        root = Files.createTempDirectory("carry-over").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
        paths.roms(Console.SFC).apply { mkdirs() }.let { dir -> listOf("Zelda.sfc", "Mario.sfc", "Gone.sfc").forEach { File(dir, it).writeText("rom") } }
        library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        runBlocking { library.scan() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val zelda get() = library.roms.value.single { it.baseName == "Zelda" }
    private val mario get() = library.roms.value.single { it.baseName == "Mario" }

    private fun preview(vararg changes: GameChange) = Preview(setOf(Source.ESDE), changes.size, changes.size, changes.toList(), 0, emptyList(), 0)

    @Test
    fun `an import fills, keeps an undo, and undo puts back only what it wrote`() {
        library.updateRom(zelda.key) { it.copy(lastPlayed = 1_000, info = mapOf("genre" to "RPG")) }
        library.playtimeFile(mario).apply { parentFile!!.mkdirs() }.writeText("100")
        assertNull(CarryOverStore.lastImport(library))

        val record = CarryOverStore.apply(
            library,
            preview(
                GameChange(zelda.key, favorite = true, lastPlayed = 5_000, playSeconds = 3_600, info = mapOf("developer" to "Nintendo", GameInfo.RATING to "4")),
                GameChange(mario.key, playSeconds = 7_200),
                GameChange("SFC/NotThere.sfc", favorite = true),
            ),
            now = 42,
        )
        assertEquals(42, record.at)
        assertEquals(listOf(zelda.key, mario.key), record.games.map { it.key })
        assertEquals(record, CarryOverStore.lastImport(library))
        val z = library.romMeta(zelda.key)
        assertTrue(z.favorite)
        assertEquals(5_000, z.lastPlayed)
        assertEquals(mapOf("genre" to "RPG", "developer" to "Nintendo", GameInfo.RATING to "4"), z.info)
        assertEquals(3_600, library.playtimeSeconds(zelda))
        assertEquals(7_200, library.playtimeSeconds(mario))
        assertEquals(UndoGame(mario.key, playSeconds = 100L to 7_200L), record.games[1])
        assertFalse(File(paths.internal, "carryover-undo.json.tmp").exists())

        // The player rates it and plays Mario afterwards: those stay.
        library.updateRom(zelda.key) { it.copy(info = it.info + (GameInfo.RATING to "5")) }
        library.playtimeFile(mario).writeText("7300")

        assertEquals(2, CarryOverStore.undo(library))
        val back = library.romMeta(zelda.key)
        assertFalse(back.favorite)
        assertEquals(1_000, back.lastPlayed)
        assertEquals(mapOf("genre" to "RPG", GameInfo.RATING to "5"), back.info)
        assertFalse(library.playtimeFile(zelda).exists())
        assertEquals(7_300, library.playtimeSeconds(mario))
        assertNull(CarryOverStore.lastImport(library))
        assertEquals(0, CarryOverStore.undo(library))
    }

    @Test
    fun `undo puts back an earlier play time, and skips a game gone since`() {
        library.playtimeFile(mario).apply { parentFile!!.mkdirs() }.writeText("100")
        CarryOverStore.apply(library, preview(GameChange(mario.key, playSeconds = 500), GameChange(zelda.key, favorite = true)))
        library.delete(zelda)
        assertEquals(1, CarryOverStore.undo(library))
        assertEquals(100, library.playtimeSeconds(mario))
    }

    @Test
    fun `an old preview is checked again against the game as it is now`() {
        val first = CarryOverStore.apply(library, preview(GameChange(zelda.key, info = mapOf("genre" to "RPG"))), now = 1)
        // Since the preview: Mario played longer, favored and given a developer by the player.
        library.playtimeFile(mario).apply { parentFile!!.mkdirs() }.writeText("9000")
        library.updateRom(mario.key) { it.copy(favorite = true, lastPlayed = 9_000, info = mapOf("developer" to "Me")) }
        val stale = preview(GameChange(mario.key, favorite = true, lastPlayed = 5_000, playSeconds = 3_600, info = mapOf("developer" to "Nintendo")))
        val record = CarryOverStore.apply(library, stale, now = 2)
        assertEquals(emptyList<UndoGame>(), record.games)
        assertEquals(9_000, library.playtimeSeconds(mario))
        assertEquals(mapOf("developer" to "Me"), library.romMeta(mario.key).info)
        // Nothing written: the first import can still be undone, and undoing it leaves Mario a favorite.
        assertEquals(first, CarryOverStore.lastImport(library))
        assertEquals(1, CarryOverStore.undo(library))
        assertTrue(library.romMeta(mario.key).favorite)
        assertTrue(library.romMeta(zelda.key).info.isEmpty())
    }

    @Test
    fun `a broken or missing record is no record`() {
        paths.carryOverUndo.apply { parentFile!!.mkdirs() }.writeText("{")
        assertNull(CarryOverStore.lastImport(library))
        assertNull(UndoRecord.fromJson("""{"at":1}"""))
        val record = UndoRecord(7, listOf(UndoGame("a", favorite = true, lastPlayed = 1L to 2L, info = mapOf("genre" to "RPG")), UndoGame("b")))
        assertEquals(record, UndoRecord.fromJson(record.toJson().toString()))
    }

    @Test
    fun `a batch update with nothing in it writes nothing`() {
        val before = library.meta.value
        library.updateRoms(emptyMap())
        assertEquals(before, library.meta.value)
    }
}
