package com.openemux.mobile.netplay

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** A relay server's address, as libretro's lobby gives it. */
data class RelayAddress(val host: String, val port: Int)

/** The relay could not be used; the message says why, for the log. */
class RelayException(message: String) : IOException(message)

/** Opens a TCP connection to an address within a timeout; the seam the tests replace. */
fun interface Connector {
    fun connect(address: RelayAddress, timeoutMs: Int): Socket

    companion object {
        val TCP = Connector { address, timeoutMs ->
            Socket().apply {
                try {
                    connect(InetSocketAddress(address.host, address.port), timeoutMs)
                } catch (e: IOException) {
                    close()
                    throw e
                }
            }
        }
    }
}

/**
 * Playing together through a relay server, without RetroArch's relay mode (issue 1278, the desktop's issues 1210 and
 * 1283). A stock RetroArch gives the session id it gets from a relay only to the public lobby, which OpenEmux never
 * announces to; so the app speaks the relay's protocol itself, and RetroArch plays as on a local network: the host's
 * app forwards the linked joiner to its own RetroArch on loopback, the joiner's app forwards its RetroArch's loopback
 * connection into the session ([LocalBridge]). The play-together check runs over a relay link of its own first.
 *
 * The protocol is the one of the open-source RetroArch tunnel server (libretro/netplay-tunnel-server), as OpenEmux's
 * `core/netplay_relay.py` speaks it. Every message is a 4-byte magic, most with a 12-byte id:
 *
 * - host → relay, new connection: `RATS` + 12 zero bytes asks for a session; the relay answers `RATS` + the session id
 *   on it, which stays open as the session's control connection;
 * - joiner → relay, new connection: `RATS` + session id; held until the host links it, closed when no such session;
 * - relay → host, control: `RATL` + joiner id when a joiner arrived;
 * - host → relay, new connection: `RATL` + joiner id links it: from then on both connections are one byte stream;
 * - relay → host, control: `RATP` when idle, answered with `RATP`;
 * - `RATA` + id + 16-byte address: an answer to a question never asked here, read past.
 */
object Relay {
    val MAGIC_SESSION = "RATS".toByteArray(Charsets.US_ASCII)
    val MAGIC_LINK = "RATL".toByteArray(Charsets.US_ASCII)
    val MAGIC_ADDRESS = "RATA".toByteArray(Charsets.US_ASCII)
    val MAGIC_PING = "RATP".toByteArray(Charsets.US_ASCII)
    const val MAGIC_SIZE = 4
    const val ID_SIZE = 12
    const val ADDRESS_SIZE = 16
    val NO_ID = ByteArray(ID_SIZE)

    const val CONNECT_TIMEOUT_MS = 10_000
    /** How often a waiting loop wakes up to see whether it was closed. */
    const val POLL_MS = 500
    const val BRIDGE_CHUNK = 65536
    internal const val TAG = "OpenEmuxRelay"

    /** [value] as a relay id: 12 bytes, not all zero. */
    fun checkId(value: ByteArray): ByteArray {
        require(value.size == ID_SIZE && !value.contentEquals(NO_ID)) { "a relay id is 12 bytes, not all zero" }
        return value.copyOf()
    }

    internal fun open(address: RelayAddress, connector: Connector, timeoutMs: Int): Socket = try {
        connector.connect(address, timeoutMs)
    } catch (e: IOException) {
        throw RelayException("cannot reach the relay at ${address.host}:${address.port}: ${e.message}")
    }

    internal fun sendFirst(socket: Socket, data: ByteArray): Socket {
        try {
            socket.getOutputStream().apply { write(data); flush() }
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw RelayException("the relay hung up: ${e.message}")
        }
        return socket
    }

    /** A joiner's connection into [sessionId] at [address]; a session that is gone shows as the relay closing it. */
    fun join(address: RelayAddress, sessionId: ByteArray, connector: Connector = Connector.TCP, timeoutMs: Int = CONNECT_TIMEOUT_MS): Socket {
        val id = checkId(sessionId)
        return sendFirst(open(address, connector, timeoutMs), MAGIC_SESSION + id)
    }

    /** The host's end of the joiner [joinerId], linked through the relay. */
    fun link(address: RelayAddress, joinerId: ByteArray, connector: Connector = Connector.TCP, timeoutMs: Int = CONNECT_TIMEOUT_MS): Socket {
        val id = checkId(joinerId)
        return sendFirst(open(address, connector, timeoutMs), MAGIC_LINK + id)
    }

    internal fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }
}

/** Exact-size reads off a socket that a stop can interrupt between its short timeouts. */
internal class ExactReader(private val input: InputStream, private val stopped: AtomicBoolean) {
    private var buffer = ByteArray(0)

