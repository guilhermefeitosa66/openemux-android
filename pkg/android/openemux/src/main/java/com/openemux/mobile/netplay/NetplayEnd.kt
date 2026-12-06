package com.openemux.mobile.netplay

import java.io.File

/**
 * How a game together ended, left by the game screen next to the session's config for the library to explain when
 * it is back (issue 1076), like the other session marks (SessionMarks). Absent: the player quit, or nobody joined.
 */
object NetplayEnd {
    const val MARK = "netplay-end"

    fun write(dir: File, reason: EndReason) {
        runCatching { File(dir, MARK).writeText(reason.id) }
    }

    fun read(dir: File): EndReason? = runCatching { EndReason.of(File(dir, MARK).readText().trim()) }.getOrNull()
}

/**
 * The engine's log lines that say whether player 2's engine got into the host's game, though the app's own check
 * passed (the netplay port blocked, the host's engine gone): read from the session's log file for its first seconds.
 * The session forces the engine's language to English (NetplayConfig) so these are the lines below
 * (intl/msg_hash_us.h).
 */
object NetplayLog {
    private val FAILED = listOf(
        "Failed to connect to host",
        "Failed to initialize netplay",
        "Netplay disconnected",
        "running a different core",
    )
    private const val JOINED = "You have joined as player"

    /** The host's engine refused the code the session gave this one (issue 1103). */
    private const val WRONG_CODE = "Incorrect password"

    enum class Verdict { JOINED, FAILED, WRONG_CODE }

    /** What [lines], in order, say: the first line that settles it wins; null while none has shown. */
    fun verdict(lines: List<String>): Verdict? {
        for (line in lines) {
            if (line.contains(JOINED, ignoreCase = true)) return Verdict.JOINED
            if (line.contains(WRONG_CODE, ignoreCase = true)) return Verdict.WRONG_CODE
            if (FAILED.any { line.contains(it, ignoreCase = true) }) return Verdict.FAILED
        }
        return null
    }

    /** [verdict] of the log file [log]; null while it is missing or says neither. */
    fun verdict(log: java.io.File): Verdict? = runCatching { verdict(log.readLines()) }.getOrNull()
}
