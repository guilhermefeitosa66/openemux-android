package com.openemux.mobile.netplay

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** What a session tells the game screen: the other phone joined (host only), or the game together is over. */
interface SessionListener {
    fun joined() {}
    fun ended(reason: EndReason)
}

/**
 * One live link to the other phone after the handshake: pings every [Channel.PING_MS], reads the other side's pings
 * and goodbye, and reports [EndReason.LOST] after [Channel.SILENCE_MS] of silence. Ends once: whichever comes first of
 * the other side's goodbye, the silence, or [bye] here.
 */
class SessionLink(private val socket: Socket, private val listener: SessionListener) {
    private val over = AtomicBoolean(false)

    fun start() {
        socket.soTimeout = Channel.SILENCE_MS
        Thread({ pings() }, "netplay-ping").apply { isDaemon = true }.start()
        Thread({ reads() }, "netplay-read").apply { isDaemon = true }.start()
    }

    private fun pings() {
        try {
            while (!over.get()) {
                synchronized(socket) { Channel.write(socket.getOutputStream(), Channel.ping()) }
                Thread.sleep(Channel.PING_MS)
            }
        } catch (_: IOException) {
            // The reader sees the same broken link and ends the session.
        } catch (_: InterruptedException) {
        }
    }

    private fun reads() {
        val reason = try {
            readUntilEnd()
        } catch (_: SocketTimeoutException) {
            EndReason.LOST
        } catch (_: IOException) {
            EndReason.LOST
        }
        finish(reason, tell = false)
    }

    private fun readUntilEnd(): EndReason {
        val input = socket.getInputStream()
        while (true) {
            val line = Channel.read(input) ?: return EndReason.LOST
            if (line.optString("t") == "bye") return EndReason.of(line.optString("r"))?.takeIf { it != EndReason.SELF_BACKGROUND } ?: EndReason.LEFT
        }
    }

    /**
     * Ends the session from this side: tells the other phone [reason] (as it will read it), within [waitMs], and
     * closes. Nothing is reported to this side's listener: it is the one ending.
     */
    fun bye(reason: EndReason, waitMs: Long = 500) {
        if (!over.compareAndSet(false, true)) return
        val sender = Thread {
            runCatching { synchronized(socket) { Channel.write(socket.getOutputStream(), Channel.bye(reason)) } }
            runCatching { socket.close() }
        }
        sender.start()
        sender.join(waitMs)
        runCatching { socket.close() }
    }

    private fun finish(reason: EndReason, tell: Boolean) {
        if (!over.compareAndSet(false, true)) return
        if (tell) runCatching { synchronized(socket) { Channel.write(socket.getOutputStream(), Channel.bye(reason)) } }
        runCatching { socket.close() }
        listener.ended(reason)
    }
}

/**
 * The host's listener on the channel port, for as long as it hosts (issue 1076): answers each pre-flight with
 * [info], takes one session, and refuses everything after with `busy`. A wrong code costs the caller a second.
 */
class NetplayHost(
    private val info: HostInfo,
    private val code: String,
    private val listener: SessionListener,
    private val port: Int = info.port + 1,
) {
    private var server: ServerSocket? = null
    @Volatile private var link: SessionLink? = null
    private val closed = AtomicBoolean(false)

    /** Binds and starts accepting; throws when the port is taken. */
    fun start() {
        val socket = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) }
        server = socket
        Thread({ accept(socket) }, "netplay-host").apply { isDaemon = true }.start()
    }

    /** The port the listener took: [port], or the system's pick when it was 0 (tests). */
    val boundPort: Int get() = server?.localPort ?: port

    private fun accept(socket: ServerSocket) {
        while (!closed.get()) {
            val client = try { socket.accept() } catch (_: IOException) { return }
            Thread({ serve(client) }, "netplay-host-client").apply { isDaemon = true }.start()
        }
    }

    internal fun serve(client: Socket) {
        var keep = false
        try {
            client.soTimeout = Channel.HANDSHAKE_MS
            val input = client.getInputStream()
            val out = client.getOutputStream()
            val nonce = Channel.nonce()
            val (admission, clientNonce) = Channel.hostHandshake(input, out, code, nonce)
            when (admission) {
                Channel.Admission.Malformed -> return
                Channel.Admission.BadCode -> {
                    Thread.sleep(BAD_CODE_DELAY_MS)
                    Channel.write(out, Channel.error("bad-code"))
                }
                is Channel.Admission.Accepted -> {
                    if (admission.role == Channel.ROLE_SESSION) {
                        synchronized(this) {
                            if (link != null || closed.get()) {
                                Channel.write(out, Channel.error("busy"))
                                return
                            }
                            Channel.write(out, Channel.info(Channel.hostMac(code, clientNonce, nonce), info))
                            link = SessionLink(client, listener).also { it.start() }
                            keep = true
                        }
                        listener.joined()
                    } else {
                        Channel.write(out, Channel.info(Channel.hostMac(code, clientNonce, nonce), info))
                    }
                }
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        } finally {
            if (!keep) runCatching { client.close() }
        }
    }

    /** Stops hosting: the player in the session, if any, is told [reason]. */
    fun close(reason: EndReason = EndReason.LEFT) {
        if (!closed.compareAndSet(false, true)) return
        runCatching { server?.close() }
        link?.bye(reason)
    }

    companion object {
        const val BAD_CODE_DELAY_MS = 1_000L
    }
}

/** The client's side: the first contact (pre-flight) and the session link the game screen keeps. */
object NetplayClient {
    /** Asks the host at [address] which game it plays; throws [ChannelException] with the reason it could not. */
    fun preflight(address: NetplayAddress, code: String): HostInfo = connect(address, code, Channel.ROLE_PREFLIGHT).let { (socket, info) ->
        runCatching { socket.close() }
        info
    }

    /** Opens the session link to the host, started and reporting to [listener]. */
    fun session(address: NetplayAddress, code: String, listener: SessionListener): SessionLink {
        val (socket, _) = connect(address, code, Channel.ROLE_SESSION)
        return SessionLink(socket, listener).also { it.start() }
    }

    /**
     * A refused connection is a phone that answered with nothing listening: there, but not hosting. Anything else
     * (no route, no network, a timeout) is a phone this one cannot reach; Java reports "Network is unreachable" as a
     * [java.net.ConnectException] too, so the message decides.
     */
    internal fun connectError(e: IOException): ChannelError =
        if (e is java.net.ConnectException && e.message?.contains("refused", ignoreCase = true) == true) ChannelError.NOT_HOSTING
        else ChannelError.UNREACHABLE

    private fun connect(address: NetplayAddress, code: String, role: String): Pair<Socket, HostInfo> {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address.host, address.channelPort), Channel.CONNECT_MS)
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw ChannelException(connectError(e), cause = e)
        }
        try {
            socket.soTimeout = Channel.HANDSHAKE_MS
            return socket to Channel.clientHandshake(socket.getInputStream(), socket.getOutputStream(), code, role)
        } catch (e: ChannelException) {
            runCatching { socket.close() }
            throw e
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw ChannelException(ChannelError.UNREACHABLE, cause = e)
        }
    }
}
