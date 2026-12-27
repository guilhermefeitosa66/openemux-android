package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** GameCube or Wii from a disc image's first bytes (issue 1511). Synthetic headers only: magics and zeros. */
class DiscHeaderTest {
    private fun bytes(size: Int, vararg at: Pair<Int, ByteArray>) = ByteArray(size).also { b ->
        at.forEach { (offset, value) -> value.copyInto(b, offset) }
    }

    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private val wiiIso = bytes(0x80, 0x18 to u32(0x5D1C9EA3))
    private val gcIso = bytes(0x80, 0x1C to u32(0xC2339F3D))

    private fun compressed(magic: String, discType: Long) =
        bytes(0x80, 0 to (magic.toByteArray(Charsets.US_ASCII) + byteArrayOf(1)), 0x48 to u32(discType))

    @Test fun aPlainImageIsToldByItsMagic() {
        assertEquals(Console.WII, DiscHeader.console(wiiIso))
        assertEquals(Console.GC, DiscHeader.console(gcIso))
        // A Wii magic wins over a GameCube one in the same header, as Dolphin reads it.
        assertEquals(Console.WII, DiscHeader.console(bytes(0x80, 0x18 to u32(0x5D1C9EA3), 0x1C to u32(0xC2339F3D))))
    }

    @Test fun rvzAndWiaAreToldByTheirDiscType() {
        assertEquals(Console.GC, DiscHeader.console(compressed("RVZ", 1)))
        assertEquals(Console.WII, DiscHeader.console(compressed("RVZ", 2)))
        assertEquals(Console.GC, DiscHeader.console(compressed("WIA", 1)))
        assertEquals(Console.WII, DiscHeader.console(compressed("WIA", 2)))
        assertNull(DiscHeader.console(compressed("RVZ", 3)))
        // A magic of another version is not Dolphin's format.
        assertNull(DiscHeader.console(bytes(0x80, 0 to "RVZ".toByteArray() + byteArrayOf(2), 0x48 to u32(2))))
    }

    @Test fun aShortOrUnknownHeaderTellsNothing() {
        assertNull(DiscHeader.console(ByteArray(0)))
        assertNull(DiscHeader.console(ByteArray(0x80)))
        assertNull(DiscHeader.console(wiiIso.copyOf(0x1B)))
        assertNull(DiscHeader.console(gcIso.copyOf(0x1F)))
        assertNull(DiscHeader.console(compressed("RVZ", 2).copyOf(0x4B)))
        assertNull(DiscHeader.console("RV".toByteArray()))
    }

    @Test fun onlyTheHeaderIsRead() {
        var read = 0
        val big = object : InputStream() {
            override fun read(): Int = 0.also { read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                // A little at a time, as a provider may hand it.
                val n = minOf(len, 7)
                read += n
                return n
            }
        }
        assertNull(DiscHeader.console { big })
        assertEquals(DiscHeader.HEADER_BYTES, read)
        assertEquals(Console.WII, DiscHeader.console { ByteArrayInputStream(wiiIso) })
        // A file shorter than the header is read to its end.
        assertEquals(Console.GC, DiscHeader.console { ByteArrayInputStream(gcIso.copyOf(0x20)) })
    }

    @Test fun anUnreadableFileTellsNothing() {
        assertNull(DiscHeader.console { null })
        assertNull(DiscHeader.console { throw IOException("gone") })
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("bad sector")
        }
        assertNull(DiscHeader.console { failing })
    }

    @Test fun theHeaderDecidesOnlyBetweenTheGameCubeAndTheWii() {
        var opened = 0
        val open = { name: ByteArray -> { opened++; ByteArrayInputStream(name) } }
        assertEquals(Console.WII, DiscHeader.decides("Game.iso", open(wiiIso)))
        assertEquals(Console.GC, DiscHeader.decides("Game.ISO", open(gcIso)))
        assertEquals(Console.GC, DiscHeader.decides("Game.rvz", open(compressed("RVZ", 1))))
        assertEquals(Console.WII, DiscHeader.decides("Game.wia", open(compressed("WIA", 2))))
        // A .ciso has no header to go by; a PS2 .iso has neither magic: the extension order decides.
        assertNull(DiscHeader.decides("Game.ciso", open(ByteArray(0x80))))
        assertNull(DiscHeader.decides("Game.iso", open(ByteArray(0x80))))
        assertEquals(6, opened)
        // A file only one console takes, or none of these two, is never opened.
        assertNull(DiscHeader.decides("Game.wbfs", open(wiiIso)))
        assertNull(DiscHeader.decides("Game.gcm", open(gcIso)))
        assertNull(DiscHeader.decides("Game.chd", open(wiiIso)))
        assertNull(DiscHeader.decides("Game.zip", open(wiiIso)))
        assertEquals(6, opened)
    }

    @Test fun bothConsolesTakeEverySharedDiscExtension() {
        // GameCube first wherever both take it; the Wii right after it in the .iso list.
        for (ext in listOf("rvz", "wia", "ciso")) assertEquals(ext, listOf(Console.GC, Console.WII), Console.forExtension(ext))
        val iso = Console.forExtension("iso")
        assertEquals(iso.indexOf(Console.GC) + 1, iso.indexOf(Console.WII))
        assertEquals(listOf(Console.WII), Console.forExtension("wbfs"))
    }
}
