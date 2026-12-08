package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Patch files in the library (issue 1175): listed as games, paired with their base ROM, the pick kept. */
class LibraryPatchesTest {
    private val root = Files.createTempDirectory("library-patches").toFile()
    private val paths = Paths(File(root, "ext"), File(root, "int"))

    private fun put(console: Console, name: String, bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        File(paths.roms(console), name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0).also { runBlocking { it.scan() } }

    private fun Library.rom(key: String) = roms.value.first { it.key == key }

    @Test fun patchesAreGamesOfTheirConsoleButNotOfArcade() {
        put(Console.SFC, "Chrono Trigger (USA).sfc")
        put(Console.SFC, "Chrono Trigger (Retranslation).bps")
        put(Console.SFC, "readme.txt")
        put(Console.ARCADE, "sf2.ips")
        val lib = library()
        assertEquals(listOf("SFC/Chrono Trigger (Retranslation).bps", "SFC/Chrono Trigger (USA).sfc"), lib.roms.value.map { it.key })
        // The cold start's index lists them too.
        assertEquals(lib.roms.value.map { it.key }, decodeLibraryIndex(paths.index.readText(), paths::roms)!!.map { it.key })
        assertEquals(
            listOf("SFC/Hack.ips"),
            decodeLibraryIndex("v1\nSFC/Hack.ips\nARCADE/sf2.ips\n", paths::roms)!!.map { it.key },
        )
    }

    @Test fun aPatchWithNoBaseIsMarkedUntilOneIsPicked() {
        put(Console.SFC, "Other.sfc")
        put(Console.SFC, "Lonely Hack.ips")
        put(Console.SFC, "Game.sfc")
        put(Console.SFC, "Game (Translation).ips")
        val lib = library()
        val lonely = lib.rom("SFC/Lonely Hack.ips")
        assertEquals(setOf(lonely.key), lib.missingBases.value)
        assertNull(lib.patchBase(lonely))
        assertNull(lib.patchBase(lib.rom("SFC/Game.sfc")))
        assertEquals("SFC/Game.sfc", lib.patchBase(lib.rom("SFC/Game (Translation).ips"))!!.key)

        val revision = lib.revision.value
        lib.setPatchBase(lonely, lib.rom("SFC/Other.sfc"))
        assertTrue(lib.missingBases.value.isEmpty())
        assertTrue(lib.revision.value > revision)
        assertEquals("SFC/Other.sfc", lib.patchBase(lonely)!!.key)
        // The pick is kept across a restart.
        assertEquals("SFC/Other.sfc", library().romMeta(lonely.key).patchBase)
        assertEquals("SFC/Other.sfc", library().patchBase(lonely)!!.key)
    }

    @Test fun aBpsFindsItsRomByChecksumOnceAndRemembersIt() {
        val source = "ABCDEFGH".toByteArray()
        put(Console.SFC, "ct.sfc", source)
        put(Console.SFC, "other.sfc", "ABCDEFGX".toByteArray())
        val patch = ByteArray(32).also { p ->
            "BPS1".toByteArray().copyInto(p)
            p[4] = (0x80 or 8).toByte() // source size 8
            p[5] = 0x80.toByte()
            p[6] = 0x80.toByte()
            val crc = Patcher.crc32(source)
            for (i in 0 until 4) p[20 + i] = (crc shr (8 * i)).toByte()
        }
        put(Console.SFC, "Something Else.bps", patch)
        val lib = library()
        val hack = lib.rom("SFC/Something Else.bps")
        assertEquals("SFC/ct.sfc", lib.patchBase(hack)!!.key)
        // Read again from the cache: the same answer.
        assertEquals("SFC/ct.sfc", lib.patchBase(hack)!!.key)
        assertTrue(lib.missingBases.value.isEmpty())
    }
}
