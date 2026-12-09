package com.openemux.mobile.data.dumps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RomHeadersTest {
    private fun head(vararg prefix: Int) = ByteArray(RomHeaders.HEAD_BYTES).also { b -> prefix.forEachIndexed { i, v -> b[i] = v.toByte() } }

    @Test
    fun `an iNES header is 16 bytes, found by its signature`() {
        assertEquals(16, RomHeaders.headerSize("FC", head(0x4E, 0x45, 0x53, 0x1A), 16_400, "nes"))
        // A headerless dump keeps every byte.
        assertEquals(0, RomHeaders.headerSize("FC", head(0x01, 0x02), 16_384, "nes"))
        // A file no bigger than the header is not a headered dump.
        assertEquals(0, RomHeaders.headerSize("FC", head(0x4E, 0x45, 0x53, 0x1A), 16, "nes"))
    }

    @Test
    fun `FDS, Lynx and Atari 7800 headers by their signatures`() {
        assertEquals(16, RomHeaders.headerSize("FDS", head(0x46, 0x44, 0x53, 0x1A), 65_516, "fds"))
        assertEquals(64, RomHeaders.headerSize("LYNX", head(0x4C, 0x59, 0x4E, 0x58), 131_136, "lnx"))
        val a78 = head(0x01, 0x41, 0x54, 0x41, 0x52, 0x49, 0x37, 0x38, 0x30, 0x30)
        assertEquals(128, RomHeaders.headerSize("A7800", a78, 32_896, "a78"))
        assertEquals(0, RomHeaders.headerSize("GB", head(0x4E, 0x45, 0x53, 0x1A), 32_768, "gb"))
        // A head too short to hold the signature.
        assertEquals(0, RomHeaders.headerSize("A7800", ByteArray(4), 32_896, "a78"))
    }

    @Test
    fun `an SNES copier header is 512 bytes over a multiple of 1 KiB, on copier extensions only`() {
        assertTrue(RomHeaders.hasCopierHeader(1_048_576L + 512, "SMC"))
        assertFalse(RomHeaders.hasCopierHeader(1_048_576L, "sfc"))
        assertFalse(RomHeaders.hasCopierHeader(1_048_576L + 512, "bin"))
        assertEquals(512, RomHeaders.headerSize("SFC", ByteArray(16), 1_048_576L + 512, "sfc"))
        assertEquals(0, RomHeaders.headerSize("SFC", ByteArray(16), 1_048_576L, "sfc"))
    }

    @Test
    fun `Nintendo 64 orders are read from the first word, and put in big-endian`() {
        assertEquals(RomHeaders.N64Order.Z64, RomHeaders.n64Order("N64", head(0x80, 0x37, 0x12, 0x40)))
        assertEquals(RomHeaders.N64Order.V64, RomHeaders.n64Order("N64", head(0x37, 0x80, 0x40, 0x12)))
        assertEquals(RomHeaders.N64Order.N64, RomHeaders.n64Order("N64", head(0x40, 0x12, 0x37, 0x80)))
        assertNull(RomHeaders.n64Order("N64", head(0x01, 0x02, 0x03, 0x04)))
        assertNull(RomHeaders.n64Order("GB", head(0x80, 0x37, 0x12, 0x40)))
        assertNull(RomHeaders.n64Order("N64", ByteArray(2)))

        val v64 = byteArrayOf(0x37, 0x80.toByte(), 0x40, 0x12, 9)
        RomHeaders.toBigEndian(v64, 5, RomHeaders.N64Order.V64)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40, 9), v64)
        val n64 = byteArrayOf(0x40, 0x12, 0x37, 0x80.toByte())
        RomHeaders.toBigEndian(n64, 4, RomHeaders.N64Order.N64)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40), n64)
        val z64 = byteArrayOf(1, 2, 3, 4)
        RomHeaders.toBigEndian(z64, 4, RomHeaders.N64Order.Z64)
        RomHeaders.toBigEndian(z64, 4, null)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), z64)
    }
}
