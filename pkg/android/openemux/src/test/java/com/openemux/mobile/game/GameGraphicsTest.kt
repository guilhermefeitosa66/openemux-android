package com.openemux.mobile.game

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GraphicsKind
import com.openemux.mobile.data.GraphicsPicks
import com.openemux.mobile.data.GraphicsSettings
import com.retroarch.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The pause sheet's Graphics page as the game keeps it (issue 1531). */
class GameGraphicsTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("game-graphics").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun graphics(
        core: String = "dolphin", own: Map<String, String> = emptyMap(), console: Map<String, String> = emptyMap(),
        achievements: Boolean = false, hardcore: Boolean = false, height: Int = 1080, picks: File? = dir,
    ) = GameGraphics(Console.GC, core, "GC/Melee.iso", own, console, picks, achievements, hardcore, resumable = true, screenHeight = height) {}

    private fun drained(): List<GraphicsPicks.Pick> {
        // The pick is written on a thread of its own.
        repeat(50) { if (dir.listFiles()?.any { it.extension == "pick" } == true) return GraphicsPicks.drain(dir); Thread.sleep(20) }
        return GraphicsPicks.drain(dir)
    }

    @Test fun theTestIsOfferedOnlyWhenItCanRunSafely() {
        assertNull(graphics().testBlocked)
        assertEquals(R.string.graphics_test_off_hardcore, graphics(hardcore = true, achievements = true).testBlocked)
        assertEquals(R.string.graphics_test_off_achievements, graphics(achievements = true).testBlocked)
        assertEquals(R.string.graphics_test_off_restart, graphics(core = "pcsx2").testBlocked)
        // A small screen still compares the original with the next.
        assertNull(graphics(height = 300).testBlocked)
    }

    @Test fun aChangeIsTheGamesOwnSentToTheEngineAndKeptForTheLibrary() {
        val g = graphics(console = mapOf("dolphin_efb_scale" to "2"))
        val res = GraphicsSettings.find("dolphin", GraphicsKind.RESOLUTION)!!
        val sent = mutableListOf<String>()
        assertEquals("2", g.current(res))
        // Resolution applies live: no restart.
        assertFalse(g.set(res, "3", sent::add))
        assertEquals("3", g.current(res))
        assertEquals(listOf(GraphicsPicks.Pick("rom:GC/Melee.iso", mapOf("dolphin_efb_scale" to "3"), 0)), drained().map { it.copy(at = 0) })
        // Back to the console's: its value is what the engine gets.
        g.set(res, null, sent::add)
        assertEquals("2", g.current(res))
        assertEquals(listOf("SET_CORE_OPTION dolphin_efb_scale 3", "SET_CORE_OPTION dolphin_efb_scale 2"), sent)
        assertEquals(mapOf("dolphin_efb_scale" to null), drained().single().values)
    }

    @Test fun aSettingThatNeedsARestartIsKeptNotSentAndSaysSo() {
        val g = graphics()
        val widescreen = GraphicsSettings.find("dolphin", GraphicsKind.WIDESCREEN)!!
        val sent = mutableListOf<String>()
        assertTrue(g.set(widescreen, "enabled", sent::add))
        assertTrue(g.setForConsole(widescreen, "enabled", sent::add))
        g.set(widescreen, null, sent::add)
        // The restart puts it in place: a core reading a restart-only option mid-game could draw it half applied.
        assertEquals(emptyList<String>(), sent)
        // Kept for the library all the same, and on disk before a restart's quit.
        g.flush()
        assertEquals(3, GraphicsPicks.drain(dir).size)
    }

    @Test fun aResetSendsTheCoresDefaultAndNothingWhenItIsNotKnown() {
        val res = GraphicsSettings.find("dolphin", GraphicsKind.RESOLUTION)!!
        val sent = mutableListOf<String>()
        graphics(own = mapOf("dolphin_efb_scale" to "3"), picks = null).set(res, null, sent::add)
        assertEquals(listOf("SET_CORE_OPTION dolphin_efb_scale ${res.default}"), sent)
        // ParaLLEl's default is not known: a reset sends nothing, the restart puts the core's own back.
        val parallel = GraphicsSettings.find("parallel_n64", GraphicsKind.RESOLUTION)!!
        sent.clear()
        graphics(core = "parallel_n64", picks = null).set(parallel, null, sent::add)
        assertEquals(emptyList<String>(), sent)
        graphics(picks = null).flush()
    }

    /** An engine for [BestSettings] that answers every command and holds 300 frames a second at any resolution. */
    private fun engine(block: java.util.concurrent.CountDownLatch? = null): BestSettings {
        var clock = 0L
        var frames = 0L
        return BestSettings({ c, _ ->
            block?.await()
            when (c) {
                "GET_OPTION frame_count" -> "frame_count\t${frames}"
                else -> "OK"
            }
        }, now = { clock }, sleep = { clock += it; frames += it * 300 / 1000 })
    }

    @Test fun theTestRunsOnItsOwnAndEndsWithItsResult() {
        val g = graphics()
        val ended = java.util.concurrent.CountDownLatch(1)
        g.startTest(engine()) { it(); if (g.test !is TestState.Running) ended.countDown() }
        assertTrue(ended.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val done = g.test as TestState.Done
        assertEquals("3", done.result.choice.value)
    }

    @Test fun closingTheSheetDuringATestCancelsItAndResumesOnlyOnceTheGameIsBack() {
        val g = graphics()
        val gate = java.util.concurrent.CountDownLatch(1)
        val resumed = java.util.concurrent.CountDownLatch(1)
        g.startTest(engine(gate)) { it() }
        assertTrue(g.test is TestState.Running)
        // A second start while one runs does nothing.
        g.startTest(engine()) { it() }
        var early = false
        g.leave { early = gate.count > 0; resumed.countDown() }
        gate.countDown()
        assertTrue(resumed.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse("resumed before the test put the game back", early)
        assertEquals(TestState.Idle, g.test)
        // With nothing running, leaving resumes at once.
        var now = false
        g.leave { now = true }
        assertTrue(now)
    }

    @Test fun aCoreWithNoResolutionStartsNoTest() {
        val g = graphics(core = "melonds")
        g.startTest(engine()) { it() }
        assertEquals(TestState.Idle, g.test)
    }

    @Test fun applyingToTheConsoleGivesUpTheGamesOwnValue() {
        val g = graphics(own = mapOf("dolphin_efb_scale" to "1"))
        val res = GraphicsSettings.find("dolphin", GraphicsKind.RESOLUTION)!!
        val sent = mutableListOf<String>()
        assertFalse(g.setForConsole(res, "3", sent::add))
        assertEquals(emptyMap<String, String>(), g.own)
        assertEquals(mapOf("dolphin_efb_scale" to "3"), g.consoleValues)
        assertEquals("console:GC", drained().single().target)
        assertEquals(listOf("SET_CORE_OPTION dolphin_efb_scale 3"), sent)
        assertEquals(GraphicsSettings.of("dolphin"), g.settings)
    }
}
