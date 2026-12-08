package com.openemux.mobile.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * libretro's cheat database (issue 1261, the desktop's `test_cheat_database.py`): names, matching, reading and the
 * download. Never touches the network: the database is a small zip built here, and the download reads it through a
 * fake fetch.
 */
class CheatDatabaseTest {
    private lateinit var root: File
    private lateinit var file: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("cheat-db").toFile()
        file = File(root, "internal/cheats.zip")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // ----- names -------------------------------------------------------------------------------------------------
    @Test
    fun aDeviceSuffixIsSplitOff() {
        assertEquals("Contra III (USA)" to "Game Genie", CheatDbNames.splitDevice("Contra III (USA) (Game Genie)"))
        assertEquals("Contra III (USA)" to "Game Genie", CheatDbNames.splitDevice("Contra III (USA) (GameGenie)"))
        assertEquals("Bloody Roar (USA)" to "Xploder", CheatDbNames.splitDevice("Bloody Roar (USA) (Xploder)"))
    }

    @Test
    fun otherTagsArePartOfTheName() {
        assertEquals("Contra III (USA)" to null, CheatDbNames.splitDevice("Contra III (USA)"))
        assertEquals("Super Mario World" to null, CheatDbNames.splitDevice("Super Mario World"))
    }

    @Test
    fun aTitleIsCleanedLikeTheDesktops() {
        assertEquals("the legend of zelda a link to the past", CheatDbNames.cleanTitle("Legend of Zelda, The - A Link to the Past (USA) [!]"))
        assertEquals("the legend of zelda a link to the past", CheatDbNames.cleanTitle("The Legend of Zelda: A Link to the Past"))
        assertEquals("pokemon red", CheatDbNames.cleanTitle("Pokémon_Red"))
        assertEquals("", CheatDbNames.cleanTitle(null))
        assertEquals(setOf("usa", "europe", "rev 1", "!"), CheatDbNames.fileTags("Sonic (USA, Europe) (Rev 1) [!]"))
        assertEquals(emptySet<String>(), CheatDbNames.fileTags(null))
    }

    // ----- matching -------------------------------------------------------------------------------------------------
    private val games = listOf(
        "Super Mario World (Europe)",
        "Super Mario World (Japan)",
        "Super Mario World (USA)",
        "Super Mario World 2 - Yoshi's Island (USA)",
        "Legend of Zelda, The - A Link to the Past (USA)",
    )

    @Test
    fun theIdentifiedNameWins() {
        assertEquals(listOf("Super Mario World (Japan)"), CheatDbNames.matchGames(games, "/r/smw.sfc", "Super Mario World", identifiedName = "super mario world (japan)"))
    }

    @Test
    fun anIdentifiedNameTheDatabaseLacksFallsThrough() {
        assertEquals(listOf("Super Mario World (USA)"), CheatDbNames.matchGames(games, "/r/Super Mario World (USA).sfc", identifiedName = "Nothing (USA)"))
    }

    @Test
    fun theFileNameMatchesExactly() {
        assertEquals(listOf("Super Mario World (Europe)"), CheatDbNames.matchGames(games, "C:\\r\\Super Mario World (Europe).sfc"))
    }

    @Test
    fun theCleanedTitleMatchesEveryRegionClosestFirst() {
        val found = CheatDbNames.matchGames(games, "/r/Super Mario World (Japan) [!].sfc")
        assertEquals("Super Mario World (Japan)", found[0])
        assertEquals(3, found.size)
    }

    @Test
    fun withoutARegionThePriorityDecides() {
        val found = CheatDbNames.matchGames(games, "/r/smw.sfc", "Super Mario World", regionPriority = listOf("Europe", "USA"))
        assertEquals(listOf("Super Mario World (Europe)", "Super Mario World (USA)"), found.take(2))
    }

    @Test
    fun aRenamedFileMatchesByTitleAndTheArticleMoves() {
        assertEquals(listOf("Legend of Zelda, The - A Link to the Past (USA)"), CheatDbNames.matchGames(games, "/r/zelda3.sfc", "The Legend of Zelda: A Link to the Past"))
    }

