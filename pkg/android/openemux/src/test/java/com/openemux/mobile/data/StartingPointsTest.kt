package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Starting points (issue 1261): a state pinned under its game with a name, kept apart from the slot it came from. */
class StartingPointsTest {
    private val root = Files.createTempDirectory("starting-points").toFile()
    private val store = StartingPoints(File(root, "starting-points"))
    private val state = File(root, "Game.state2").apply { writeText("state bytes") }
    private val thumb = File(root, "Game.state2.png").apply { writeText("png bytes") }

    private fun make(name: String = "Boss", rom: String = "SFC/Game.sfc", now: Long = 10, id: String = "a") =
        store.create("SFC", rom, state, thumb, name, "snes9x", now, id)

    @Test
    fun aPointIsACopyWithItsPictureAndMeta() {
        val point = make()
        assertEquals("Boss", point.name)
        assertEquals("state bytes", point.state.readText())
        assertEquals("png bytes", point.screenshot!!.readText())
        // The slot it came from can be overwritten or deleted: the point keeps its copy.
        state.writeText("overwritten")
        assertEquals("state bytes", store.list("SFC", "SFC/Game.sfc").single().state.readText())
        assertEquals(listOf(point), store.list("SFC", "SFC/Game.sfc"))
    }

    @Test
    fun aStateWithNoPictureMakesAPointWithNone() {
        val point = store.create("SFC", "SFC/Game.sfc", state, null, "Boss", "snes9x", 1, "a")
        assertNull(point.screenshot)
        val missing = store.create("SFC", "SFC/Game.sfc", state, File(root, "gone.png"), "Boss", "snes9x", 1, "b")
        assertNull(missing.screenshot)
    }

    @Test
    fun theListIsTheGamesOwnOldestFirst() {
        make("Late", now = 30, id = "c")
        make("Early", now = 10, id = "b")
        make("Other game", rom = "SFC/Other.sfc", now = 20, id = "a")
        assertEquals(listOf("Early", "Late"), store.list("SFC", "SFC/Game.sfc").map { it.name })
        assertEquals(listOf("Other game"), store.list("SFC", "SFC/Other.sfc").map { it.name })
        assertEquals(emptyList<StartingPoint>(), store.list("GB", "GB/Game.gb"))
    }

    @Test
    fun brokenFoldersAreLeftOut() {
        make()
        val dir = File(root, "starting-points/SFC")
        // No state.
        File(dir, "nostate").apply { mkdirs(); File(this, "meta.json").writeText("""{"rom":"SFC/Game.sfc"}""") }
        // A meta that is not JSON.
        File(dir, "badmeta").apply { mkdirs(); File(this, "state").writeText("s"); File(this, "meta.json").writeText("{") }
        // No game.
        File(dir, "norom").apply { mkdirs(); File(this, "state").writeText("s"); File(this, "meta.json").writeText("{}") }
        // A stray file.
        File(dir, "stray.txt").writeText("x")
        // A meta with no name takes the folder's.
        File(dir, "noname").apply { mkdirs(); File(this, "state").writeText("s"); File(this, "meta.json").writeText("""{"rom":"SFC/Game.sfc","created":99}""") }
        assertEquals(listOf("Boss", "noname"), store.list("SFC", "SFC/Game.sfc").map { it.name })
    }

    @Test
    fun namesAreCleanedAndAnEmptyOneFallsBackToTheId() {
        assertEquals("A B C", StartingPoints.cleanName("  A \n B\tC  "))
        assertEquals(80, StartingPoints.cleanName("x".repeat(200)).length)
        assertEquals("", StartingPoints.cleanName("   "))
        assertEquals("a", make("   ").name)
    }

    @Test
    fun aMissingStateIsRefusedAndLeavesNothing() {
        val failed = runCatching { store.create("SFC", "SFC/Game.sfc", File(root, "nope"), null, "X", "c", 1, "z") }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertFalse(File(root, "starting-points/SFC/z").exists())
    }

    @Test
    fun anIdAlreadyTakenIsRefused() {
        make()
        val failed = runCatching { make(id = "a") }
        assertTrue(failed.exceptionOrNull() is IOException)
    }

    @Test
    fun aCopyThatFailsIsUndone() {
        // A folder where the state's copy goes: the copy fails and the half-made point goes.
        val bad = File(root, "dir-state").apply { mkdirs() }
        val failed = runCatching { store.create("SFC", "SFC/Game.sfc", bad, null, "X", "c", 1, "z") }
        assertTrue(failed.isFailure)
        assertFalse(File(root, "starting-points/SFC/z").exists())
    }

    @Test
    fun aRenameWhoseMetaCannotBeWrittenFails() {
        // meta.json is a folder: the temp file can't take its place.
        val dir = File(root, "starting-points/SFC/m").apply { mkdirs() }
        File(dir, "meta.json").mkdirs()
        val point = StartingPoint("m", dir, "X", "SFC/Game.sfc", 1, "c")
        File(dir, "state").writeText("s")
        assertNull(store.rename(point, "Y"))
    }

    @Test
    fun renameKeepsTheStateAndRefusesAnEmptyName() {
        val point = make()
        val renamed = store.rename(point, "  Final   boss ")!!
        assertEquals("Final boss", renamed.name)
        assertEquals(listOf("Final boss"), store.list("SFC", "SFC/Game.sfc").map { it.name })
        assertNull(store.rename(renamed, "  "))
        assertEquals("state bytes", renamed.state.readText())
    }

