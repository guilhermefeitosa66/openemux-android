package com.openemux.mobile.data

import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** The automatic history of a game's battery save (issue 1175). */
class SaveHistoryTest {
    private val root = Files.createTempDirectory("savehistory").toFile()
    private val paths = Paths(File(root, "ext"), File(root, "int"))
    private var clock = 1_700_000_000_000L
    private val history = SaveHistory(paths, limit = 3) { clock.also { clock += 60_000 } }

    private fun save(name: String, text: String, console: Console = Console.SFC) =
        File(paths.saves(console), name).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun rom(name: String, console: Console = Console.SFC): Rom {
        val file = File(paths.roms(console), name).apply { parentFile!!.mkdirs(); writeText("rom") }
        return Rom("${console.id}/$name", console, file, file.nameWithoutExtension)
    }

    private fun texts(copy: SaveCopy) = copy.files.keys.associateWith { File(copy.dir, it).readText() }

    @Test fun noSaveNoCopy() {
        assertNull(history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY))
        assertTrue(history.copies(Console.SFC, "Mario").isEmpty())
    }

    @Test fun aChangedSaveIsKeptOnceAndAnUnchangedOneIsNot() {
        save("Mario.srm", "one")
        val first = history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY, sessionSeconds = 4320)!!
        assertEquals(SaveCopyReason.AFTER_PLAY, first.reason)
        assertEquals(4320L, first.sessionSeconds)
        assertEquals(mapOf("Mario.srm" to "one"), texts(first))
        assertEquals(3L, first.size)
        // A session that changed nothing adds nothing, whatever the reason.
        assertNull(history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY, 60))
        assertNull(history.snapshot(Console.SFC, "Mario", SaveCopyReason.BEFORE_PLAY))
        save("Mario.srm", "two")
        val second = history.snapshot(Console.SFC, "Mario", SaveCopyReason.BEFORE_PLAY)!!
        assertNull(second.sessionSeconds)
        assertEquals(listOf(second.dir, first.dir), history.copies(Console.SFC, "Mario").map { it.dir })
    }

    @Test fun everyFileOfTheSaveIsKeptButNotAnotherGames() {
        save("Mario.srm", "s")
        save("Mario.rtc", "c")
        save("Mario.Bros.srm", "other game")
        save(".Mario.srm.part", "temp")
        val copy = history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        assertEquals(setOf("Mario.srm", "Mario.rtc"), copy.files.keys)
    }

    @Test fun theNewestCopiesAreKept() {
        repeat(5) {
            save("Mario.srm", "v$it")
            history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)
        }
        val left = history.copies(Console.SFC, "Mario")
        assertEquals(listOf("v4", "v3", "v2"), left.map { texts(it).getValue("Mario.srm") })
        assertEquals(3, history.dir(Console.SFC, "Mario").listFiles()!!.size)
    }

    @Test fun restoringTheOldestOfAFullHistoryKeepsIt() {
        repeat(3) {
            save("Mario.srm", "v$it")
            history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)
        }
        val oldest = history.copies(Console.SFC, "Mario").last()
        save("Mario.srm", "now")
        history.restore(Console.SFC, "Mario", oldest)
        assertEquals("v0", File(paths.saves(Console.SFC), "Mario.srm").readText())
        // The copy kept before the restore takes the place of the next-oldest, not of the one being restored.
        assertEquals(listOf("now", "v2", "v0"), history.copies(Console.SFC, "Mario").map { texts(it).getValue("Mario.srm") })
    }

    @Test fun twoCopiesInTheSameMillisecondBothStay() {
        val still = SaveHistory(paths) { 42L }
        save("Mario.srm", "a")
        val a = still.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        save("Mario.srm", "b")
        val b = still.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        assertTrue(b.dir.name.startsWith(a.dir.name) && b.dir.name != a.dir.name)
        assertEquals(listOf(b.dir, a.dir), still.copies(Console.SFC, "Mario").map { it.dir })
        assertEquals(SaveHistory.LIMIT, SaveHistory(paths).limit)
    }

    @Test fun restoringKeepsTheCurrentSaveFirst() {
        save("Mario.srm", "old")
        val old = history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        save("Mario.srm", "new")
        save("Mario.rtc", "clock")
        history.restore(Console.SFC, "Mario", old)
        assertEquals("old", File(paths.saves(Console.SFC), "Mario.srm").readText())
        // A file the copy did not have goes: it is in the copy kept before the restore.
        assertFalse(File(paths.saves(Console.SFC), "Mario.rtc").exists())
        val copies = history.copies(Console.SFC, "Mario")
        assertEquals(SaveCopyReason.BEFORE_RESTORE, copies.first().reason)
        assertEquals(mapOf("Mario.rtc" to "clock", "Mario.srm" to "new"), texts(copies.first()))
        // Restoring that one undoes the restore.
        history.restore(Console.SFC, "Mario", copies.first())
        assertEquals("new", File(paths.saves(Console.SFC), "Mario.srm").readText())
        assertEquals("clock", File(paths.saves(Console.SFC), "Mario.rtc").readText())
    }

    @Test fun aRestoreIntoAFolderThatCannotTakeItFails() {
        save("Mario.srm", "old")
        val old = history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        File(paths.saves(Console.SFC), "Mario.srm").delete()
        // The save's name is taken by a folder: the copy can't be put there.
        File(paths.saves(Console.SFC), "Mario.srm").apply { mkdirs(); File(this, "x").writeText("x") }
        assertThrows(java.io.IOException::class.java) { history.restore(Console.SFC, "Mario", old) }
        assertFalse(File(paths.saves(Console.SFC), ".Mario.srm.restore").exists())
    }

    @Test fun aRenameTakesTheHistoryAlong() {
        save("Mario.srm", "one")
        history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)
        save("Mario.srm", "two")
        history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)
        history.renamed(Console.SFC, "Mario", "Super Mario")
        assertTrue(history.copies(Console.SFC, "Mario").isEmpty())
        val moved = history.copies(Console.SFC, "Super Mario")
        assertEquals(2, moved.size)
        moved.forEach { assertEquals(setOf("Super Mario.srm"), it.files.keys) }
        assertEquals("two", texts(moved.first()).getValue("Super Mario.srm"))
        // A restore after the rename puts the save back under the new name.
        history.restore(Console.SFC, "Super Mario", moved.last())
        assertEquals("one", File(paths.saves(Console.SFC), "Super Mario.srm").readText())
    }

    @Test fun aRenameReplacesALeftoverHistoryAndIgnoresNothingToMove() {
        history.renamed(Console.SFC, "Nothing", "Else")
        assertFalse(history.dir(Console.SFC, "Else").exists())
        save("Mario.srm", "one")
        history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)
        history.renamed(Console.SFC, "Mario", "Mario")
        assertEquals(1, history.copies(Console.SFC, "Mario").size)
        File(history.dir(Console.SFC, "Luigi"), "stale").apply { parentFile!!.mkdirs(); writeText("x") }
        // A copy whose entry can't be read is left as it is.
        File(history.dir(Console.SFC, "Mario"), "broken").mkdirs()
        history.renamed(Console.SFC, "Mario", "Luigi")
        assertFalse(File(history.dir(Console.SFC, "Luigi"), "stale").exists())
        assertEquals(1, history.copies(Console.SFC, "Luigi").size)
    }

    @Test fun unreadableEntriesAreNotCopies() {
        val dir = history.dir(Console.SFC, "Mario")
        File(dir, "garbage").apply { mkdirs(); File(this, "entry.json").writeText("{") }
        File(dir, ".partial.part").mkdirs()
        File(dir, "file").apply { parentFile!!.mkdirs(); writeText("x") }
        File(dir, "unknown").apply { mkdirs(); File(this, "entry.json").writeText("""{"time":1,"reason":"???","files":[]}""") }
        val copies = history.copies(Console.SFC, "Mario")
        assertEquals(1, copies.size)
        // An unknown reason (a newer build's) reads as a session's copy.
        assertEquals(SaveCopyReason.AFTER_PLAY, copies.single().reason)
    }

    @Test fun reasonsReadBackFromTheirIds() {
        SaveCopyReason.entries.forEach { assertEquals(it, SaveCopyReason.of(it.id)) }
        assertNull(SaveCopyReason.of(null))
        assertNull(SaveCopyReason.of("nope"))
    }

    @Test fun aBackupRestoreKeepsEveryGamesSave() {
        save("Mario.srm", "m")
        save("Zelda.srm", "z", Console.GBA)
        history.snapshotAll(listOf(rom("Mario.sfc"), rom("Zelda.gba", Console.GBA), rom("Empty.sfc")), SaveCopyReason.BEFORE_BACKUP)
        assertEquals(SaveCopyReason.BEFORE_BACKUP, history.copies(Console.SFC, "Mario").single().reason)
        assertEquals(SaveCopyReason.BEFORE_BACKUP, history.copies(Console.GBA, "Zelda").single().reason)
        assertTrue(history.copies(Console.SFC, "Empty").isEmpty())
    }

    @Test fun aCopyThatCannotBeWrittenLeavesNothingHalfDone() {
        save("Mario.srm", "m")
        // The history's folder is a file: nothing can go under it.
        File(paths.internal, SaveHistory.FOLDER).apply { parentFile!!.mkdirs(); writeText("not a folder") }
        assertThrows(Exception::class.java) { history.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY) }
        // Kept by snapshotAll, never thrown.
        history.snapshotAll(listOf(rom("Mario.sfc")), SaveCopyReason.BEFORE_BACKUP)
    }

    @Test fun aTakenNameIsSkipped() {
        save("Mario.srm", "m")
        val stamp = java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(clock))
        // A file by the copy's name: the copy goes under the next name.
        File(history.dir(Console.SFC, "Mario"), stamp).apply { parentFile!!.mkdirs(); writeText("x") }
        val copy = SaveHistory(paths) { clock }.snapshot(Console.SFC, "Mario", SaveCopyReason.AFTER_PLAY)!!
        assertEquals("$stamp-1", copy.dir.name)
        assertTrue(history.dir(Console.SFC, "Mario").listFiles()!!.none { it.name.endsWith(".part") })
    }

    // --- what replaces a save keeps it first ---

    private val snes9x = CoreDef("snes9x", "snes9x", R.string.data_core_snes9x)

    @Test fun anImportKeepsTheSaveItReplaces() {
        val mario = rom("Mario.sfc")
        save("Mario.srm", "mine")
        assertEquals(SaveChange.DONE, GameFiles(paths).import(mario, snes9x, ByteArrayInputStream("theirs".toByteArray())))
        val copy = SaveHistory(paths).copies(Console.SFC, "Mario").single()
        assertEquals(SaveCopyReason.BEFORE_IMPORT, copy.reason)
        assertEquals("mine", File(copy.dir, "Mario.srm").readText())
    }

    @Test fun restoringThePreviousSaveKeepsTheOneInUse() {
        val mario = rom("Mario.sfc")
        save("Mario.srm", "mine")
        val files = GameFiles(paths)
        files.import(mario, snes9x, ByteArrayInputStream("theirs".toByteArray()))
        assertEquals(SaveChange.DONE, files.restore(mario))
        val copies = SaveHistory(paths).copies(Console.SFC, "Mario")
        assertEquals(SaveCopyReason.BEFORE_PREVIOUS, copies.first().reason)
        assertEquals("theirs", File(copies.first().dir, "Mario.srm").readText())
    }

    @Test fun aPreviousSaveIsNotRestoredWhenTheHistoryCannotKeepTheCurrentOne() {
        val mario = rom("Mario.sfc")
        save("Mario.srm", "mine")
        val files = GameFiles(paths)
        files.import(mario, snes9x, ByteArrayInputStream("theirs".toByteArray()))
        File(paths.internal, SaveHistory.FOLDER).deleteRecursively()
        File(paths.internal, SaveHistory.FOLDER).writeText("not a folder")
        assertEquals(SaveChange.FAILED, files.restore(mario))
        assertEquals("theirs", File(paths.saves(Console.SFC), "Mario.srm").readText())
    }

    @Test fun aCopyNamesTheDeviceAndAReceivedSaveCanBeKeptAsIs() {
        save("Mario.srm", "mine")
        val before = history.snapshot(Console.SFC, "Mario", SaveCopyReason.BEFORE_RECEIVE, label = "Desk")!!
        assertEquals("Desk", history.copies(Console.SFC, "Mario").single().label)
        assertEquals(before.dir, history.newest(Console.SFC, "Mario")!!.dir)
        // A received save kept for history only: in the copy instead of the one here, which is not touched.
        val received = File(root, "incoming").apply { writeText("theirs") }
        val kept = history.keepWith(Console.SFC, "Mario", SaveCopyReason.RECEIVED_UNUSED, mapOf("Mario.srm" to received), "Desk")!!
        assertEquals(SaveCopyReason.RECEIVED_UNUSED, kept.reason)
        assertEquals(mapOf("Mario.srm" to "theirs"), texts(kept))
        assertEquals("mine", File(paths.saves(Console.SFC), "Mario.srm").readText())
        assertNull(history.newest(Console.DC, "None"))
    }

    @Test fun aDreamcastGameKeepsItsMemoryCardInHistory() {
        save("Sonic.A1.bin", "card", Console.DC)
        save("Sonic.bin.srm", "not its own", Console.DC)
        VmuCards(paths).link("Sonic", "HDR-1.A1.bin")
        save("HDR-1.A1.bin", "linked", Console.DC)
        val copy = history.snapshot(Console.DC, "Sonic", SaveCopyReason.AFTER_PLAY)!!
        assertEquals(setOf("Sonic.A1.bin", "HDR-1.A1.bin"), copy.files.keys)
    }
}
