package com.openemux.mobile.data

import com.openemux.mobile.data.Setup.UpdateCheck
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** "Update emulators" (issue 1361): checked without downloading, replaced only on request, never left half done. */
class SetupUpdatesTest {
    private lateinit var root: File
    private lateinit var paths: Paths
    private lateinit var bot: FakeBuildbot

    private val core = Console.FC.cores.first { it.source == CoreSource.BUILDBOT }
    private val other = Console.SFC.cores.first { it.source == CoreSource.BUILDBOT }
    private val oldCore = "old core".toByteArray()
    private val newCore = "the core the buildbot rebuilt".toByteArray()

    @Before
    fun setUp() {
        root = Files.createTempDirectory("setup-updates").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
        bot = FakeBuildbot()
    }

    @After
    fun tearDown() {
        bot.close()
        root.deleteRecursively()
    }

    private fun setup(abis: List<String> = listOf("x86_64")) = Setup(paths, abis, base = bot.base)

    private fun install(def: CoreDef, data: ByteArray) = File(paths.cores, def.fileName).apply { parentFile!!.mkdirs(); writeBytes(data) }

    private fun mark(id: String) = File(paths.internal, "setup/$id.ok").apply { parentFile!!.mkdirs(); writeText("") }

    /** The buildbot with [core] rebuilt as [newCore] and [other] as it is on the device. */
    private fun serveCores(otherData: ByteArray) {
        bot.files["/nightly/android/latest/x86_64/.index-extended"] = """
            2026-12-11 ${FakeBuildbot.crc(newCore).toString(16)} ${core.fileName}.zip
            2026-12-11 ${FakeBuildbot.crc(otherData).toString(16)} ${other.fileName}.zip
        """.trimIndent().toByteArray()
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to newCore))
        bot.files["/nightly/android/latest/x86_64/${other.fileName}.zip"] = FakeBuildbot.zip(mapOf(other.fileName to otherData))
    }

    @Test
    fun theCheckFindsTheRebuiltCoreAndTheChangedPackWithoutDownloadingThem() = runBlocking {
        val current = "current".toByteArray()
        install(core, oldCore)
        install(other, current)
        // A core the index no longer lists is left alone.
        install(Console.entries.flatMap { it.cores }.first { it.source == CoreSource.BUILDBOT && it.id != core.id && it.id != other.id }, "gone".toByteArray())
        serveCores(current)
        mark("system-PPSSPP")
        File(paths.system, "PPSSPP").mkdirs()
        File(paths.system, "PPSSPP/compat.ini").writeText("1.20")
        bot.files["/assets/system/PPSSPP.zip"] = FakeBuildbot.zip(mapOf("PPSSPP/compat.ini" to "2.0".toByteArray()))
        // Dolphin's pack was never installed by the app: not looked at.
        bot.files["/assets/system/Dolphin.zip"] = FakeBuildbot.zip(mapOf("dolphin-emu/a" to "x".toByteArray()))

        val result = setup().checkUpdates() as UpdateCheck.Ready
        assertEquals(listOf(Setup.Step.CORES to core.name, Setup.Step.SYSTEM to "PPSSPP"), result.items.map { it.step to it.name })
        assertEquals(bot.files.getValue("/nightly/android/latest/x86_64/${core.fileName}.zip").size.toLong(), result.items[0].bytes)
        assertEquals(bot.files.getValue("/assets/system/PPSSPP.zip").size.toLong(), result.items[1].bytes)
        assertEquals(result.items.sumOf { it.bytes }, result.bytes)
        assertEquals(0, result.unchecked)
        assertEquals(0, bot.downloads())
        assertTrue(bot.requests.none { "Dolphin" in it })
    }

    @Test
    fun everythingCurrentDownloadsNothing() = runBlocking {
        install(core, newCore)
        serveCores("x".toByteArray())
        mark("info")
        File(paths.info, "fceumm_libretro.info").apply { parentFile!!.mkdirs(); writeText("v2") }
        bot.files["/assets/frontend/info.zip"] = FakeBuildbot.zip(mapOf("fceumm_libretro.info" to "v2".toByteArray(), "docs/readme" to "skip".toByteArray()))
        val s = setup()
        assertEquals(UpdateCheck.Ready(emptyList()), s.checkUpdates())
        assertEquals(UpdateCheck.Ready(emptyList()), s.updates.value)
        assertEquals(0, bot.downloads())
    }

    @Test
    fun anArchiveTheServerWillNotRangeIsCountedUnchecked() = runBlocking {
        mark("info")
        bot.files["/assets/frontend/info.zip"] = FakeBuildbot.zip(mapOf("a.info" to "v".toByteArray()))
        bot.ignoreRanges = true
        assertEquals(UpdateCheck.Ready(emptyList(), unchecked = 1), setup().checkUpdates())
        assertTrue(bot.requests.none { it.startsWith("GET /nightly") })
    }

    @Test
    fun aCheckThatCannotReachTheServerFailsWithWords() = runBlocking {
        install(core, oldCore)
        val failed = setup().checkUpdates() as UpdateCheck.Failed
        assertEquals(R.string.data_setup_http, failed.reason)
        assertEquals("404", failed.detail)
        assertNull(failed.name)
        assertTrue(failed.left.isEmpty())
    }

    @Test
    fun anUnsupportedDeviceHasNothingToUpdate() = runBlocking {
        assertEquals(UpdateCheck.Ready(emptyList()), setup(listOf("armeabi")).checkUpdates())
        assertFalse(setup(listOf("armeabi")).anyCoreInstalled())
        assertTrue(bot.requests.isEmpty())
    }

    @Test
    fun theUpdateReplacesWhatChangedAndSaysHowMany() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        mark("system-PPSSPP")
        File(paths.system, "PPSSPP").mkdirs()
        File(paths.system, "PPSSPP/compat.ini").writeText("1.20")
        File(paths.system, "my-bios.bin").writeText("the player's own")
        bot.files["/assets/system/PPSSPP.zip"] = FakeBuildbot.zip(mapOf("PPSSPP/compat.ini" to "2.0".toByteArray()))
        val s = setup()
        val found = s.checkUpdates() as UpdateCheck.Ready
        s.update(found.items)
        assertArrayEquals(newCore, File(paths.cores, core.fileName).readBytes())
        assertEquals("2.0", File(paths.system, "PPSSPP/compat.ini").readText())
        assertEquals("the player's own", File(paths.system, "my-bios.bin").readText())
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 2), s.updates.value)
        assertEquals(2, bot.downloads())
        // And now it is current.
        assertEquals(UpdateCheck.Ready(emptyList()), s.checkUpdates())
        assertTrue(paths.internal.walk().none { it.name.endsWith(".zip") })
    }

    /** The buildbot of issue 1370: its index lists [indexCrc] for [core], but the zip holds [newCore]. */
    private fun serveWrongIndex(indexCrc: String = "0494dfd7") {
        bot.files["/nightly/android/latest/x86_64/.index-extended"] = "2026-12-11 $indexCrc ${core.fileName}.zip".toByteArray()
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to newCore))
    }

    @Test
    fun aCoreUpdatedAgainstAWrongIndexEntryIsNotOfferedAgain() = runBlocking {
        install(core, oldCore)
        serveWrongIndex()
        val s = setup()
        s.update((s.checkUpdates() as UpdateCheck.Ready).items)
        assertArrayEquals(newCore, File(paths.cores, core.fileName).readBytes())
        assertEquals(UpdateCheck.Ready(emptyList()), s.checkUpdates())
        // The app opened again: a new Setup reads the record from the device.
        assertEquals(UpdateCheck.Ready(emptyList()), setup().checkUpdates())
        assertEquals(1, bot.downloads())
        // Only the date moved: still the same entry.
        bot.files["/nightly/android/latest/x86_64/.index-extended"] = "2026-12-12 0494dfd7 ${core.fileName}.zip".toByteArray()
        assertEquals(UpdateCheck.Ready(emptyList()), setup().checkUpdates())
    }

    @Test
    fun aRecordThatCannotBeWrittenDoesNotFailTheUpdate() = runBlocking {
        install(core, oldCore)
        serveWrongIndex()
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        // A directory where the record goes: writing it throws.
        File(paths.internal, "setup/core-${core.fileName}.index").mkdirs()
        s.update(found)
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 1), s.updates.value)
        assertArrayEquals(newCore, File(paths.cores, core.fileName).readBytes())
    }

    @Test
    fun aNewIndexEntryIsOfferedAgain() = runBlocking {
        install(core, oldCore)
        serveWrongIndex()
        val s = setup()
        s.update((s.checkUpdates() as UpdateCheck.Ready).items)
        serveWrongIndex("1234abcd")
        val found = s.checkUpdates() as UpdateCheck.Ready
        assertEquals(listOf(core.name), found.items.map { it.name })
    }

    @Test
    fun afterAnAppUpdateACoreUpdatedAgainstTheCurrentEntryRaisesNoPrompt() = runBlocking {
        install(core, oldCore)
        serveWrongIndex()
        val s = setup()
        s.checkAfterAppUpdate(7)
        assertTrue(s.prompt.value)
        s.update((s.updates.value as UpdateCheck.Ready).items)
        val reopened = setup()
        reopened.checkAfterAppUpdate(8)
        assertFalse(reopened.prompt.value)
    }

    @Test
    fun aFailedDownloadKeepsTheOldCoreAndWhatIsLeft() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        bot.failing += "/nightly/android/latest/x86_64/${core.fileName}.zip"
        s.update(found)
        val failed = s.updates.value as UpdateCheck.Failed
        assertEquals(R.string.data_setup_http, failed.reason)
        assertEquals(core.name, failed.name)
        assertEquals(found, failed.left)
        assertArrayEquals(oldCore, File(paths.cores, core.fileName).readBytes())
        // Try again with what was left.
        bot.failing.clear()
        s.update(failed.left)
        assertArrayEquals(newCore, File(paths.cores, core.fileName).readBytes())
    }

    @Test
    fun aCancelledUpdateKeepsTheOldCore() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        // A big core, sent slowly, so the cancel lands mid-download.
        val big = ByteArray(4 * 1024 * 1024) { (it * 31).toByte() }
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to big))
        bot.slowChunk = 8 * 1024
        val started = CountDownLatch(1)
        bot.beforeBody = { started.countDown() }
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        val job = async(Dispatchers.IO) { s.update(found) }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        job.cancel()
        withTimeout(10_000) { runCatching { job.await() } }
        assertArrayEquals(oldCore, File(paths.cores, core.fileName).readBytes())
        assertEquals(UpdateCheck.Ready(found), s.updates.value)
        assertTrue(paths.internal.walk().none { it.name.endsWith(".zip") })
        assertTrue(paths.cores.walk().none { it.name.endsWith(".part") })
    }

    @Test
    fun anEmptyUpdateOrOneAlreadyRunningDoesNothing() = runBlocking {
        val s = setup()
        s.update(emptyList())
        assertEquals(UpdateCheck.Idle, s.updates.value)
    }

    @Test
    fun afterAnAppUpdateTheCheckRunsOncePerVersionAndRaisesThePrompt() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val s = setup()
        s.checkAfterAppUpdate(7)
        assertTrue(s.prompt.value)
        val asked = bot.requests.size
        s.checkAfterAppUpdate(7)
        assertEquals(asked, bot.requests.size)
        s.dismissPrompt()
        assertFalse(s.prompt.value)
        // An update completed clears it as well.
        s.checkAfterAppUpdate(8)
        assertTrue(s.prompt.value)
        s.update((s.updates.value as UpdateCheck.Ready).items)
        assertFalse(s.prompt.value)
        // Nothing newer: no prompt.
        s.checkAfterAppUpdate(9)
        assertFalse(s.prompt.value)
    }

    @Test
    fun afterAnAppUpdateAFailedCheckIsTriedAgainAndAFreshInstallChecksNothing() = runBlocking {
        val fresh = setup()
        fresh.checkAfterAppUpdate(7)
        assertTrue(bot.requests.isEmpty())
        assertEquals("7", File(paths.internal, "setup/updates-checked").readText())

        install(core, oldCore)
        val s = setup()
        s.checkAfterAppUpdate(8)
        assertEquals(UpdateCheck.Idle, s.updates.value)
        assertFalse(s.prompt.value)
        assertEquals("7", File(paths.internal, "setup/updates-checked").readText())
    }

    @Test
    fun theSheetChecksAgainOnlyWhenTheLastAnswerIsStale() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val s = setup()
        assertTrue(s.checkIsStale())
        s.checkUpdates()
        // Something found a moment ago: shown as it is.
        assertFalse(s.checkIsStale())
        bot.files.clear()
        s.checkUpdates()
        assertTrue(s.updates.value is UpdateCheck.Failed)
        assertTrue(s.checkIsStale())
        install(core, newCore)
        serveCores("x".toByteArray())
        s.checkUpdates()
        // Up to date: a new look is cheap.
        assertTrue(s.checkIsStale())
        assertTrue(s.anyCoreInstalled())
    }

    @Test
    fun aCoreWhoseSizeTheServerWillNotGiveIsStillOffered() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        bot.noHead += "/nightly/android/latest/x86_64/${core.fileName}.zip"
        val found = setup().checkUpdates() as UpdateCheck.Ready
        assertEquals(listOf(core.name), found.items.map { it.name })
        assertEquals(-1L, found.items.single().bytes)
        assertEquals(0L, found.bytes)
    }

    @Test
    fun aFailedUpdateIsShownAsItIsWhenTheSheetOpens() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        bot.failing += "/nightly/android/latest/x86_64/${core.fileName}.zip"
        s.update(found)
        assertTrue(s.updates.value is UpdateCheck.Failed)
        assertFalse(s.checkIsStale())
    }

    @Test
    fun theCheckAfterAnAppUpdateWaitsForAnUpdateAlreadyRunning() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val big = ByteArray(512 * 1024) { (it * 7).toByte() }
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to big))
        bot.files["/nightly/android/latest/x86_64/.index-extended"] = "2026-12-11 ${FakeBuildbot.crc(big).toString(16).padStart(8, '0')} ${core.fileName}.zip".toByteArray()
        bot.slowChunk = 32 * 1024
        val started = CountDownLatch(1)
        bot.beforeBody = { started.countDown() }
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        val job = async(Dispatchers.IO) { s.update(found) }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        withTimeout(20_000) { s.checkAfterAppUpdate(5) }
        job.await()
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 1), s.updates.value)
        assertFalse(s.prompt.value)
        assertEquals("5", File(paths.internal, "setup/updates-checked").readText())
    }
}
