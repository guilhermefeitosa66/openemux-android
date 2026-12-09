package com.openemux.mobile.netplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.openemux.mobile.MainActivity
import com.retroarch.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** The warning before the first game over the internet (issue 1278): once per device, for host and joiner alike. */
object InternetConsent {
    private const val KEY = "netplay_internet_ok"

    private fun prefs(context: Context) = context.getSharedPreferences("openemux", Context.MODE_PRIVATE)

    fun accepted(context: Context): Boolean = prefs(context).getBoolean(KEY, false)

    fun accept(context: Context) = prefs(context).edit { putBoolean(KEY, true) }
}

/** What the host's internet screen shows (issue 1278). */
sealed interface HostRelayState {
    data object Idle : HostRelayState
    /** Looking for the fastest relay and opening a session there. */
    data object Connecting : HostRelayState
    /** No relay could be reached, or the relay dropped the session before anyone came in. */
    data object Failed : HostRelayState
    /**
     * The invite is up. [joiner] is what the last one to try was told; [starting] the name of the joiner found `ready`,
     * whose game the host's screen starts now.
     */
    data class Waiting(val invite: String, val region: String, val joiner: JoinerReport? = null, val starting: String? = null) : HostRelayState
}

/**
 * The app's games over the internet (issue 1278), in the app's own process: at most one host session on a relay and
 * one joiner's loopback bridge. Whatever runs here is kept alive by [NetplayRelayService] (a foreground service), since
 * the game plays in the `:game` process and the host sends the invite from a messaging app meanwhile.
 */
object InternetSessions {
    private val _host = MutableStateFlow<HostRelayState>(HostRelayState.Idle)
    val host: StateFlow<HostRelayState> = _host

    /** The host's screen is in front: a joiner found ready can be started at once, with no notification. */
    @Volatile var hostScreenResumed = false
    @Volatile private var launched = false
    @Volatile private var current: InternetHost? = null
    @Volatile var hostCode: String = ""
        private set
    /** The game the open session offers (its library key): another game's screen opens a session of its own. */
    @Volatile var hostKey: String? = null
        private set
    @Volatile private var joinBridge: LocalBridge? = null

    /** Opens a session for [offer] with a new code; the state says how it goes. Called from the host's screen. */
    @Synchronized
    fun host(context: Context, offer: Offer, key: String) {
        val app = context.applicationContext
        closeHost()
        val code = NetplayCode.generate()
        hostCode = code
        hostKey = key
        launched = false
        _host.value = HostRelayState.Connecting
        NetplayRelayService.start(app)
        lateinit var session: InternetHost
        val check = CheckHost(
            offer, code,
            report = { report -> _host.update { (it as? HostRelayState.Waiting)?.copy(joiner = report) ?: it } },
            start = { nick -> ready(app, session, nick) },
        )
        session = InternetHost(check, onGameEnd = { gameEnded(app, session) })
        current = session
        Thread({
            try {
                val (region, id) = session.open(RelayLookup.rank(), onClosed = { relayDropped(app, session) })
                opened(session, HostRelayState.Waiting(Invite.encode(region, id, code), region))
            } catch (e: RelayException) {
                Relay.log("no relay: ${e.message}")
                failed(app, session)
            }
        }, "netplay-relay-open").apply { isDaemon = true }.start()
    }

    /** The session's invite is up, unless it was cancelled meanwhile: checked and shown in one step. */
    @Synchronized
    private fun opened(session: InternetHost, waiting: HostRelayState.Waiting) {
        if (current === session && !session.closed) _host.value = waiting
    }

    /** Whether the host's screen for [key] should open a session: none is up, or the one up is another game's. */
    fun needsSession(key: String): Boolean = _host.value == HostRelayState.Idle || hostKey != key

    /** The host's screen started the game for the joiner found ready: from now on leaving it keeps the session. */
    fun launched() {
        launched = true
    }

    /** Whether leaving the host's screen ends the session: not once its game was started. */
    val hostLeavesWithScreen: Boolean get() = !launched

    /** Cancel, or the host's screen left before any game: the relay forgets the session, and the invite with it. */
    @Synchronized
    fun cancelHost(context: Context) {
        closeHost()
        _host.value = HostRelayState.Idle
        stopIfIdle(context.applicationContext)
    }

    /**
     * The joiner's loopback port into the session [sessionId] at [address], for its RetroArch's connect; the bridge
     * ends with the game's connection. Throws when the port cannot be opened.
     */
    @Synchronized
    fun joinBridge(context: Context, address: RelayAddress, sessionId: ByteArray): Int {
        val app = context.applicationContext
        joinBridge?.stop()
        lateinit var bridge: LocalBridge
        bridge = LocalBridge(address, sessionId, onEnd = { joinEnded(app, bridge) })
        val port = bridge.start()
        joinBridge = bridge
        NetplayRelayService.start(app)
        return port
    }

    /** Back in the library after a game together: whatever is left of an internet session ends. */
    @Synchronized
    fun gameOver(context: Context) {
        if (current == null && joinBridge == null) return
        closeHost()
        joinBridge?.stop()
        joinBridge = null
        _host.value = HostRelayState.Idle
        stopIfIdle(context.applicationContext)
    }

