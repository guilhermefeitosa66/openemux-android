package com.openemux.mobile.data

import com.openemux.mobile.data.metadata.FieldSource
import com.openemux.mobile.data.metadata.LookupRecord
import com.openemux.mobile.data.metadata.LookupStatus
import com.openemux.mobile.data.metadata.MatchBy
import com.openemux.mobile.data.metadata.SourceId
import com.openemux.mobile.data.metadata.SourceOutcome
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A game's lookup record in meta.json (issue 1280): written next to its info, absent when empty, read back whole. */
class LibraryLookupTest {
    private lateinit var root: File
    private lateinit var paths: Paths

    @Before
    fun setUp() {
        root = Files.createTempDirectory("library-lookup").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)

    private fun stored(key: String): JSONObject = JSONObject(paths.meta.readText()).getJSONObject("roms").getJSONObject(key)

    @Test
    fun `the record is kept with the game and read back`() {
        val record = LookupRecord(
            mapOf(SourceId.SCREENSCRAPER to SourceOutcome(LookupStatus.FOUND, MatchBy.CHECKSUM, 5L)),
            mapOf(SourceId.SCREENSCRAPER to "5678"),
            mapOf("genre" to FieldSource(SourceId.LIBRETRO, "RPG")),
        )
        val library = library()
        library.updateRom("GBA/a.gba") { it.copy(info = mapOf("genre" to "RPG"), lookup = record) }
        library.updateRom("GBA/b.gba") { it.copy(favorite = true) }
        assertTrue(stored("GBA/a.gba").has("lookup"))
        assertFalse(stored("GBA/b.gba").has("lookup"))
        val again = library()
        assertEquals(record, again.romMeta("GBA/a.gba").lookup)
        assertTrue(again.romMeta("GBA/b.gba").lookup.isEmpty)
    }
}
