package com.openemux.mobile.netplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.Socket

/** Which of libretro's relays to use (issue 1278): the lobby's answer, the ranking and the first session that opens. */
class RelayLookupTest {
    @Test
    fun `the lobby answer is parsed`() {
        val urls = mutableListOf<String>()
        val address = RelayLookup.lookup("madrid") { urls += it; "tunnel_addr=relay.example.org\ntunnel_port=55435\n".toByteArray() }
        assertEquals(RelayAddress("relay.example.org", 55435), address)
        assertEquals(listOf("http://lobby.libretro.com/tunnel?name=madrid"), urls)
    }

    @Test
    fun `answers without an address are refused`() {
        for (text in listOf(
            "", "tunnel_addr=relay.example.org", "tunnel_port=55435", "tunnel_addr=bad host\ntunnel_port=1",
            "tunnel_addr=relay.example.org\ntunnel_port=0", "tunnel_addr=relay.example.org\ntunnel_port=70000",
            "tunnel_addr=relay.example.org\ntunnel_port=12a", "tunnel_addr=relay.example.org\ntunnel_port=123456",
            "tunnel_addr=-relay.org\ntunnel_port=1",
        )) assertNull(text, RelayLookup.parseTunnel(text))
        assertEquals(RelayAddress("10.0.0.2", 1), RelayLookup.parseTunnel("noise\n tunnel_addr = 10.0.0.2 \ntunnel_port=1"))
    }

    @Test
    fun `a lookup fails with the reason`() {
        assertTrue(assertThrows(RelayException::class.java) { RelayLookup.lookup("paris") { ByteArray(0) } }.message!!.contains("no relay region"))
        assertTrue(assertThrows(RelayException::class.java) { RelayLookup.lookup("nyc") { throw IOException("offline") } }.message!!.contains("offline"))
        assertTrue(assertThrows(RelayException::class.java) { RelayLookup.lookup("nyc") { ByteArray(5000) } }.message!!.contains("too long"))
        assertTrue(assertThrows(RelayException::class.java) { RelayLookup.lookup("nyc") { "nothing".toByteArray() } }.message!!.contains("did not give"))
    }

    @Test
    fun `relays are ranked by how fast they connect, failures left out`() {
        val elapsed = mapOf("nyc" to 50L, "madrid" to 5L, "saopaulo" to 20L, "singapore" to 5L)
        val probed = ThreadLocal<String?>()
        val ranked = RelayLookup.rank(
            lookup = { region -> if (region == "saopaulo") throw RelayException("down") else RelayAddress("relay-$region", 1) },
            connector = { address, _ -> probed.set(address.host.removePrefix("relay-")); Socket() },
            // Each probe reads the clock before its connection (0) and after it (its region's time).
            clock = { probed.get()?.let(elapsed::getValue) ?: 0L },
        )
        // Madrid and Singapore tie: the regions' own order decides. São Paulo's lookup failed.
        assertEquals(listOf("madrid", "singapore", "nyc"), ranked.map { it.first })
        assertEquals(RelayAddress("relay-madrid", 1), ranked[0].second)
    }

    @Test
    fun `no relay at all is an empty list`() {
        assertEquals(emptyList<Pair<String, RelayAddress>>(), RelayLookup.rank(lookup = { throw RelayException("offline") }))
        assertEquals(emptyList<Pair<String, RelayAddress>>(), RelayLookup.rank(lookup = { RelayAddress(it, 1) }, connector = { _, _ -> throw IOException("refused") }))
    }

    @Test
    fun `the first relay that opens a session is used`() {
        val relay = FakeRelay()
        try {
            val dead = RelayAddress("127.0.0.1", java.net.ServerSocket(0).use { it.localPort })
            val (region, session) = RelayLookup.openSession(listOf("nyc" to dead, "madrid" to relay.address), onLink = {})
            assertEquals("madrid", region)
            assertTrue(session.isOpen)
            session.close()
            assertThrows(RelayException::class.java) { RelayLookup.openSession(listOf("nyc" to dead), onLink = {}) }
            assertThrows(RelayException::class.java) { RelayLookup.openSession(emptyList(), onLink = {}) }
        } finally {
            relay.close()
        }
    }

    @Test
    fun `a stream is read up to its cap`() {
        assertEquals(10, ByteArrayInputStream(ByteArray(100)).readNBytesCompat(10).size)
        assertEquals(3, ByteArrayInputStream(ByteArray(3)).readNBytesCompat(10).size)
    }
}
