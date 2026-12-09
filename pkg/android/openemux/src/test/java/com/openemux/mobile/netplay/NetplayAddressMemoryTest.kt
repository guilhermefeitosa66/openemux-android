package com.openemux.mobile.netplay

import org.junit.Assert.assertEquals
import org.junit.Test

/** The last host's address, kept for the next join (issue 1104). */
class NetplayAddressMemoryTest {
    @Test
    fun `an address is kept as typed, trimmed`() {
        assertEquals("192.168.1.20", NetplayAddressMemory.remembered(" 192.168.1.20 "))
        assertEquals("192.168.1.20:55437", NetplayAddressMemory.remembered("192.168.1.20:55437"))
        assertEquals("phone.local", NetplayAddressMemory.remembered("phone.local"))
    }

    @Test
    fun `nothing, blank or not an address is an empty field`() {
        assertEquals("", NetplayAddressMemory.remembered(null))
        assertEquals("", NetplayAddressMemory.remembered("  "))
        assertEquals("", NetplayAddressMemory.remembered("abc def"))
        assertEquals("", NetplayAddressMemory.remembered("10.0.0.2:port"))
        // An invite (issue 1278) works once: never the next join's address.
        assertEquals("", NetplayAddressMemory.remembered("1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC"))
    }
}
