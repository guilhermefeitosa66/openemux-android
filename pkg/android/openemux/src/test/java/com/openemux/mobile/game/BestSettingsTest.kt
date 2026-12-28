package com.openemux.mobile.game

import com.openemux.mobile.data.GraphicsKind
import com.openemux.mobile.data.GraphicsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** *Find the best settings* (issue 1531) measures, recommends and leaves the game as it was. */
class BestSettingsTest {
    private val dolphin = GraphicsSettings.find("dolphin", GraphicsKind.RESOLUTION)!!
    private val candidates = GraphicsSettings.candidates("dolphin", 1440)

    /**
     * An engine whose speed at each Dolphin scale is [fpsAt] (fast-forwarded) or [normal] (at normal speed), on a clock
     * that only moves when the test sleeps. It answers the commands the test sends and keeps what they did.
     */
    private class Engine(
        val fpsAt: Map<String, Double>, val normal: Double = 60.0,
        val fail: Set<String> = emptySet(), val silent: Set<String> = emptySet(),
    ) {
        var clock = 0L
        var frames = 0.0
        var paused = true
        var fast = false
        var muted = false
        var skip = true
        var scale = "2"
        var rolledBack = 0
        val sent = mutableListOf<String>()

        fun sleep(ms: Long) {
            // A frame skipped while fast-forwarding is not drawn: the test must have turned the skip off.
            if (!paused && fast) assertFalse("measured with the frame skip on", skip)
            if (!paused) frames += ms / 1000.0 * (if (fast) fpsAt.getValue(scale) else normal)
            clock += ms
        }

        fun ask(command: String, timeoutMs: Int): String? {
            sent += command
            val name = command.substringBefore(' ')
            if (silent.any { command.startsWith(it) }) return null
            if (fail.any { command.startsWith(it) }) return "$name ERROR no"
            val arg = command.substringAfter(' ', "")
            when {
                command == "CHECKPOINT_STATE" -> assertTrue(timeoutMs >= 3000)
                command == "ROLLBACK_STATE" -> rolledBack++
                name == "SET_CORE_OPTION" -> scale = arg.substringAfter(' ')
                name == "SET_OPTION" -> {
                    val on = arg.endsWith(" on")
                    when (arg.substringBefore(' ')) {
                        "pause" -> paused = on
                        // As runloop_set_fastmotion: no change of speed while paused.
                        "fast_forward" -> if (paused && fast != on) return "SET_OPTION ERROR fast_forward could not be turned ${if (on) "on" else "off"}" else fast = on
                        "mute" -> muted = on
                        "fastforward_frameskip" -> skip = on
                    }
                }
                command == "GET_OPTION frame_count" -> return "frame_count\t${frames.toLong()}\n"
                command == "GET_OPTION mute" -> return "mute\t${if (muted) "on" else "off"}\n"
                command == "GET_OPTION fastforward_frameskip" -> return "fastforward_frameskip\t${if (skip) "on" else "off"}\n"
            }
            return "$name OK"
        }
    }

    private fun run(engine: Engine, cancelAfter: Int = Int.MAX_VALUE, current: String? = "2"): BestSettings.Result {
        var steps = 0
        return BestSettings(engine::ask, now = { engine.clock }, sleep = engine::sleep).run(
            dolphin, candidates, current, cancelled = { steps >= cancelAfter }, progress = { _, _ -> steps++ },
        )
    }

    private fun assertRestored(engine: Engine, scale: String, muted: Boolean = false) {
        assertEquals(scale, engine.scale)
        assertTrue(engine.paused)
        assertFalse(engine.fast)
        assertEquals(muted, engine.muted)
        assertTrue("the frame skip put back", engine.skip)
        assertEquals("ROLLBACK_STATE", engine.sent.last { it.contains("STATE") })
    }

    @Test fun theHighestThatHoldsFullSpeedWithHeadroomIsRecommendedAndTheFirstShortEndsTheTest() {
        val engine = Engine(mapOf("1" to 200.0, "2" to 120.0, "3" to 70.0, "4" to 40.0))
        val r = run(engine) as BestSettings.Result.Recommended
        assertEquals("2", r.choice.value)
        assertEquals("3", r.next!!.value)
        assertEquals(60, r.rate)
        assertEquals(listOf(true, true, false), r.samples.map { it.passed })
        assertFalse(r.noneHeld)
        // 4x was never tried.
        assertFalse(engine.sent.contains("SET_CORE_OPTION dolphin_efb_scale 4"))
        assertRestored(engine, "2")
    }

