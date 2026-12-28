package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Graphics settings changed in game reach the library (issue 1531), for a game or for its whole console. */
class GraphicsPicksTest {
    private lateinit var root: File
    private lateinit var paths: Paths
    private val dir get() = paths.graphicsPicks

    private val melee = "GC/Melee.iso"
    private val zelda = "GC/Zelda.iso"
    private val rom = Rom(melee, Console.GC, File("Melee.iso"), "Melee")

    @Before
    fun setUp() {
        root = Files.createTempDirectory("graphics-picks").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)

    @Test fun aRecordedPickComesBackOnceOldestFirstWithItsClears() {
        assertTrue(GraphicsPicks.record(dir, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to "3"), at = 20))
        GraphicsPicks.record(dir, GraphicsPicks.console(Console.GC), mapOf("dolphin_efb_scale" to null), at = 10)
        assertEquals(
            listOf(
                GraphicsPicks.Pick("console:GC", mapOf("dolphin_efb_scale" to null), 10),
                GraphicsPicks.Pick("rom:$melee", mapOf("dolphin_efb_scale" to "3"), 20),
            ),
            GraphicsPicks.drain(dir),
        )
        assertEquals(emptyList<GraphicsPicks.Pick>(), GraphicsPicks.drain(dir))
        assertEquals(emptyList<GraphicsPicks.Pick>(), GraphicsPicks.drain(File(root, "nowhere")))
    }

    @Test fun aFileThatIsNotAPickIsDroppedAndAStaleWriteToo() {
        dir.mkdirs()
        File(dir, "1-1.pick").writeText("not json")
        File(dir, "2-2.pick").writeText("""{"target":"elsewhere:x","values":{},"at":2}""")
        val orphan = File(dir, "3-3.tmp").apply { writeText("{") }
        GraphicsPicks.record(dir, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to "2"), at = 4)
        assertEquals(1, GraphicsPicks.drain(dir, now = orphan.lastModified() + 1_000).size)
        assertTrue(orphan.exists())
        GraphicsPicks.drain(dir, now = orphan.lastModified() + 120_000)
        assertFalse(orphan.exists())
    }

    @Test fun aPickThatCannotBeWrittenReportsItAndThrowsNothing() {
        val blocked = File(root, "file").apply { writeText("") }
        assertFalse(GraphicsPicks.record(blocked, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to "2")))
    }

    @Test fun aGamesPickIsItsOwnAndAClearGoesBackToTheConsole() {
        val lib = library()
        lib.updateConsole(Console.GC) { it.copy(options = it.options + ("dolphin_efb_scale" to "2")) }
        assertEquals(mapOf("dolphin_efb_scale" to "2"), lib.graphicsValues(rom))
        GraphicsPicks.record(dir, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to "4", "dolphin_widescreen_hack" to "enabled"), at = 1)
        lib.absorbGraphicsPicks()
        assertEquals(mapOf("dolphin_efb_scale" to "4", "dolphin_widescreen_hack" to "enabled"), lib.romOptions(rom))
        assertEquals(mapOf("dolphin_efb_scale" to "4", "dolphin_widescreen_hack" to "enabled"), lib.graphicsValues(rom))
        GraphicsPicks.record(dir, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to null), at = 2)
        lib.absorbGraphicsPicks()
        assertEquals(mapOf("dolphin_efb_scale" to "2", "dolphin_widescreen_hack" to "enabled"), lib.graphicsValues(rom))
        // Another core reads nothing of Dolphin's values.
        assertEquals(emptyMap<String, String>(), lib.graphicsValues(rom, "azahar"))
    }

    @Test fun aConsolePickIsEveryGamesAndTheGamesOwnValueOfItGivesWay() {
        val lib = library()
        lib.updateRom(melee) { it.copy(options = mapOf("dolphin_efb_scale" to "1", "dolphin_max_anisotropy" to "4")) }
        lib.updateRom(zelda) { it.copy(options = mapOf("dolphin_max_anisotropy" to "2")) }
        lib.updateRom("WII/Brawl.wbfs") { it.copy(options = mapOf("dolphin_efb_scale" to "1")) }
        GraphicsPicks.record(dir, GraphicsPicks.console(Console.GC), mapOf("dolphin_efb_scale" to "3"))
        lib.absorbGraphicsPicks()
        assertEquals("3", lib.consoleSettings(Console.GC).options["dolphin_efb_scale"])
        assertEquals(mapOf("dolphin_max_anisotropy" to "4"), lib.romMeta(melee).options)
        assertEquals(mapOf("dolphin_max_anisotropy" to "2"), lib.romMeta(zelda).options)
        // The Wii is another console: its game keeps its own.
        assertEquals(mapOf("dolphin_efb_scale" to "1"), lib.romMeta("WII/Brawl.wbfs").options)
    }

    @Test fun picksForAConsoleThisBuildDoesNotKnowAreDropped() {
        val lib = library()
        GraphicsPicks.record(dir, "rom:XYZ/game.bin", mapOf("dolphin_efb_scale" to "3"))
        GraphicsPicks.record(dir, "console:XYZ", mapOf("dolphin_efb_scale" to "3"))
        lib.absorbGraphicsPicks()
        assertEquals(emptyMap<String, RomMeta>(), lib.meta.value.roms)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun aGamesOwnValuesOutliveTheProcessAndAScanAbsorbsPicks() = runBlocking {
        GraphicsPicks.record(dir, GraphicsPicks.rom(melee), mapOf("dolphin_efb_scale" to "3"))
        library().scan()
        assertEquals(mapOf("dolphin_efb_scale" to "3"), library().romOptions(rom))
        // A game with none writes no options at all.
        library().updateRom(zelda) { it.copy(favorite = true) }
        val saved = paths.meta.readText()
        assertTrue(saved.contains("\"options\":{\"dolphin_efb_scale\":\"3\"}"))
        assertEquals(1, Regex("\"options\"").findAll(saved).count())
    }
}