    @Test
    fun shortPspRegionTagsFollowThePriority() {
        val psp = listOf("Undead Knights [EU] [ULES-01390]", "Undead Knights [US] [ULUS-10453]")
        assertEquals("Undead Knights [US] [ULUS-10453]", CheatDbNames.matchGames(psp, "/r/uk.iso", "Undead Knights", regionPriority = listOf("USA", "Europe"))[0])
    }

    @Test
    fun nothingToGoOnIsNoMatch() {
        assertEquals(emptyList<String>(), CheatDbNames.matchGames(games, "/r/().sfc", null))
        assertEquals(emptyList<String>(), CheatDbNames.matchGames(games, "/r/tetris.sfc", "Tetris"))
    }

    @Test
    fun theSearchHoldsEveryWord() {
        assertEquals(listOf("Super Mario World 2 - Yoshi's Island (USA)"), CheatDbNames.searchGames(games, "world yoshi"))
        assertEquals(5, CheatDbNames.searchGames(games, "").size)
        assertEquals(games.sortedBy { it.lowercase() }.take(2), CheatDbNames.searchGames(games, "", limit = 2))
        assertEquals(emptyList<String>(), CheatDbNames.searchGames(games, "", limit = -1))
    }

    // ----- parsing ----------------------------------------------------------------------------------------------------
    @Test
    fun entriesKeepTheirOrderCodesAndFit() {
        val entries = CheatDbNames.parseEntries(SMW_RAW)
        assertEquals(listOf("Infinite Lives", "Infinite Coins"), entries.map { it.name })
        assertEquals(DbEntry("Infinite Lives", "7E0DBE63", heading = false, fits = true), entries[0])
    }

    @Test
    fun headingsAndMemorySearchEntries() {
        val text = listOf(
            "# a comment",
            "junk line",
            "cheats = \"5\"",
            "cheat0_desc = \"Group\"",
            "cheat1_desc = \"Search\"",
            "cheat1_address = \"1234\"",
            "cheat2_desc = \"Handler\"",
            "cheat2_handler = \"1\"",
            "cheat3_code = \"ABCD\" # trailing comment",
            "cheat4_desc = Unquoted # comment",
            "cheat4_code = \"${"X".repeat(1001)}\"",
            "cheat9_desc = \"Past the count\"",
            "cheat9_code = \"1\"",
        ).joinToString("\n")
        val entries = CheatDbNames.parseEntries(text)
        assertEquals(DbEntry("Group", "", heading = true, fits = false), entries[0])
        assertEquals("Cheat 4", entries[1].name)
        assertEquals("ABCD", entries[1].codes)
        assertEquals("Unquoted", entries[2].name)
        assertFalse(entries[2].fits)
        assertEquals(3, entries.size)
    }

    @Test
    fun aBadCountReadsEveryEntry() {
        val entries = CheatDbNames.parseEntries("cheats = many\ncheat0_code = \"1\"\ncheat0_desc = \"\"\ncheat1_desc = \"\"\n")
        assertEquals(listOf("Cheat 1"), entries.map { it.name })
        assertEquals(emptyList<DbEntry>(), CheatDbNames.parseEntries(null))
    }

    // ----- reading ----------------------------------------------------------------------------------------------------
    private fun ready(): CheatDatabase {
        buildZip(file)
        return CheatDatabase(file)
    }

    @Test
    fun aConsoleHasAFolderOrNot() {
        val db = ready()
        assertTrue(db.available())
        assertTrue(db.hasConsole(Console.SFC))
        assertFalse(db.hasConsole(Console.GC))
        assertEquals("Nintendo - Super Nintendo Entertainment System", CheatDatabase.folder(Console.SFC))
    }

    @Test
    fun gamesAreGroupedAcrossDevices() {
        val db = ready()
        assertEquals(
            listOf("Super Mario World (Europe)", "Super Mario World (Japan)", "Super Mario World (USA)", "Super Mario World 2 - Yoshi's Island (USA)"),
            db.games(Console.SFC),
        )
        assertEquals(emptyList<String>(), db.games(Console.GC))
    }

