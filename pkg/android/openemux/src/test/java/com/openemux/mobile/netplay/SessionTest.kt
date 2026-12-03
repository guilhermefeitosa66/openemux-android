package com.openemux.mobile.netplay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The host and the player over a real socket on this machine (issue 1076). */
class SessionTest {
    private val info = HostInfo("Game", "SFC", "cd".repeat(32), 1024, "snes9x", "Snes9x", "1.63", Netplay.PORT)
    private val code = "K7P4QX"

    private class Listener : SessionListener {
        val joined = CountDownLatch(1)
        val ends = LinkedBlockingQueue<EndReason>()
        override fun joined() = joined.countDown()
        override fun ended(reason: EndReason) { ends.add(reason) }
    }

    private val hostSide = Listener()
    private val host = NetplayHost(info, code, hostSide, port = 0).apply { start() }
    private val address = NetplayAddress("127.0.0.1", host.boundPort - 1)

    @After fun close() = host.close()

    private fun failure(block: () -> Unit): ChannelError? = try {
        block(); null
    } catch (e: ChannelException) {
        e.error
    }

    @Test
    fun `the check asks the host which game it plays, and the session starts the link`() {
        assertEquals(info, NetplayClient.preflight(address, code))
        val player = Listener()
        val link = NetplayClient.session(address, code, player)
        assertTrue(hostSide.joined.await(3, TimeUnit.SECONDS))
        // A second player is turned away while the first plays.
        assertEquals(ChannelError.BUSY, failure { NetplayClient.session(address, code, Listener()) })
        link.bye(EndReason.BACKGROUND)
        assertEquals(EndReason.BACKGROUND, hostSide.ends.poll(3, TimeUnit.SECONDS))
        assertTrue(player.ends.isEmpty())
    }

    @Test
    fun `the host leaving tells the player why`() {
        val player = Listener()
        NetplayClient.session(address, code, player)
        assertTrue(hostSide.joined.await(3, TimeUnit.SECONDS))
        host.close(EndReason.LEFT)
        assertEquals(EndReason.LEFT, player.ends.poll(3, TimeUnit.SECONDS))
        host.close()
    }

    @Test
    fun `leaving because this phone went to the background reads as leaving on the other`() {
        val player = Listener()
        NetplayClient.session(address, code, player)
        assertTrue(hostSide.joined.await(3, TimeUnit.SECONDS))
        host.close(EndReason.SELF_BACKGROUND)
        assertEquals(EndReason.LEFT, player.ends.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `a wrong code is refused after a pause`() {
        val started = System.currentTimeMillis()
        assertEquals(ChannelError.BAD_CODE, failure { NetplayClient.preflight(address, "AAAAAA") })
        assertTrue(System.currentTimeMillis() - started >= NetplayHost.BAD_CODE_DELAY_MS)
    }

    @Test
    fun `nothing listening is a phone that is not hosting`() {
        val free = ServerSocket(0).use { it.localPort }
        assertEquals(ChannelError.NOT_HOSTING, failure { NetplayClient.preflight(NetplayAddress("127.0.0.1", free - 1), code) })
    }

    @Test
    fun `only a refused connection means not hosting`() {
        assertEquals(ChannelError.NOT_HOSTING, NetplayClient.connectError(java.net.ConnectException("Connection refused")))
        assertEquals(ChannelError.UNREACHABLE, NetplayClient.connectError(java.net.ConnectException("Network is unreachable")))
        assertEquals(ChannelError.UNREACHABLE, NetplayClient.connectError(java.net.ConnectException()))
        assertEquals(ChannelError.UNREACHABLE, NetplayClient.connectError(java.net.SocketTimeoutException("connect timed out")))
    }

    @Test
    fun `a closed link ends as lost`() {
        val player = Listener()
        val link = NetplayClient.session(address, code, player)
        assertTrue(hostSide.joined.await(3, TimeUnit.SECONDS))
        // The host's side vanishes without a word: the player sees the connection drop.
        val field = NetplayHost::class.java.getDeclaredField("link").apply { isAccessible = true }
        val hostLink = field.get(host) as SessionLink
        val socket = SessionLink::class.java.getDeclaredField("socket").apply { isAccessible = true }.get(hostLink) as java.net.Socket
        socket.close()
        assertEquals(EndReason.LOST, player.ends.poll(3, TimeUnit.SECONDS))
        link.bye(EndReason.LEFT)
    }

    @Test
    fun `a port in use cannot host`() {
        ServerSocket(0).use { taken ->
            try {
                NetplayHost(info, code, Listener(), port = taken.localPort).apply { start() }
                fail()
            } catch (_: java.io.IOException) {
            }
        }
    }
}
