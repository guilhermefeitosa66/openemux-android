package com.openemux.mobile.netplay

import java.io.File
import java.io.RandomAccessFile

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

/** Why a session ended, as this side saw it. */
enum class EndReason(val id: String) {
    /** The other player quit, or went to the background: RetroArch dropped them (issue 1285: no reason travels). */
    LEFT("left"),
    /** RetroArch stalled out waiting for the other side: Wi-Fi gone, device off. */
    LOST("lost"),
    /** The engine never got into the host's game, though the check passed; or, on the host, nobody came after `go`. */
    CONNECT_FAILED("connect-failed"),
    /** This phone went to the background, which ends the game for both. */
    SELF_BACKGROUND("self-background"),
    /** The host could not open its check port, or its engine could not start hosting. Nobody played. */
    HOST_FAILED("host-failed"),
    /** On the host: someone else than the player the check let through took player 2 (the protocol's section 10). */
    INTRUDER("intruder");

    companion object {
        fun of(id: String?): EndReason? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The engine's log of a running game together, read as it grows (issue 1285, the desktop's `NetplayLogWatcher`):
 * RetroArch is the only one that knows when the other player joined or left, since the check's connection is not
 * kept for the game. The session forces the engine's language to English (NetplayConfig), so these are the lines of
 * `intl/msg_hash_us.h`, as `[Netplay] ...`.
 *
 * On the host a hangup before anyone joined is not the other player leaving (a probe, someone turned away), and a
 * player joining under another name than [peerNick], the one the check let through, is [Event.INTRUDER]. RetroArch
 * renames a player whose name is the host's: `name (2)`, cut so the whole still fits.
 */
class NetplayLogWatcher(private val log: File, private val role: NetplayRole) {
    enum class Event { JOINED, PEER_LEFT, LOST, CONNECT_FAILED, INTRUDER }

    /** The player the check let through (host); empty while nobody was. */
    @Volatile var peerNick: String = ""
    var joined = false
        private set
    private var stalled = false
    private var offset = 0L
    private var partial = ""

    /** The events since the last call, in order; empty when nothing happened or the log cannot be read. */
    fun poll(): List<Event> {
        val text = runCatching {
            RandomAccessFile(log, "r").use { file ->
                if (file.length() <= offset) return@use ""
                file.seek(offset)
                val bytes = ByteArray(minOf(CHUNK.toLong(), file.length() - offset).toInt())
                file.readFully(bytes)
                offset += bytes.size
                String(bytes, Charsets.UTF_8)
            }
        }.getOrDefault("")
        val lines = (partial + text).split('\n')
        partial = lines.last()
        return lines.dropLast(1).mapNotNull(::event)
    }

    internal fun event(line: String): Event? {
        if (STALLED.containsMatchIn(line)) {
            stalled = true
            return null
        }
        if (role == NetplayRole.CLIENT) {
            return when {
                SELF_JOINED.containsMatchIn(line) -> Event.JOINED.also { joined = true }
                CLIENT_HANGUP.containsMatchIn(line) -> if (!joined) Event.CONNECT_FAILED else if (stalled) Event.LOST else Event.PEER_LEFT
                CONNECT_FAILED.containsMatchIn(line) -> Event.CONNECT_FAILED
                else -> null
            }
        }
        // Only the first player in counts: after that, a line like it is the other player's chat.
        if (!joined) PEER_JOINED.find(line)?.let { match ->
            val nick = peerNick
            if (nick.isNotEmpty() && !samePlayer(NetplayCheck.cleanNick(match.groupValues[1]), nick)) return Event.INTRUDER
            joined = true
            return Event.JOINED
        }
        if (joined && HOST_HANGUP.containsMatchIn(line)) return if (stalled) Event.LOST else Event.PEER_LEFT
        if (CONNECT_FAILED.containsMatchIn(line)) return Event.CONNECT_FAILED
        return null
    }

    companion object {
        /** Read at most this much new log per poll. */
        const val CHUNK = 64 * 1024

        // Each line whole, right after the tag: a player's chat is logged as `[Netplay] <nick>: <text>` and must
        // never read as one of these.
        private const val END = """\.?\s*$"""
        private val SELF_JOINED = Regex("""\[Netplay] You have joined as player \d+(?: \(ping: -?\d+ ms\))?$END""")
        private val PEER_JOINED = Regex("""\[Netplay] (?!You have)(.+) has joined as player \d+(?: \(ping: -?\d+ ms\))?$END""")
        private val HOST_HANGUP = Regex("""\[Netplay] (?:"[^"]*" has disconnected|A netplay client has disconnected|Player [^:]+ has left the game)$END""")
        private val CLIENT_HANGUP = Regex("""\[Netplay] Netplay disconnected$END""")
        private val CONNECT_FAILED = Regex(
            """\[Netplay] (?:Failed to connect to host|Failed to initialize netplay|A netplay peer is running a different core\. Cannot connect)$END""",
        )
        /** The fork's own line where RetroArch drops a peer silent for 5 s (host) or 10 s (player 2). */
        private val STALLED = Regex("""\[Netplay] Stalled out$END""")
        private val RENAMED = Regex("""^(.*) \((\d+)\)$""")

        /**
         * Is [reported], RetroArch's name for who joined, the player named [expected]? RetroArch's renamed name is
         * cut to its 31 bytes, maybe in the middle of a character (read back as U+FFFD), so the cut base only has to
         * begin [expected] when the whole fills the field.
         */
        fun samePlayer(reported: String, expected: String): Boolean {
            if (reported == expected) return true
            val base = RENAMED.find(reported)?.groupValues?.get(1) ?: return false
            if (base == expected) return true
            val cut = base.trimEnd('\uFFFD')
            val full = reported.toByteArray(Charsets.UTF_8).size >= NetplayCheck.NICK_MAX - 3
            return cut.isNotEmpty() && full && expected.startsWith(cut)
        }
    }
}