    /** From the check's thread: the joiner is ready. Waits for the host's game, then RetroArch's port, or null. */
    private fun ready(app: Context, session: InternetHost, nick: String): Int? {
        _host.update { (it as? HostRelayState.Waiting)?.copy(starting = nick) ?: it }
        if (!hostScreenResumed) NetplayRelayService.notifyReady(app, nick)
        val ok = GameStart.await(
            launched = { launched },
            listening = { NetplayGame.accepts(Netplay.PORT) },
            cancelled = { session.closed },
        )
        NetplayRelayService.clearReady(app)
        if (!ok) {
            Relay.log("the host's game did not start in time")
            // Launched and never listening (cancelled, failed): no screen is left to show the invite, so it ends.
            if (launched) gameEnded(app, session)
            else _host.update { (it as? HostRelayState.Waiting)?.copy(starting = null) ?: it }
            return null
        }
        return Netplay.PORT
    }

    @Synchronized
    private fun failed(app: Context, session: InternetHost) {
        if (current !== session) return
        closeHost()
        _host.value = HostRelayState.Failed
        stopIfIdle(app)
    }

    /** The relay dropped the session: before the game, the invite is gone; during it, RetroArch's log says so. */
    private fun relayDropped(app: Context, session: InternetHost) {
        if (session.game == null) failed(app, session)
    }

    @Synchronized
    private fun gameEnded(app: Context, session: InternetHost) {
        if (current !== session) return
        closeHost()
        _host.value = HostRelayState.Idle
        stopIfIdle(app)
    }

    @Synchronized
    private fun joinEnded(app: Context, bridge: LocalBridge) {
        if (joinBridge !== bridge) return
        joinBridge = null
        stopIfIdle(app)
    }

    private fun closeHost() {
        current?.close()
        current = null
        hostKey = null
        launched = false
    }

    private fun stopIfIdle(app: Context) {
        if (current == null && joinBridge == null) NetplayRelayService.stop(app)
    }
}

/**
 * Keeps the app's process in the foreground while a game over the internet needs it (issue 1278): the relay session
 * and the forwarding live there, and a process in the background is frozen or killed. A `dataSync` service, as Share
 * nearby's; started only from a visible screen, stopped by [InternetSessions] when the session ends.
 */
class NetplayRelayService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always in the foreground first, as startForegroundService demands; a stop asked meanwhile is honoured next.
        ServiceCompat.startForeground(
            this, ID_ONGOING, ongoing(this),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        synchronized(Companion) {
            running = true
            if (!wanted) stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15's daily dataSync budget ran out: the session ends rather than the app crashing. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        InternetSessions.gameOver(this)
        stopSelf()
    }

    override fun onDestroy() {
        synchronized(Companion) { running = false }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ONGOING = "netplay_internet"
        const val CHANNEL_READY = "netplay_ready"
        const val ID_ONGOING = 5401
        const val ID_READY = 5402

        /** Whether a session wants the service, and whether it has reached the foreground (onStartCommand). */
        private var wanted = false
        private var running = false

        fun start(context: Context) {
            synchronized(this) { wanted = true }
            channels(context)
            runCatching { ContextCompat.startForegroundService(context, Intent(context, NetplayRelayService::class.java)) }
                .onFailure { Relay.log("the relay service could not start: $it") }
        }

        /** Stops the service once it is in the foreground: stopped before that, Android reports a crash. */
        fun stop(context: Context) {
            synchronized(this) {
                wanted = false
                if (!running) return
            }
            context.stopService(Intent(context, NetplayRelayService::class.java))
        }

        private fun channels(context: Context) {
            val system = context.getSystemService(NotificationManager::class.java) ?: return
            system.createNotificationChannel(
                NotificationChannel(CHANNEL_ONGOING, context.getString(R.string.netplay_notif_channel), NotificationManager.IMPORTANCE_LOW),
            )
            system.createNotificationChannel(
                NotificationChannel(CHANNEL_READY, context.getString(R.string.netplay_notif_channel_ready), NotificationManager.IMPORTANCE_HIGH),
            )
        }

        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun ongoing(context: Context): Notification = NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_stat_share)
            .setContentTitle(context.getString(R.string.netplay_notif_ongoing))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(context))
            .build()

        /** The joiner is ready while the host is in another app: back to OpenEmux starts the game. */
        fun notifyReady(context: Context, nick: String) {
            val name = nick.ifEmpty { context.getString(R.string.netplay_other_player) }
            val notification = NotificationCompat.Builder(context, CHANNEL_READY)
                .setSmallIcon(R.drawable.ic_stat_share)
                .setContentTitle(context.getString(R.string.netplay_notif_ready, name))
                .setContentText(context.getString(R.string.netplay_notif_ready_body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build()
            try {
                NotificationManagerCompat.from(context).notify(ID_READY, notification)
            } catch (_: SecurityException) {
                // No notification permission: the host's screen says it when it is back.
            }
        }

        fun clearReady(context: Context) {
            NotificationManagerCompat.from(context).cancel(ID_READY)
        }
    }
}
