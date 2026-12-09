package com.openemux.mobile.netplay

import com.openemux.mobile.launch.SessionMarks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** The game screen's side of a game together: the check, hosting turned on after it, and the ends it marks (issues 1076 and 1285). */
class NetplayGameTest {
    private val offer = Offer("Game", "FC", "ab".repeat(32), 1, "fceumm_libretro_android.so", "FCEUmm", "1", "pixel")
    private val dir = Files.createTempDirectory("netplay-game").toFile()
    private val log = File(dir, SessionMarks.LOG).apply { writeText("") }
    private val commands = LinkedBlockingQueue<String>()
    private val ends = LinkedBlockingQueue<EndReason>()
    private val joined = LinkedBlockingQueue<Boolean>()
    private val reports = LinkedBlockingQueue<JoinerReport>()
    private val now = AtomicLong(0)
    private val ui = object : NetplayGame.Ui {
        override fun joined() { joined.add(true) }
        override fun end(reason: EndReason) { ends.add(reason) }
        override fun joiner(report: JoinerReport) { reports.add(report) }
    }

    // RetroArch's port, whose next one is free for the check.
    private val port = ServerSocket(0).use { it.localPort } - 1

    private fun host(port: Int = this.port, listening: (Int) -> Boolean = { true }, ui: NetplayGame.Ui = this.ui) =
        NetplayGame(NetplayRole.HOST, "K7P4QX", port, "127.0.0.1", offer, dir, { commands.add(it) }, ui, listening, now::get)

    private fun join(game: NetplayGame, status: JoinStatus = JoinStatus.READY, nick: String = "phone") = runCatching {
        runBlocking { NetplayClient.join(NetplayAddress("127.0.0.1", game.checkPort - 1), "K7P-4QX", nick) { status to Unit } }
    }

