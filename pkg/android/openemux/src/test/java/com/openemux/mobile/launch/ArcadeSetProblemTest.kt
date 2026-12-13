package com.openemux.mobile.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** What FinalBurn Neo's start-up lines say about a set it cannot run (issue 1372), read as the desktop does (issue 1142). */
class ArcadeSetProblemTest {
    // What FinalBurn Neo logs while it loads a set (libretro FBNeo, libretro.cpp); the names are made up.
    private val running = "[libretro INFO] [FBNeo] Running v1.0.0.03 \n"
    private val named = "[libretro INFO] [FBNeo] Romset name: fighter2\n"
    private val required = "[libretro ERROR] [FBNeo] ROM at index 3 with name f2-v1.v1 and CRC 0x12345678 is required\n"

    private fun search(name: String, found: Boolean): String {
        val lines = "[libretro INFO] [FBNeo] Searching all possible locations for romset $name\n"
        return lines + if (found) "[libretro INFO] [FBNeo] Romset found at /roms/ARCADE/$name\n" else "[libretro INFO] [FBNeo] No romset found at /roms/ARCADE/$name\n"
    }

    @Test fun aSetThatRunsHasNothingToSay() {
        assertNull(arcadeSetProblem(running + named + search("fighter2", true) + search("fighter", true)))
    }

    @Test fun aMissingParentIsNoProblemWhenEveryRomWasFound() {
        // A non-merged clone carries its parent's files itself.
        assertNull(arcadeSetProblem(running + named + search("fighter2", true) + search("fighter", false)))
    }

    @Test fun theSetFilesFoundNowhereAreNamed() {
        val problem = arcadeSetProblem(running + named + search("fighter2", true) + search("fighter", false) + required)
        assertEquals(ArcadeSetProblem(ArcadeProblemKind.MISSING, listOf("fighter.zip")), problem)
    }

    @Test fun noArchiveAnywhereNamesThemAllOnce() {
        val log = running + named + search("fighter2", false) + search("fighter", false) + search("fighter", false) +
            "[libretro ERROR] [FBNeo] None of those archives was found in your paths\n"
        assertEquals(listOf("fighter2.zip", "fighter.zip"), arcadeSetProblem(log)!!.sets)
    }

    @Test fun aFoundLineBeforeAnySearchCountsForNothing() {
        val log = running + named + "[libretro INFO] [FBNeo] Romset found at /roms/ARCADE/fighter\n" + search("fighter", false) + required
        assertEquals(listOf("fighter.zip"), arcadeSetProblem(log)!!.sets)
    }

    @Test fun everyFileThereButRomsThatDifferIsAMismatch() {
        assertEquals(ArcadeSetProblem(ArcadeProblemKind.MISMATCH), arcadeSetProblem(running + named + search("fighter2", true) + required))
    }

    @Test fun aSetTheCoreNeverNamesIsUnknown() {
        assertEquals(ArcadeProblemKind.UNKNOWN, arcadeSetProblem(running)!!.kind)
    }

    @Test fun aSetMarkedNotWorkingSaysSo() {
        val log = running + named + "[libretro ERROR] [FBNeo] This romset is known but marked as not working\n"
        assertEquals(ArcadeProblemKind.NOT_WORKING, arcadeSetProblem(log)!!.kind)
    }

    @Test fun aLogWithoutFinalBurnNeoSaysNothing() {
        assertNull(arcadeSetProblem(""))
        assertNull(arcadeSetProblem("[INFO] [Environ] SHUTDOWN.\n"))
    }

    @Test fun itReadsTheStartOfTheLogAndNothingWithoutOne() {
        val dir = Files.createTempDirectory("arcade").toFile()
        try {
            val log = File(dir, "retroarch.log").apply { writeText(running + "[INFO] noise\n".repeat(5000)) }
            assertEquals(ArcadeProblemKind.UNKNOWN, readArcadeSetProblem(log)!!.kind)
            // Only the head is read: a "Running" line past the limit is not seen.
            File(dir, "late.log").writeText("[INFO] noise\n".repeat(10) + running)
            assertNull(readArcadeSetProblem(File(dir, "late.log"), limit = 20))
            assertNull(readArcadeSetProblem(File(dir, "gone.log")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
