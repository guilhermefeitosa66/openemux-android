package com.openemux.mobile.data.carryover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class CarryOverFilesTest {
    @Test
    fun `only lists and logs are read, and media folders are not walked`() {
        assertTrue(CarryOverFiles.wanted("Nintendo - Game Boy.LPL"))
        assertTrue(CarryOverFiles.wanted("Tetris.lrtl"))
        assertTrue(CarryOverFiles.wanted("gamelist.xml"))
        assertFalse(CarryOverFiles.wanted("retroarch.cfg"))
        assertFalse(CarryOverFiles.wanted("es_settings.xml"))
        assertTrue(CarryOverFiles.walksInto("playlists"))
        assertTrue(CarryOverFiles.walksInto("gamelists"))
        assertFalse(CarryOverFiles.walksInto("downloaded_media"))
        assertFalse(CarryOverFiles.walksInto("ROMs"))
        assertFalse(CarryOverFiles.walksInto(".thumbs"))
    }

    @Test
    fun `a file too big, missing or failing is not read`() {
        assertNull(CarryOverFiles.readText(SourceFile("a.lpl", CarryOverFiles.MAX_BYTES + 1) { "{}".byteInputStream() }))
        assertNull(CarryOverFiles.readText(SourceFile("a.lpl", -1) { null }))
        assertNull(CarryOverFiles.readText(SourceFile("a.lpl", -1) { throw SecurityException("gone") }))
        // A provider that does not say the size, and has more than the cap.
        val endless = object : InputStream() {
            override fun read(): Int = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill('a'.code.toByte(), off, off + len); return len }
        }
        assertNull(CarryOverFiles.readText(SourceFile("a.lpl", -1) { endless }))
        assertEquals("{}", CarryOverFiles.readText(SourceFile("a.lpl", -1) { "{}".byteInputStream() }))
    }

    @Test
    fun `both apps in one folder, unreadable files counted`() {
        val r = CarryOverFiles.read(
            listOf(
                file("RetroArch/playlists/content_favorites.lpl", """{"items":[{"path":"/r/A.gb","db_name":"Nintendo - Game Boy.lpl"}]}"""),
                file("ES-DE/gamelists/gb/gamelist.xml", "<gameList><game><path>./B.gb</path><favorite>true</favorite></game></gameList>"),
                file("RetroArch/retroarch.cfg", "ignored"),
                SourceFile("RetroArch/playlists/logs/C.lrtl", -1) { null },
            ),
        )
        assertEquals(setOf(Source.RETROARCH, Source.ESDE), r.sources)
        assertEquals(listOf("A.gb", "B.gb"), r.games.map { it.label })
        assertEquals(1, r.unreadable)
        assertEquals(emptySet<Source>(), CarryOverFiles.read(listOf(file("x/readme.txt", "hi"))).sources)
        assertFalse(r.truncated)
        assertTrue(CarryOverFiles.read(emptyList(), truncated = true).truncated)
    }

    @Test
    fun `a file knows its name and folder`() {
        val f = file("ES-DE/gamelists/snes/gamelist.xml", "")
        assertEquals("gamelist.xml", f.name)
        assertEquals("snes", f.parent)
        assertEquals("", file("gamelist.xml", "").parent)
        assertEquals("", ImportedGame(Source.ESDE, null, emptyList(), favorite = true).label)
    }
}
