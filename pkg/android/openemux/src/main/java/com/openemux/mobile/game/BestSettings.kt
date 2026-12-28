package com.openemux.mobile.game

import com.openemux.mobile.data.GraphicsChoice
import com.openemux.mobile.data.GraphicsSetting

/**
 * *Find the best settings* (issue 1531): measures the running game at a few resolutions and recommends the highest that
 * keeps full speed with room to spare. Run only when the player asks, from the pause sheet, on its own thread.
 *
 * Nothing it does is kept. A state is kept in the engine's memory first (`CHECKPOINT_STATE`: no slot, no file), and
 * every candidate runs from it; at the end, finished, cancelled or failed, the game is rolled back to it, the setting put
 * back as it was and fast-forward, sound and pause as they were. The sheet stays open throughout, so the play time clock
 * stays stopped.
 *
 * How a candidate is measured: the value set with `SET_CORE_OPTION`, the game unpaused with fast-forward on (its ratio is
 * unlimited, so the engine runs as fast as the device can) and its frame skip off (`fastforward_frameskip`: on, the
 * frames above the display's rate are not drawn, and a resolution's cost would go unmeasured), [warmupMs] to settle, then the frame counter read every
 * [sampleMs] for [samples] samples. The slowest sample is what counts, against the game's own rate times [HEADROOM]:
 * a phone slows down as it warms, and the slowest moments are the ones a player notices.
 */
