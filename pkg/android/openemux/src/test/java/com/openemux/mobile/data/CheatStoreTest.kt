package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** `cheats.json` (issue 1043): kept on each change, never lost to a bad file, and following renames and deletes. */
class CheatStoreTest {
    private lateinit var root: File
    private lateinit var file: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("cheat-store").toFile()
        file = File(root, "internal/cheats.json")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val lives = Cheat("Lives", listOf("AAAA"), true)
    private val jump = Cheat("Jump", listOf("BBBB", "CCCC"), false)

    @Test
    fun aChangeIsOnDiskAtOnce() {
        val store = CheatStore(file)
        assertEquals(emptyList<Cheat>(), store.get("SFC/Mario.sfc"))
        assertFalse(file.exists())
        store.set("SFC/Mario.sfc", listOf(lives, jump))
        assertEquals(listOf(lives, jump), CheatStore(file).get("SFC/Mario.sfc"))
        assertEquals(2 to 1, store.counts("SFC/Mario.sfc"))
        assertEquals(mapOf("SFC/Mario.sfc" to listOf(lives, jump)), store.entries.value)
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test
    fun anEmptyListRemovesTheGame() {
        val store = CheatStore(file)
        store.set("GB/A.gb", listOf(lives))
        store.set("GB/A.gb", listOf(Cheat("no code", listOf(" "))))
        assertEquals(emptyMap<String, List<Cheat>>(), CheatStore(file).entries.value)
    }

    @Test
    fun anUnchangedListIsNotWrittenAgain() {
        val store = CheatStore(file)
        store.set("GB/A.gb", listOf(lives))
        file.setLastModified(1_000)
        store.set("GB/A.gb", listOf(lives))
        store.forget(listOf("GB/Other.gb"))
        store.renamed("GB/Other.gb", "GB/New.gb")
        assertEquals(1_000, file.lastModified())
    }

    @Test
    fun renamesAndDeletesCarryTheCheats() {
        val store = CheatStore(file)
        store.set("GB/A.gb", listOf(lives))
        store.set("GB/B.gb", listOf(jump))
        store.renamed("GB/A.gb", "GB/C.gb")
        store.forget(setOf("GB/B.gb"))
        assertEquals(mapOf("GB/C.gb" to listOf(lives)), CheatStore(file).entries.value)
    }

    @Test
    fun anUnreadableFileIsKeptAside() {
        file.parentFile!!.mkdirs()
        file.writeText("{ not json")
        val logged = mutableListOf<String>()
        val store = CheatStore(file, log = { logged += it })
        assertEquals(emptyMap<String, List<Cheat>>(), store.entries.value)
        assertFalse(file.exists())
        assertEquals(1, file.parentFile!!.listFiles()!!.count { it.name.startsWith("cheats.json.bad-") })
        assertTrue(logged.single().contains("unreadable"))
    }

    @Test
    fun aFailedWriteIsLoggedAndKeptInMemory() {
        val blocked = File(root, "blocked").apply { writeText("a file where the folder should be") }
        val logged = mutableListOf<String>()
        val store = CheatStore(File(blocked, "cheats.json"), log = { logged += it })
        store.set("GB/A.gb", listOf(lives))
        assertEquals(listOf(lives), store.get("GB/A.gb"))
        assertTrue(logged.single().startsWith("cheats not saved"))
    }

    @Test
    fun aFolderInTheWayIsAFailedWrite() {
        // The .tmp is written, but the rename cannot replace a folder.
        val logged = mutableListOf<String>()
        val store = CheatStore(file, log = { logged += it })
        File(file, "child").mkdirs()
        store.set("GB/A.gb", listOf(lives))
        assertTrue(logged.last().startsWith("cheats not saved"))
    }

    @Test
    fun theLibraryCarriesCheatsThroughRenameAndDelete() {
        val paths = Paths(File(root, "external"), File(root, "internal"))
        val dir = paths.roms(Console.GB).apply { mkdirs() }
        File(dir, "A.gb").writeText("a")
        File(dir, "B.gb").writeText("b")
        val library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        runBlocking { library.scan() }
        val a = library.roms.value.first { it.key == "GB/A.gb" }
        val b = library.roms.value.first { it.key == "GB/B.gb" }
        library.cheats.set(a.key, listOf(lives))
        library.cheats.set(b.key, listOf(jump))
        val renamed = a.copy(key = "GB/C.gb", file = File(dir, "C.gb"), title = "C")
        a.file.renameTo(renamed.file)
        library.renamed(a, renamed)
        library.deleteAll(listOf(b))
        library.flushMeta()
        assertEquals(mapOf("GB/C.gb" to listOf(lives)), CheatStore(paths.cheats).entries.value)
        assertEquals(paths.cheats, File(root, "internal/cheats.json"))
    }

    @Test
    fun editWorksOnTheListAsItIsNow() {
        val store = CheatStore(file)
        store.set("GB/A.gb", listOf(lives))
        store.edit("GB/A.gb") { it + jump }
        store.edit("GB/A.gb") { list -> Cheats.replaced(list, 0, lives, lives.copy(enabled = false)) }
        assertEquals(listOf(lives.copy(enabled = false), jump), CheatStore(file).get("GB/A.gb"))
        store.edit("GB/A.gb") { emptyList() }
        assertEquals(emptyMap<String, List<Cheat>>(), CheatStore(file).entries.value)
    }

    @Test
    fun writesGoThroughTheBackgroundInOrder() {
        val queued = mutableListOf<Runnable>()
        val store = CheatStore(file, {}) { queued += it }
        store.set("GB/A.gb", listOf(lives))
        store.set("GB/A.gb", listOf(jump))
        // In memory at once, on disk once the writer runs.
        assertEquals(listOf(jump), store.get("GB/A.gb"))
        assertFalse(file.exists())
        queued.forEach { it.run() }
        assertEquals(listOf(jump), CheatStore(file).get("GB/A.gb"))
    }

    @Test
    fun aBadFileThatCannotBePutAsideIsNeverReplaced() {
        val dir = file.parentFile!!.apply { mkdirs() }
        file.writeText("{ not json")
        dir.setWritable(false)
        try {
            val logged = mutableListOf<String>()
            val store = CheatStore(file, log = { logged += it })
            store.set("GB/A.gb", listOf(lives))
            assertEquals(listOf(lives), store.get("GB/A.gb"))
            assertEquals("{ not json", file.readText())
            assertTrue(logged.single().contains("not saved"))
        } finally {
            dir.setWritable(true)
        }
    }

    @Test
    fun theLibraryWritesCheatsOffTheCallerAndFlushWaitsForThem() {
        val paths = Paths(File(root, "external"), File(root, "internal"))
        val library = Library(paths, { true }, storageRetryMs = 0)
        library.cheats.set("GB/A.gb", listOf(lives))
        library.flushMeta()
        assertEquals(listOf(lives), CheatStore(paths.cheats).get("GB/A.gb"))
    }

}
