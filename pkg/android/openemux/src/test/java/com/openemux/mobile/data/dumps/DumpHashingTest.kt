package com.openemux.mobile.data.dumps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DumpHashingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun write(name: String, bytes: ByteArray) = File(tmp.root, name).apply { writeBytes(bytes) }

    @Test
    fun `a plain cartridge is hashed whole`() {
        val body = DumpFixtures.filler(200_000)
        assertEquals(listOf(DumpFixtures.hashOf(body)), DumpHashing.of(write("a.gb", body), "GB", setOf("gb")))
    }

    @Test
    fun `an iNES header is left out, and the whole file comes second`() {
        val header = byteArrayOf(0x4E, 0x45, 0x53, 0x1A) + ByteArray(12)
        val body = DumpFixtures.filler(40_000)
        val found = DumpHashing.of(write("a.nes", header + body), "FC", setOf("nes"))
        assertEquals(listOf(DumpFixtures.hashOf(body).copy(skipped = 16), DumpFixtures.hashOf(header + body)), found)
    }

    @Test
    fun `a copier header longer than the head is skipped too`() {
        val body = DumpFixtures.filler(1024 * 3)
        val file = ByteArray(512) + body
        val found = DumpHashing.of(write("a.smc", file), "SFC", setOf("smc"))
        assertEquals(DumpFixtures.hashOf(body).copy(skipped = 512), found[0])
        assertEquals(DumpFixtures.hashOf(file), found[1])
    }

    @Test
    fun `a byte-swapped Nintendo 64 image is hashed as big-endian`() {
        val z64 = byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40) + DumpFixtures.filler(150_002 - 2)
        val v64 = z64.copyOf().also { b -> for (i in 0 until b.size - b.size % 4 step 2) { val t = b[i]; b[i] = b[i + 1]; b[i + 1] = t } }
        val n64 = z64.copyOf().also { b -> for (i in 0 until b.size - b.size % 4 step 4) { b.reverse(i, i + 4) } }
        val expected = DumpFixtures.hashOf(z64)
        // Not a whole number of words: the trailing part is kept as it is, so only whole-word images match.
        val whole = z64.copyOf(z64.size - z64.size % 4)
        assertEquals(listOf(DumpFixtures.hashOf(whole)), DumpHashing.of(write("w.n64", whole), "N64", setOf("n64")))
        assertEquals(DumpFixtures.hashOf(whole), DumpHashing.of(write("v.v64", v64.copyOf(whole.size)), "N64", setOf("v64")).single())
        assertEquals(DumpFixtures.hashOf(whole), DumpHashing.of(write("n.n64", n64.copyOf(whole.size)), "N64", setOf("n64")).single())
        assertEquals(expected, DumpHashing.of(write("z.z64", z64), "N64", setOf("z64")).single())
    }

    @Test
    fun `a zipped ROM is the entry inside it, junk and other files skipped`() {
        val body = DumpFixtures.filler(70_000, seed = 3)
        val zip = File(tmp.root, "a.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("__MACOSX/._a.gb")); z.write(ByteArray(10)); z.closeEntry()
            z.putNextEntry(ZipEntry("readme.txt")); z.write(ByteArray(10)); z.closeEntry()
            z.putNextEntry(ZipEntry("dir/")); z.closeEntry()
            z.putNextEntry(ZipEntry("dir/a.gb")); z.write(body); z.closeEntry()
        }
        assertEquals(listOf(DumpFixtures.hashOf(body)), DumpHashing.of(zip, "GB", setOf("gb")))
    }

    @Test
    fun `a zip holding no ROM gives nothing, a broken one is hashed as a file`() {
        val zip = File(tmp.root, "b.zip")
        ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(ZipEntry("readme.txt")); z.write(ByteArray(10)); z.closeEntry() }
        assertEquals(emptyList<DumpHash>(), DumpHashing.of(zip, "GB", setOf("gb")))
        val broken = write("c.zip", DumpFixtures.filler(500))
        assertEquals(listOf(DumpFixtures.hashOf(DumpFixtures.filler(500))), DumpHashing.of(broken, "GB", setOf("gb")))
    }

    @Test
    fun `a zipped entry above the cap is described by its directory alone`() {
        val zip = File(tmp.root, "big.zip")
        val size = DumpHashing.MAX_ZIP_READ + 1
        val crc = java.util.zip.CRC32()
        val chunk = ByteArray(1 shl 20)
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("big.iso"))
            var left = size
            while (left > 0) { val n = minOf(left, chunk.size.toLong()).toInt(); z.write(chunk, 0, n); crc.update(chunk, 0, n); left -= n }
            z.closeEntry()
        }
        val found = DumpHashing.of(zip, "PSP", setOf("iso")).single()
        assertEquals(size, found.size)
        assertEquals("%08X".format(crc.value), found.crc32)
        assertNull(found.sha1)
    }

    @Test
    fun `an unreadable file gives nothing, and a cancelled read stops`() {
        assertEquals(emptyList<DumpHash>(), DumpHashing.of(File(tmp.root, "missing.gb"), "GB", setOf("gb")))
        val file = write("a.gb", DumpFixtures.filler(10))
        val stopped = runCatching { DumpHashing.of(file, "GB", setOf("gb")) { false } }.exceptionOrNull()
        assertTrue(stopped is CancellationException)
    }

    @Test
    fun `an empty file is one empty dump`() {
        assertEquals(listOf(DumpFixtures.hashOf(ByteArray(0))), DumpHashing.of(write("e.gb", ByteArray(0)), "GB", setOf("gb")))
    }
}
