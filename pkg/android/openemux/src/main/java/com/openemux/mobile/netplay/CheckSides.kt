package com.openemux.mobile.netplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/** How the joiner's check ended without an error: a game to start, or its own refusal, told to the host. */
sealed interface JoinOutcome<out T> {
    val offer: Offer
    val verdict: T

    /** `ready`, and the host's RetroArch takes the connection on [port]. */
    data class Go<T>(override val offer: Offer, override val verdict: T, val port: Int) : JoinOutcome<T>

    /** This side refused with [status]. */
    data class Refused<T>(override val offer: Offer, override val verdict: T, val status: JoinStatus) : JoinOutcome<T>
}

/** The joiner's side of the check (the desktop's `check_over`), over any connected stream. */
object CheckJoiner {
    /**
     * Proves [code] to the host on [line], judges its offer with [judge] (the status, and what the caller needs to start
     * the game), tells the host as [nick], and after `ready` waits for `go`. Throws [CheckException] when the check
     * cannot finish; a read that times out or a broken stream is [CheckError.UNREACHABLE].
     */
    suspend fun <T> check(line: CheckLine, code: String, nick: String, judge: suspend (Offer) -> Pair<JoinStatus, T>): JoinOutcome<T> {
        val offer: Offer
        val verdict: T
        val final: JSONObject
        try {
            line.timeout(NetplayCheck.IO_TIMEOUT_MS)
            val hello = line.receive()
            if (hello.opt("error") == NetplayCheck.WRONG_CODE) throw CheckException(CheckError.WRONG_CODE)
            val version = hello.opt("hello")
            if (version != null && NetplayCheck.integer(version) != NetplayCheck.PROTOCOL.toLong()) {
                // Another version: say which one this side speaks, then hang up ("update both").
                runCatching { line.send(JSONObject().put("error", NetplayCheck.PROTOCOL_MISMATCH).put("protocol", NetplayCheck.PROTOCOL)) }
                throw CheckException(CheckError.PROTOCOL_ERROR, "host on protocol $version")
            }
            val nonce = hello.opt("nonce") as? String ?: throw CheckException(CheckError.PROTOCOL_ERROR, "no hello")
            line.closed = CheckError.PROTOCOL_ERROR
            line.send(JSONObject().put("proof", NetplayCheck.proof(code, nonce)))
            val answer = line.receive()
            if (answer.opt("error") == NetplayCheck.WRONG_CODE) throw CheckException(CheckError.WRONG_CODE)
            offer = Offer.fromJson(answer.opt("offer")) ?: throw CheckException(CheckError.PROTOCOL_ERROR, "bad offer")
            // A host that hangs up from here on spoke the protocol: it went quiet (its wait for the status ran out).
            line.closed = CheckError.UNREACHABLE
            line.timeout(NetplayCheck.JUDGE_TIMEOUT_MS)
            val (status, judged) = judge(offer)
            verdict = judged
            line.timeout(NetplayCheck.IO_TIMEOUT_MS)
            line.send(JSONObject().put("status", status.id).put("nick", nick))
            if (status != JoinStatus.READY) return JoinOutcome.Refused(offer, verdict, status)
            line.timeout(NetplayCheck.GO_TIMEOUT_MS)
            final = line.receive()
        } catch (e: CheckException) {
            throw e
        } catch (e: IOException) {
            throw CheckException(CheckError.UNREACHABLE, cause = e)
        }
        val go = NetplayCheck.integer(final.opt("go"))
        if (go != null && go in 1..65535) return JoinOutcome.Go(offer, verdict, go.toInt())
        if (final.opt("error") == NetplayCheck.HOST_FAILED) throw CheckException(CheckError.HOST_FAILED)
        throw CheckException(CheckError.PROTOCOL_ERROR, "no go")
    }
}

/** What the host's screen shows about the last joiner (the protocol's section 8, host column). */
sealed interface JoinerReport {
    data class Status(val status: JoinStatus, val nick: String) : JoinerReport

    /** Someone on another version of OpenEmux tried: said once per waiting panel, and no wrong code counted. */
    data object OtherVersion : JoinerReport
}

/**
 * The host's side of the check (the desktop's `CheckServer.handle`), one joiner at a time, over any connected stream.
 * [start] is called after `ready` with the joiner's name: RetroArch's port once it accepts connections, or null when
 * the game cannot be played together (`host_failed`). After 20 wrong codes every joiner hears `wrong_code` at once.
 */
