package com.openemux.mobile.netplay

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * A game over the internet end to end (issue 1278), on a relay on loopback: the host's session with the real check,
 * the joiner's check through the relay, then the game's link from the joiner's loopback bridge to the host's RetroArch.
 */
class InternetPlayTest {
    private val relay = FakeRelay()
    private val cleanup = mutableListOf<() -> Unit>()
    private val code = "K7MQ2P"
    private val offer = Offer("Game", "FC", "ab".repeat(32), 10, "nestopia_libretro_android.so", "Nestopia", "1.0", "Host")
    /** The host's RetroArch, listening on IPv4 loopback only, as the engine does. */
    private val retroarch = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).also { s -> cleanup += { s.close() } }
    private val reports = LinkedBlockingQueue<JoinerReport>()
    private val started = LinkedBlockingQueue<String>()

    @After
    fun tearDown() {
        cleanup.forEach { runCatching(it) }
        relay.close()
    }

    private fun check(port: Int? = retroarch.localPort) = CheckHost(offer, code, { reports += it }, { nick -> started += nick; port })

    private fun host(check: CheckHost = check(), gamePort: Int = retroarch.localPort, ended: () -> Unit = {}, sleep: (Long) -> Unit = {}): InternetHost =
        InternetHost(check, gamePort, ended, sleep = sleep).also { h -> cleanup += h::close }

    private fun join(id: ByteArray, joinCode: String = code, status: JoinStatus = JoinStatus.READY) = runBlocking {
        RelayClient.join(Invite.Parts("madrid", id, joinCode), "Joiner", { status to Unit }, lookup = { relay.address })
    }

    private fun Socket.say(text: String) = getOutputStream().apply { write(text.toByteArray()); flush() }

    private fun Socket.hear(size: Int): String? {
        soTimeout = 3_000
        return FakeRelay.readExact(getInputStream(), size)?.let { String(it) }
    }

    @Test
    fun `the joiner checks through the relay, then its game reaches the host's RetroArch once`() {
        val ended = AtomicInteger(0)
        val h = host(ended = { ended.incrementAndGet() })
        val (region, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        assertEquals("madrid", region)
        assertEquals("madrid", h.region)
        val (outcome, address) = join(id)
        assertTrue(outcome is JoinOutcome.Go)
        assertEquals(retroarch.localPort, (outcome as JoinOutcome.Go).port)
        assertEquals(relay.address, address)
        assertEquals("Joiner", started.poll(3, TimeUnit.SECONDS))
        assertEquals(JoinerReport.Status(JoinStatus.READY, "Joiner"), reports.poll(3, TimeUnit.SECONDS))

        // The joiner's RetroArch connects to its loopback bridge; the host's app links it to its own RetroArch.
        val bridge = LocalBridge(address, id).also { b -> cleanup += b::stop }
        val game = Socket(NetplayAddress.LOOPBACK, bridge.start()).also { s -> cleanup += { s.close() } }
        retroarch.soTimeout = 3_000
        val hostGame = retroarch.accept().also { s -> cleanup += { s.close() } }
        game.say("input")
        assertEquals("input", hostGame.hear(5))
        hostGame.say("state")
        assertEquals("state", game.hear(5))
        assertNotNull(h.game)

        // The invite works once: anyone else is closed at once.
        val late = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        assertNull(late.hear(1))

        // The game's end ends the bridge and says so.
        hostGame.close()
        assertTrue(relay.waitFor { ended.get() == 1 })
    }

    @Test
    fun `a wrong code is refused through the relay and the invite still works`() {
        val h = host()
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        assertEquals(CheckError.WRONG_CODE, assertThrows(CheckException::class.java) { join(id, joinCode = "ABCDEF") }.error)
        assertTrue(join(id).first is JoinOutcome.Go)
    }

    @Test
    fun `the joiner's refusal is told to the host`() {
        val h = host()
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        val (outcome, _) = join(id, status = JoinStatus.MISSING_GAME)
        assertEquals(JoinStatus.MISSING_GAME, (outcome as JoinOutcome.Refused).status)
        assertEquals(JoinerReport.Status(JoinStatus.MISSING_GAME, "Joiner"), reports.poll(3, TimeUnit.SECONDS))
        assertNull(started.poll(100, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `a cancelled session's invite is used up`() {
        val h = host()
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        h.close()
        assertTrue(h.closed)
        assertTrue(relay.waitFor { !relay.hasSession(id) })
        assertEquals(CheckError.INVITE_USED, assertThrows(CheckException::class.java) { join(id) }.error)
    }

    @Test
    fun `cancel ends a check in progress at once`() {
        val h = host()
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        // A joiner who got the hello and has not answered yet.
        val joiner = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        assertTrue(joiner.hear(1) != null)
        h.close()
        joiner.soTimeout = 1_000
        val started = System.currentTimeMillis()
        val rest = runCatching { while (joiner.getInputStream().read() >= 0) Unit }
        assertTrue(rest.isSuccess)
        assertTrue(System.currentTimeMillis() - started < 1_000)
    }

    @Test
    fun `a host whose game never starts answers host_failed`() {
        val h = host(check = check(port = null))
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        assertEquals(CheckError.HOST_FAILED, assertThrows(CheckException::class.java) { join(id) }.error)
    }

    @Test
    fun `a relay that cannot be reached is said as such`() {
        val e = assertThrows(CheckException::class.java) {
            runBlocking { RelayClient.join(Invite.Parts("madrid", ByteArray(12) { 1 }, code), "J", { JoinStatus.READY to Unit }, lookup = { throw RelayException("offline") }) }
        }
        assertEquals(CheckError.RELAY_UNREACHABLE, e.error)
    }

    @Test
    fun `the host's game not listening closes the game's link after a few tries`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val sleeps = AtomicInteger(0)
        val h = host(gamePort = closedPort, sleep = { sleeps.incrementAndGet() })
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        assertTrue(join(id).first is JoinOutcome.Go)
        val link = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        assertNull(link.hear(1))
        assertEquals(InternetHost.GAME_CONNECT_ATTEMPTS - 1, sleeps.get())
        assertNull(h.game)
    }

    @Test
    fun `a link while the game's link is being made, or after close, is closed`() {
        val h = host(gamePort = ServerSocket(0).use { it.localPort }, sleep = { Thread.sleep(200) })
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        assertTrue(join(id).first is JoinOutcome.Go)
        val first = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        Thread.sleep(100)
        // The first is still being connected to the host's game: the second goes.
        val second = Relay.join(relay.address, id).also { s -> cleanup += { s.close() } }
        assertNull(second.hear(1))
        h.close()
        assertNull(first.hear(1))
        val after = Socket()
        h.onLink(after)
        assertTrue(after.isClosed)
    }

    @Test
    fun `closing while the relay opens a session closes that session`() {
        val h = host()
        lateinit var opened: RelaySession
        val e = assertThrows(RelayException::class.java) {
            h.open(listOf("madrid" to relay.address), onClosed = {}) { ranked, link, closed ->
                val result = RelayLookup.openSession(ranked, link, closed)
                opened = result.second
                h.close()
                result
            }
        }
        assertTrue(e.message!!.contains("closed"))
        opened.await(3_000)
        assertFalse(opened.isOpen)
    }

    @Test
    fun `closing stops the game's bridge`() {
        val h = host()
        val (_, id) = h.open(listOf("madrid" to relay.address), onClosed = {})
        join(id)
        val bridge = LocalBridge(relay.address, id).also { b -> cleanup += b::stop }
        val game = Socket(NetplayAddress.LOOPBACK, bridge.start()).also { s -> cleanup += { s.close() } }
        retroarch.soTimeout = 3_000
        val hostGame = retroarch.accept().also { s -> cleanup += { s.close() } }
        assertTrue(relay.waitFor { h.game != null })
        h.close()
        assertNull(hostGame.hear(1))
        assertNull(game.hear(1))
    }

    @Test
    fun `the loopback connector reaches a game listening on 127_0_0_1 only`() {
        InternetHost.connectLoopback(retroarch.localPort, 500).use { s ->
            assertEquals(NetplayAddress.LOOPBACK, s.inetAddress.hostAddress)
        }
    }

    @Test
    fun `the loopback connector closes what it could not connect`() {
        assertThrows(IOException::class.java) { InternetHost.connectLoopback(ServerSocket(0).use { it.localPort }, 500) }
    }

    // -- GameStart ------------------------------------------------------------------------------------------------

    private class Clock {
        val now = AtomicLong(0)
        fun sleep(ms: Long) { now.addAndGet(ms) }
    }

    @Test
    fun `the host's game starts once launched and listening`() {
        val clock = Clock()
        val launched = AtomicInteger(0)
        val ok = GameStart.await(
            launched = { launched.incrementAndGet() > 3 },
            listening = { clock.now.get() > 5_000 },
            cancelled = { false },
            clock = clock.now::get, sleep = clock::sleep,
        )
        assertTrue(ok)
    }

    @Test
    fun `a game never launched, never listening or cancelled does not start`() {
        val a = Clock()
        assertFalse(GameStart.await({ false }, { true }, { false }, a.now::get, a::sleep))
        assertTrue(a.now.get() >= GameStart.LAUNCH_WAIT_MS)
        val b = Clock()
        assertFalse(GameStart.await({ true }, { false }, { false }, b.now::get, b::sleep))
        assertTrue(b.now.get() >= GameStart.LISTEN_MS)
        assertFalse(GameStart.await({ false }, { true }, { true }, Clock().now::get, {}))
        assertFalse(GameStart.await({ true }, { false }, { true }, Clock().now::get, {}))
    }
}
