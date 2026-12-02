package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** RetroAchievements' identification rules (issue 1041), case by case as the desktop's tests of issue 1026. */
class CheevosHashTest {
    private val dir = Files.createTempDirectory("cheevos-hash").toFile()

    private fun md5(vararg parts: ByteArray): String {
        val d = MessageDigest.getInstance("MD5")
        parts.forEach { d.update(it) }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private fun file(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    private fun body(size: Int, seed: Int = 7) = ByteArray(size) { ((it * 31 + seed) and 0xFF).toByte() }

    @Test
    fun `console ids and support follow the desktop`() {
        assertEquals(7, CheevosHash.RA_CONSOLE_IDS["FC"])
        assertEquals(12, CheevosHash.RA_CONSOLE_IDS["PS"])
        assertEquals(81, CheevosHash.RA_CONSOLE_IDS["FDS"])
        assertTrue(CheevosHash.isSupported("GBA"))
        assertTrue(CheevosHash.isSupported("N64"))
        assertTrue(CheevosHash.isSupported("SATURN"))
        // Mapped for the Web API, not hashed here.
        assertFalse(CheevosHash.isSupported("NDS"))
        assertFalse(CheevosHash.isSupported("PSP"))
        assertFalse(CheevosHash.isSupported("A5200"))
        assertNull(CheevosHash.gameHash(file("x.nds", body(64)), "NDS"))
    }

    @Test
    fun `plain consoles hash the whole file`() {
        val data = body(4096)
        assertEquals(md5(data), CheevosHash.gameHash(file("game.gba", data), "GBA"))
    }

    @Test
    fun `nes and fds lose their 16-byte header, a headerless dump is hashed whole`() {
        val rom = body(32768)
        val nes = "NES\u001a".toByteArray(Charsets.ISO_8859_1) + ByteArray(12) + rom
        assertEquals(md5(rom), CheevosHash.gameHash(file("a.nes", nes), "FC"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("b.nes", rom), "FC"))
        val fds = "FDS\u001a".toByteArray(Charsets.ISO_8859_1) + ByteArray(12) + rom
        assertEquals(md5(rom), CheevosHash.gameHash(file("c.fds", fds), "FDS"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("d.fds", rom), "FDS"))
    }

    @Test
    fun `snes drops a copier header by size, pc engine by the 512 bit`() {
        val rom = body(8192 * 4)
        assertEquals(md5(rom), CheevosHash.gameHash(file("a.smc", ByteArray(512) + rom), "SFC"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("b.sfc", rom), "SFC"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("c.pce", ByteArray(512) + rom), "PCE"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("d.pce", rom), "PCE"))
    }

    @Test
    fun `atari 7800 and lynx headers are skipped when present`() {
        val rom = body(4096)
        val a78 = byteArrayOf(1) + "ATARI7800".toByteArray(Charsets.ISO_8859_1) + ByteArray(118) + rom
        assertEquals(md5(rom), CheevosHash.gameHash(file("a.a78", a78), "A7800"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("b.a78", rom), "A7800"))
        val lnx = "LYNX\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(59) + rom
        assertEquals(md5(rom), CheevosHash.gameHash(file("a.lnx", lnx), "LYNX"))
        assertEquals(md5(rom), CheevosHash.gameHash(file("b.lnx", rom), "LYNX"))
    }

    @Test
    fun `n64 dumps in any byte order hash as big endian`() {
        val z64 = byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40) + body(1024)
        val v64 = ByteArray(z64.size).also { for (i in z64.indices step 2) { it[i] = z64[i + 1]; it[i + 1] = z64[i] } }
        val n64 = ByteArray(z64.size).also { for (i in z64.indices step 4) for (k in 0 until 4) it[i + k] = z64[i + 3 - k] }
        val expected = md5(z64)
        assertEquals(expected, CheevosHash.gameHash(file("a.z64", z64), "N64"))
        assertEquals(expected, CheevosHash.gameHash(file("a.v64", v64), "N64"))
        assertEquals(expected, CheevosHash.gameHash(file("a.n64", n64), "N64"))
        assertNull(CheevosHash.gameHash(file("bad.z64", byteArrayOf(0x11) + body(64)), "N64"))
        assertNull(CheevosHash.gameHash(file("empty.z64", ByteArray(0)), "N64"))
    }

    @Test
    fun `odd sized n64 dumps keep their tail`() {
        val v64 = byteArrayOf(0x37, 0x80.toByte(), 0x40, 0x12, 0x55)
        assertEquals(md5(byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40, 0x55)), CheevosHash.gameHash(file("odd.v64", v64), "N64"))
        val n64 = byteArrayOf(0x40, 0x12, 0x37, 0x80.toByte(), 0x55, 0x66)
        assertEquals(md5(byteArrayOf(0x80.toByte(), 0x37, 0x12, 0x40, 0x55, 0x66)), CheevosHash.gameHash(file("odd.n64", n64), "N64"))
    }

