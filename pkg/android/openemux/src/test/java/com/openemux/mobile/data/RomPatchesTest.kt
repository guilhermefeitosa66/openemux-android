package com.openemux.mobile.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** Patch files as games of their own (issue 1175): formats, headers, applying, pairing and the launch decision. */
class RomPatchesTest {
    @get:Rule val tmp = TemporaryFolder()

    // --- encoders, the way the patch tools write them ---

    private fun varint(value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var data = value
        while (true) {
            val x = (data and 0x7F).toInt()
            data = data shr 7
            if (data == 0L) {
                out.write(0x80 or x)
                break
            }
            out.write(x)
            data--
        }
        return out.toByteArray()
    }

    private fun le32(v: Long) = byteArrayOf((v and 0xFF).toByte(), (v shr 8 and 0xFF).toByte(), (v shr 16 and 0xFF).toByte(), (v shr 24 and 0xFF).toByte())

    private fun withFooter(body: ByteArray, source: ByteArray, target: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(body)
        out.write(le32(Patcher.crc32(source)))
        out.write(le32(Patcher.crc32(target)))
        val sofar = out.toByteArray()
        out.write(le32(Patcher.crc32(sofar)))
        return out.toByteArray()
    }

    private fun ips(vararg records: ByteArray, truncate: Int? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("PATCH".toByteArray())
        records.forEach { out.write(it) }
        out.write("EOF".toByteArray())
        truncate?.let { out.write(byteArrayOf((it shr 16).toByte(), (it shr 8).toByte(), it.toByte())) }
        return out.toByteArray()
    }

    private fun ipsRecord(offset: Int, data: ByteArray) =
        byteArrayOf((offset shr 16).toByte(), (offset shr 8).toByte(), offset.toByte(), (data.size shr 8).toByte(), data.size.toByte()) + data

    private fun ipsRun(offset: Int, length: Int, value: Byte) =
        byteArrayOf((offset shr 16).toByte(), (offset shr 8).toByte(), offset.toByte(), 0, 0, (length shr 8).toByte(), length.toByte(), value)

    /** A BPS patch of [actions] ([cmd], length, payload) turning [source] into [target]. */
    private fun bps(source: ByteArray, target: ByteArray, actions: List<ByteArray>, metadata: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("BPS1".toByteArray())
        out.write(varint(source.size.toLong()))
        out.write(varint(target.size.toLong()))
        out.write(varint(metadata.size.toLong()))
        out.write(metadata)
        actions.forEach { out.write(it) }
        return withFooter(out.toByteArray(), source, target)
    }

    private fun action(cmd: Int, length: Int) = varint(((length - 1).toLong() shl 2) or cmd.toLong())
    private fun offset(delta: Long) = varint((kotlin.math.abs(delta) shl 1) or (if (delta < 0) 1L else 0L))

    /** A UPS patch from [source] to [target], one block per differing run. */
    private fun ups(source: ByteArray, target: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("UPS1".toByteArray())
        out.write(varint(source.size.toLong()))
        out.write(varint(target.size.toLong()))
        var last = 0
        var i = 0
        val size = maxOf(source.size, target.size)
        fun at(a: ByteArray, k: Int) = if (k < a.size) a[k].toInt() and 0xFF else 0
        while (i < size) {
            if (at(source, i) == at(target, i)) { i++; continue }
            out.write(varint((i - last).toLong()))
            while (i < size && at(source, i) != at(target, i)) { out.write(at(source, i) xor at(target, i)); i++ }
            out.write(0)
            i++
            last = i
        }
        return withFooter(out.toByteArray(), source, target)
    }

