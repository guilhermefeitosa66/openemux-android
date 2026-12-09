package com.openemux.mobile.netplay

import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A relay server on loopback that speaks the RetroArch tunnel protocol (issue 1278), the Kotlin twin of OpenEmux's
 * `tests/fake_relay.py`: a session per `RATS` + zero id, a joiner held until the host links it with `RATL`, a
 * connection naming an unknown session or joiner closed at once, and the joiners dropped with their session. The test
 * drives the rest: [ping], [sendRaw] to the host's control connection, [drop].
 */
class FakeRelay {
    private val listener = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val address = RelayAddress("127.0.0.1", listener.localPort)
    private val owners = ConcurrentHashMap<String, Socket>()
    private val pending = ConcurrentHashMap<String, Pair<Socket, String>>()
    val pongs = ConcurrentHashMap<String, AtomicInteger>()
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val counter = AtomicInteger(0)
    /** Sessions the relay opened, in order, as hex. */
    val sessions = CopyOnWriteArrayList<String>()

    init {
        Thread({ accept() }, "fake-relay").apply { isDaemon = true }.start()
    }

    fun close() {
        runCatching { listener.close() }
        sockets.forEach { runCatching { it.close() } }
    }

    fun ping(session: ByteArray) = control(session).getOutputStream().write(Relay.MAGIC_PING)

    fun sendRaw(session: ByteArray, data: ByteArray) = control(session).getOutputStream().write(data)

    fun drop(session: ByteArray) {
        runCatching { control(session).shutdownInput() }
        runCatching { control(session).shutdownOutput() }
    }

    fun hasSession(session: ByteArray) = owners.containsKey(session.toHex())

    private fun control(session: ByteArray) = owners.getValue(session.toHex())

    fun waitFor(timeoutMs: Long = 3_000, predicate: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(10)
        }
        return predicate()
    }

    private fun accept() {
        while (true) {
            val sock = try { listener.accept() } catch (_: IOException) { return }
            sockets += sock
            Thread({ handle(sock) }, "fake-relay-conn").apply { isDaemon = true }.start()
        }
    }

    private fun newId(): ByteArray = ByteArray(Relay.ID_SIZE).also {
        val n = counter.incrementAndGet()
        it[0] = 0x5a
        it[Relay.ID_SIZE - 1] = n.toByte()
    }

    private fun handle(sock: Socket) {
        val input = sock.getInputStream()
        val magic = readExact(input, Relay.MAGIC_SIZE) ?: return sock.close()
        val id = readExact(input, Relay.ID_SIZE) ?: return sock.close()
        when {
            magic.contentEquals(Relay.MAGIC_SESSION) && id.contentEquals(Relay.NO_ID) -> {
                val session = newId()
                val key = session.toHex()
                owners[key] = sock
                pongs[key] = AtomicInteger(0)
                sessions += key
                sock.getOutputStream().write(Relay.MAGIC_SESSION + session)
                // The host's control connection: count its pongs; when it goes, the session and its joiners go too.
                while (true) {
                    val answer = readExact(input, Relay.MAGIC_SIZE) ?: break
                    if (answer.contentEquals(Relay.MAGIC_PING)) pongs.getValue(key).incrementAndGet()
                }
                owners.remove(key)
                pending.entries.filter { it.value.second == key }.forEach { (joiner, held) ->
                    pending.remove(joiner)
                    runCatching { held.first.close() }
                }
                runCatching { sock.close() }
            }
            magic.contentEquals(Relay.MAGIC_SESSION) -> {
                val key = id.toHex()
                val owner = owners[key] ?: return sock.close()
                val joiner = newId()
                pending[joiner.toHex()] = sock to key
                runCatching { owner.getOutputStream().write(Relay.MAGIC_LINK + joiner) }
            }
            magic.contentEquals(Relay.MAGIC_LINK) -> {
                val held = pending.remove(id.toHex()) ?: return sock.close()
                pipe(held.first, sock)
            }
            else -> sock.close()
        }
    }

    private fun pipe(a: Socket, b: Socket) {
        fun copy(from: Socket, to: Socket) {
            val chunk = ByteArray(65536)
            try {
                while (true) {
                    val n = from.getInputStream().read(chunk)
                    if (n < 0) break
                    to.getOutputStream().write(chunk, 0, n)
                }
            } catch (_: IOException) {
            }
            runCatching { from.close() }
            runCatching { to.close() }
        }
        Thread({ copy(a, b) }, "fake-relay-pipe").apply { isDaemon = true }.start()
        copy(b, a)
    }

    companion object {
        fun readExact(input: InputStream, size: Int): ByteArray? {
            val out = ByteArray(size)
            var got = 0
            while (got < size) {
                val n = try { input.read(out, got, size - got) } catch (_: IOException) { return null }
                if (n < 0) return null
                got += n
            }
            return out
        }
    }
}