class CheckHost(
    private val offer: Offer,
    private val code: String,
    private val report: (JoinerReport) -> Unit,
    private val start: (nick: String) -> Int?,
    private val nonce: () -> String = { NetplayCheck.nonce() },
) {
    @Volatile var failedProofs = 0
        internal set
    @Volatile var started = false
        private set
    private var toldOtherVersion = false
    private val stopped = AtomicBoolean(false)

    /**
     * One joiner, start to finish; the caller closes the stream. Once the game has started (or [stop]), a joiner gets
     * no answer. A joiner that hangs up or breaks the exchange only ends its own turn. Returns whether the game started.
     */
    fun serve(line: CheckLine): Boolean = synchronized(this) {
        if (started || stopped.get()) return started
        try {
            handle(line)
        } catch (_: IOException) {
            // The joiner hung up or spoke nonsense: the host keeps waiting with the same code.
        }
        started
    }

    fun stop() = stopped.set(true)

    private fun handle(line: CheckLine) {
        line.timeout(NetplayCheck.IO_TIMEOUT_MS)
        if (failedProofs >= NetplayCheck.MAX_FAILED_PROOFS) {
            line.send(JSONObject().put("error", NetplayCheck.WRONG_CODE))
            return
        }
        val nonce = nonce()
        line.send(JSONObject().put("hello", NetplayCheck.PROTOCOL).put("nonce", nonce))
        val answer = line.receive()
        if (!answer.has("proof") && otherVersion(answer)) {
            if (!toldOtherVersion) {
                toldOtherVersion = true
                report(JoinerReport.OtherVersion)
            }
            return
        }
        if (!NetplayCheck.sameProof(answer.opt("proof") as? String ?: "", NetplayCheck.proof(code, nonce))) {
            failedProofs++
            line.send(JSONObject().put("error", NetplayCheck.WRONG_CODE))
            return
        }
        line.send(JSONObject().put("offer", offer.toJson()))
        line.timeout(NetplayCheck.JUDGE_TIMEOUT_MS)
        val reply = line.receive()
        val status = JoinStatus.of(reply.opt("status")) ?: throw CheckException(CheckError.PROTOCOL_ERROR, "unknown status")
        val nick = NetplayCheck.cleanNick(reply.opt("nick"))
        report(JoinerReport.Status(status, nick))
        if (status != JoinStatus.READY) return
        val port = start(nick)
        if (port == null) {
            line.send(JSONObject().put("error", NetplayCheck.HOST_FAILED))
            return
        }
        started = true
        line.send(JSONObject().put("go", port))
    }

    /** A newer joiner says so; the Android app's check before issue 1285 opened with `{"t": "hello", "v": 1, ...}`. */
    private fun otherVersion(answer: JSONObject): Boolean =
        answer.opt("error") == NetplayCheck.PROTOCOL_MISMATCH || (answer.opt("t") == "hello" && answer.has("v"))
}

/**
 * The host's listener on the check port (RetroArch's + 1), while its waiting panel is up: each joiner served in
 * turn by [check], until one gets `go`; then it stops listening.
 */
class NetplayHost(private val check: CheckHost, private val port: Int) {
    private var server: ServerSocket? = null
    private val closed = AtomicBoolean(false)

    /** Binds every address of the phone and starts accepting; throws when the port is taken. */
    fun start() {
        val socket = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) }
        server = socket
        Thread({ accept(socket) }, "netplay-check").apply { isDaemon = true }.start()
    }

    /** The port the listener took: [port], or the system's pick when it was 0 (tests). */
    val boundPort: Int get() = server?.localPort ?: port

    private fun accept(socket: ServerSocket) {
        while (!closed.get()) {
            val client = try { socket.accept() } catch (_: IOException) { return }
            val started = client.use { serve(it) }
            if (started) {
                close()
                return
            }
        }
    }

    internal fun serve(client: Socket): Boolean = check.serve(CheckLine(client.getInputStream(), client.getOutputStream(), { client.soTimeout = it }))

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        check.stop()
        runCatching { server?.close() }
    }
}

/** The joiner's connection to a host on the same network. */
object NetplayClient {
    /**
     * A refused connection is a device that answered with nothing listening: there, but not hosting. Anything else
     * (no route, no network, a timeout) is one this phone cannot reach; Java reports "Network is unreachable" as a
     * [ConnectException] too, so the message decides.
     */
    internal fun connectError(e: IOException): CheckError =
        if (e is ConnectException && e.message?.contains("refused", ignoreCase = true) == true) CheckError.NOT_HOSTING
        else CheckError.UNREACHABLE

    /**
     * The whole check with the host at [address] ([CheckJoiner.check]). Leaving (the caller's coroutine cancelled)
     * closes the connection, which the host takes as a joiner hanging up.
     */
    suspend fun <T> join(address: NetplayAddress, code: String, nick: String, judge: suspend (Offer) -> Pair<JoinStatus, T>): JoinOutcome<T> = coroutineScope {
        val socket = Socket()
        val closer = launch { try { awaitCancellation() } finally { runCatching { socket.close() } } }
        try {
            withContext(Dispatchers.IO) {
                try {
                    socket.connect(InetSocketAddress(address.host, address.channelPort), NetplayCheck.CONNECT_MS)
                } catch (e: IOException) {
                    throw CheckException(connectError(e), cause = e)
                }
                CheckJoiner.check(CheckLine(socket.getInputStream(), socket.getOutputStream(), { socket.soTimeout = it }), code, nick, judge)
            }
        } catch (e: CheckException) {
            // The connection closed because the player left: that is the end, not a host gone quiet.
            ensureActive()
            throw e
        } finally {
            closer.cancel()
            runCatching { socket.close() }
        }
    }
}
