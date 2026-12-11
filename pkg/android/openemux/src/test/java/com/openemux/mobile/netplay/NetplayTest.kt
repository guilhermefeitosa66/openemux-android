package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Which games play together, the one-time code and the host's address (issue 1076). */
class NetplayTest {
    @Test
    fun `only the four consoles of v1 are offered, each with its own cores`() {
        assertEquals(setOf(Console.FC, Console.SFC, Console.MD, Console.SMS), Console.entries.filter(Netplay::offered).toSet())
        assertTrue(Netplay.allowed(Console.FC, "fceumm"))
        assertTrue(Netplay.allowed(Console.SFC, "snes9x"))
        assertTrue(Netplay.allowed(Console.MD, "genesis_plus_gx"))
        assertTrue(Netplay.allowed(Console.SMS, "gearsystem"))
        assertFalse(Netplay.allowed(Console.SFC, "bsnes"))
        assertFalse(Netplay.allowed(Console.GBA, "mgba"))
        assertTrue(Netplay.allowedCores(Console.GBA).isEmpty())
    }

    @Test
    fun `every allowed core is one the console knows`() {
        Netplay.ALLOWED.forEach { (console, ids) ->
            assertEquals(console.name, ids.toSet(), Netplay.allowedCores(console).map { it.id }.toSet())
        }
    }

    @Test
    fun `the suggested core is an installed one, else the first allowed`() {
        val cores = Netplay.allowedCores(Console.FC)
        assertEquals(cores.first(), Netplay.suggestedCore(Console.FC) { false })
        assertEquals(cores.last(), Netplay.suggestedCore(Console.FC) { it == cores.last() })
        assertNull(Netplay.suggestedCore(Console.GBA) { true })
    }

    @Test
    fun `a private IPv4 address is preferred, and Wi-Fi's over a hotspot's`() {
        assertTrue(Netplay.isPrivate("192.168.1.20"))
        assertTrue(Netplay.isPrivate("10.0.0.5"))
        assertTrue(Netplay.isPrivate("172.16.0.1"))
        assertTrue(Netplay.isPrivate("172.31.255.1"))
        assertFalse(Netplay.isPrivate("172.32.0.1"))
        assertFalse(Netplay.isPrivate("8.8.8.8"))
        assertFalse(Netplay.isPrivate("127.0.0.1"))
        assertFalse(Netplay.isPrivate("fe80::1"))
        assertFalse(Netplay.isPrivate("1.2.3"))
        assertEquals("192.168.0.7", Netplay.pickLocalAddress(listOf("100.64.0.2", "192.168.0.7")))
        assertNull(Netplay.pickLocalAddress(listOf("8.8.8.8")))
        assertNull(Netplay.pickLocalAddress(emptyList()))
    }

    @Test
    fun `codes are six letters and digits from an alphabet with no lookalikes`() {
        val random = Random(1)
        repeat(200) {
            val code = NetplayCode.generate(random)
            assertEquals(NetplayCode.LENGTH, code.length)
            assertTrue(code, code.all { it in NetplayCode.ALPHABET })
        }
        listOf('0', 'O', '1', 'I', 'L').forEach { assertFalse(it in NetplayCode.ALPHABET) }
    }

    @Test
    fun `a typed code is read whatever its case and dashes, and a wrong one is not`() {
        assertEquals("K7P4QX", NetplayCode.normalize(" k7p-4qx "))
        assertEquals("K7P4QX", NetplayCode.normalize("K7P 4QX"))
        assertNull(NetplayCode.normalize("K7P4Q"))
        assertNull(NetplayCode.normalize("K7P4QXX"))
        assertNull(NetplayCode.normalize("K0P4QX"))
        assertEquals("K7P-4QX", NetplayCode.format("K7P4QX"))
        assertEquals("AB", NetplayCode.format("AB"))
    }

    @Test
    fun `the code field keeps capitals of the code's own characters, six at most`() {
        assertEquals("K7P4QX", NetplayCode.mask("k7p4qx"))
        assertEquals("K7P4QX", NetplayCode.mask("k7p-4qx"))
        assertEquals("K7P4QX", NetplayCode.mask(" K7P 4QX "))
        assertEquals("K7P4QX", NetplayCode.mask("K7P4QXY"))
        assertEquals("", NetplayCode.mask("0O1IL#-"))
        assertEquals("AB", NetplayCode.mask("a0b"))
        assertEquals("", NetplayCode.mask(""))
        // A pasted message with the code in it gives the code, not the letters around it.
        assertEquals("K7P4QX", NetplayCode.mask("Code: K7P-4QX"))
        assertEquals("K7P4QX", NetplayCode.mask("join with k7p4qx please"))
    }

    @Test
    fun `an address is a host with an optional port, and the channel is the next port`() {
        assertEquals(NetplayAddress("192.168.1.20"), NetplayAddress.parse(" 192.168.1.20 "))
        assertEquals(NetplayAddress("pixel.local", 6000), NetplayAddress.parse("pixel.local:6000"))
        assertEquals(Netplay.PORT + 1, NetplayAddress("h").channelPort)
        assertEquals("10.0.0.2|55435", NetplayAddress("10.0.0.2").connectArg())
        // The joiner's bridge is bound where RetroArch connects: IPv4, never ::1 (issue 1342).
        val loopback = NetplayAddress.loopbackInet()
        assertTrue(loopback is java.net.Inet4Address)
        assertEquals(NetplayAddress.LOOPBACK, loopback.hostAddress)
        assertEquals("127.0.0.1|43561", NetplayAddress(NetplayAddress.LOOPBACK, 43561).connectArg())
        assertNull(NetplayAddress.parse(""))
        assertNull(NetplayAddress.parse("host:"))
        assertNull(NetplayAddress.parse("host:0"))
        assertNull(NetplayAddress.parse("host:65535"))
        assertNull(NetplayAddress.parse("bad host"))
        assertNull(NetplayAddress.parse("a|b"))
    }

    @Test
    fun `roles read back from their ids`() {
        NetplayRole.entries.forEach { assertEquals(it, NetplayRole.of(it.id)) }
        assertNull(NetplayRole.of("spectator"))
        assertNull(NetplayRole.of(null))
    }
}