    @Test
    fun rawCodesComeFirstThenDevices() {
        val db = ready()
        assertEquals(
            listOf(DbFile("Super Mario World (USA)", null), DbFile("Super Mario World (USA) (Game Genie)", "Game Genie")),
            db.files(Console.SFC, "Super Mario World (USA)"),
        )
        assertEquals(emptyList<DbFile>(), db.files(Console.SFC, "Nothing"))
    }

    @Test
    fun matchAndSearchUseTheConsolesGames() {
        val db = ready()
        assertEquals(listOf("Super Mario World (USA)"), db.match(Console.SFC, "Super Mario World (USA).sfc"))
        // No region in the name: the default priority puts USA first.
        assertEquals("Super Mario World (USA)", db.match(Console.SFC, "smw.sfc", "Super Mario World")[0])
        assertEquals(listOf("Undead Knights [EU] [ULES-01390]", "Undead Knights [US] [ULUS-10453]"), db.search(Console.PSP, "undead"))
    }

    @Test
    fun aFileIsReadInPlace() {
        val db = ready()
        assertEquals("EDA5-0F6F+61A5-040F", db.read(Console.SFC, "Super Mario World (USA) (Game Genie)")[0].codes)
        assertFalse(File(file.parentFile, "Nintendo - Super Nintendo Entertainment System").exists())
    }

    @Test(expected = CheatDatabaseException::class)
    fun aMissingMemberIsAnError() {
        ready().read(Console.SFC, "Nothing")
    }

