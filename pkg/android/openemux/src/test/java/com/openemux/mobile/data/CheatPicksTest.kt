package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The cheat database game picked by hand for a game (issue 1261): kept, following renames and deletes. */
class CheatPicksTest {
    private lateinit var root: File
    private lateinit var file: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("cheat-picks").toFile()
        file = File(root, "internal/cheat_picks.json")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun aPickIsKeptAndForgotten() {
        val picks = CheatPicks(file)
        assertNull(picks.get("SFC/smw.sfc"))
        assertFalse(file.exists())
        picks.set("SFC/smw.sfc", "  Super Mario World (USA) ")
        assertEquals("Super Mario World (USA)", CheatPicks(file).get("SFC/smw.sfc"))
        picks.set("SFC/smw.sfc", " ")
        assertNull(CheatPicks(file).get("SFC/smw.sfc"))
        picks.set("SFC/smw.sfc", "A")
        picks.set("SFC/smw.sfc", null)
        assertNull(CheatPicks(file).get("SFC/smw.sfc"))
    }

    @Test
    fun theSamePickWritesNothing() {
        var writes = 0
        val picks = CheatPicks(file) { r -> writes++; r.run() }
        picks.set("k", "A")
        picks.set("k", "A")
        picks.forget(listOf("other"))
        picks.renamed("other", "new")
        assertEquals(1, writes)
    }

    @Test
    fun renamesAndDeletesCarryThePicks() {
        val picks = CheatPicks(file)
        picks.set("SFC/a.sfc", "A (USA)")
        picks.set("SFC/b.sfc", "B (USA)")
        picks.renamed("SFC/a.sfc", "SFC/c.sfc")
        picks.forget(listOf("SFC/b.sfc"))
        val again = CheatPicks(file)
        assertNull(again.get("SFC/a.sfc"))
        assertEquals("A (USA)", again.get("SFC/c.sfc"))
        assertNull(again.get("SFC/b.sfc"))
    }

    @Test
    fun anUnreadableFileStartsEmpty() {
        file.parentFile!!.mkdirs()
        file.writeText("{ not json")
        val logged = mutableListOf<String>()
        assertNull(CheatPicks(file, { logged += it }).get("x"))
        assertTrue(logged.single().startsWith("cheat picks: unreadable"))
        file.writeText("""{"a": "A", "b": 3, "c": "  "}""")
        val picks = CheatPicks(file)
        assertEquals("A", picks.get("a"))
        assertNull(picks.get("b"))
        assertNull(picks.get("c"))
    }

    @Test
    fun aFailedWriteIsLogged() {
        // A folder where the file should go: it reads as nothing, and the write cannot replace it.
        file.mkdirs()
        File(file, "x").writeText("")
        val logged = mutableListOf<String>()
        val picks = CheatPicks(file, { logged += it })
        picks.set("k", "A")
        assertTrue(logged.any { it.startsWith("cheat picks not saved") })
    }
}
