package com.openemux.mobile.netplay

import android.content.Intent
import com.openemux.mobile.game.GameExtras
import com.openemux.mobile.launch.SessionMarks
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A game together as the game screen runs it (issues 1076 and 1285), in the game's process. The host's game runs
 * alone behind the waiting panel while its check listens; a joiner the check finds `ready` turns RetroArch's hosting
 * on, and gets its port once RetroArch accepts connections. From then on RetroArch alone knows who is in: both sides
 * read its log ([NetplayLogWatcher]) for the other player joining, leaving or going silent, and end back in the
 * library with a word on why ([NetplayEnd]).
 */
class NetplayGame(
    val role: NetplayRole,
    val code: String,
    val port: Int,
    /** Host: the address shown to the other player. Player 2: the host's. */
    val address: String,
    private val offer: Offer?,
    private val launchDir: File?,
    private val engine: (String) -> Unit,
    private val ui: Ui,
    /** Whether RetroArch takes connections on a port of this phone yet. */
    private val listening: (Int) -> Boolean = ::accepts,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Host over the internet (issue 1278): the check passed in the app, through the relay, before this game started;
     * [peer] is the joiner's name. The game hosts at once and listens for no check of its own.
     */
    val internet: Boolean = false,
    private val peer: String = "",
) {
    /** What the game screen does about the session, called from any thread. */
    interface Ui {
        /** Host: player 2 is in; the waiting panel goes. */
        fun joined()
        /** The session is over: quit the game (the reason is already marked for the library). */
        fun end(reason: EndReason)
        /** Host: what the last joiner's check said, for the waiting panel. */
        fun joiner(report: JoinerReport) {}
    }

    private val over = AtomicBoolean(false)
    private val up = AtomicBoolean(false)
    @Volatile private var host: NetplayHost? = null
    @Volatile private var watcher: NetplayLogWatcher? = null
    /** Host: when `go` was given; null before. */
    @Volatile private var goAt: Long? = null
    @Volatile private var hostFailed = false
    @Volatile var playerJoined = false
        private set

    /** Host: the port the check listens on (RetroArch's + 1, or the system's pick in tests). */
    internal val checkPort: Int get() = host?.boundPort ?: (port + 1)

    /** The game is up: the host starts listening for joiners; both start reading the engine's log. */
    fun contentUp() {
        // Once, and not after this side already left.
        if (!up.compareAndSet(false, true) || over.get()) return
        watcher = launchDir?.let { NetplayLogWatcher(File(it, SessionMarks.LOG), role) }
        if (role == NetplayRole.HOST && internet) {
            // The app gives the joiner its go once RetroArch takes connections here, and forwards the relay to it.
            Thread({ startHosting(peer) }, "netplay-host").apply { isDaemon = true }.start()
        } else if (role == NetplayRole.HOST) {
            val check = CheckHost(offer!!, code, ui::joiner, ::startHosting)
            try {
                host = NetplayHost(check, port + 1).also { it.start() }
            } catch (e: java.io.IOException) {
                android.util.Log.w(TAG, "netplay: the check port ${port + 1} is taken", e)
                finish(EndReason.HOST_FAILED)
                return
            }
            // Left while the listener opened: no one may join a game that is ending.
            if (over.get()) host?.close()
        }
        Thread({ watch() }, "netplay-watch").apply { isDaemon = true }.start()
    }

    /**
     * The check found a joiner `ready` ([nick]): RetroArch starts hosting, and its port is the answer once it takes
     * connections; null (`host_failed`, and the session ends) when it does not within [LISTEN_MS].
     */
    private fun startHosting(nick: String): Int? {
        if (over.get()) return null
        watcher?.peerNick = nick
        engine(HOST_TOGGLE)
        val deadline = clock() + LISTEN_MS
        while (!listening(port)) {
            if (over.get() || clock() >= deadline) {
                hostFailed = true
                return null
            }
            Thread.sleep(POLL_MS)
        }
        goAt = clock()
        return port
    }

    /** Reads the engine's log until the session is over, every [POLL_MS]. */
    private fun watch() {
        while (!over.get()) {
            if (hostFailed) return finish(EndReason.HOST_FAILED)
            for (event in watcher?.poll().orEmpty()) {
                when (event) {
                    NetplayLogWatcher.Event.JOINED -> if (role == NetplayRole.HOST && !playerJoined) {
                        playerJoined = true
                        ui.joined()
                    }
                    NetplayLogWatcher.Event.PEER_LEFT -> return finish(EndReason.LEFT)
                    NetplayLogWatcher.Event.LOST -> return finish(EndReason.LOST)
                    NetplayLogWatcher.Event.INTRUDER -> return finish(EndReason.INTRUDER)
                    NetplayLogWatcher.Event.CONNECT_FAILED ->
                        return finish(if (role == NetplayRole.HOST) EndReason.HOST_FAILED else EndReason.CONNECT_FAILED)
                }
            }
            // The joiner had its port and never came in: its RetroArch could not reach this one.
            val go = goAt
            if (go != null && !playerJoined && clock() - go > JOIN_MS) return finish(EndReason.CONNECT_FAILED)
            Thread.sleep(POLL_MS)
        }
    }

    /**
     * This side leaves (the player quit, or the phone went to the background): RetroArch's quitting tells the other
     * side. [mark] is what the library says when it is back; nothing when the player chose to quit.
     */
    fun leave(mark: EndReason? = null) {
        if (!over.compareAndSet(false, true)) return
        launchDir?.let { dir -> mark?.let { NetplayEnd.write(dir, it) } }
        host?.close()
    }

    private fun finish(reason: EndReason) {
        if (!over.compareAndSet(false, true)) return
        launchDir?.let { NetplayEnd.write(it, reason) }
        host?.close()
        ui.end(reason)
    }

    val ended: Boolean get() = over.get()

    companion object {
        const val HOST_TOGGLE = "NETPLAY_HOST_TOGGLE"
        /** How long RetroArch may take to start hosting (the desktop waits 30 to 60 s). */
        const val LISTEN_MS = 30_000L
        /** How long the host waits, after `go`, for the joiner's RetroArch to come in. */
        const val JOIN_MS = 30_000L
        const val POLL_MS = 500L
        private const val TAG = "OpenEmuxNetplay"

        /** Whether something accepts a connection on [port] of this phone: RetroArch hosting. */
        fun accepts(port: Int): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
        }.isSuccess

        /** The session the launch asked for in [intent], or null for a game played alone. */
        fun from(intent: Intent, engine: (String) -> Unit, ui: Ui): NetplayGame? {
            val role = NetplayRole.of(intent.getStringExtra(GameExtras.NETPLAY_ROLE)) ?: return null
            val code = intent.getStringExtra(GameExtras.NETPLAY_CODE) ?: return null
            val offer = intent.getStringExtra(GameExtras.NETPLAY_INFO)?.let { runCatching { Offer.fromJson(JSONObject(it)) }.getOrNull() }
            if (role == NetplayRole.HOST && offer == null) return null
            return NetplayGame(
                role, code, intent.getIntExtra(GameExtras.NETPLAY_PORT, Netplay.PORT),
                intent.getStringExtra(GameExtras.NETPLAY_ADDRESS).orEmpty(), offer,
                intent.getStringExtra(GameExtras.LAUNCH_DIR)?.let(::File), engine, ui,
                internet = role == NetplayRole.HOST && intent.getBooleanExtra(GameExtras.NETPLAY_INTERNET, false),
                peer = intent.getStringExtra(GameExtras.NETPLAY_PEER).orEmpty(),
            )
        }
    }
}