class BestSettings(
    /** Sends a command to the engine and answers its reply, waiting up to the milliseconds given ([RaCommand.ask]). */
    private val send: (String, Int) -> String?,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val warmupMs: Long = 1000,
    private val sampleMs: Long = 500,
    private val samples: Int = 8,
    /** Hears why a test failed, in words for the log: the command and the engine's reply. */
    private val log: (String) -> Unit = {},
) {
    /** A candidate's measure: its slowest frames per second, and whether that holds the game's rate with headroom. */
    data class Sample(val choice: GraphicsChoice, val slowest: Double, val passed: Boolean)

    sealed interface Result {
        /**
         * [choice] is recommended, from [samples] measured against [rate] frames per second. [next] is the first
         * candidate that fell short, null when every one held.
         */
        data class Recommended(val choice: GraphicsChoice, val samples: List<Sample>, val rate: Int, val next: GraphicsChoice?) : Result {
            /** Even the console's own resolution did not hold full speed. */
            val noneHeld: Boolean get() = samples.none { it.passed }
        }
        data object Cancelled : Result
        /** The engine did not answer as it should: nothing measured, the game put back as far as it answers. */
        data object Failed : Result
    }

    private class Stop : RuntimeException()

    /**
     * Measures [candidates] (lowest first) of [setting], whose value now is [current] (null: the core's default, which is
     * put back as [GraphicsSetting.default]); [cancelled] is asked between steps, [progress] hears each candidate as it
     * starts (its number from 1, and how many).
     */
    fun run(
        setting: GraphicsSetting, candidates: List<GraphicsChoice>, current: String?,
        cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> },
    ): Result {
        if (candidates.isEmpty()) return Result.Failed
        if (!asked("CHECKPOINT_STATE", SLOW_MS)) return Result.Failed
        val muted = option("mute")
        val skipping = option("fastforward_frameskip")
        val measured = mutableListOf<Sample>()
        return try {
            set("mute", true)
            // An engine from before the option (a stale prebuilt) measures with its skip as it is, said in the log.
            if (skipping != null) set("fastforward_frameskip", false) else log("fastforward_frameskip unknown: measured as it is")
            // The game's own rate, at normal speed: 60 or 50 frames a second, or 60 for one the device cannot keep up with.
            set("pause", false)
            val rate = rateOf(frames(warmupMs, 1).first())
            var next: GraphicsChoice? = null
            for ((i, choice) in candidates.withIndex()) {
                check(cancelled)
                progress(i + 1, candidates.size)
                set("pause", true)
                if (!asked("ROLLBACK_STATE", SLOW_MS)) return Result.Failed
                if (!asked("SET_CORE_OPTION ${setting.key} ${choice.value}")) return Result.Failed
                // The engine changes speed only while the game runs: unpaused first.
                set("pause", false)
                set("fast_forward", true)
                sleep(warmupMs)
                check(cancelled)
                val slowest = frames(sampleMs, samples, cancelled).min()
                set("fast_forward", false)
                val passed = slowest >= rate * HEADROOM
                measured += Sample(choice, slowest, passed)
                // A higher resolution only costs more: the first that falls short ends the test.
                if (!passed) {
                    next = choice
                    break
                }
            }
            val best = measured.lastOrNull { it.passed }?.choice ?: candidates.first()
            Result.Recommended(best, measured.toList(), rate, next)
        } catch (_: Stop) {
            Result.Cancelled
        } catch (e: IllegalStateException) {
            log(e.message.orEmpty())
            Result.Failed
        } finally {
            restore(setting, current, muted, skipping)
        }
    }

    /** Puts the game back as it was: its state, the setting, fast-forward off, the sound, paused. */
    private fun restore(setting: GraphicsSetting, current: String?, muted: Boolean?, skipping: Boolean?) {
        runCatching { set("fast_forward", false) }
        runCatching { set("pause", true) }
        ask("ROLLBACK_STATE", SLOW_MS)
        (current ?: setting.default)?.let { ask("SET_CORE_OPTION ${setting.key} $it") }
        if (muted != null) runCatching { set("mute", muted) }
        if (skipping != null) runCatching { set("fastforward_frameskip", skipping) }
    }

    /** Frames per second over [count] spans of [spanMs], read from the engine's frame counter. */
    private fun frames(spanMs: Long, count: Int, cancelled: () -> Boolean = { false }): List<Double> {
        var frames = frameCount()
        var at = now()
        return List(count) {
            sleep(spanMs)
            val f = frameCount()
            val t = now()
            val fps = (f - frames) * 1000.0 / (t - at).coerceAtLeast(1)
            frames = f
            at = t
            check(cancelled)
            fps
        }
    }

    private fun frameCount(): Long {
        val reply = ask("GET_OPTION frame_count")
        return option("frame_count", reply)?.toLongOrNull() ?: error("GET_OPTION frame_count: $reply")
    }

    private fun check(cancelled: () -> Boolean) {
        if (cancelled()) throw Stop()
    }

    private fun set(name: String, on: Boolean) {
        val command = "SET_OPTION $name ${if (on) "on" else "off"}"
        val reply = ask(command)
        if (!ok(reply)) error("$command: $reply")
    }

    /** An option's value: on or off as a Boolean, or with [raw] the text, as `GET_OPTION <name>` answers it. */
    private fun option(name: String): Boolean? = option(name, ask("GET_OPTION $name"))?.let { it == "on" || it == "true" }

    /** The value in [reply] to `GET_OPTION <name>`, or null when it is not one. */
    private fun option(name: String, reply: String?): String? {
        val text = reply?.trim() ?: return null
        if (!ok(text)) return null
        val parts = text.split('\t')
        return if (parts.size >= 2 && parts[0].endsWith(name)) parts[1].trim() else null
    }

    /** Sends [command]; false, with the reply logged, when the engine refuses it or does not answer. */
    private fun asked(command: String, timeoutMs: Int = 400): Boolean {
        val reply = ask(command, timeoutMs)
        if (!ok(reply)) log("$command: $reply")
        return ok(reply)
    }

    private fun ask(command: String, timeoutMs: Int = 400): String? = send(command, timeoutMs)

    private fun ok(reply: String?): Boolean = reply != null && " ERROR" !in reply

    companion object {
        /** Full speed with a quarter to spare, for the heat that slows a phone after a few minutes. */
        const val HEADROOM = 1.25

        /** A state kept or rolled back to: the heavier consoles' states take a while. */
        private const val SLOW_MS = 3000

        /** The game's frame rate from frames per second measured at normal speed. */
        fun rateOf(measured: Double): Int = if (measured in 45.0..55.0) 50 else 60
    }
}
