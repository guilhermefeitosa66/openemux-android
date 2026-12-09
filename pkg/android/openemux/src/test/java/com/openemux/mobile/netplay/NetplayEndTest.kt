package com.openemux.mobile.netplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** How the game screen tells the library why a game together ended, and what the engine's log says (issues 1076 and 1285). */
class NetplayEndTest {
    private val dir = Files.createTempDirectory("netplay-end").toFile()
    private val log = File(dir, "retroarch.log")

    private fun watcher(role: NetplayRole, vararg lines: String) = NetplayLogWatcher(log, role).also {
        log.writeText(lines.joinToString("") { "$it\n" })
    }

    @Test
    fun `the mark reads back as the reason`() {
        assertNull(NetplayEnd.read(dir))
        NetplayEnd.write(dir, EndReason.LOST)
        assertEquals(EndReason.LOST, NetplayEnd.read(dir))
        File(dir, NetplayEnd.MARK).writeText("nonsense")
        assertNull(NetplayEnd.read(dir))
        EndReason.entries.forEach { assertEquals(it, EndReason.of(it.id)) }
        assertNull(EndReason.of(null))
    }

    @Test
    fun `player 2 hears it joined, then the host leaving or going silent`() {
        val w = watcher(NetplayRole.CLIENT, "[INFO] Content loaded", "[INFO] [Netplay] You have joined as player 2", "[INFO] [Netplay] Netplay disconnected")
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED, NetplayLogWatcher.Event.PEER_LEFT), w.poll())
        assertTrue(w.joined)
        assertEquals(emptyList<NetplayLogWatcher.Event>(), w.poll())
        val lost = watcher(NetplayRole.CLIENT, "[Netplay] You have joined as player 2", "[Netplay] Stalled out", "[Netplay] Netplay disconnected")
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED, NetplayLogWatcher.Event.LOST), lost.poll())
    }

    @Test
    fun `player 2 that never got in failed to connect`() {
        assertEquals(listOf(NetplayLogWatcher.Event.CONNECT_FAILED), watcher(NetplayRole.CLIENT, "[Netplay] Netplay disconnected").poll())
        assertEquals(listOf(NetplayLogWatcher.Event.CONNECT_FAILED), watcher(NetplayRole.CLIENT, "[ERROR] [Netplay] Failed to connect to host.").poll())
        assertEquals(listOf(NetplayLogWatcher.Event.CONNECT_FAILED), watcher(NetplayRole.CLIENT, "[Netplay] A netplay peer is running a different core. Cannot connect.").poll())
    }

    @Test
    fun `the host hears the checked player join and leave, and ignores a hangup before`() {
        val w = watcher(
            NetplayRole.HOST,
            "[Netplay] You have joined as player 1", "[Netplay] A netplay client has disconnected",
            "[Netplay] kitchen-pc has joined as player 2", "[Netplay] \"kitchen-pc\" has disconnected",
        )
        w.peerNick = "kitchen-pc"
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED, NetplayLogWatcher.Event.PEER_LEFT), w.poll())
        val lost = watcher(NetplayRole.HOST, "[Netplay] p has joined as player 2", "[Netplay] Stalled out", "[Netplay] A netplay client has disconnected")
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED, NetplayLogWatcher.Event.LOST), lost.poll())
        assertEquals(listOf(NetplayLogWatcher.Event.CONNECT_FAILED), watcher(NetplayRole.HOST, "[Netplay] Failed to initialize netplay").poll())
        assertEquals(emptyList<NetplayLogWatcher.Event>(), watcher(NetplayRole.HOST, "[Netplay] Player x has left the game").poll())
    }

    @Test
    fun `someone else joining under another name is an intruder`() {
        val w = watcher(NetplayRole.HOST, "[Netplay] stranger has joined as player 2")
        w.peerNick = "kitchen-pc"
        assertEquals(listOf(NetplayLogWatcher.Event.INTRUDER), w.poll())
        assertFalse(w.joined)
        // RetroArch renames a player whose name is the host's.
        val renamed = watcher(NetplayRole.HOST, "[Netplay] pixel (2) has joined as player 2")
        renamed.peerNick = "pixel"
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED), renamed.poll())
    }

    @Test
    fun `lines are read as the log grows, a half line waits for its end`() {
        val w = watcher(NetplayRole.CLIENT, "[INFO] start")
        log.appendText("[Netplay] You have joined")
        assertEquals(emptyList<NetplayLogWatcher.Event>(), w.poll())
        log.appendText(" as player 2\n")
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED), w.poll())
        assertEquals(emptyList<NetplayLogWatcher.Event>(), NetplayLogWatcher(File(dir, "none.log"), NetplayRole.HOST).poll())
    }

    @Test
    fun `the other player's chat never reads as a join, a hangup or a failure`() {
        val host = watcher(
            NetplayRole.HOST,
            "[INFO] [Netplay] kitchen has joined as player 2 (ping: 12 ms)",
            "[INFO] [Netplay] kitchen: my wifi has disconnected lol",
            "[INFO] [Netplay] kitchen: \"x\" has disconnected",
            "[INFO] [Netplay] kitchen: Eve has joined as player 2",
            "[INFO] [Netplay] kitchen: Netplay disconnected",
            "[INFO] [Netplay] kitchen: Stalled out",
            "[INFO] [Netplay] kitchen: Failed to initialize netplay.",
        )
        host.peerNick = "kitchen"
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED), host.poll())
        val client = watcher(NetplayRole.CLIENT, "[Netplay] You have joined as player 2", "[Netplay] pc: Netplay disconnected", "[Netplay] pc: Failed to connect to host.")
        assertEquals(listOf(NetplayLogWatcher.Event.JOINED), client.poll())
        assertEquals(
            listOf(NetplayLogWatcher.Event.CONNECT_FAILED),
            watcher(NetplayRole.CLIENT, "[ERROR] [Netplay] A netplay peer is running a different core. Cannot connect.").poll(),
        )
    }

    @Test
    fun `a renamed player is the same one`() {
        assertTrue(NetplayLogWatcher.samePlayer("ana", "ana"))
        assertTrue(NetplayLogWatcher.samePlayer("ana (2)", "ana"))
        val long = "x".repeat(31)
        // Cut so the whole still fits the nickname field.
        assertTrue(NetplayLogWatcher.samePlayer("x".repeat(27) + " (2)", long))
        assertFalse(NetplayLogWatcher.samePlayer("x".repeat(20) + " (2)", long))
        assertFalse(NetplayLogWatcher.samePlayer("bob", "ana"))
        assertFalse(NetplayLogWatcher.samePlayer("bob (2)", "ana"))
        // Counted in bytes, and cut maybe in the middle of a character.
        val joao = "Galaxy S23 Ultra de João Guilh"
        assertTrue(NetplayLogWatcher.samePlayer("Galaxy S23 Ultra de João \uFFFD (2)", joao))
        assertTrue(NetplayLogWatcher.samePlayer("Galaxy S23 Ultra de Jo\u00e3o (2)", joao))
        assertFalse(NetplayLogWatcher.samePlayer("Galaxy (2)", joao))
        assertFalse(NetplayLogWatcher.samePlayer("\uFFFD".repeat(10) + " (2)", joao))
    }
}
