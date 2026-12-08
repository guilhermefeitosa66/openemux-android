package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The `.cht` format, the editing helpers and the launch's cheat file (issue 1043), the desktop's rules included. */
class CheatsTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("cheats").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** What the desktop app's `format_cht` writes for the same two cheats (issue 1042): byte for byte. */
    private val desktop = "cheats = 2\n\ncheat0_desc = \"Infinite lives\"\ncheat0_code = \"00DC-6F-09\"\ncheat0_enable = true\n\n" +
        "cheat1_desc = \"Start 'with' cape\"\ncheat1_code = \"7E0019-02+7E1490-01\"\ncheat1_enable = false\n"

    @Test
    fun formatWritesWhatTheDesktopWrites() {
        val cheats = listOf(Cheats.make("Infinite lives", "00DC-6F-09"), Cheats.make("Start \"with\" cape", "7E0019-02\n7E1490-01", false))
        assertEquals(desktop, Cheats.formatCht(cheats))
        assertEquals("cheats = 0\n", Cheats.formatCht(emptyList()))
    }

    @Test
    fun aDesktopFileReadsBackTheSame() {
        val parsed = Cheats.parseCht(desktop)
        assertEquals(
            listOf(Cheat("Infinite lives", listOf("00DC-6F-09"), true), Cheat("Start 'with' cape", listOf("7E0019-02", "7E1490-01"), false)),
            parsed.cheats,
        )
        assertEquals(0, parsed.skipped)
        assertEquals(desktop, Cheats.formatCht(parsed.cheats))
    }

    @Test
    fun parseToleratesRetroArchSyntax() {
        val text = """
            # a comment
            cheats = "4"
            cheat0_desc = Unquoted name # trailing comment
            cheat0_code = "AAAA" # after the quotes
            cheat0_enable = 1
            cheat1_desc = "Memory search"
            cheat1_handler = "1"
            cheat1_enable = true
            cheat3_code = "CCCC+DDDD"
            cheat3_enable = "TRUE"
            cheat2_code = "BBBB"
            cheat2_enable = maybe
            not a line
            cheat9_code = "past the count"
        """.trimIndent()
        val parsed = Cheats.parseCht(text)
        assertEquals(
            listOf(
                Cheat("Unquoted name", listOf("AAAA"), true),
                Cheat("Cheat 3", listOf("BBBB"), false),
                Cheat("Cheat 4", listOf("CCCC", "DDDD"), true),
            ),
            parsed.cheats,
        )
        assertEquals(1, parsed.skipped)
    }

    @Test
    fun anUnnamedCheatTakesTheGivenName() {
        assertEquals("チート 2", Cheats.parseCht("cheat1_code = \"X\"") { "チート $it" }.cheats.single().name)
    }

    @Test
    fun replacedLeavesAMovedCheatAlone() {
        val a = Cheat("a", listOf("1"))
        val b = Cheat("b", listOf("2"))
        assertEquals(listOf(b), Cheats.replaced(listOf(a), 0, a, b))
        assertEquals(listOf(a), Cheats.replaced(listOf(a), 0, b, b))
        assertEquals(listOf(a), Cheats.replaced(listOf(a), 3, a, b))
    }

    @Test
    fun withoutACountEveryEntryIsRead() {
        val parsed = Cheats.parseCht("cheats = many\ncheat5_code = \"X\"\n")
        assertEquals(listOf(Cheat("Cheat 6", listOf("X"), false)), parsed.cheats)
        assertEquals(ChtParse(emptyList(), 0), Cheats.parseCht(""))
    }

    @Test
    fun capsBoundWhatAFileBrings() {
        val many = (0 until Cheats.MAX_CHEATS_PER_GAME + 3).joinToString("\n") { "cheat${it}_code = \"C$it\"" }
        val parsed = Cheats.parseCht(many)
        assertEquals(Cheats.MAX_CHEATS_PER_GAME, parsed.cheats.size)
        assertEquals(3, parsed.truncated)
        val long = "x".repeat(1500)
        val cheat = Cheats.make(long, (0 until 300).joinToString("+") { long })
        assertEquals(Cheats.MAX_NAME_LENGTH, cheat.name.length)
        assertEquals(Cheats.MAX_CODES_PER_CHEAT, cheat.codes.size)
        assertEquals(Cheats.MAX_CODE_LENGTH, cheat.codes.first().length)
    }

    @Test
    fun theCapsAreTheDesktopsLongEnoughForTheDatabase() {
        // libretro's cheat database (issue 1261): PSP and DS codes run long.
        assertEquals(1000, Cheats.MAX_CODE_LENGTH)
        assertEquals(256, Cheats.MAX_CODES_PER_CHEAT)
    }

    @Test
    fun fitsSaysWhetherTheCodesSurviveUncut() {
        assertTrue(Cheats.fits("7E0DBE63"))
        assertTrue(Cheats.fits("EDA5-0F6F+61A5-040F\r\n  A   B "))
        assertTrue(Cheats.fits("x".repeat(Cheats.MAX_CODE_LENGTH)))
        assertFalse(Cheats.fits("x".repeat(Cheats.MAX_CODE_LENGTH + 1)))
        assertTrue(Cheats.fits((0 until Cheats.MAX_CODES_PER_CHEAT).joinToString("+") { "C$it" }))
        assertFalse(Cheats.fits((0..Cheats.MAX_CODES_PER_CHEAT).joinToString("+") { "C$it" }))
        assertFalse(Cheats.fits(" + \n "))
        assertFalse(Cheats.fits(null))
    }

    @Test
    fun splitCodesTakesLinesAndPlusSigns() {
        assertEquals(listOf("A B", "C", "D"), Cheats.splitCodes("  A   B \r\nC+ +D\n\n"))
        assertEquals(emptyList<String>(), Cheats.splitCodes(null))
        assertEquals("", Cheats.cleanText(null, 10))
    }

    @Test
    fun cleanDropsCheatsWithNoCode() {
        assertEquals(null, Cheats.clean(Cheat("x", listOf(" ", "+"))))
        assertEquals(listOf(Cheat("y", listOf("1"))), Cheats.cleanAll(listOf(Cheat("x", emptyList()), Cheat(" y ", listOf("1")))))
    }

    @Test
    fun codeFormatsKnowTheConsoles() {
        assertEquals(listOf("Game Genie", "Pro Action Replay", "raw"), Cheats.codeFormats(Console.SFC))
        assertEquals(listOf("GameShark", "Game Buster", "Xploder"), Cheats.codeFormats(Console.PS))
        assertEquals(emptyList<String>(), Cheats.codeFormats(Console.A2600))
    }

    @Test
    fun movedSwapsWithinTheList() {
        val list = listOf(Cheat("a", listOf("1")), Cheat("b", listOf("2")), Cheat("c", listOf("3")))
        assertEquals(listOf("b", "a", "c"), Cheats.moved(list, 1, -1).map { it.name })
        assertEquals(listOf("a", "c", "b"), Cheats.moved(list, 1, 1).map { it.name })
        assertEquals(list, Cheats.moved(list, 0, -1))
        assertEquals(list, Cheats.moved(list, 2, 1))
        assertEquals(list, Cheats.moved(list, 7, 1))
    }

    @Test
    fun appendedStopsAtTheCap() {
        val one = Cheat("a", listOf("1"))
        assertEquals(listOf(one, one) to 0, Cheats.appended(listOf(one), listOf(one)))
        val full = List(Cheats.MAX_CHEATS_PER_GAME - 1) { one }
        val (list, left) = Cheats.appended(full, listOf(one, one, one))
        assertEquals(Cheats.MAX_CHEATS_PER_GAME, list.size)
        assertEquals(2, left)
        assertEquals(1, Cheats.appended(full + one + one, listOf(one)).second)
    }

    @Test
    fun summaryNamesTheRowsValue() {
        assertEquals(Cheats.Summary.NONE, Cheats.summary(0, 0, true))
        assertEquals(Cheats.Summary.NONE_ENABLED, Cheats.summary(2, 0, true))
        assertEquals(Cheats.Summary.OFF_IN_HARDCORE, Cheats.summary(2, 1, true))
        assertEquals(Cheats.Summary.ENABLED, Cheats.summary(2, 1, false))
    }

    @Test
    fun readCappedRefusesALargeFile() {
        assertEquals("abc", String(Cheats.readCapped(ByteArrayInputStream("abc".toByteArray()))))
        assertThrows(IOException::class.java) { Cheats.readCapped(ByteArrayInputStream(ByteArray(20_000)), max = 10_000) }
        assertEquals("cheats = 0", Cheats.decode("﻿cheats = 0".toByteArray()))
    }

    // ----- the launch ----------------------------------------------------------------------------------------------
    private val on = Cheat("Lives", listOf("AAAA"), true)
    private val off = Cheat("Off", listOf("BBBB"), false)

    @Test
    fun aGameWithNothingEnabledLaunchesUnchanged() {
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(emptyList(), false, root, "Mario", listOf("Snes9x")))
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(listOf(off), false, root, "Mario", listOf("Snes9x")))
        assertFalse(File(root, "cheats").exists())
    }

    @Test
    fun hardcoreLeavesTheCheatsOut() {
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(listOf(on), true, root, "Mario", listOf("Snes9x")))
        assertFalse(File(root, "cheats").exists())
    }

    @Test
    fun enabledCheatsAreFiledWhereRetroArchLooks() {
        val keys = Cheats.launchKeys(listOf(on, off), false, root, "Super Mario World", listOf("Snes9x", " Snes9x ", "snes9x", ""))
        val database = File(root, "cheats")
        assertEquals(mapOf(Cheats.DATABASE_KEY to database.absolutePath, Cheats.APPLY_AFTER_LOAD_KEY to "true"), keys)
        // Only the enabled ones, under each library name the core may report.
        assertEquals(Cheats.formatCht(listOf(on)), File(database, "Snes9x/Super Mario World.cht").readText())
        assertTrue(File(database, "snes9x/Super Mario World.cht").isFile)
        assertEquals(setOf("Snes9x", "snes9x"), database.list()!!.toSet())
    }

    @Test
    fun noUsableNameMeansNoCheats() {
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(listOf(on), false, root, "Mario", listOf("", "..", "a/b", "c\\d", ".")))
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(listOf(on), false, root, "../x", listOf("Snes9x")))
        assertFalse(File(root, "cheats").exists())
    }

    @Test
    fun aDirectoryThatCannotBeWrittenMeansNoCheats() {
        val blocked = File(root, "blocked").apply { writeText("a file, not a folder") }
        assertEquals(emptyMap<String, String>(), Cheats.launchKeys(listOf(on), false, blocked, "Mario", listOf("Snes9x")))
    }

    // ----- the store's JSON ----------------------------------------------------------------------------------------
    @Test
    fun jsonRoundTripsAndCleans() {
        val entries = mapOf("SFC/Mario.sfc" to listOf(on, off))
        assertEquals(entries, Cheats.fromJson(Cheats.toJson(entries)))
        val messy = """{"GB/A.gb": [{"name": "x", "codes": ["1", 2]}, "junk", {"codes": []}], "GB/B.gb": "junk", "GB/C.gb": [{"codes": [" "]}],
            |"GB/D.gb": [{"name": "d", "codes": ["9"], "enabled": false}]}""".trimMargin()
        assertEquals(
            mapOf("GB/A.gb" to listOf(Cheat("x", listOf("1"), true)), "GB/D.gb" to listOf(Cheat("d", listOf("9"), false))),
            Cheats.fromJson(messy),
        )
    }
}