    @Test
    fun deleteRemovesOnlyThePoint() {
        val point = make()
        assertTrue(store.delete(point))
        assertTrue(state.isFile)
        assertEquals(emptyList<StartingPoint>(), store.list("SFC", "SFC/Game.sfc"))
        // Already gone counts as gone.
        assertTrue(store.delete(point))
    }

    @Test
    fun repathMovesTheGamesPointsToItsNewKey() {
        make(id = "a")
        make(rom = "SFC/Other.sfc", id = "b")
        assertEquals(1, store.repath("SFC/Game.sfc", "SFC/Renamed.sfc"))
        assertEquals(listOf("a"), store.list("SFC", "SFC/Renamed.sfc").map { it.id })
        assertEquals(emptyList<StartingPoint>(), store.list("SFC", "SFC/Game.sfc"))
        assertEquals(0, store.repath("SFC/Renamed.sfc", "SFC/Renamed.sfc"))
        assertEquals(0, store.repath("GB/None.gb", "GB/Other.gb"))
    }

    @Test
    fun repathSkipsAPointWhoseMetaCannotBeWritten() {
        val point = make()
        File(point.dir, "meta.json.tmp").mkdirs()
        File(point.dir, "meta.json.tmp/child").writeText("x")
        assertEquals(0, store.repath("SFC/Game.sfc", "SFC/New.sfc"))
    }

    @Test
    fun forgetRemovesTheDeletedGamesPoints() {
        make(id = "a")
        make(rom = "SFC/Other.sfc", id = "b")
        store.forget(setOf("SFC/Game.sfc", "GB/Gone.gb"))
        assertEquals(emptyList<StartingPoint>(), store.list("SFC", "SFC/Game.sfc"))
        assertEquals(1, store.list("SFC", "SFC/Other.sfc").size)
    }

    @Test
    fun consoleOfIsTheKeysFirstPart() {
        assertEquals("SFC", StartingPoints.consoleOf("SFC/Game.sfc"))
    }

    @Test
    fun theLibraryCarriesPointsThroughRenameAndDelete() {
        val paths = Paths(File(root, "external"), File(root, "internal"))
        val dir = paths.roms(Console.GB).apply { mkdirs() }
        File(dir, "A.gb").writeText("a")
        File(dir, "B.gb").writeText("b")
        val library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
        runBlocking { library.scan() }
        val a = library.roms.value.first { it.key == "GB/A.gb" }
        val b = library.roms.value.first { it.key == "GB/B.gb" }
        val points = StartingPoints(paths.startingPoints)
        points.create("GB", a.key, state, null, "A's", "gambatte", 1, "a")
        points.create("GB", b.key, state, null, "B's", "gambatte", 2, "b")
        val renamed = a.copy(key = "GB/C.gb", file = File(dir, "C.gb"), title = "C")
        a.file.renameTo(renamed.file)
        library.renamed(a, renamed)
        library.deleteAll(listOf(b))
        assertEquals(listOf("A's"), points.list("GB", "GB/C.gb").map { it.name })
        assertEquals(emptyList<StartingPoint>(), points.list("GB", "GB/B.gb"))
        assertEquals(File(root, "external/starting-points"), paths.startingPoints)
    }
}

/** Where a starting point plays (issue 1261): copies only, compared after the session. */
class PointSandboxTest {
    private val root = Files.createTempDirectory("point-sandbox").toFile()
    private val saves = File(root, "saves").apply { mkdirs() }
    private val srm = File(saves, "Game.srm").apply { writeText("real save") }
    private val pointDir = File(root, "point-a").apply { mkdirs(); File(this, "state").writeText("pinned") }
    private val point = StartingPoint("a", pointDir, "Boss", "SFC/Game.sfc", 1, "snes9x")
    private val box = PointSandbox(File(root, "launch/point"))

    @Test
    fun prepareCopiesTheSavesAndStagesTheStateAsSlotZero() {
        File(box.dir, "stale").apply { parentFile!!.mkdirs(); writeText("old session") }
        box.prepare(point, "Game", listOf(srm))
        assertEquals("real save", File(box.dir, "Game.srm").readText())
        assertEquals("pinned", File(box.states, "Game.state0").readText())
        assertFalse(File(box.dir, "stale").exists())
        assertFalse(box.changed())
    }

    @Test
    fun savingInGameChangesTheSandboxNeverTheRealSave() {
        box.prepare(point, "Game", listOf(srm))
        File(box.dir, "Game.srm").writeText("progress")
        assertTrue(box.changed())
        assertEquals("real save", srm.readText())
    }

    @Test
    fun aNewSaveCountsAsAChange() {
        box.prepare(point, "Game", emptyList())
        assertFalse(box.changed())
        File(box.dir, "Game.srm").writeText("first save")
        assertTrue(box.changed())
    }

    @Test
    fun noBaselineIsNoChange() {
        assertFalse(box.changed())
    }

    @Test
    fun aSandboxThatCannotBeMadeThrows() {
        val blocked = PointSandbox(File(root, "file-in-the-way/point"))
        File(root, "file-in-the-way").writeText("x")
        assertTrue(runCatching { blocked.prepare(point, "Game", listOf(srm)) }.exceptionOrNull() is IOException)
    }

    @Test
    fun theConfigPointsTheEngineAtTheSandboxWithNoAutoState() {
        val keys = box.configKeys()
        assertEquals(box.dir.absolutePath, keys["savefile_directory"])
        assertEquals(box.states.absolutePath, keys["savestate_directory"])
        assertEquals("false", keys["savestate_auto_save"])
        assertEquals("false", keys["savestate_auto_load"])
        assertEquals("0", keys["state_slot"])
        assertNotEquals(saves.absolutePath, keys["savefile_directory"])
    }
}
