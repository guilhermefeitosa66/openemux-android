package com.openemux.mobile.netplay

import android.content.Intent
import android.util.Log
import com.openemux.mobile.game.GameExtras
import com.openemux.mobile.launch.SessionMarks
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A game together as the game screen runs it (issue 1076), in the game's process. The host turns hosting on once the
 * game is up and listens for the other phone; player 2 links to the host's app and watches its engine's log for a
 * connection that never came. Whichever side leaves tells the other, and both end back in the library with a word on
 * why ([NetplayEnd]).
 */
class NetplayGame(
    val role: NetplayRole,
    val code: String,
    val port: Int,
    /** Host: the address shown to the other player. Player 2: the host's. */
    val address: String,
    private val info: HostInfo?,
    private val launchDir: File?,
    private val engine: (String) -> Unit,
    private val ui: Ui,
) {
    /** What the game screen does about the session, called from any thread. */
    interface Ui {
        /** Host: player 2 is in; the waiting panel goes. */
        fun joined()
        /** The session is over: quit the game (the reason is already marked for the library). */
        fun end(reason: EndReason)
    }

    private val over = AtomicBoolean(false)
    @Volatile private var host: NetplayHost? = null
    @Volatile private var link: SessionLink? = null
    @Volatile var playerJoined = false
        private set

    private val up = java.util.concurrent.atomic.AtomicBoolean(false)

    private val listener = object : SessionListener {
        override fun joined() {
            playerJoined = true
            ui.joined()
        }

        override fun ended(reason: EndReason) = finish(reason)
    }

    /** The game is up: host, or link to the host. Call off the main thread. */
    fun contentUp() {
        // Once: a second HOST_TOGGLE would turn hosting off again. Nor after this side already left.
        if (!up.compareAndSet(false, true) || over.get()) return
        when (role) {
            NetplayRole.HOST -> {
                engine(HOST_TOGGLE)
                try {
                    host = NetplayHost(info!!, code, listener, port + 1).also { it.start() }
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "netplay: the channel port ${port + 1} is taken", e)
                    finish(EndReason.HOST_FAILED)
                    return
                }
                // Left while the channel opened: no one may join a game that is ending.
                if (over.get()) host?.close(EndReason.LEFT)
            }
            NetplayRole.CLIENT -> {
                try {
                    link = NetplayClient.session(NetplayAddress(address, port), code, listener)
                    playerJoined = true
                    // Left while the link opened: the host hears it now, not as a lost connection later.
                    if (over.get()) {
                        link?.bye(EndReason.LEFT)
                        return
                    }
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "netplay: no link to the host's app", e)
                    finish(EndReason.CONNECT_FAILED)
                    return
                }
                watchEngine()
            }
        }
    }

    /** Player 2's engine: its log says within [WATCH_MS] whether it got into the host's game. */
    private fun watchEngine(clock: () -> Long = System::currentTimeMillis, sleep: (Long) -> Unit = Thread::sleep) {
        val log = launchDir?.let { File(it, SessionMarks.LOG) } ?: return
        val deadline = clock() + WATCH_MS
        while (!over.get() && clock() < deadline) {
            when (NetplayLog.verdict(log)) {
                NetplayLog.Verdict.JOINED -> return
                NetplayLog.Verdict.FAILED -> {
                    link?.bye(EndReason.CONNECT_FAILED)
                    finish(EndReason.CONNECT_FAILED)
                    return
                }
                // The engine logs this for any drop right after the password, so a host that left in that moment
                // says so first on the channel: give it one poll. The host did nothing wrong, so it hears of a
                // failed connection; player 2 of the code.
                NetplayLog.Verdict.WRONG_CODE -> {
                    sleep(WATCH_POLL_MS)
                    if (over.get()) return
                    link?.bye(EndReason.CONNECT_FAILED)
                    finish(EndReason.WRONG_CODE)
                    return
                }
                null -> sleep(WATCH_POLL_MS)
            }
        }
    }

    /**
     * This side leaves: the other phone is told [reason] (left, or the background), within half a second. Nothing is
     * marked for this side's library when the player chose to quit ([mark] null).
     */
    fun leave(reason: EndReason, mark: EndReason? = null) {
        if (!over.compareAndSet(false, true)) return
        launchDir?.let { dir -> mark?.let { NetplayEnd.write(dir, it) } }
        host?.close(reason)
        link?.bye(reason)
    }

    private fun finish(reason: EndReason) {
        if (!over.compareAndSet(false, true)) return
        launchDir?.let { NetplayEnd.write(it, reason) }
        host?.close(EndReason.LEFT)
        ui.end(reason)
    }

    val ended: Boolean get() = over.get()

    companion object {
        const val HOST_TOGGLE = "NETPLAY_HOST_TOGGLE"
        const val WATCH_MS = 15_000L
        const val WATCH_POLL_MS = 500L
        private const val TAG = "OpenEmuxNetplay"

        /** The session the launch asked for in [intent], or null for a game played alone. */
        fun from(intent: Intent, engine: (String) -> Unit, ui: Ui): NetplayGame? {
            val role = NetplayRole.of(intent.getStringExtra(GameExtras.NETPLAY_ROLE)) ?: return null
            val code = intent.getStringExtra(GameExtras.NETPLAY_CODE) ?: return null
            val info = intent.getStringExtra(GameExtras.NETPLAY_INFO)?.let { runCatching { HostInfo.fromJson(JSONObject(it)) }.getOrNull() }
            if (role == NetplayRole.HOST && info == null) return null
            return NetplayGame(
                role, code, intent.getIntExtra(GameExtras.NETPLAY_PORT, Netplay.PORT),
                intent.getStringExtra(GameExtras.NETPLAY_ADDRESS).orEmpty(), info,
                intent.getStringExtra(GameExtras.LAUNCH_DIR)?.let(::File), engine, ui,
            )
        }
    }
}