    private fun file(name: String, bytes: ByteArray = ByteArray(0)) = File(tmp.root, name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun rom(name: String, console: Console = Console.SFC, bytes: ByteArray = byteArrayOf(1, 2, 3)): Rom {
        val f = File(tmp.root, "roms/${console.id}/$name").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        return Rom("${console.id}/$name", console, f, f.nameWithoutExtension)
    }

    // --- formats ---

    @Test fun formatsComeFromTheExtensionWhateverTheCase() {
        assertEquals(PatchFormat.IPS, PatchFormat.of("Hack.IPS"))
        assertEquals(PatchFormat.XDELTA, PatchFormat.of("a.b.xdelta"))
        assertNull(PatchFormat.of("Game.sfc"))
        assertNull(PatchFormat.of("noext"))
        assertEquals(setOf("ips", "bps", "ups", "xdelta"), PATCH_EXTENSIONS)
        assertTrue(isPatchName("x.bps"))
        assertFalse(isPatchName("x.srm"))
        assertTrue(PatchFormat.IPS.appliedHere && PatchFormat.BPS.appliedHere && PatchFormat.UPS.appliedHere)
        assertFalse(PatchFormat.XDELTA.appliedHere)
    }

    @Test fun everyConsoleButArcadeTakesPatches() {
        assertTrue(takesFile(Console.SFC, "Hack.bps"))
        assertTrue(takesFile(Console.SFC, "Game.SFC"))
        assertFalse(takesFile(Console.SFC, "Game.gba"))
        assertFalse(takesFile(Console.ARCADE, "Hack.ips"))
        assertTrue(rom("Hack.ips").isPatch)
        assertFalse(rom("Game.sfc").isPatch)
    }

    // --- IPS ---

    @Test fun ipsWritesRecordsAndRunsAndGrowsTheRom() {
        val source = ByteArray(8) { it.toByte() }
        val patch = ips(ipsRecord(1, byteArrayOf(9, 9)), ipsRun(6, 4, 7))
        val out = Patcher.apply(PatchFormat.IPS, source, patch)
        assertArrayEquals(byteArrayOf(0, 9, 9, 3, 4, 5, 7, 7, 7, 7), out)
        // The ROM itself is never touched.
        assertArrayEquals(ByteArray(8) { it.toByte() }, source)
    }

    @Test fun ipsTruncatesWhenItSaysSo() {
        val out = Patcher.apply(PatchFormat.IPS, ByteArray(8) { 1 }, ips(ipsRecord(0, byteArrayOf(5)), truncate = 3))
        assertArrayEquals(byteArrayOf(5, 1, 1), out)
    }

    @Test fun ipsFarPastTheEndGrowsMoreThanDouble() {
        val out = Patcher.apply(PatchFormat.IPS, ByteArray(2), ips(ipsRecord(100, byteArrayOf(1))))
        assertEquals(101, out.size)
        assertEquals(1, out[100].toInt())
    }

    @Test fun brokenIpsPatchesAreRefused() {
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.IPS, ByteArray(4), "NOPE!".toByteArray()) }
        // No EOF marker.
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.IPS, ByteArray(4), "PATCH".toByteArray() + ipsRecord(0, byteArrayOf(1))) }
        // A record longer than the file.
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.IPS, ByteArray(4), "PATCH".toByteArray() + byteArrayOf(0, 0, 0, 0, 9, 1)) }
        // A run cut short.
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.IPS, ByteArray(4), "PATCH".toByteArray() + byteArrayOf(0, 0, 0, 0, 0, 0)) }
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.XDELTA, ByteArray(4), ByteArray(4)) }
    }

    // --- BPS ---

    private val bpsSource = "ABCDEFGH".toByteArray()
    private val bpsTarget = "ABCDxyEFEFEF".toByteArray()

    /** SourceRead 4, TargetRead "xy", SourceCopy 2 from 4, TargetCopy 4 from 6 (overlapping). */
    private fun bpsActions() = listOf(
        action(0, 4),
        action(1, 2) + "xy".toByteArray(),
        action(2, 2) + offset(4),
        action(3, 4) + offset(6),
    )

    @Test fun bpsAppliesEveryAction() {
        val patch = bps(bpsSource, bpsTarget, bpsActions(), metadata = "<m/>".toByteArray())
        assertArrayEquals(bpsTarget, Patcher.apply(PatchFormat.BPS, bpsSource, patch))
    }

    @Test fun bpsCopiesBackwards() {
        val source = "ABCDEF".toByteArray()
        val target = "EFAB".toByteArray()
        val patch = bps(source, target, listOf(action(2, 2) + offset(4), action(2, 2) + offset(-6)))
        assertArrayEquals(target, Patcher.apply(PatchFormat.BPS, source, patch))
    }

    @Test fun bpsForAnotherRomIsRefused() {
        val patch = bps(bpsSource, bpsTarget, bpsActions())
        val other = "ABCDEFGX".toByteArray()
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, other, patch) }.message!!.contains("checksum"))
    }

    @Test fun bpsChecksEverySize() {
        // Its header names another size, though the checksum is this ROM's.
        val wrongSize = run {
            val out = ByteArrayOutputStream()
            out.write("BPS1".toByteArray()); out.write(varint(3)); out.write(varint(1)); out.write(varint(0)); out.write(action(1, 1)); out.write(1)
            withFooter(out.toByteArray(), bpsSource, byteArrayOf(1))
        }
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, wrongSize) }.message!!.contains("size"))
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, "BPS1".toByteArray()) }
    }

    @Test fun damagedBpsIsRefused() {
        val patch = bps(bpsSource, bpsTarget, bpsActions())
        val damaged = patch.copyOf().also { it[6] = (it[6] + 1).toByte() }
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, damaged) }.message!!.contains("damaged"))
        val notBps = patch.copyOf().also { it[0] = 'X'.code.toByte() }
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, notBps) }
    }

    @Test fun bpsThatDoesNotProduceItsTargetIsRefused() {
        // The footer claims a target the actions don't write.
        val out = ByteArrayOutputStream()
        out.write("BPS1".toByteArray()); out.write(varint(8)); out.write(varint(2)); out.write(varint(0)); out.write(action(1, 2)); out.write("zz".toByteArray())
        val patch = withFooter(out.toByteArray(), bpsSource, "ok".toByteArray())
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, patch) }.message!!.contains("checksum"))
    }

    @Test fun bpsOutOfBoundsActionsAreRefused() {
        fun refuses(target: Int, vararg actions: ByteArray) {
            val out = ByteArrayOutputStream()
            out.write("BPS1".toByteArray()); out.write(varint(8)); out.write(varint(target.toLong())); out.write(varint(0))
            actions.forEach { out.write(it) }
            val patch = withFooter(out.toByteArray(), bpsSource, ByteArray(target))
            assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, patch) }
        }
        refuses(2, action(1, 3) + "abc".toByteArray()) // writes past the end
        refuses(10, action(0, 10)) // reads past the ROM
        refuses(4, action(2, 4) + offset(6)) // copies past the ROM
        refuses(4, action(2, 4) + offset(-1)) // copies before the ROM
        refuses(4, action(3, 4) + offset(1)) // copies past what is written
        refuses(4, action(3, 4) + offset(-1)) // copies before the start
        refuses(4, action(1, 2) + "ab".toByteArray()) // stops short
        refuses(4, action(1, 4) + "a".toByteArray()) // payload cut short
        refuses(4, byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)) // a number that never ends
    }

    @Test fun bpsTooLargeIsRefused() {
        val out = ByteArrayOutputStream()
        out.write("BPS1".toByteArray()); out.write(varint(8)); out.write(varint(Patcher.MAX_PATCHED_BYTES + 1)); out.write(varint(0))
        val patch = withFooter(out.toByteArray(), bpsSource, ByteArray(0))
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, patch) }.message!!.contains("large"))
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.BPS, bpsSource, ByteArray(10)) }
    }

    // --- UPS ---

    @Test fun upsAppliesItsXorBlocksAndChangesTheSize() {
        val source = "ABCDEFGH".toByteArray()
        val longer = "ABxDEFyHIJ".toByteArray()
        assertArrayEquals(longer, Patcher.apply(PatchFormat.UPS, source, ups(source, longer)))
        val shorter = "AXC".toByteArray()
        assertArrayEquals(shorter, Patcher.apply(PatchFormat.UPS, source, ups(source, shorter)))
    }

    @Test fun brokenUpsIsRefused() {
        val source = "ABCDEFGH".toByteArray()
        val target = "ABxDEFGH".toByteArray()
        val patch = ups(source, target)
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, "ABCDEFGX".toByteArray(), patch) }
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, source, ByteArray(4)) }
        assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, source, patch.copyOf().also { it[0] = 'X'.code.toByte() }) }
        // A block with no end.
        val open = run {
            val out = ByteArrayOutputStream()
            out.write("UPS1".toByteArray()); out.write(varint(8)); out.write(varint(8)); out.write(varint(2)); out.write(5)
            withFooter(out.toByteArray(), source, target)
        }
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, source, open) }.message!!.contains("block"))
        // The header names another size.
        val sized = run {
            val out = ByteArrayOutputStream()
            out.write("UPS1".toByteArray()); out.write(varint(3)); out.write(varint(8))
            withFooter(out.toByteArray(), source, target)
        }
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, source, sized) }.message!!.contains("size"))
        // Blocks that produce something else.
        val wrong = run {
            val out = ByteArrayOutputStream()
            out.write("UPS1".toByteArray()); out.write(varint(8)); out.write(varint(8)); out.write(varint(0)); out.write(1); out.write(0)
            withFooter(out.toByteArray(), source, target)
        }
        assertTrue(assertThrows(PatchException::class.java) { Patcher.apply(PatchFormat.UPS, source, wrong) }.message!!.contains("checksum"))
    }

    // --- what a patch says of its ROM ---

    @Test fun bpsAndUpsNameTheirRom() {
        val bps = file("Hack.bps", bps(bpsSource, bpsTarget, bpsActions()))
        val source = Patcher.source(bps)!!
        assertEquals(8L, source.size)
        assertEquals(Patcher.crc32(bpsSource), source.crc32)
        assertEquals("%08X".format(Patcher.crc32(bpsSource)), source.crcText)
        val ups = file("Hack.ups", ups(bpsSource, bpsTarget))
        assertEquals(source, Patcher.source(ups))
        assertEquals(source, Patcher.source("Hack.bps", bps.readBytes()))
    }

    @Test fun otherPatchesNameNoRom() {
        assertNull(Patcher.source(file("Hack.ips", ips(ipsRecord(0, byteArrayOf(1))))))
        assertNull(Patcher.source(file("Game.sfc", ByteArray(40))))
        assertNull(Patcher.source(file("Short.bps", ByteArray(4))))
        assertNull(Patcher.source(file("Fake.bps", ByteArray(40))))
        assertNull(Patcher.source(File(tmp.root, "missing.bps")))
        assertNull(Patcher.source("Hack.sfc", ByteArray(40)))
        assertNull(Patcher.source("Hack.bps", ByteArray(4)))
        assertNull(Patcher.source("Hack.ips", "PATCH".toByteArray() + ByteArray(30)))
        assertNull(Patcher.source("Fake.ups", ByteArray(40)))
    }

    // --- pairing ---

    @Test fun thePickedBaseWinsThenTheChecksumThenTheName() {
        val hack = rom("Chrono Trigger (Retranslation).bps")
        val usa = rom("Chrono Trigger (USA).sfc", bytes = bpsSource)
        val other = rom("Other.sfc", bytes = "ABCDEFGX".toByteArray())
        val source = PatchSource(8, Patcher.crc32(bpsSource))
        val roms = listOf(hack, usa, other)
        assertSame(other, pairPatchBase(hack, roms, other.key, source, ::fileCrc32))
        assertSame(usa, pairPatchBase(hack, roms, "SFC/gone.sfc", source, ::fileCrc32))
        // By checksum even when the names have nothing in common.
        val renamed = rom("ct.sfc", bytes = bpsSource)
        assertSame(renamed, pairPatchBase(rom("Hack.bps"), listOf(other, renamed), null, source, ::fileCrc32))
        // By title otherwise.
        assertSame(usa, pairPatchBase(hack, listOf(hack, other, usa), null, null) { null })
        // Only ROMs of the header's size are read.
        val read = mutableListOf<File>()
        pairPatchBase(hack, roms, null, source) { read += it; fileCrc32(it) }
        assertEquals(listOf(usa.file), read)
    }

    @Test fun aSameNamePatchPairsWithItsRomAndNothingElseMatches() {
        val patch = rom("Game.ips")
        val game = rom("Game.sfc")
        assertSame(game, pairPatchBase(patch, listOf(patch, rom("Game (USA).smc"), game), null, null) { null })
        assertNull(pairPatchBase(patch, listOf(patch, rom("Other.sfc"), rom("Game.gba", Console.GBA)), null, null) { null })
        // Another patch is never a base.
        assertNull(pairPatchBase(rom("Hack.bps"), listOf(rom("Hack.ips")), null, null) { null })
    }

    @Test fun aPatchFindsItsConsoleFromTheGamesAround() {
        val snes = rom("Chrono Trigger (USA).sfc", bytes = bpsSource)
        val gba = rom("Golden Sun.gba", Console.GBA)
        val arcade = rom("sf2.zip", Console.ARCADE)
        val roms = listOf(snes, gba, arcade, rom("Golden Sun.ips", Console.GBA))
        assertEquals(Console.SFC, patchConsole("x.bps", PatchSource(8, Patcher.crc32(bpsSource)), roms, ::fileCrc32))
        assertEquals(Console.GBA, patchConsole("Golden Sun (Translation).ips", null, roms) { null })
        assertNull(patchConsole("sf2.ips", null, roms) { null })
        assertNull(patchConsole("Unknown.ups", PatchSource(99, 1), roms) { null })
    }

    @Test fun aMissingFileHasNoChecksum() {
        assertNull(fileCrc32(File(tmp.root, "nope")))
        assertEquals(Patcher.crc32(bpsSource), fileCrc32(file("a.bin", bpsSource)))
    }

    // --- launch ---

    @Test fun theLaunchFollowsThePatchTheBaseAndTheCore() {
        val game = rom("Game.sfc")
        val hack = rom("Hack.bps")
        assertEquals(PatchLaunch.Unpatched, patchLaunch(game, null, fullPath = true))
        assertEquals(PatchLaunch.MissingBase, patchLaunch(hack, null, fullPath = false))
        assertEquals(PatchLaunch.Soft(game), patchLaunch(hack, game, fullPath = false))
        assertEquals(PatchLaunch.Copy(game), patchLaunch(hack, game, fullPath = true))
        assertEquals(PatchLaunch.Unplayable, patchLaunch(rom("Hack.xdelta"), game, fullPath = true))
        assertEquals(PatchLaunch.Soft(game), patchLaunch(rom("Hack.xdelta"), game, fullPath = false))
        assertEquals(PatchLaunch.Unplayable, patchLaunch(rom("Disc.ips", Console.PS), rom("Disc.cue", Console.PS), fullPath = true))
        val huge = rom("Huge.sfc").also { java.io.RandomAccessFile(it.file, "rw").use { f -> f.setLength(Patcher.MAX_PATCHED_BYTES + 1) } }
        assertEquals(PatchLaunch.Unplayable, patchLaunch(hack, huge, fullPath = true))
    }

    @Test fun aCoreInfoSaysWhetherItLoadsFromTheFile() {
        assertTrue(needsFullPath("corename = \"Genesis Plus GX\"\nneeds_fullpath = \"true\"\n"))
        assertTrue(needsFullPath("needs_fullpath=true"))
        assertFalse(needsFullPath("needs_fullpath = \"false\""))
        assertFalse(needsFullPath(""))
    }

    @Test fun aPlainGameLoadsItsOwnFile() {
        val game = rom("Game.sfc")
        assertSame(game.file, patchedContent(game, PatchLaunch.Unpatched, File(tmp.root, "launch")))
        assertSame(game.file, patchedContent(game, PatchLaunch.MissingBase, File(tmp.root, "launch")))
    }

    @Test fun aSoftPatchLoadsTheRomUnderThePatchName() {
        val game = rom("Game.sfc", bytes = bpsSource)
        val hack = rom("My Hack.bps")
        val dir = File(tmp.root, "launch")
        File(dir, "My Hack.sfc").apply { parentFile!!.mkdirs(); writeText("stale") }
        val content = patchedContent(hack, PatchLaunch.Soft(game), dir)
        assertEquals("My Hack.sfc", content.name)
        assertTrue(Files.isSymbolicLink(content.toPath()))
        assertArrayEquals(bpsSource, content.readBytes())
        assertArrayEquals(bpsSource, game.file.readBytes())
    }

    @Test fun aNameThatCannotBeTakenFailsTheLaunch() {
        val game = rom("Game.sfc", bytes = bpsSource)
        val hack = rom("Hack.bps")
        // The name is a folder with files in it: neither a link nor a copy can be put there, and the launch says so.
        val dir = File(tmp.root, "launch")
        val blocker = File(dir, "Hack.sfc").apply { mkdirs(); File(this, "x").writeText("x") }
        assertThrows(Exception::class.java) { patchedContent(hack, PatchLaunch.Soft(game), dir) }
        blocker.deleteRecursively()
        assertArrayEquals(bpsSource, patchedContent(hack, PatchLaunch.Soft(game), dir).readBytes())
    }

    @Test fun aFullPathCoreGetsThePatchedBytes() {
        val game = rom("Game.sfc", bytes = bpsSource)
        val hack = rom("Hack.bps", bytes = bps(bpsSource, bpsTarget, bpsActions()))
        val content = patchedContent(hack, PatchLaunch.Copy(game), File(tmp.root, "launch"))
        assertEquals("Hack.sfc", content.name)
        assertFalse(Files.isSymbolicLink(content.toPath()))
        assertArrayEquals(bpsTarget, content.readBytes())
        assertArrayEquals(bpsSource, game.file.readBytes())
    }
}
