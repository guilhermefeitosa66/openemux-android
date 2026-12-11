package com.openemux.mobile.netplay

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** The relay protocol, the two-way copy and the joiner's loopback bridge (issue 1278), against a relay on loopback. */
class RelayTest {
    private val relay = FakeRelay()
    private val cleanup = mutableListOf<() -> Unit>()

    @After
    fun tearDown() {
        cleanup.forEach { runCatching(it) }
        relay.close()
    }

    private fun session(onLink: (Socket) -> Unit = { it.close() }, onClosed: ((String) -> Unit)? = null): RelaySession =
        RelaySession(relay.address, onLink, onClosed, timeoutMs = 2_000).also { cleanup += it::close }

    private fun Socket.say(text: String) = getOutputStream().apply { write(text.toByteArray()); flush() }

    private fun Socket.hear(size: Int): String? {
        soTimeout = 3_000
        return FakeRelay.readExact(getInputStream(), size)?.let { String(it) }
    }

    @Test
    fun `a session opens, links a joiner and both ends talk`() {
        val links = LinkedBlockingQueue<Socket>()
        val host = session(onLink = { links += it })
        val id = host.open()
        assertArrayEquals(id, host.sessionId)
        assertTrue(host.isOpen)
        val joiner = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        val linked = links.poll(3, TimeUnit.SECONDS)!!.also { s -> cleanup += { s.close() } }
        joiner.say("hello")
        assertEquals("hello", linked.hear(5))
        linked.say("back")
        assertEquals("back", joiner.hear(4))
    }

    @Test
    fun `the session answers the relay's pings and reads past an address`() {
        val host = session()
        val id = host.open()
        relay.ping(id)
        assertTrue(relay.waitFor { relay.pongs.getValue(id.toHex()).get() == 1 })
        relay.sendRaw(id, Relay.MAGIC_ADDRESS + ByteArray(Relay.ID_SIZE + Relay.ADDRESS_SIZE))
        relay.ping(id)
        assertTrue(relay.waitFor { relay.pongs.getValue(id.toHex()).get() == 2 })
        assertTrue(host.isOpen)
    }

