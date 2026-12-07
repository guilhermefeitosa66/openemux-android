package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The Save States and Screenshots pages' lists (issue 1146). */
class CapturesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rom(console: Console, name: String) = Rom("${console.id}/$name", console, File(name), titleFromFileName(name))

    @Test fun gamesWithStatesComeTheLastSavedFirst() {
        val mario = rom(Console.SFC, "Mario.sfc")
        val zelda = rom(Console.SFC, "Zelda.sfc")
        val sonic = rom(Console.MD, "Sonic.md")
        val states = mapOf(
            mario to listOf(SaveState(1, File("m1"), null, 10), SaveState(-1, File("ma"), null, 30)),
            zelda to listOf(SaveState(0, File("z0"), null, 50)),
        )
        val list = Captures.states(listOf(mario, zelda, sonic)) { states[it].orEmpty() }
        assertEquals(listOf(zelda, mario), list.map { it.rom })
        assertEquals(listOf(-1, 1), list[1].states.map { it.slot })
    }

    @Test fun aScreenshotIsTheGameWhoseFileNameItCarries() {
        assertEquals("Super Mario World (USA)", Captures.stemOf("Super Mario World (USA)-261207-213045.png"))
        assertEquals("a-b", Captures.stemOf("a-b-261207-213045.PNG"))
        assertNull(Captures.stemOf("picture.png"))
        assertNull(Captures.stemOf("-261207-213045.png"))
    }

    @Test fun screenshotsAreGroupedByGameAndTheUnknownLast() {
        val dir = tmp.newFolder("screenshots")
        val mario = rom(Console.SFC, "Mario.sfc")
        val sonic = rom(Console.MD, "Sonic.md")
        fun shot(name: String, time: Long) = File(dir, name).apply { writeText("png"); setLastModified(time) }
        shot("Mario-261201-100000.png", 1_000_000)
        shot("Mario-261203-100000.png", 3_000_000)
        shot("Sonic-261202-100000.png", 2_000_000)
        shot("Gone-261204-100000.png", 4_000_000)
        shot("notes.txt", 5_000_000)
        File(dir, "folder.png").mkdir()
        val groups = Captures.screenshots(dir, listOf(mario, sonic))
        assertEquals(listOf(mario, sonic, null), groups.map { it.rom })
        assertEquals(listOf("Mario-261203-100000.png", "Mario-261201-100000.png"), groups[0].shots.map { it.file.name })
        assertEquals(listOf("Gone-261204-100000.png"), groups[2].shots.map { it.file.name })
        assertNull(groups[2].shots.single().rom)
    }

    @Test fun noScreenshotsFolderIsAnEmptyList() {
        assertEquals(emptyList<Captures.GameShots>(), Captures.screenshots(File(tmp.root, "none"), emptyList()))
        assertEquals(emptyList<Captures.GameStates>(), Captures.states(emptyList()) { emptyList() })
    }

    @Test fun deletingAScreenshotRemovesTheFile() {
        val file = tmp.newFile("Mario-261201-100000.png")
        val shot = Captures.Shot(file, null, 0)
        assertTrue(Captures.delete(shot))
        assertFalse(file.exists())
        // Already gone counts as deleted.
        assertTrue(Captures.delete(shot))
    }
}
