package com.openemux.mobile.netplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** How the game screen tells the library why a game together ended, and what the engine's log says (issue 1076). */
class NetplayEndTest {
    private val dir = Files.createTempDirectory("netplay-end").toFile()

    @Test
    fun `the mark reads back as the reason`() {
        assertNull(NetplayEnd.read(dir))
        NetplayEnd.write(dir, EndReason.LOST)
        assertEquals(EndReason.LOST, NetplayEnd.read(dir))
        File(dir, NetplayEnd.MARK).writeText("nonsense")
        assertNull(NetplayEnd.read(dir))
    }

    @Test
    fun `the log says whether the player joined or the connection failed`() {
        assertNull(NetplayLog.verdict(listOf("[INFO] Content loaded")))
        assertEquals(NetplayLog.Verdict.JOINED, NetplayLog.verdict(listOf("x", "[INFO] [Netplay] You have joined as player 2")))
        assertEquals(NetplayLog.Verdict.FAILED, NetplayLog.verdict(listOf("[ERROR] [Netplay] Failed to connect to host.")))
        val log = File(dir, "retroarch.log").apply { writeText("[Netplay] Netplay disconnected\n") }
        assertEquals(NetplayLog.Verdict.FAILED, NetplayLog.verdict(log))
        assertNull(NetplayLog.verdict(File(dir, "none.log")))
    }

    @Test
    fun `a code the host's engine refuses is told apart from a failed connection`() {
        assertEquals(NetplayLog.Verdict.WRONG_CODE, NetplayLog.verdict(listOf("[ERROR] [Netplay] Incorrect password")))
        // The disconnection that follows the refusal does not hide it: the first line that settles it wins.
        assertEquals(
            NetplayLog.Verdict.WRONG_CODE,
            NetplayLog.verdict(listOf("[ERROR] [Netplay] Incorrect password", "[INFO] [Netplay] Netplay disconnected")),
        )
        assertEquals(EndReason.WRONG_CODE, EndReason.of("wrong-code"))
    }
}
