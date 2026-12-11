package com.openemux.mobile.share

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.NetworkInterface

class AddressOrderTest {
    private fun net(address: String, prefix: Int) = AddressOrder.Network(AddressOrder.literal(address)!!, prefix)

    @Test
    fun `the phone's own subnet comes first, the order kept otherwise`() {
        // What a computer with libvirt, Docker and Tailscale advertised (issue 1365).
        val advertised = listOf("192.168.122.1", "172.20.0.1", "100.115.85.58", "192.168.1.127", "fe80::2", "den-pc.local")
        assertEquals(
            listOf("192.168.1.127", "192.168.122.1", "172.20.0.1", "100.115.85.58", "fe80::2", "den-pc.local"),
            AddressOrder.reachableFirst(advertised, listOf(net("192.168.1.42", 24))),
        )
        assertEquals(advertised, AddressOrder.reachableFirst(advertised, emptyList()))
    }

    @Test
    fun `network membership by prefix`() {
        val home = net("10.1.2.3", 20)
        assertTrue(home.contains(AddressOrder.literal("10.1.15.200")!!))
        assertFalse(home.contains(AddressOrder.literal("10.1.16.1")!!))
        assertTrue(net("10.1.2.3", 0).contains(AddressOrder.literal("8.8.8.8")!!))
        assertTrue(net("10.1.2.3", 32).contains(AddressOrder.literal("10.1.2.3")!!))
        assertFalse(net("10.1.2.3", 33).contains(AddressOrder.literal("10.1.2.3")!!))
        assertFalse(net("10.1.2.3", -1).contains(AddressOrder.literal("10.1.2.3")!!))
        assertFalse(home.contains(AddressOrder.literal("fe80::1")!!))
        assertTrue(net("fd00::1", 64).contains(AddressOrder.literal("fd00::abcd")!!))
    }

    @Test
    fun `literals only, never a lookup`() {
        assertArrayEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 127), AddressOrder.literal("192.168.1.127"))
        assertEquals(16, AddressOrder.literal("fe80::1%wlan0")!!.size)
        assertNull(AddressOrder.literal("256.1.1.1"))
        assertNull(AddressOrder.literal("1.2.3.0001"))
        assertNull(AddressOrder.literal("1.2.3."))
        assertNull(AddressOrder.literal("den-pc.local"))
        assertNull(AddressOrder.literal("fe80::1/64"))
        assertNull(AddressOrder.literal("::zz"))
    }

    @Test
    fun `networks equal by value`() {
        assertEquals(net("10.0.0.1", 8), net("10.0.0.1", 8))
        assertEquals(net("10.0.0.1", 8).hashCode(), net("10.0.0.1", 8).hashCode())
        assertFalse(net("10.0.0.1", 8) == net("10.0.0.1", 16))
        assertFalse(net("10.0.0.1", 8).equals("10.0.0.1/8"))
    }

    @Test
    fun `local networks are the IPv4 ones of the interfaces that are up`() {
        val interfaces = NetworkInterface.getNetworkInterfaces().toList()
        val networks = AddressOrder.localNetworks { interfaces }
        assertTrue(networks.all { it.address.size == 4 })
        val loopback = interfaces.filter { it.isLoopback }.flatMap { it.interfaceAddresses }.mapNotNull { it.address.address }
        assertTrue(networks.none { network -> loopback.any { it.contentEquals(network.address) } })
        assertEquals(emptyList<AddressOrder.Network>(), AddressOrder.localNetworks { throw java.net.SocketException("no") })
    }
}
