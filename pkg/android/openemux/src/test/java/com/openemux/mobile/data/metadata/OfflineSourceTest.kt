package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.Console
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream

/** The offline database (issue 1280): the desktop's game_facts.tsv, by console and CRC32. */
class OfflineSourceTest {
    private val lines = listOf(
        "# Offline game info (synthetic)",
        "console\tcrc32\tdeveloper\tpublisher\tgenre\tfranchise\treleaseyear\treleasemonth\tmaxusers",
        "GB\tabcd1234\tMaker\tSeller\tPuzzle\tBlocks\t1989\t6\t2",
        "GB\t00000001\t\t\t\t\t198\t\t0",
        "GB\t00000002\tSolo\t\t\t\t1990\t13\t1",
        "broken line",
        "",
    )

    private fun gz(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun source(crc: String? = "ABCD1234", bytes: ByteArray? = gz(lines.joinToString("\n"))) =
        OfflineSource({ bytes?.inputStream() }, { _, _ -> crc })

    private fun game(console: Console = Console.GB, name: String = "Blocks.gb") = GameQuery(console, name.substringBeforeLast('.'), File("/roms/$name"))

    @Test
    fun `lines become our fields, the way ScreenScraper writes them`() {
        val table = OfflineSource.parse(lines.asSequence())
        assertEquals(
            mapOf("developer" to "Maker", "publisher" to "Seller", "genre" to "Puzzle", "series" to "Blocks", "release_date" to "1989-06", "players" to "1-2"),
            table.getValue("GB").getValue("ABCD1234"),
        )
        // A line with nothing usable is left out; a month out of range keeps the year; one player is "1".
        assertNull(table.getValue("GB")["00000001"])
        assertEquals(mapOf("developer" to "Solo", "release_date" to "1990", "players" to "1"), table.getValue("GB").getValue("00000002"))
        assertEquals(1, table.size)
    }

    @Test
    fun `found by the file's crc, on its console`() = runBlocking {
        val answer = source().lookUp(game(), emptyMap(), SourceRun())
        assertEquals(LookupStatus.FOUND, answer.status)
        assertEquals(MatchBy.CHECKSUM, answer.by)
        assertEquals("Maker", answer.fields["developer"])
        assertTrue(answer.ids.isEmpty())
        assertEquals(LookupStatus.NOT_FOUND, source(crc = "FFFFFFFF").lookUp(game(), emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source(crc = null).lookUp(game(), emptyMap(), SourceRun()).status)
        // Another console, a patch (no file), arcade and discs are never matched.
        assertEquals(LookupStatus.NOT_FOUND, source().lookUp(game(Console.GBA, "Blocks.gba"), emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source().lookUp(GameQuery(Console.GB, "Blocks", null), emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source().lookUp(game(Console.ARCADE, "blocks.zip"), emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.NOT_FOUND, source().lookUp(game(name = "Blocks.CUE"), emptyMap(), SourceRun()).status)
    }

    @Test
    fun `without the file the source is unavailable, and a broken file finds nothing`() = runBlocking {
        assertNull(source().unavailable())
        assertEquals(Unavailable.NO_DATA, source(bytes = null).unavailable())
        assertEquals(Unavailable.NO_DATA, OfflineSource({ throw IOException("gone") }).unavailable())
        // The file as the APK holds it, unpacked, reads the same.
        assertEquals(LookupStatus.FOUND, source(bytes = lines.joinToString("\n").toByteArray()).lookUp(game(), emptyMap(), SourceRun()).status)
        val broken = source(bytes = byteArrayOf(0x1f, 0x8b.toByte(), 1, 2, 3))
        assertTrue(broken.table().isEmpty())
        assertEquals(LookupStatus.NOT_FOUND, broken.lookUp(game(), emptyMap(), SourceRun()).status)
        assertTrue(source(bytes = null).table().isEmpty())
    }
}
