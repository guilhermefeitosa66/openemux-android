package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Synthetic headers only: a few bytes laid out as each format has them, never a real disc. */
class WiiControllerTest {
    private fun bytes(size: Int, vararg at: Pair<Int, ByteArray>): ByteArray =
        ByteArray(size).also { b -> at.forEach { (offset, v) -> v.copyInto(b, offset) } }

    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private fun plainWii(id: String) = bytes(0x60, 0 to id.toByteArray(), 0x18 to u32(0x5D1C9EA3))
    private fun plainGc(id: String) = bytes(0x60, 0 to id.toByteArray(), 0x1C to u32(0xC2339F3D))
    private fun wia(magic: String, discType: Long, id: String) =
        bytes(0x60, 0 to (magic.toByteArray() + 1), 0x48 to u32(discType), 0x58 to id.toByteArray())
    private fun wbfs(shift: Int, id: String) =
        bytes((1 shl shift) + 0x10, 0 to "WBFS".toByteArray(), 8 to byteArrayOf(shift.toByte()), (1 shl shift) to id.toByteArray())

    @Test fun theGameIdIsReadFromEveryWiiFormat() {
        assertEquals("SMNE01", WiiController.gameId(plainWii("SMNE01")))
        assertEquals("SUKP01", WiiController.gameId(wia("RVZ", 2, "SUKP01")))
        assertEquals("RMGE01", WiiController.gameId(wia("WIA", 2, "RMGE01")))
        assertEquals("SMNJ01", WiiController.gameId(wbfs(9, "SMNJ01")))
        assertEquals("SF8E01", WiiController.gameId(wbfs(12, "SF8E01")))
    }

    @Test fun anythingButAWiiDiscHasNoGameId() {
        // A GameCube disc, plain or compressed: the Wii's controller never applies to it.
        assertNull(WiiController.gameId(plainGc("GALE01")))
        assertNull(WiiController.gameId(wia("RVZ", 1, "GALE01")))
        // No magic, too short, a sector size WBFS never uses, an id that is not one.
        assertNull(WiiController.gameId(ByteArray(0x60)))
        assertNull(WiiController.gameId(plainWii("SMNE01").copyOf(4)))
        assertNull(WiiController.gameId(wbfs(9, "SMNE01").copyOf(0x204)))
        assertNull(WiiController.gameId(bytes(0x20, 0 to "WBFS".toByteArray())))
        assertNull(WiiController.gameId("WBFS".toByteArray()))
        assertNull(WiiController.gameId(wbfs(13, "SMNE01")))
        assertNull(WiiController.gameId(plainWii("sm e01")))
    }

    @Test fun aStreamIsReadAtMostIdBytesAndAFailureIsUnknown() {
        var read = 0
        val endless = object : InputStream() {
            override fun read(): Int = 0.also { read++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                wbfs(12, "SMNE01").copyInto(b, off, read, minOf(read + len, 0x1010))
                val n = minOf(len, 7)
                read += n
                return n
            }
        }
        assertEquals("SMNE01", WiiController.gameId { endless })
        assertEquals(WiiController.ID_BYTES, read)
        assertEquals("SUKE01", WiiController.gameId { ByteArrayInputStream(wia("WIA", 2, "SUKE01")) })
        assertNull(WiiController.gameId { null })
        assertNull(WiiController.gameId { throw IOException("gone") })
    }

    @Test fun automaticPlaysTheSidewaysGamesSidewaysAndTheRestWithTheNunchuk() {
        for (id in listOf("SMNE01", "SUKE01", "R8PP01", "SF8J01", "REXE01", "SSQE01", "SVMP01")) {
            assertEquals(id, WiiController.SIDEWAYS, WiiController.device(WiiController.AUTO, id))
        }
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, "RMGE01"))
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, null))
        // A device picked by hand is the device, whatever the game.
        assertEquals(WiiController.CLASSIC, WiiController.device(WiiController.CLASSIC, "SMNE01"))
        assertEquals(WiiController.REMOTE, WiiController.device(WiiController.REMOTE, null))
    }

    @Test fun theCoreIdsAreTheOnesDolphinPublishes() {
        // libretro/dolphin, Input.cpp: RETRO_DEVICE_WIIMOTE 1, _SW 513, _NC 769, _CC 1025.
        assertEquals(listOf("769", "513", "1", "1025"), listOf(WiiController.NUNCHUK, WiiController.SIDEWAYS, WiiController.REMOTE, WiiController.CLASSIC))
        assertEquals(setOf("769", "513", "1"), WiiController.REMOTES)
    }

    @Test fun theSkinCoreNamesTheRemoteHeldOtherwiseThanWithTheNunchuk() {
        assertEquals("dolphin", WiiController.skinCore("dolphin", WiiController.NUNCHUK))
        assertEquals("dolphin:sideways", WiiController.skinCore("dolphin", WiiController.SIDEWAYS))
        assertEquals("dolphin:remote", WiiController.skinCore("dolphin", WiiController.REMOTE))
        assertEquals("dolphin:classic", WiiController.skinCore("dolphin", WiiController.CLASSIC))
        assertEquals("other", WiiController.skinCore("other", WiiController.SIDEWAYS))
    }
}