    /** [size] bytes, or null once closed, stopped or, unless [patient], timed out. */
    fun read(size: Int, patient: Boolean = true): ByteArray? {
        val chunk = ByteArray(4096)
        while (buffer.size < size) {
            if (stopped.get()) return null
            val n = try {
                input.read(chunk)
            } catch (_: SocketTimeoutException) {
                if (patient) continue
                return null
            } catch (_: IOException) {
                return null
            }
            if (n < 0) return null
            buffer += chunk.copyOf(n)
        }
        val data = buffer.copyOf(size)
        buffer = buffer.copyOfRange(size, buffer.size)
        return data
    }
}

/**
 * The host's session on a relay, open while it waits for and plays with a joiner. [onLink] gets each joiner the relay
 * announces, already linked ([Relay.link]), on the session's thread: it owns the socket and hands it off quickly, since
 * the relay's pings wait meanwhile. A joiner whose link fails, or that [onLink] throws on, is skipped. [onClosed] is
 * called once when the relay drops the session, never after [close].
 */
class RelaySession(
    val address: RelayAddress,
    private val onLink: (Socket) -> Unit,
    private val onClosed: ((String) -> Unit)? = null,
    private val connector: Connector = Connector.TCP,
    private val timeoutMs: Int = Relay.CONNECT_TIMEOUT_MS,
) {
    private val stopped = AtomicBoolean(false)
    @Volatile private var socket: Socket? = null
    @Volatile private var thread: Thread? = null
    @Volatile var sessionId: ByteArray? = null
        private set

    /** Asks the relay for a session; returns its id or throws [RelayException]. */
    fun open(): ByteArray {
        val sock = Relay.sendFirst(Relay.open(address, connector, timeoutMs), Relay.MAGIC_SESSION + Relay.NO_ID)
        sock.soTimeout = timeoutMs
        val reader = ExactReader(sock.getInputStream(), stopped)
        val answer = reader.read(Relay.MAGIC_SIZE + Relay.ID_SIZE, patient = false)
        val id = answer?.copyOfRange(Relay.MAGIC_SIZE, answer.size)
        if (answer == null || !answer.copyOf(Relay.MAGIC_SIZE).contentEquals(Relay.MAGIC_SESSION) || id!!.contentEquals(Relay.NO_ID)) {
            runCatching { sock.close() }
            throw RelayException("the relay did not open a session")
        }
        sessionId = id
        socket = sock
        sock.soTimeout = Relay.POLL_MS
        thread = Thread({ run(sock, reader) }, "netplay-relay").apply { isDaemon = true; start() }
        return id
    }

    /** Ends the session: the relay forgets it and drops the joiners not yet linked. */
    fun close() {
        stopped.set(true)
        socket?.let { runCatching { it.close() } }
        socket = null
    }

    val isOpen: Boolean get() = thread?.isAlive == true

    /** Waits for the session's thread to end (tests). */
    fun await(timeoutMs: Long) {
        thread?.join(timeoutMs)
    }

    private fun run(sock: Socket, reader: ExactReader) {
        val reason = serve(sock, reader)
        if (stopped.get()) return
        close()
        Relay.log("the session ended: $reason")
        onClosed?.invoke(reason)
    }

    private fun serve(sock: Socket, reader: ExactReader): String {
        val gone = "the relay closed the session"
        while (true) {
            val magic = reader.read(Relay.MAGIC_SIZE) ?: return gone
            when {
                magic.contentEquals(Relay.MAGIC_PING) -> try {
                    sock.getOutputStream().apply { write(Relay.MAGIC_PING); flush() }
                } catch (_: IOException) {
                    return gone
                }
                magic.contentEquals(Relay.MAGIC_LINK) -> link(reader.read(Relay.ID_SIZE) ?: return gone)
                magic.contentEquals(Relay.MAGIC_ADDRESS) -> reader.read(Relay.ID_SIZE + Relay.ADDRESS_SIZE) ?: return gone
                else -> return "the relay sent something unknown: ${String(magic, Charsets.ISO_8859_1)}"
            }
        }
    }

    private fun link(joinerId: ByteArray) {
        val sock = try {
            Relay.link(address, joinerId, connector, timeoutMs)
        } catch (e: IOException) {
            Relay.log("a joiner could not be linked: ${e.message}")
            return
        } catch (e: IllegalArgumentException) {
            Relay.log("a joiner could not be linked: ${e.message}")
            return
        }
        try {
            onLink(sock)
        } catch (e: Exception) {
            Relay.log("a linked joiner could not be handed over: $e")
            runCatching { sock.close() }
        }
    }
}

