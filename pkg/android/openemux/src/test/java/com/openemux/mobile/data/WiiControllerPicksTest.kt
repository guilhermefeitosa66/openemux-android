package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A Wii controller picked in game is remembered for the game (issue 1519). */
class WiiControllerPicksTest {
    private lateinit var root: File
    private lateinit var paths: Paths
    private val dir get() = paths.wiiControllerPicks

    private val brawl = "WII/Brawl.wbfs"
    private val kirby = "WII/Kirby.rvz"
    private val rom = Rom(brawl, Console.WII, File("Brawl.wbfs"), "Brawl")

    @Before
    fun setUp() {
        root = Files.createTempDirectory("wii-picks").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)

    @Test fun aRecordedPickComesBackOnceOldestFirst() {
        assertTrue(WiiControllerPicks.record(dir, brawl, WiiController.CLASSIC, at = 20))
        WiiControllerPicks.record(dir, kirby, WiiController.SIDEWAYS, at = 10)
        assertEquals(
            listOf(WiiControllerPicks.Pick(kirby, WiiController.SIDEWAYS, 10), WiiControllerPicks.Pick(brawl, WiiController.CLASSIC, 20)),
            WiiControllerPicks.drain(dir),
        )
        assertEquals(emptyList<WiiControllerPicks.Pick>(), WiiControllerPicks.drain(dir))
        assertEquals(emptyList<WiiControllerPicks.Pick>(), WiiControllerPicks.drain(File(root, "nowhere")))
    }

    @Test fun aFileThatIsNotAPickIsDroppedAndAStaleWriteToo() {
        dir.mkdirs()
        File(dir, "1-1.pick").writeText("not json")
        File(dir, "2-2.pick").writeText("""{"rom":"$brawl"}""")
        val orphan = File(dir, "3-3.tmp").apply { writeText("{") }
        WiiControllerPicks.record(dir, brawl, WiiController.REMOTE, at = 4)
        assertEquals(listOf(WiiControllerPicks.Pick(brawl, WiiController.REMOTE, 4)), WiiControllerPicks.drain(dir, now = orphan.lastModified() + 1_000))
        assertTrue(orphan.exists())
        WiiControllerPicks.drain(dir, now = orphan.lastModified() + 120_000)
        assertFalse(orphan.exists())
    }

    @Test fun aPickThatCannotBeWrittenReportsItAndThrowsNothing() {
        val blocked = File(root, "file").apply { writeText("") }
        assertFalse(WiiControllerPicks.record(blocked, brawl, WiiController.CLASSIC))
    }

    @Test fun aPickBecomesTheGamesOwnControllerTheNewestWinning() {
        val lib = library()
        assertNull(lib.wiiController(rom))
        WiiControllerPicks.record(dir, brawl, WiiController.GAMECUBE, at = 20)
        WiiControllerPicks.record(dir, brawl, WiiController.CLASSIC, at = 10)
        lib.absorbWiiControllerPicks()
        assertEquals(WiiController.GAMECUBE, lib.wiiController(rom))
        assertNull(lib.romMeta(kirby).wiiController)
        // Automatic picked in game is the game's own choice too: the console's device no longer applies to it.
        WiiControllerPicks.record(dir, brawl, WiiController.AUTO)
        lib.absorbWiiControllerPicks()
        assertEquals(WiiController.AUTO, lib.wiiController(rom))
    }

    @Test fun picksForAnotherConsoleOrAnUnknownDeviceAreDropped() {
        val lib = library()
        WiiControllerPicks.record(dir, "GC/Melee.iso", WiiController.CLASSIC)
        WiiControllerPicks.record(dir, brawl, "1281")
        lib.absorbWiiControllerPicks()
        assertEquals(emptyMap<String, RomMeta>(), lib.meta.value.roms)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun aScanAbsorbsThePicksAndTheyOutliveTheProcess() = runBlocking {
        WiiControllerPicks.record(dir, brawl, WiiController.CLASSIC)
        library().scan()
        assertEquals(WiiController.CLASSIC, library().wiiController(rom))
    }
}