    @Test fun everyCandidateHoldingRecommendsTheHighest() {
        val engine = Engine(mapOf("1" to 300.0, "2" to 300.0, "3" to 300.0, "4" to 300.0), normal = 50.0)
        val r = run(engine) as BestSettings.Result.Recommended
        assertEquals("4", r.choice.value)
        assertNull(r.next)
        assertEquals(50, r.rate)
        assertRestored(engine, "2")
    }

    @Test fun noneHoldingRecommendsTheOriginal() {
        val engine = Engine(mapOf("1" to 50.0, "2" to 40.0, "3" to 30.0, "4" to 20.0), normal = 30.0)
        val r = run(engine, current = null) as BestSettings.Result.Recommended
        assertEquals("1", r.choice.value)
        assertTrue(r.noneHeld)
        // Left at the core's default, it is put back to that default.
        assertRestored(engine, dolphin.default!!)
    }

    @Test fun aCancelledTestPutsEverythingBack() {
        val engine = Engine(mapOf("1" to 200.0, "2" to 200.0, "3" to 200.0, "4" to 200.0))
        engine.muted = true
        assertEquals(BestSettings.Result.Cancelled, run(engine, cancelAfter = 2))
        assertRestored(engine, "2", muted = true)
    }

    @Test fun anEngineThatCannotKeepAStateIsNotTested() {
        val engine = Engine(emptyMap(), fail = setOf("CHECKPOINT_STATE"))
        val log = mutableListOf<String>()
        assertEquals(BestSettings.Result.Failed, BestSettings(engine::ask, log = { log += it }).run(dolphin, candidates, "2"))
        assertEquals(listOf("CHECKPOINT_STATE"), engine.sent)
        assertEquals(listOf("CHECKPOINT_STATE: CHECKPOINT_STATE ERROR no"), log)
    }

    @Test fun whyATestFailedIsLogged() {
        val log = mutableListOf<String>()
        val engine = Engine(mapOf("1" to 200.0), silent = setOf("GET_OPTION frame_count"))
        BestSettings(engine::ask, now = { engine.clock }, sleep = engine::sleep, log = { log += it }).run(dolphin, candidates, "2")
        assertEquals(listOf("GET_OPTION frame_count: null"), log)
    }

    @Test fun anEngineThatStopsAnsweringFailsTheTestAndIsPutBack() {
        listOf("SET_CORE_OPTION dolphin_efb_scale 1", "ROLLBACK_STATE", "GET_OPTION frame_count", "SET_OPTION fast_forward").forEach { broken ->
            val engine = Engine(mapOf("1" to 200.0), silent = setOf(broken))
            assertEquals(broken, BestSettings.Result.Failed, run(engine))
            assertTrue(broken, engine.paused)
        }
    }

    @Test fun noCandidatesIsAFailure() {
        val engine = Engine(emptyMap())
        assertEquals(BestSettings.Result.Failed, BestSettings(engine::ask).run(dolphin, emptyList(), null))
        assertTrue(engine.sent.isEmpty())
    }

    @Test fun anEngineWithoutTheFrameSkipOptionIsMeasuredAsItIs() {
        val log = mutableListOf<String>()
        val engine = Engine(mapOf("1" to 200.0, "2" to 200.0, "3" to 200.0, "4" to 200.0), fail = setOf("GET_OPTION fastforward_frameskip"))
        engine.skip = false
        val r = BestSettings(engine::ask, now = { engine.clock }, sleep = engine::sleep, log = { log += it }).run(dolphin, candidates, "2")
        assertEquals("4", (r as BestSettings.Result.Recommended).choice.value)
        assertFalse(engine.sent.any { it.startsWith("SET_OPTION fastforward_frameskip") })
        assertEquals(listOf("fastforward_frameskip unknown: measured as it is"), log)
    }

    @Test fun theGamesRateIsFiftyOrSixty() {
        assertEquals(60, BestSettings.rateOf(59.9))
        assertEquals(50, BestSettings.rateOf(50.0))
        assertEquals(60, BestSettings.rateOf(20.0))
    }

    @Test fun theDefaultClockAndSleepAreTheSystemsAndAnUnknownMuteIsLeftAlone() {
        val sent = mutableListOf<String>()
        // Answers nothing to GET_OPTION: the frame counter is missing and the test fails at once, the mute untouched.
        val result = BestSettings({ c, _ -> sent += c; if (c.startsWith("GET_OPTION")) "GET_OPTION ERROR nope" else "OK" }, warmupMs = 1).run(dolphin, candidates, "2")
        assertEquals(BestSettings.Result.Failed, result)
        assertFalse(sent.any { it.startsWith("SET_OPTION mute off") })
    }
}
