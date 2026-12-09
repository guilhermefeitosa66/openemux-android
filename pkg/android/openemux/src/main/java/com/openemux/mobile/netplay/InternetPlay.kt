package com.openemux.mobile.netplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The host's session on a relay (issue 1278), from the invite to the end of the game: the desktop's `_HostRelay`.
 * [onLink] runs on the relay's thread: before the check passed, a link is a joiner to check ([CheckHost] over the
 * link, on a thread of its own); the first one after is the game, bridged to RetroArch on loopback; anything later,
 * or after [close], is closed at once, so the invite works once. [onGameEnd] is called when the game's link ends.
 */
class InternetHost(
    private val check: CheckHost,
    private val gamePort: Int = Netplay.PORT,
    private val onGameEnd: () -> Unit = {},
    private val connectLocal: (port: Int, timeoutMs: Int) -> Socket = ::connectLoopback,
    private val worker: (() -> Unit) -> Unit = { Thread(it, "netplay-relay-check").apply { isDaemon = true }.start() },
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    private val lock = Any()
    @Volatile var session: RelaySession? = null
        private set
    @Volatile var region: String? = null
        private set
    @Volatile var game: Bridge? = null
        private set
    @Volatile var closed = false
        private set
    private var linking = false
    /** The links whose check is running, closed with the session so their joiners hear at once. */
    private val checking = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())

    /**
     * Opens a session on the first relay of [ranked] that takes one ([RelayLookup.openSession]); its region and
     * session id. Throws [RelayException]; closed meanwhile, the new session is closed and that is an exception too.
     */
    fun open(
        ranked: List<Pair<String, RelayAddress>>,
        onClosed: (String) -> Unit,
        openSession: (List<Pair<String, RelayAddress>>, (Socket) -> Unit, (String) -> Unit) -> Pair<String, RelaySession> =
            { r, l, c -> RelayLookup.openSession(r, l, c) },
    ): Pair<String, ByteArray> {
        val (opened, relay) = openSession(ranked, ::onLink, onClosed)
        synchronized(lock) {
            session = relay
            region = opened
            if (!closed) return opened to relay.sessionId!!
        }
        relay.close()
        throw RelayException("closed while the relay opened a session")
    }

    fun onLink(sock: Socket) {
        synchronized(lock) {
            if (closed || game != null || linking) {
                runCatching { sock.close() }
                return
            }
            if (!check.started) {
                checking += sock
                worker {
                    try {
                        sock.use { s -> check.serve(CheckLine(s.getInputStream(), s.getOutputStream(), { s.soTimeout = it })) }
                    } finally {
                        checking -= sock
                    }
                }
                return
            }
            // The game's link: claimed now, connected outside the lock, so a Cancel never waits on the connect.
            linking = true
        }
        val local = connectGame()
        synchronized(lock) {
            linking = false
            if (local == null || closed) {
                runCatching { sock.close() }
                local?.let { runCatching { it.close() } }
                return
            }
            game = Bridge(sock, local, onGameEnd).also { it.start() }
        }
        Relay.log("the other player's game came in through the relay")
    }

    /** The host's RetroArch on loopback, given a few tries; null when it never answers. */
    private fun connectGame(): Socket? {
        for (attempt in 0 until GAME_CONNECT_ATTEMPTS) {
            try {
                return connectLocal(gamePort, GAME_CONNECT_TIMEOUT_MS)
            } catch (e: IOException) {
                Relay.log("the host's game is not listening for the relay yet: ${e.message}")
                if (attempt + 1 < GAME_CONNECT_ATTEMPTS && !closed) sleep(GAME_CONNECT_TIMEOUT_MS.toLong())
            }
        }
        Relay.log("the host's game never took the relay's connection")
        return null
    }

    fun close() {
        val (s, g) = synchronized(lock) {
            closed = true
            session to game
        }
        check.stop()
        s?.close()
        g?.stop()
        checking.toList().forEach { runCatching { it.close() } }
    }

    companion object {
        /** The host's RetroArch listens before the joiner is told to connect, but the link gets a few tries anyway. */
        const val GAME_CONNECT_ATTEMPTS = 5
        const val GAME_CONNECT_TIMEOUT_MS = 1_000

        fun connectLoopback(port: Int, timeoutMs: Int): Socket = Socket().apply {
            try {
                connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeoutMs)
            } catch (e: IOException) {
                close()
                throw e
            }
        }
    }
}

/**
 * The host's game over the internet starts only once the joiner is `ready` (issue 1278), the way the desktop's host
 * does: the check's `start` waits here for the host to bring the app forward and launch it ([launched]), then for
 * RetroArch to take connections ([listening]); false when either does not come in time, or [cancelled].
 */
object GameStart {
    /** Long enough to come back from a messaging app; the joiner waits 200 s for `go`. */
    const val LAUNCH_WAIT_MS = 120_000L
    /** How long RetroArch may take to start hosting once launched (cores load from scratch). */
    const val LISTEN_MS = 60_000L
    const val POLL_MS = 500L

    fun await(
        launched: () -> Boolean,
        listening: () -> Boolean,
        cancelled: () -> Boolean,
        clock: () -> Long = System::currentTimeMillis,
        sleep: (Long) -> Unit = Thread::sleep,
    ): Boolean {
        val launchBy = clock() + LAUNCH_WAIT_MS
        while (!launched()) {
            if (cancelled() || clock() >= launchBy) return false
            sleep(POLL_MS)
        }
        val listenBy = clock() + LISTEN_MS
        while (!listening()) {
            if (cancelled() || clock() >= listenBy) return false
            sleep(POLL_MS)
        }
        return true
    }
}

/** The joiner's check through a relay (issue 1278): the desktop's `_join_relay`. */
object RelayClient {
    /**
     * Joins the session of [invite] on its region's relay and runs the whole check over that link
     * ([CheckJoiner.check]); the outcome and the relay's address, which the game's own link goes to next. A relay that
     * cannot be reached is [CheckError.RELAY_UNREACHABLE]; a hang-up or silence is a session that is gone, the host
     * cancelled or someone used the invite: [CheckError.INVITE_USED]. Leaving closes the link.
     */
    suspend fun <T> join(
        invite: Invite.Parts,
        nick: String,
        judge: suspend (Offer) -> Pair<JoinStatus, T>,
        lookup: (String) -> RelayAddress = { RelayLookup.lookup(it) },
        joinRelay: (RelayAddress, ByteArray) -> Socket = { a, id -> Relay.join(a, id) },
    ): Pair<JoinOutcome<T>, RelayAddress> = coroutineScope {
        val (address, socket) = withContext(Dispatchers.IO) {
            try {
                val address = lookup(invite.region)
                address to joinRelay(address, invite.sessionId)
            } catch (e: IOException) {
                throw CheckException(CheckError.RELAY_UNREACHABLE, cause = e)
            }
        }
        val closer = launch { try { awaitCancellation() } finally { runCatching { socket.close() } } }
        try {
            val line = CheckLine(socket.getInputStream(), socket.getOutputStream(), { socket.soTimeout = it }, closed = CheckError.UNREACHABLE)
            withContext(Dispatchers.IO) { CheckJoiner.check(line, invite.code, nick, judge) } to address
        } catch (e: CheckException) {
            ensureActive()
            throw if (e.error == CheckError.UNREACHABLE) CheckException(CheckError.INVITE_USED, cause = e) else e
        } finally {
            closer.cancel()
            runCatching { socket.close() }
        }
    }
}
