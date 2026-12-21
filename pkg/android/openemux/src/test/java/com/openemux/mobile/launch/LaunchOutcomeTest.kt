package com.openemux.mobile.launch

import com.openemux.mobile.data.Console
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** When a session that ended is explained, and which BIOS a launch is missing (issue 923). */
class LaunchOutcomeTest {
    @Test fun aQuitThroughTheSheetIsNeverReported() {
        assertNull(launchOutcome(started = true, quit = true, elapsedMs = 100))
        assertNull(launchOutcome(started = false, quit = true, elapsedMs = 100))
    }

    @Test fun anEngineThatNeverDrewIsReportedWheneverItEnded() {
        assertEquals(LaunchOutcome.NOT_STARTED, launchOutcome(started = false, quit = false, elapsedMs = 500))
        assertEquals(LaunchOutcome.NOT_STARTED, launchOutcome(started = false, quit = false, elapsedMs = 60_000))
    }

    @Test fun aShortSessionWithoutQuitIsReportedAndALongOneIsNot() {
        assertEquals(LaunchOutcome.STOPPED_EARLY, launchOutcome(started = true, quit = false, elapsedMs = 5_000))
        assertEquals(LaunchOutcome.STOPPED_EARLY, launchOutcome(started = true, quit = false, elapsedMs = EARLY_END_MS - 1))
        assertNull(launchOutcome(started = true, quit = false, elapsedMs = EARLY_END_MS))
        assertNull(launchOutcome(started = true, quit = false, elapsedMs = 120_000))
    }

    @Test fun aSetFinalBurnNeoCouldNotRunIsExplainedHoweverTheSessionEnded() {
        // Issue 1372: Start on its error screen, or the sheet's Quit, after any time on it.
        val missing = ArcadeSetProblem(ArcadeProblemKind.MISSING, listOf("fighter.zip"))
        val end = SessionEnd(LaunchOutcome.NOT_STARTED, "log", missing)
        assertEquals(end, sessionEnd(started = true, quit = false, elapsedMs = 120_000, arcade = missing) { "log" })
        assertEquals(end, sessionEnd(started = true, quit = true, elapsedMs = 1_000, arcade = missing) { "log" })
    }

    @Test fun anyOtherSessionIsExplainedAsBeforeAndTheLogReadOnlyThen() {
        assertEquals(SessionEnd(LaunchOutcome.STOPPED_EARLY, "tail"), sessionEnd(started = true, quit = false, elapsedMs = 5_000, arcade = null) { "tail" })
        assertNull(sessionEnd(started = true, quit = true, elapsedMs = 5_000, arcade = null) { error("the log is not read") })
    }

    @Test fun theMissingBiosIsTheFirstRequiredOneWithNoneOfItsFiles() {
        val system = Files.createTempDirectory("system").toFile()
        // PlayStation: any one of the listed dumps makes it ready.
        assertEquals("scph5500.bin", missingBios(Console.PS, system)!!.files.first())
        File(system, "scph1001.bin").writeText("bios")
        assertNull(missingBios(Console.PS, system))
        // Game Boy Advance: its BIOS is optional, so nothing is missing.
        assertNull(missingBios(Console.GBA, system))
        // A console with no catalog entry.
        assertNull(missingBios(Console.FC, system))
        // Intellivision needs two files: the first missing one is named.
        File(system, "exec.bin").writeText("x")
        assertEquals("grom.bin", missingBios(Console.INTV, system)!!.files.first())
    }

    @Test fun thePs2NeedsAnyFileInItsBiosFolder() {
        // Issue 1414: pcsx2 boots whichever file in pcsx2/bios is a BIOS, under any name.
        val system = Files.createTempDirectory("system").toFile()
        assertEquals("pcsx2/bios", missingBios(Console.PS2, system)!!.folder)
        val folder = File(system, "pcsx2/bios").apply { mkdirs() }
        assertEquals("pcsx2/bios", missingBios(Console.PS2, system)!!.folder)
        // A hidden file or a folder is not a BIOS.
        File(folder, ".nomedia").writeText("")
        File(folder, "sub").mkdirs()
        assertEquals("pcsx2/bios", missingBios(Console.PS2, system)!!.folder)
        // Nor is a file pcsx2 would not take for one: it has no ROM directory.
        File(folder, "notes.txt").writeText("bios")
        assertEquals("pcsx2/bios", missingBios(Console.PS2, system)!!.folder)
        val stub = ByteArray(64).also { "RESET".toByteArray().copyInto(it, 32) }
        File(folder, "my-console.bin").writeBytes(stub)
        assertNull(missingBios(Console.PS2, system))
        // A file of that name straight in the system folder does not count.
        val other = Files.createTempDirectory("system").toFile()
        File(other, "my-console.bin").writeBytes(stub)
        assertEquals("pcsx2/bios", missingBios(Console.PS2, other)!!.folder)
    }

    @Test fun theLogTailIsTheLastLinesOrNothing() {
        val dir = Files.createTempDirectory("log").toFile()
        assertEquals("", logTail(File(dir, "none.log")))
        val log = File(dir, "retroarch.log").apply { writeText((1..50).joinToString("\n") { "line $it" }) }
        val tail = logTail(log, 3)
        assertEquals("line 48\nline 49\nline 50", tail)
    }
}