    @Test
    fun `a host over the internet hosts at once, with no check of its own (issue 1278)`() {
        val game = NetplayGame(
            NetplayRole.HOST, "K7P4QX", port, "", offer, dir, { commands.add(it) }, ui, { true }, now::get,
            internet = true, peer = "kitchen",
        )
        assertTrue(game.internet)
        game.contentUp()
        assertEquals(NetplayGame.HOST_TOGGLE, commands.poll(3, TimeUnit.SECONDS))
        // Nothing listens on the check port: the check ran in the app, through the relay.
        assertTrue(join(game).isFailure)
        // The joiner named in the check is the one expected; anyone else is an intruder.
        log.appendText("[Netplay] stranger has joined as player 2\n")
        assertEquals(EndReason.INTRUDER, ends.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `a host over the internet whose joiner never comes in ends`() {
        val game = NetplayGame(
            NetplayRole.HOST, "K7P4QX", port, "", offer, dir, { commands.add(it) }, ui, { true }, now::get,
            internet = true, peer = "kitchen",
        )
        game.contentUp()
        assertEquals(NetplayGame.HOST_TOGGLE, commands.poll(3, TimeUnit.SECONDS))
        // RetroArch listens right after the toggle: let the session note when, then let the joiner's time run out.
        Thread.sleep(200)
        now.addAndGet(NetplayGame.JOIN_MS + 1)
        assertEquals(EndReason.CONNECT_FAILED, ends.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `hosting turns on only for a ready joiner, and once`() {
        val game = host()
        List(4) { Thread { game.contentUp() }.apply { start() } }.forEach { it.join(3000) }
        assertTrue(commands.isEmpty())
        assertEquals(JoinStatus.MISSING_GAME, (join(game, JoinStatus.MISSING_GAME).getOrThrow() as JoinOutcome.Refused).status)
        assertTrue(commands.isEmpty())
        assertEquals(JoinOutcome.Go(offer, Unit, port), join(game).getOrThrow())
        assertEquals(listOf(NetplayGame.HOST_TOGGLE), commands.toList())
        assertEquals(JoinerReport.Status(JoinStatus.MISSING_GAME, "phone"), reports.poll(1, TimeUnit.SECONDS))
        assertEquals(JoinerReport.Status(JoinStatus.READY, "phone"), reports.poll(1, TimeUnit.SECONDS))
        assertTrue(ends.isEmpty())
        game.leave()
        assertNull(NetplayEnd.read(dir))
    }

    @Test
    fun `the checked player joining closes the panel, leaving ends the game`() {
        val game = host().also { it.contentUp() }
        join(game, nick = "kitchen").getOrThrow()
        log.appendText("[Netplay] kitchen has joined as player 2\n")
        assertEquals(true, joined.poll(3, TimeUnit.SECONDS))
        assertTrue(game.playerJoined)
        log.appendText("[Netplay] \"kitchen\" has disconnected\n")
        assertEquals(EndReason.LEFT, ends.poll(3, TimeUnit.SECONDS))
        assertEquals(EndReason.LEFT, NetplayEnd.read(dir))
        assertTrue(game.ended)
    }

    @Test
    fun `someone else taking player 2 ends the game`() {
        val game = host().also { it.contentUp() }
        join(game, nick = "kitchen").getOrThrow()
        log.appendText("[Netplay] stranger has joined as player 2\n")
        assertEquals(EndReason.INTRUDER, ends.poll(3, TimeUnit.SECONDS))
        assertTrue(joined.isEmpty())
    }

    @Test
    fun `nobody coming after go is a failed connection`() {
        val game = host().also { it.contentUp() }
        join(game).getOrThrow()
        now.addAndGet(NetplayGame.JOIN_MS + 1)
        assertEquals(EndReason.CONNECT_FAILED, ends.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `an engine that never hosts is host_failed on both sides`() {
        val game = host(listening = { now.addAndGet(NetplayGame.LISTEN_MS); false }).also { it.contentUp() }
        assertEquals(CheckError.HOST_FAILED, (join(game).exceptionOrNull() as CheckException).error)
        assertEquals(EndReason.HOST_FAILED, ends.poll(3, TimeUnit.SECONDS))
        assertEquals(EndReason.HOST_FAILED, NetplayEnd.read(dir))
    }

    @Test
    fun `an engine that cannot start netplay ends as the host's failure`() {
        host().contentUp()
        log.appendText("[Netplay] Failed to initialize netplay\n")
        assertEquals(EndReason.HOST_FAILED, ends.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun `a host that left while a joiner was judged does not start`() {
        lateinit var game: NetplayGame
        val leaving = object : NetplayGame.Ui by ui {
            override fun joiner(report: JoinerReport) = game.leave()
        }
        game = host(ui = leaving).also { it.contentUp() }
        assertEquals(CheckError.HOST_FAILED, (join(game).exceptionOrNull() as CheckException).error)
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `a game left before it came up never listens`() {
        val game = host()
        game.leave(mark = EndReason.SELF_BACKGROUND)
        game.leave(mark = EndReason.LEFT)
        game.contentUp()
        assertEquals(CheckError.NOT_HOSTING, (join(game).exceptionOrNull() as CheckException).error)
        assertEquals(EndReason.SELF_BACKGROUND, NetplayEnd.read(dir))
    }

    @Test
    fun `a taken check port ends as the host's own failure`() {
        ServerSocket(0).use { taken ->
            host(port = taken.localPort - 1).contentUp()
            assertEquals(EndReason.HOST_FAILED, ends.poll(3, TimeUnit.SECONDS))
            assertEquals(EndReason.HOST_FAILED, NetplayEnd.read(dir))
        }
    }

    private fun client() = NetplayGame(NetplayRole.CLIENT, "K7P4QX", 55435, "127.0.0.1", null, dir, { commands.add(it) }, ui, { true }, now::get)

    @Test
    fun `player 2 reads its engine for a failed connection, a host gone silent, a host that left`() {
        client().contentUp()
        log.appendText("[ERROR] [Netplay] Failed to connect to host.\n")
        assertEquals(EndReason.CONNECT_FAILED, ends.poll(3, TimeUnit.SECONDS))
        log.writeText("")
        client().contentUp()
        log.appendText("[Netplay] You have joined as player 2\n[Netplay] Stalled out\n[Netplay] Netplay disconnected\n")
        assertEquals(EndReason.LOST, ends.poll(3, TimeUnit.SECONDS))
        log.writeText("")
        val left = client().also { it.contentUp() }
        log.appendText("[Netplay] You have joined as player 2\n")
        Thread.sleep(700)
        log.appendText("[Netplay] Netplay disconnected\n")
        assertEquals(EndReason.LEFT, ends.poll(3, TimeUnit.SECONDS))
        // Player 2 has no panel to close, and never hosts.
        assertTrue(joined.isEmpty())
        assertFalse(left.playerJoined)
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `something listening on a port accepts`() {
        ServerSocket(0).use { assertTrue(NetplayGame.accepts(it.localPort)) }
        val free = ServerSocket(0).use { it.localPort }
        assertFalse(NetplayGame.accepts(free))
    }
}