    @Test
    fun `a zipped rom hashes the entry with the console's extension`() {
        val rom = body(32768)
        val nes = "NES\u001a".toByteArray(Charsets.ISO_8859_1) + ByteArray(12) + rom
        val zip = File(dir, "game.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("readme.txt")); out.write("hi".toByteArray()); out.closeEntry()
            out.putNextEntry(ZipEntry("folder/")); out.closeEntry()
            out.putNextEntry(ZipEntry("Game.NES")); out.write(nes); out.closeEntry()
        }
        assertEquals(md5(rom), CheevosHash.gameHash(zip, "FC", setOf("nes")))
        // Nothing with the console's extension inside.
        assertNull(CheevosHash.gameHash(zip, "GBA", setOf("gba")))
        // Not a zip at all.
        assertNull(CheevosHash.gameHash(file("broken.zip", body(100)), "FC", setOf("nes")))
    }

    @Test
    fun `missing files and unreadable ones give no hash`() {
        assertNull(CheevosHash.gameHash(File(dir, "nowhere.gba"), "GBA"))
        assertNull(CheevosHash.gameHash(File(dir, "nowhere.cue"), "PS"))
    }

    // ----- discs -------------------------------------------------------------------------------------------------

    /** A cooked (2048-byte sector) ISO 9660 image holding [files] in its root, plus a subfolder holding [sub]. */
    private fun iso(files: Map<String, ByteArray>, sub: Map<String, ByteArray> = emptyMap(), header: ByteArray? = null): ByteArray {
        val sectors = HashMap<Int, ByteArray>()
        var next = 20
        fun place(data: ByteArray): Int {
            val at = next
            next += maxOf(1, (data.size + 2047) / 2048)
            sectors[at] = data
            return at
        }
        fun record(name: String, sector: Int, size: Int, dir: Boolean): ByteArray {
            val n = name.toByteArray(Charsets.ISO_8859_1)
            val len = 33 + n.size + (if (n.size % 2 == 0) 1 else 0)
            val r = ByteArray(len)
            r[0] = len.toByte()
            for (i in 0 until 4) { r[2 + i] = (sector shr (8 * i)).toByte(); r[10 + i] = (size shr (8 * i)).toByte() }
            r[25] = if (dir) 2 else 0
            r[32] = n.size.toByte()
            n.copyInto(r, 33)
            return r
        }
        fun directory(entries: Map<String, Pair<Int, Int>>, dirs: Map<String, Pair<Int, Int>>): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            out.write(record("\u0000", 0, 0, true))
            entries.forEach { (n, p) -> out.write(record("$n;1", p.first, p.second, false)) }
            dirs.forEach { (n, p) -> out.write(record(n, p.first, p.second, true)) }
            return out.toByteArray().copyOf(2048)
        }
        val subDirs = if (sub.isEmpty()) emptyMap() else {
            val placed = sub.mapValues { (_, d) -> place(d) to d.size }
            mapOf("SUB" to (place(directory(placed, emptyMap())) to 2048))
        }
        val placed = files.mapValues { (_, d) -> place(d) to d.size }
        val root = place(directory(placed, subDirs))
        val image = ByteArray(next * 2048)
        header?.copyInto(image, 0)
        val volume = ByteArray(2048)
        volume[0] = 1
        "CD001".toByteArray().copyInto(volume, 1)
        record("\u0000", root, 2048, true).copyInto(volume, 156)
        volume.copyInto(image, 16 * 2048)
        sectors.forEach { (s, d) -> d.copyInto(image, s * 2048) }
        return image
    }

    /** [cooked] as a raw Mode 2 Form 1 (or Mode 1) image of 2352-byte sectors. */
    private fun raw(cooked: ByteArray, mode2: Boolean = true): ByteArray {
        val count = cooked.size / 2048
        val out = ByteArray(count * 2352)
        val sync = byteArrayOf(0) + ByteArray(10) { 0xFF.toByte() } + byteArrayOf(0)
        val offset = if (mode2) 24 else 16
        for (s in 0 until count) {
            sync.copyInto(out, s * 2352)
            out[s * 2352 + 15] = if (mode2) 2 else 1
            cooked.copyInto(out, s * 2352 + offset, s * 2048, s * 2048 + 2048)
        }
        return out
    }

    private fun psExe(text: Int): ByteArray {
        val exe = ByteArray(2048 + text) { (it % 251).toByte() }
        "PS-X EXE".toByteArray().copyInto(exe, 0)
        for (i in 0 until 4) exe[28 + i] = (text shr (8 * i)).toByte()
        return exe
    }

    @Test
    fun `playstation hashes the boot executable's name and contents`() {
        val exe = psExe(4096)
        val image = iso(mapOf("SYSTEM.CNF" to "BOOT = cdrom:\\SLUS_123.45;1\r\nTCB = 4\r\n".toByteArray(), "SLUS_123.45" to exe))
        val expected = md5("SLUS_123.45".toByteArray(), exe)
        // A cooked ISO, a raw .bin behind a .cue, and a Mode 1 raw image found by its sync.
        assertEquals(expected, CheevosHash.gameHash(file("game.iso", image), "PS"))
        file("track.bin", raw(image))
        val cue = file("game.cue", "FILE \"track.bin\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n".toByteArray())
        assertEquals(expected, CheevosHash.gameHash(cue, "PS"))
        assertEquals(expected, CheevosHash.gameHash(file("mode1.bin", raw(image, mode2 = false)), "PS"))
    }

    @Test
    fun `a damaged directory size reads a capped listing instead of gigabytes`() {
        val exe = psExe(4096)
        val image = iso(mapOf("SYSTEM.CNF" to "BOOT = cdrom:\\SLUS_123.45;1\r\n".toByteArray(), "SLUS_123.45" to exe))
        // The root's size in the volume descriptor: 0x7FFFFFFF.
        for (i in 0 until 4) image[16 * 2048 + 156 + 10 + i] = if (i == 3) 0x7F else 0xFF.toByte()
        assertEquals(md5("SLUS_123.45".toByteArray(), exe), CheevosHash.gameHash(file("damaged.iso", image), "PS"))
        assertEquals(1L * 1024 * 1024, CheevosHash.DIRECTORY_CAP_BYTES)
    }

    @Test
    fun `playstation finds a boot executable in a folder, and falls back to PSX_EXE`() {
        val exe = psExe(2048)
        val nested = iso(mapOf("SYSTEM.CNF" to "BOOT=cdrom:SUB\\MAIN.EXE;1".toByteArray()), sub = mapOf("MAIN.EXE" to exe))
        assertEquals(md5("SUB\\MAIN.EXE".toByteArray(), exe), CheevosHash.gameHash(file("nested.iso", nested), "PS"))
        val fallback = iso(mapOf("PSX.EXE" to exe))
        assertEquals(md5("PSX.EXE".toByteArray(), exe), CheevosHash.gameHash(file("fallback.iso", fallback), "PS"))
        // SYSTEM.CNF names a file that is not there: the fallback too.
        val wrong = iso(mapOf("SYSTEM.CNF" to "BOOT = cdrom:\\GONE.EXE;1".toByteArray(), "PSX.EXE" to exe))
        assertEquals(md5("PSX.EXE".toByteArray(), exe), CheevosHash.gameHash(file("wrong.iso", wrong), "PS"))
        // Nothing to boot at all.
        assertNull(CheevosHash.gameHash(file("empty.iso", iso(mapOf("README.TXT" to "x".toByteArray()))), "PS"))
    }

    @Test
    fun `a non-executable boot file is hashed by its listed size`() {
        val data = body(3000)
        val image = iso(mapOf("SYSTEM.CNF" to "BOOT = cdrom:\\GAME.BIN;1".toByteArray(), "GAME.BIN" to data))
        assertEquals(md5("GAME.BIN".toByteArray(), data), CheevosHash.gameHash(file("plain.iso", image), "PS"))
    }

    @Test
    fun `sega cd and saturn hash the first 512 bytes when the magic is there`() {
        val mcdHeader = "SEGADISCSYSTEM  ".toByteArray() + body(496)
        val mcd = iso(mapOf("A.BIN" to body(10)), header = mcdHeader)
        assertEquals(md5(mcdHeader), CheevosHash.gameHash(file("mcd.iso", mcd), "MCD"))
        val satHeader = "SEGA SEGASATURN ".toByteArray() + body(496, 3)
        val sat = iso(mapOf("A.BIN" to body(10)), header = satHeader)
        file("sat.bin", raw(sat, mode2 = false))
        val cue = file("sat.cue", "FILE sat.bin BINARY\nTRACK 01 MODE1/2352\n".toByteArray())
        assertEquals(md5(satHeader), CheevosHash.gameHash(cue, "SATURN"))
        // A Saturn disc on the Sega CD's rule: wrong magic.
        assertNull(CheevosHash.gameHash(file("sat.iso", sat), "MCD"))
    }

    @Test
    fun `discs the reader does not handle give no hash`() {
        assertNull(CheevosHash.gameHash(file("game.chd", body(4096)), "PS"))
        // An audio-only cue sheet: no data track.
        assertNull(CheevosHash.gameHash(file("audio.cue", "FILE \"a.bin\" BINARY\nTRACK 01 AUDIO\n".toByteArray()), "PS"))
        // A cue whose image is missing.
        assertNull(CheevosHash.gameHash(file("lost.cue", "FILE \"lost.bin\" BINARY\nTRACK 01 MODE2/2352\n".toByteArray()), "PS"))
        // An image with no layout at all.
        assertNull(CheevosHash.gameHash(file("odd.bin", body(1001)), "PS"))
    }

    @Test
    fun `layout falls back on the cue's mode, then on the file size`() {
        assertEquals(2352 to 24, CheevosHash.detectLayout(file("s2352.bin", ByteArray(2352 * 20))))
        assertEquals(2048 to 0, CheevosHash.detectLayout(file("s2048.bin", ByteArray(2048 * 3))))
        assertEquals(2336 to 8, CheevosHash.detectLayout(file("s2336.bin", ByteArray(2336 * 3))))
        assertEquals(2352 to 16, CheevosHash.detectLayout(file("cue.bin", ByteArray(100)), 2352 to 16))
        assertNull(CheevosHash.detectLayout(file("zero.bin", ByteArray(0))))
    }

    @Test
    fun `system cnf lines are read as rcheevos reads them`() {
        assertEquals("SLUS_000.01", CheevosHash.bootExecutable("BOOT = cdrom:\\SLUS_000.01;1"))
        assertEquals("A\\B.EXE", CheevosHash.bootExecutable("TCB=4\nBOOT=CDROM:\\\\A\\B.EXE  junk"))
        assertNull(CheevosHash.bootExecutable("BOOTX = x\nBOOT2 = cdrom0:\\X.ELF"))
        // Another key, and a device name that is not "cdrom:": kept as written.
        assertEquals("cdrom0:\\X.ELF", CheevosHash.bootExecutable("BOOT2 = cdrom0:\\X.ELF", "BOOT2"))
        assertNull(CheevosHash.bootExecutable("BOOT = cdrom:\\;1"))
        assertNull(CheevosHash.bootExecutable(""))
    }

    @Test
    fun `directory records stop on a short record and skip padding to the next sector`() {
        val records = CheevosHash.directoryRecords(ByteArray(2048) + byteArrayOf(10, 0, 0))
        assertTrue(records.isEmpty())
    }

    @Test
    fun `a cue with an unquoted file name and a lowercase mode works`() {
        val image = iso(mapOf("PSX.EXE" to psExe(10)))
        file("plain name.bin", raw(image))
        val cue = file("u.cue", "file plain name.bin BINARY\ntrack 01 mode2/2352\n".toByteArray())
        assertEquals(md5("PSX.EXE".toByteArray(), psExe(10)), CheevosHash.gameHash(cue, "PS"))
    }
}