    @Test
    fun `the relay dropping the session is said once`() {
        val reasons = LinkedBlockingQueue<String>()
        val host = session(onClosed = { reasons += it })
        val id = host.open()
        relay.drop(id)
        assertEquals("the relay closed the session", reasons.poll(3, TimeUnit.SECONDS))
        host.await(3_000)
        assertFalse(host.isOpen)
        assertNull(reasons.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `something unknown ends the session with what it was`() {
        val reasons = LinkedBlockingQueue<String>()
        val host = session(onClosed = { reasons += it })
        val id = host.open()
        relay.sendRaw(id, "WHAT".toByteArray())
        assertEquals("the relay sent something unknown: WHAT", reasons.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `a link or an address cut short ends the session`() {
        for (partial in listOf(Relay.MAGIC_LINK + ByteArray(3), Relay.MAGIC_ADDRESS + ByteArray(5))) {
            val reasons = LinkedBlockingQueue<String>()
            val host = session(onClosed = { reasons += it })
            val id = host.open()
            relay.sendRaw(id, partial)
            relay.drop(id)
            assertEquals("the relay closed the session", reasons.poll(3, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `close is silent and the relay forgets the session`() {
        val closed = AtomicBoolean(false)
        val host = session(onClosed = { closed.set(true) })
        val id = host.open()
        host.close()
        host.await(3_000)
        assertFalse(host.isOpen)
        assertTrue(relay.waitFor { !relay.hasSession(id) })
        assertFalse(closed.get())
        // Closing twice is harmless.
        host.close()
    }

    @Test
    fun `a joiner whose link fails, or that the host cannot take, is skipped`() {
        val calls = AtomicInteger(0)
        val host = session(onLink = { calls.incrementAndGet(); throw IllegalStateException("busy") })
        val id = host.open()
        val first = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        assertTrue(relay.waitFor { calls.get() == 1 })
        // The relay closes the joiner's held connection once the host's end is gone.
        assertNull(first.hear(1))
        // A RATL for a joiner nobody holds: the link is refused, the session goes on.
        relay.sendRaw(id, Relay.MAGIC_LINK + ByteArray(12) { 9 })
        relay.ping(id)
        assertTrue(relay.waitFor { relay.pongs.getValue(id.toHex()).get() == 1 })
        assertTrue(host.isOpen)
    }

    @Test
    fun `a link to an id of zeros is refused without a connection`() {
        val links = AtomicInteger(0)
        val host = session(onLink = { links.incrementAndGet() })
        val id = host.open()
        relay.sendRaw(id, Relay.MAGIC_LINK + Relay.NO_ID)
        relay.ping(id)
        assertTrue(relay.waitFor { relay.pongs.getValue(id.toHex()).get() == 1 })
        assertEquals(0, links.get())
    }

    @Test
    fun `a relay that does not open a session is an error`() {
        // Something that answers with the wrong magic, then hangs up.
        val fake = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        cleanup += { fake.close() }
        Thread { fake.accept().use { it.getOutputStream().write("NOPE".toByteArray() + ByteArray(12) { 1 }) } }.start()
        val e = assertThrows(RelayException::class.java) { RelaySession(RelayAddress("127.0.0.1", fake.localPort), {}, timeoutMs = 2_000).open() }
        assertEquals("the relay did not open a session", e.message)
        // Nothing listening at all.
        val port = ServerSocket(0).use { it.localPort }
        assertTrue(assertThrows(RelayException::class.java) { RelaySession(RelayAddress("127.0.0.1", port), {}).open() }.message!!.startsWith("cannot reach the relay"))
    }

    @Test
    fun `a relay that answers nothing in time does not open a session`() {
        val silent = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        cleanup += { silent.close() }
        val held = CopyOnWriteArrayList<Socket>()
        Thread { runCatching { held += silent.accept() } }.start()
        cleanup += { held.forEach(Socket::close) }
        assertThrows(RelayException::class.java) { RelaySession(RelayAddress("127.0.0.1", silent.localPort), {}, timeoutMs = 300).open() }
    }

    @Test
    fun `a relay that hangs up on the first message is an error`() {
        val sock = object : Socket() {
            override fun getOutputStream(): OutputStream = object : OutputStream() {
                override fun write(b: Int) = throw IOException("broken pipe")
            }
        }
        val e = assertThrows(RelayException::class.java) { Relay.join(relay.address, ByteArray(12) { 1 }, { _, _ -> sock }) }
        assertTrue(e.message!!.startsWith("the relay hung up"))
        assertTrue(sock.isClosed)
    }

    @Test
    fun `ids are checked`() {
        assertThrows(IllegalArgumentException::class.java) { Relay.join(relay.address, ByteArray(12)) }
        assertThrows(IllegalArgumentException::class.java) { Relay.link(relay.address, ByteArray(5) { 1 }) }
        val id = ByteArray(12) { 3 }
        val copy = Relay.checkId(id)
        id[0] = 9
        assertEquals(3, copy[0].toInt())
    }

    @Test
    fun `a joiner naming no session is closed by the relay`() {
        val joiner = Relay.join(relay.address, ByteArray(12) { 4 })
        cleanup += { joiner.close() }
        assertNull(joiner.hear(1))
    }

    @Test
    fun `the TCP connector closes what it could not connect`() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(IOException::class.java) { Connector.TCP.connect(RelayAddress("127.0.0.1", port), 500) }
    }

    // -- Bridge ---------------------------------------------------------------------------------------------------

    private fun pair(): Pair<Socket, Socket> {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val client = Socket(InetAddress.getLoopbackAddress(), server.localPort)
        val accepted = server.accept()
        server.close()
        cleanup += { client.close(); accepted.close() }
        return client to accepted
    }

    @Test
    fun `a bridge copies both ways, counts and ends once`() {
        val (outerA, a) = pair()
        val (b, outerB) = pair()
        val ended = AtomicInteger(0)
        val bridge = Bridge(a, b) { ended.incrementAndGet() }
        bridge.start()
        assertTrue(bridge.isRunning)
        outerA.say("ping!")
        assertEquals("ping!", outerB.hear(5))
        outerB.say("pong")
        assertEquals("pong", outerA.hear(4))
        outerA.close()
        bridge.await(3_000)
        assertFalse(bridge.isRunning)
        assertEquals(1, ended.get())
        assertEquals(5L, bridge.sent)
        assertEquals(4L, bridge.received)
        assertTrue(a.isClosed && b.isClosed)
    }

    @Test
    fun `stopping a bridge closes both sides without calling back`() {
        val (_, a) = pair()
        val (b, outerB) = pair()
        val ended = AtomicInteger(0)
        val bridge = Bridge(a, b) { ended.incrementAndGet() }
        bridge.start()
        bridge.stop()
        bridge.await(3_000)
        assertNull(outerB.hear(1))
        assertEquals(0, ended.get())
    }

    @Test
    fun `a bridge whose write fails ends`() {
        val (outerA, a) = pair()
        val broken = object : Socket() {
            override fun getInputStream(): InputStream = object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(2_000); return -1 }
            }
            override fun getOutputStream(): OutputStream = object : OutputStream() {
                override fun write(b: Int) = throw IOException("gone")
                override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("gone")
            }
        }
        val ended = LinkedBlockingQueue<Unit>()
        Bridge(a, broken) { ended += Unit }.start()
        outerA.say("x")
        assertTrue(ended.poll(3, TimeUnit.SECONDS) != null)
    }

    // -- LocalBridge ----------------------------------------------------------------------------------------------

    @Test
    fun `the joiner's game is forwarded into the session`() {
        val links = LinkedBlockingQueue<Socket>()
        val host = session(onLink = { links += it })
        val id = host.open()
        val ended = AtomicInteger(0)
        val local = LocalBridge(relay.address, id, { ended.incrementAndGet() })
        cleanup += local::stop
        assertNull(local.localAddress)
        val port = local.start()
        // Where RetroArch is told to connect, not getLoopbackAddress() (::1 on Android, issue 1342).
        val bound = local.localAddress!!
        assertTrue(bound is Inet4Address)
        assertEquals(NetplayAddress.LOOPBACK, bound.hostAddress)
        val game = Socket(NetplayAddress.LOOPBACK, port).also { s -> cleanup += { s.close() } }
        val hostEnd = links.poll(3, TimeUnit.SECONDS)!!.also { s -> cleanup += { s.close() } }
        game.say("frame")
        assertEquals("frame", hostEnd.hear(5))
        hostEnd.say("ack")
        assertEquals("ack", game.hear(3))
        // Nothing else is accepted on the port.
        assertThrows(IOException::class.java) { Socket(NetplayAddress.LOOPBACK, port).use { it.say("x"); it.hear(1) ?: throw IOException("closed") } }
        hostEnd.close()
        assertTrue(relay.waitFor { ended.get() == 1 })
        assertTrue(local.bridge != null)
    }

    @Test
    fun `a session that is gone ends the joiner's bridge`() {
        val ended = LinkedBlockingQueue<Unit>()
        val local = LocalBridge(relay.address, ByteArray(12) { 6 }, { ended += Unit })
        cleanup += local::stop
        val port = local.start()
        val game = Socket(NetplayAddress.LOOPBACK, port).also { s -> cleanup += { s.close() } }
        assertTrue(ended.poll(3, TimeUnit.SECONDS) != null)
        assertNull(game.hear(1))
    }

    @Test
    fun `a relay that cannot be joined ends the bridge and closes the game's connection`() {
        val ended = LinkedBlockingQueue<Unit>()
        val local = LocalBridge(relay.address, ByteArray(12) { 6 }, { ended += Unit }, join = { _, _ -> throw RelayException("down") })
        val port = local.start()
        val game = Socket(NetplayAddress.LOOPBACK, port).also { s -> cleanup += { s.close() } }
        assertTrue(ended.poll(3, TimeUnit.SECONDS) != null)
        assertNull(game.hear(1))
    }

    @Test
    fun `no game in time ends the bridge`() {
        val ended = LinkedBlockingQueue<Unit>()
        val local = LocalBridge(relay.address, ByteArray(12) { 6 }, { ended += Unit }, acceptTimeoutMs = 600)
        local.start()
        assertTrue(ended.poll(3, TimeUnit.SECONDS) != null)
    }

    @Test
    fun `stopping the bridge before the game is silent`() {
        val ended = AtomicInteger(0)
        val local = LocalBridge(relay.address, ByteArray(12) { 6 }, { ended.incrementAndGet() })
        local.start()
        local.stop()
        local.await(3_000)
        assertEquals(0, ended.get())
        local.stop()
    }

    @Test
    fun `stopping the bridge while it joins stops the copy`() {
        val joining = LinkedBlockingQueue<Unit>()
        val release = LinkedBlockingQueue<Unit>()
        val (remote, remoteOuter) = pair()
        val ended = AtomicInteger(0)
        val local = LocalBridge(relay.address, ByteArray(12) { 6 }, { ended.incrementAndGet() }, join = { _, _ ->
            joining += Unit
            release.poll(3, TimeUnit.SECONDS)
            remote
        })
        val port = local.start()
        val game = Socket(NetplayAddress.LOOPBACK, port).also { s -> cleanup += { s.close() } }
        joining.poll(3, TimeUnit.SECONDS)
        local.stop()
        release += Unit
        local.await(3_000)
        assertNull(remoteOuter.hear(1))
        assertNull(game.hear(1))
        assertEquals(0, ended.get())
    }
}