    @Test
    fun aMemberTooBigIsAnError() {
        file.parentFile!!.mkdirs()
        // The size check is against the entry's declared size; a member past the cap is refused before reading it.
        val big = ByteArray((CheatDatabase.MAX_MEMBER_BYTES + 1).toInt())
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("$SNES/Huge (USA).cht"))
            zip.write(big)
            zip.closeEntry()
        }
        try {
            CheatDatabase(file).read(Console.SFC, "Huge (USA)")
            fail("read a member past the cap")
        } catch (e: CheatDatabaseException) {
            assertTrue(e.message!!, "too big" in e.message!!)
        }
    }

    @Test
    fun aDamagedCopyIsAnErrorNotACrash() {
        file.parentFile!!.mkdirs()
        file.writeBytes("not a zip".toByteArray())
        val logged = mutableListOf<String>()
        val db = CheatDatabase(file, log = { logged += it })
        assertEquals(emptyList<String>(), db.games(Console.SFC))
        assertTrue(logged.single().startsWith("cheat database unreadable"))
        try {
            db.read(Console.SFC, "Super Mario World (USA)")
            fail("read a damaged copy")
        } catch (_: CheatDatabaseException) {
        }
    }

    @Test
    fun theIndexIsReadOncePerCopy() {
        val db = ready()
        db.games(Console.SFC)
        // Same stamp: the index kept is used, whatever the file holds now.
        val stamp = file.lastModified()
        val length = file.length()
        buildZip(file, mapOf("$SNES/Only (USA).cht" to SMW_RAW, "$SNES/Padding (USA).cht" to "x".repeat(4000)))
        file.setLastModified(stamp)
        if (file.length() == length) {
            assertEquals(4, db.games(Console.SFC).size)
        }
        file.setLastModified(stamp - 10_000)
        assertTrue("Only (USA)" in db.games(Console.SFC))
    }

    @Test
    fun noCopyHasNoAgeAndIsNotStale() {
        val db = CheatDatabase(file)
        assertFalse(db.available())
        assertNull(db.ageDays())
        assertFalse(db.stale())
        assertEquals(emptyList<String>(), db.games(Console.SFC))
        assertFalse(db.hasConsole(Console.SFC))
    }

    @Test
    fun aCopyIsStalePastThirtyDays() {
        buildZip(file)
        val now = file.lastModified()
        assertFalse(CheatDatabase(file, clock = { now + 29 * DAY }).stale())
        assertTrue(CheatDatabase(file, clock = { now + 31 * DAY }).stale())
        assertEquals(0.0, CheatDatabase(file, clock = { now - DAY }).ageDays()!!, 0.0)
    }

    // ----- download ---------------------------------------------------------------------------------------------------
    private class FakeFetch(
        val body: ByteArray? = null,
        val stamp: Long? = null,
        val error: IOException? = null,
        val cancel: Boolean = false,
        val headStamp: Long? = null,
        val headError: IOException? = null,
    ) : CheatFetch {
        var progress = mutableListOf<Pair<Long, Long>>()

        override suspend fun get(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit): Long? {
            if (cancel) {
                out.write(ByteArray(10))
                throw CancellationException("cancelled")
            }
            error?.let { out.write(ByteArray(10)); throw it }
            out.write(body!!)
            onProgress(body.size.toLong(), body.size.toLong())
            progress += body.size.toLong() to body.size.toLong()
            return stamp
        }

        override suspend fun lastModified(url: String): Long? {
            headError?.let { throw it }
            return headStamp
        }
    }

    private fun zipBytes(files: Map<String, String> = DEFAULT_FILES): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> files.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() } }
        return out.toByteArray()
    }

    private val part get() = File(file.path + ".part")

    @Test
    fun theDownloadLandsWholeDatedLikeTheServer() = runBlocking {
        val stamp = 1_796_724_404_000L
        val fetch = FakeFetch(zipBytes(), stamp)
        val db = CheatDatabase(file, fetch = fetch)
        db.download()
        assertTrue(db.available())
        assertEquals(stamp, file.lastModified())
        assertFalse(part.exists())
        assertEquals(1, fetch.progress.size)
        assertTrue(db.hasConsole(Console.SFC))
    }

    @Test
    fun aServerThatDoesNotDateItsFile() = runBlocking {
        val db = CheatDatabase(file, fetch = FakeFetch(zipBytes(), null))
        db.download()
        assertTrue(db.available())
    }

    @Test
    fun aFailedDownloadKeepsTheOldCopy() = runBlocking {
        buildZip(file)
        val before = file.readBytes()
        val db = CheatDatabase(file, fetch = FakeFetch(error = IOException("offline")))
        try {
            db.download()
            fail("downloaded while offline")
        } catch (e: CheatDatabaseException) {
            assertEquals("offline", e.message)
        }
        assertTrue(before.contentEquals(file.readBytes()))
        assertFalse(part.exists())
    }

    @Test
    fun aDownloadThatIsNoZipIsRefused() = runBlocking {
        try {
            CheatDatabase(file, fetch = FakeFetch("not a zip".toByteArray())).download()
            fail("kept a download that is no zip")
        } catch (_: CheatDatabaseException) {
        }
        assertFalse(file.exists())
        assertFalse(part.exists())
    }

    @Test
    fun aZipWithoutCheatFilesIsRefused() = runBlocking {
        try {
            CheatDatabase(file, fetch = FakeFetch(zipBytes(mapOf("README.md" to "hi")))).download()
            fail("kept a zip with no cheat file")
        } catch (e: CheatDatabaseException) {
            assertEquals("the download holds no cheat files", e.message)
        }
        assertFalse(file.exists())
        assertFalse(part.exists())
    }

    @Test
    fun aDownloadPastTheCapStops() = runBlocking {
        val endless = object : CheatFetch {
            override suspend fun get(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit): Long? {
                val chunk = ByteArray(CheatDatabase.CHUNK_BYTES)
                var written = 0L
                while (written <= 4L * CheatDatabase.CHUNK_BYTES) { out.write(chunk, 0, chunk.size); written += chunk.size }
                return null
            }

            override suspend fun lastModified(url: String): Long? = null
        }
        try {
            CheatDatabase(file, fetch = endless, maxDownloadBytes = 3L * CheatDatabase.CHUNK_BYTES).download()
            fail("downloaded past the cap")
        } catch (e: CheatDatabaseException) {
            assertTrue(e.message!!, "too big" in e.message!!)
        }
        assertFalse(part.exists())
    }

    @Test
    fun aCancelledDownloadLeavesNothing() = runBlocking {
        try {
            CheatDatabase(file, fetch = FakeFetch(cancel = true)).download()
            fail("not cancelled")
        } catch (_: CancellationException) {
        }
        assertFalse(file.exists())
        assertFalse(part.exists())
    }

    @Test
    fun aNewDownloadIsReadAfresh() = runBlocking {
        buildZip(file, mapOf("$SNES/Only (USA).cht" to SMW_RAW))
        val db = CheatDatabase(file, fetch = FakeFetch(zipBytes(), 1_000_000_000_000L))
        assertEquals(listOf("Only (USA)"), db.games(Console.SFC))
        db.download()
        assertEquals(4, db.games(Console.SFC).size)
    }

    @Test
    fun newerComparesTheServersDate() = runBlocking {
        buildZip(file)
        val mtime = file.lastModified()
        assertTrue(CheatDatabase(file, fetch = FakeFetch(headStamp = mtime + 5000)).newerAvailable())
        assertFalse(CheatDatabase(file, fetch = FakeFetch(headStamp = mtime + 500)).newerAvailable())
        assertFalse(CheatDatabase(file, fetch = FakeFetch(headStamp = null)).newerAvailable())
    }

    @Test
    fun newerWithoutACopyAndOffline() = runBlocking {
        assertTrue(CheatDatabase(file, fetch = FakeFetch(headError = IOException("offline"))).newerAvailable())
        buildZip(file)
        try {
            CheatDatabase(file, fetch = FakeFetch(headError = IOException("offline"))).newerAvailable()
            fail("checked while offline")
        } catch (e: CheatDatabaseException) {
            assertEquals("offline", e.message)
        }
    }

    @Test
    fun theUrlIsTheBuildbotsCheatsZip() {
        assertEquals("https://buildbot.libretro.com/assets/frontend/cheats.zip", CheatDatabase.DEFAULT_URL)
        assertEquals(40, CheatDatabase.APPROX_SIZE_MB)
    }

    companion object {
        const val SNES = "Nintendo - Super Nintendo Entertainment System"
        const val PSP = "Sony - PlayStation Portable"
        const val DAY = 86_400_000L

        val SMW_RAW = """
            cheats = 2

            cheat0_desc = "Infinite Lives"
            cheat0_code = "7E0DBE63"
            cheat0_enable = false

            cheat1_desc = "Infinite Coins"
            cheat1_code = "7E0DBF63"
            cheat1_enable = false
        """.trimIndent() + "\n"

        const val SMW_GENIE = "cheats = 1\ncheat0_desc = \"Mario On Ice\"\ncheat0_code = \"EDA5-0F6F+61A5-040F\"\n"

        val DEFAULT_FILES = mapOf(
            "$SNES/Super Mario World (USA).cht" to SMW_RAW,
            "$SNES/Super Mario World (USA) (Game Genie).cht" to SMW_GENIE,
            "$SNES/Super Mario World (Europe).cht" to SMW_RAW,
            "$SNES/Super Mario World (Japan) (Action Replay).cht" to SMW_RAW,
            "$SNES/Super Mario World 2 - Yoshi's Island (USA).cht" to SMW_RAW,
            "$SNES/README.md" to "not a cheat file",
            "$PSP/Undead Knights [EU] [ULES-01390].cht" to SMW_RAW,
            "$PSP/Undead Knights [US] [ULUS-10453].cht" to SMW_RAW,
            "stray.cht" to SMW_RAW,
            "a/b/nested.cht" to SMW_RAW,
        )

        fun buildZip(file: File, files: Map<String, String> = DEFAULT_FILES) {
            file.parentFile!!.mkdirs()
            ZipOutputStream(file.outputStream()).use { zip ->
                files.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
            }
        }
    }
}