/**
 * Copies bytes both ways between two connected sockets until either side ends; then both are closed and [onEnd] is
 * called once (not after [stop]). [sent] and [received] count the bytes from [a] to [b] and back, for the log.
 */
class Bridge(private val a: Socket, private val b: Socket, private val onEnd: (() -> Unit)? = null) {
    private val stopped = AtomicBoolean(false)
    private val ended = AtomicBoolean(false)
    @Volatile var sent = 0L
        private set
    @Volatile var received = 0L
        private set
    private val threads = mutableListOf<Thread>()

    fun start() {
        for (s in listOf(a, b)) s.soTimeout = 0
        threads += Thread({ copy(a, b, true) }, "netplay-bridge-out").apply { isDaemon = true }
        threads += Thread({ copy(b, a, false) }, "netplay-bridge-in").apply { isDaemon = true }
        threads.forEach(Thread::start)
    }

    /** Ends the copy; a side blocked on the other ends too. */
    fun stop() {
        stopped.set(true)
        closeBoth()
    }

    val isRunning: Boolean get() = threads.any(Thread::isAlive)

    /** Waits for both copies to end (tests). */
    fun await(timeoutMs: Long) {
        threads.forEach { it.join(timeoutMs) }
    }

    private fun copy(from: Socket, to: Socket, out: Boolean) {
        val chunk = ByteArray(Relay.BRIDGE_CHUNK)
        try {
            val input = from.getInputStream()
            val output = to.getOutputStream()
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                output.write(chunk, 0, n)
                output.flush()
                if (out) sent += n else received += n
            }
        } catch (_: IOException) {
            // Either side went away: the copy ends, and with it the other direction.
        }
        if (!ended.compareAndSet(false, true)) return
        closeBoth()
        Relay.log("bridge closed after $sent bytes out, $received in")
        if (!stopped.get()) onEnd?.invoke()
    }

    private fun closeBoth() {
        for (s in listOf(a, b)) runCatching { s.close() }
    }
}

/**
 * The joiner's loopback port, forwarded into the relay session. [start] listens on 127.0.0.1 and returns the port for
 * RetroArch's connect; the first connection there is joined to the session ([Relay.join]) and bridged, nothing else is
 * accepted. [onEnd] is called once when the game's connection ends or could not be made, never after [stop].
 */
class LocalBridge(
    private val address: RelayAddress,
    private val sessionId: ByteArray,
    private val onEnd: (() -> Unit)? = null,
    private val join: (RelayAddress, ByteArray) -> Socket = { a, id -> Relay.join(a, id) },
    private val acceptTimeoutMs: Long = ACCEPT_TIMEOUT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val stopped = AtomicBoolean(false)
    private val ended = AtomicBoolean(false)
    @Volatile private var listener: ServerSocket? = null
    @Volatile var bridge: Bridge? = null
        private set
    @Volatile private var thread: Thread? = null

    /** Where [start] listens: the address RetroArch is given, [NetplayAddress.LOOPBACK]; null before [start]. */
    val localAddress: InetAddress? get() = listener?.inetAddress

    fun start(): Int {
        val server = ServerSocket(0, 1, NetplayAddress.loopbackInet())
        server.soTimeout = Relay.POLL_MS
        listener = server
        thread = Thread({ run(server) }, "netplay-local").apply { isDaemon = true; start() }
        return server.localPort
    }

    fun stop() {
        stopped.set(true)
        listener?.let { runCatching { it.close() } }
        listener = null
        bridge?.stop()
    }

    /** Waits for the accepting thread to end (tests). */
    fun await(timeoutMs: Long) {
        thread?.join(timeoutMs)
    }

    private fun run(server: ServerSocket) {
        val local = accept(server) ?: return ended()
        val remote = try {
            join(address, sessionId)
        } catch (e: IOException) {
            Relay.log("the game could not join the session: ${e.message}")
            runCatching { local.close() }
            return ended()
        }
        val b = Bridge(local, remote, ::ended)
        bridge = b
        if (stopped.get()) return b.stop()
        b.start()
    }

    private fun accept(server: ServerSocket): Socket? {
        val deadline = clock() + acceptTimeoutMs
        try {
            while (!stopped.get() && clock() < deadline) {
                try {
                    return server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
            }
            return null
        } catch (_: IOException) {
            return null
        } finally {
            runCatching { server.close() }
        }
    }

    private fun ended() {
        if (stopped.get() || !ended.compareAndSet(false, true)) return
        onEnd?.invoke()
    }

    companion object {
        /** How long the joiner's RetroArch gets to connect to the loopback port. */
        const val ACCEPT_TIMEOUT_MS = 120_000L
    }
}
