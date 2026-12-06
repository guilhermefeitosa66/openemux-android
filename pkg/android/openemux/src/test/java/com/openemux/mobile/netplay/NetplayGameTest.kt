package com.openemux.mobile.netplay

import com.openemux.mobile.launch.SessionMarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The game screen's side of a game together: hosting turned on once, and the ends it marks (issue 1076). */
class NetplayGameTest {
    private val info = HostInfo("Game", "FC", "ab".repeat(32), 1, "fceumm", "FCEUmm", "1", Netplay.PORT)
    private val dir = Files.createTempDirectory("netplay-game").toFile()
    private val commands = LinkedBlockingQueue<String>()
    private val ends = LinkedBlockingQueue<EndReason>()
    private val ui = object : NetplayGame.Ui {
        override fun joined() {}
        override fun end(reason: EndReason) { ends.add(reason) }
    }

    // port + 1 = 0: the system picks the channel's port.
    private fun host(port: Int = -1) = NetplayGame(NetplayRole.HOST, "K7P4QX", port, "127.0.0.1", info, dir, { commands.add(it) }, ui)

    @Test
    fun `hosting is turned on once, however many times the game comes up`() {
        val game = host()
        val threads = List(4) { Thread { game.contentUp() }.apply { start() } }
        threads.forEach { it.join(3000) }
        assertEquals(1, commands.size)
        assertTrue(ends.isEmpty())
        game.leave(EndReason.LEFT)
    }

    @Test
    fun `a game left before it came up never hosts`() {
        val game = host()
        game.leave(EndReason.BACKGROUND, mark = EndReason.SELF_BACKGROUND)
        game.contentUp()
        assertTrue(commands.isEmpty())
        assertEquals(EndReason.SELF_BACKGROUND, NetplayEnd.read(dir))
    }

    @Test
    fun `a taken channel port ends as the host's own failure`() {
        ServerSocket(0).use { taken ->
            host(port = taken.localPort - 1).contentUp()
            assertEquals(EndReason.HOST_FAILED, ends.poll(3, TimeUnit.SECONDS))
            assertEquals(EndReason.HOST_FAILED, NetplayEnd.read(dir))
        }
    }

    @Test
    fun `a code the host's engine refuses ends player 2 on the wrong code and the host on a failed connection`() {
        val channel = ServerSocket(0).use { it.localPort }
        host(port = channel - 1).contentUp()
        val p2Dir = Files.createTempDirectory("netplay-p2").toFile()
        java.io.File(p2Dir, SessionMarks.LOG).writeText("[ERROR] [Netplay] Incorrect password\n")
        val p2Ends = LinkedBlockingQueue<EndReason>()
        val p2Ui = object : NetplayGame.Ui {
            override fun joined() {}
            override fun end(reason: EndReason) { p2Ends.add(reason) }
        }
        NetplayGame(NetplayRole.CLIENT, "K7P4QX", channel - 1, "127.0.0.1", null, p2Dir, {}, p2Ui).contentUp()
        assertEquals(EndReason.WRONG_CODE, p2Ends.poll(5, TimeUnit.SECONDS))
        assertEquals(EndReason.WRONG_CODE, NetplayEnd.read(p2Dir))
        assertEquals(EndReason.CONNECT_FAILED, ends.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `player 2 with no host to link to ends as a failed connection`() {
        val free = ServerSocket(0).use { it.localPort }
        NetplayGame(NetplayRole.CLIENT, "K7P4QX", free - 1, "127.0.0.1", null, dir, { commands.add(it) }, ui).contentUp()
        assertEquals(EndReason.CONNECT_FAILED, ends.poll(3, TimeUnit.SECONDS))
        assertNull(commands.poll())
    }
}
