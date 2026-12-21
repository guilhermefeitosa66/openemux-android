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
import org.junit.Assert.assertNotNull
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
    fun atStartACoreUpdatedAgainstTheCurrentEntryRaisesNoPrompt() = runBlocking {
        install(core, oldCore)
        serveWrongIndex()
        val s = setup()
        s.checkAtStart()
        assertTrue(s.prompt.value)
        s.update((s.updates.value as UpdateCheck.Ready).items)
        val reopened = setup()
        reopened.checkAtStart()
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
    fun theCheckRunsAtEveryStartAndRaisesThePromptWithTheCoresId() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        val s = setup()
        s.checkAtStart()
        assertTrue(s.prompt.value)
        assertEquals(listOf(core.id), (s.updates.value as UpdateCheck.Ready).items.map { it.coreId })
        // Every start looks again (issue 1393), not once per app version.
        val asked = bot.requests.size
        s.dismissPrompt()
        assertFalse(s.prompt.value)
        setup().checkAtStart()
        assertTrue(bot.requests.size > asked)
        s.checkAtStart()
        assertTrue(s.prompt.value)
        // An update completed clears it.
        s.update((s.updates.value as UpdateCheck.Ready).items)
        assertFalse(s.prompt.value)
        // Nothing newer: no prompt, current cores are not downloaded again.
        val downloads = bot.downloads()
        s.checkAtStart()
        assertFalse(s.prompt.value)
        assertEquals(downloads, bot.downloads())
    }

    @Test
    fun atStartTheCheckRunsAtMostOnceAWeekAndOffersWhatItFoundInBetween() = runBlocking {
        install(core, oldCore)
        serveCores("x".toByteArray())
        mark("system-PPSSPP")
        File(paths.system, "PPSSPP").mkdirs()
        File(paths.system, "PPSSPP/compat.ini").writeText("1.20")
        bot.files["/assets/system/PPSSPP.zip"] = FakeBuildbot.zip(mapOf("PPSSPP/compat.ini" to "2.0".toByteArray()))
        var now = 1_797_854_400_000L
        val schedule = CheckSchedule(File(root, "online_checks.json")) { now }
        fun weekly() = Setup(paths, listOf("x86_64"), base = bot.base, schedule = schedule)
        weekly().checkAtStart()
        val asked = bot.requests.size
        // A restart within the week: nothing asked, the same offer raised from the record.
        val restarted = weekly()
        restarted.checkAtStart()
        assertEquals(asked, bot.requests.size)
        assertTrue(restarted.prompt.value)
        val kept = (restarted.updates.value as UpdateCheck.Ready).items
        assertEquals(listOf(Setup.Step.CORES to core.name, Setup.Step.SYSTEM to "PPSSPP"), kept.map { it.step to it.name })
        assertEquals(listOf(core.id, null), kept.map { it.coreId })
        // Updating the core from the record leaves only the pack on offer, also for the next restart.
        restarted.update(kept.take(1))
        assertArrayEquals(newCore, File(paths.cores, core.fileName).readBytes())
        val again = weekly()
        again.checkAtStart()
        assertEquals(listOf(Setup.Step.SYSTEM), (again.updates.value as UpdateCheck.Ready).items.map { it.step })
        // A week later the buildbot is asked again.
        now += CheckSchedule.INTERVAL_MS
        weekly().checkAtStart()
        assertTrue(bot.requests.size > asked)
    }

    @Test
    fun aKeptOfferThatNoLongerAppliesIsDropped() = runBlocking {
        install(core, oldCore)
        val schedule = CheckSchedule(File(root, "online_checks.json"))
        schedule.record(CheckSchedule.CORE_INDEX, result = org.json.JSONArray()
            // The core is now the build the index listed; an unknown core; an archive never installed; junk.
            .put(org.json.JSONObject().put("core", core.id).put("remote", FakeBuildbot.crc(oldCore)))
            .put(org.json.JSONObject().put("core", "nope").put("step", "CORES"))
            .put(org.json.JSONObject().put("core", core.id))
            .put(org.json.JSONObject().put("step", "INFO").put("name", org.json.JSONObject.NULL))
            .put(org.json.JSONObject().put("step", "SYSTEM").put("name", "Dolphin"))
            .put(org.json.JSONObject().put("step", "SYSTEM").put("name", "Nothing"))
            .put("not an object")
            .toString())
        val s = Setup(paths, listOf("x86_64"), base = bot.base, schedule = schedule)
        s.checkAtStart()
        assertFalse(s.prompt.value)
        assertEquals(UpdateCheck.Idle, s.updates.value)
        // Unreadable, or no record at all: nothing offered, nothing asked.
        schedule.keep(CheckSchedule.CORE_INDEX, "not json")
        s.checkAtStart()
        schedule.keep(CheckSchedule.CORE_INDEX, null)
        s.checkAtStart()
        assertEquals(UpdateCheck.Idle, s.updates.value)
        assertTrue(bot.requests.isEmpty())
    }

    @Test
    fun theBuildbotsRetryAfterHoldsTheSheetsCheckToo() = runBlocking {
        install(core, oldCore)
        bot.rateLimited["/nightly/android/latest/x86_64/.index-extended"] = "3600"
        val schedule = CheckSchedule(File(root, "online_checks.json"))
        val s = Setup(paths, listOf("x86_64"), base = bot.base, schedule = schedule)
        assertTrue(s.checkUpdates() is UpdateCheck.Failed)
        val asked = bot.requests.size
        assertTrue(s.checkUpdates() is UpdateCheck.Failed)
        assertEquals(asked, bot.requests.size)
        assertFalse(schedule.due(CheckSchedule.CORE_INDEX))
    }

    @Test
    fun aWaitAskedOnACoresSizeFailsTheCheckAndHoldsIt() = runBlocking {
        install(core, oldCore)
        bot.files["/nightly/android/latest/x86_64/.index-extended"] =
            "2026-01-01 ${crcHex(FakeBuildbot.crc(newCore))} ${core.fileName}.zip\n".toByteArray()
        bot.rateLimited["/nightly/android/latest/x86_64/${core.fileName}.zip"] = "3600"
        val schedule = CheckSchedule(File(root, "online_checks.json"))
        val s = Setup(paths, listOf("x86_64"), base = bot.base, schedule = schedule)
        val first = s.checkUpdates() as UpdateCheck.Failed
        assertEquals(R.string.data_setup_http, first.reason)
        assertEquals("429", first.detail)
        assertNotNull(schedule.blockedUntil(CheckSchedule.CORE_INDEX))
        // Refused before asking, in the same words, and no run is counted.
        val ran = schedule.lastRun(CheckSchedule.CORE_INDEX)
        val asked = bot.requests.size
        val second = s.checkUpdates() as UpdateCheck.Failed
        assertEquals(R.string.data_setup_http, second.reason)
        assertEquals("429", second.detail)
        assertEquals(asked, bot.requests.size)
        assertEquals(ran, schedule.lastRun(CheckSchedule.CORE_INDEX))
    }

    @Test
    fun atStartOfflineOrWithNoEmulatorNothingIsShownOrKept() = runBlocking {
        // The per-version record of issue 1361 is dropped.
        File(paths.internal, "setup/updates-checked").apply { parentFile!!.mkdirs(); writeText("7") }
        val fresh = setup()
        fresh.checkAtStart()
        assertTrue(bot.requests.isEmpty())
        assertFalse(File(paths.internal, "setup/updates-checked").exists())

        // The buildbot unreachable (404 here, no connection on a device): quiet, and asked again next start.
        install(core, oldCore)
        val s = setup()
        s.checkAtStart()
        assertEquals(UpdateCheck.Idle, s.updates.value)
        assertFalse(s.prompt.value)
    }

    @Test
    fun atStartAnUpdateThatFailsMeanwhileKeepsWhatIsLeft() = runBlocking {
        install(core, oldCore)
        install(other, "on the device".toByteArray())
        serveCores("rebuilt".toByteArray())
        // The first core comes slowly, so the check at start finds the update running; the second fails.
        val big = ByteArray(512 * 1024) { (it * 7).toByte() }
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to big))
        bot.slowChunk = 32 * 1024
        val started = CountDownLatch(1)
        bot.beforeBody = { started.countDown() }
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        assertEquals(listOf(core.name, other.name), found.map { it.name })
        bot.failing += "/nightly/android/latest/x86_64/${other.fileName}.zip"
        val job = async(Dispatchers.IO) { s.update(found) }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        withTimeout(20_000) { s.checkAtStart() }
        job.await()
        val failed = s.updates.value as UpdateCheck.Failed
        assertEquals(listOf(other.name), failed.left.map { it.name })
        assertFalse(s.prompt.value)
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
    fun theCheckAtStartWaitsForAnUpdateAlreadyRunning() = runBlocking {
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
        withTimeout(20_000) { s.checkAtStart() }
        job.await()
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 1), s.updates.value)
        assertFalse(s.prompt.value)
    }

    /** The info files and a system pack, served as zips, for the downloads of [installCores]. */
    private fun serveDownloads() {
        bot.files["/assets/frontend/info.zip"] = FakeBuildbot.zip(mapOf("fceumm_libretro.info" to "v".toByteArray()))
        bot.files["/assets/system/PPSSPP.zip"] = FakeBuildbot.zip(mapOf("PPSSPP/compat.ini" to "1".toByteArray()))
        bot.files["/assets/system/Dolphin.zip"] = FakeBuildbot.zip(mapOf("dolphin-emu/a" to "x".toByteArray()))
        for (def in Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.BUILDBOT }.distinctBy { it.id }) {
            bot.files["/nightly/android/latest/x86_64/${def.fileName}.zip"] = FakeBuildbot.zip(mapOf(def.fileName to def.id.toByteArray()))
        }
    }

    private fun coreGets() = bot.requests.filter { it.startsWith("GET /nightly/") }.map { it.substringAfterLast('/').removeSuffix(".zip") }.toSet()

    @Test
    fun aConsolesDownloadFetchesExactlyItsCoresTheInfoAndItsSystemPack() = runBlocking {
        serveDownloads()
        val s = setup()
        val cores = s.downloadableCores(Console.PSP) + s.downloadableCores(Console.GBA)
        s.installCores(cores + PokeDaisy.GBA + Console.ARCADE.cores.single())
        assertEquals(cores.map { it.fileName }.toSet(), coreGets())
        assertTrue(cores.all { s.coreInstalled(it) })
        assertTrue(s.infoInstalled())
        assertTrue(File(paths.system, "PPSSPP/compat.ini").isFile)
        assertTrue(bot.requests.none { "Dolphin" in it })
        assertEquals(emptyList<CoreDef>(), s.missingCores(Console.GBA))
        // Not everything is there: counted, not done.
        assertEquals(Setup.State.Idle(s.missingCores()), s.state.value)
        // Asked again, nothing is downloaded twice.
        val before = bot.downloads()
        s.installCores(cores)
        assertEquals(before, bot.downloads())
    }

    @Test
    fun aFailedConsoleDownloadKeepsTheInstalledCoresAndTryAgainRepeatsIt() = runBlocking {
        serveDownloads()
        install(core, oldCore)
        val s = setup()
        val gba = s.downloadableCores(Console.GBA)
        bot.failing += "/nightly/android/latest/x86_64/${gba.last().fileName}.zip"
        s.installCores(gba)
        val failed = s.state.value as Setup.State.Failed
        assertEquals(R.string.data_setup_http, failed.reason)
        assertEquals(gba.last().name, failed.item)
        assertArrayEquals(oldCore, File(paths.cores, core.fileName).readBytes())
        assertTrue(paths.cores.walk().none { it.name.endsWith(".part") })
        bot.failing.clear()
        s.retry()
        assertTrue(gba.all { s.coreInstalled(it) })
        assertEquals(gba.map { it.fileName }.toSet(), coreGets())
        assertTrue(s.state.value is Setup.State.Idle)
    }

    @Test
    fun downloadAllStillFetchesEverythingAndEndsDone() = runBlocking {
        serveDownloads()
        val s = setup()
        s.run()
        assertEquals(Setup.State.Done, s.state.value)
        assertEquals(0, s.missingCores())
        // Try again after "Download all" repeats "Download all".
        s.retry()
        assertEquals(Setup.State.Done, s.state.value)
    }

    @Test
    fun aDownloadOnAnUnsupportedDeviceFailsWithWords() = runBlocking {
        val s = setup(listOf("armeabi"))
        s.installCores(Console.FC.cores)
        val failed = s.state.value as Setup.State.Failed
        assertEquals(R.string.data_setup_unsupported, failed.reason)
        assertEquals("armeabi", failed.detail)
    }

    @Test
    fun everyCoreThatLandsMovesInstalled_whoeverFetchedIt() = runBlocking {
        serveDownloads()
        val s = setup()
        assertEquals(0, s.installed.value)
        // A launch (issue 1393: the banners heard nothing of it before).
        s.ensureCore(Console.FC.cores.first()) { _, _ -> }
        assertEquals(1, s.installed.value)
        // Already there: nothing moves.
        s.ensureCore(Console.FC.cores.first()) { _, _ -> }
        assertEquals(1, s.installed.value)
        s.installCores(s.downloadableCores(Console.GBA))
        assertEquals(2, s.installed.value)
        s.installCores(s.downloadableCores(Console.GBA))
        assertEquals(2, s.installed.value)
    }

    @Test
    fun updatingOneConsolesCoresLeavesTheOthersOnOffer() = runBlocking {
        install(core, oldCore)
        install(other, "on the device".toByteArray())
        serveCores("rebuilt".toByteArray())
        val s = setup()
        s.checkAtStart()
        assertTrue(s.prompt.value)
        val found = (s.updates.value as UpdateCheck.Ready).items
        assertEquals(listOf(core.name, other.name), found.map { it.name })
        // The SNES page updates its own core: the NES one stays on offer, on the shelf and on its page.
        s.update(found.forConsole(Console.SFC))
        val after = s.updates.value as UpdateCheck.Ready
        assertEquals(listOf(core.name), after.items.map { it.name })
        assertEquals(1, after.updated)
        assertTrue(s.prompt.value)
        assertEquals(listOf(core.name), after.items.forConsole(Console.FC).map { it.name })
        s.update(after.items)
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 1), s.updates.value)
        assertFalse(s.prompt.value)
    }

    @Test
    fun aRetryAfterAPartlyFailedUpdateOffersNothingAlreadyReplaced() = runBlocking {
        install(core, oldCore)
        install(other, "on the device".toByteArray())
        serveCores("rebuilt".toByteArray())
        val s = setup()
        val found = (s.checkUpdates() as UpdateCheck.Ready).items
        bot.failing += "/nightly/android/latest/x86_64/${other.fileName}.zip"
        s.update(found)
        val failed = s.updates.value as UpdateCheck.Failed
        assertEquals(listOf(other.name), failed.left.map { it.name })
        bot.failing.clear()
        s.update(failed.left)
        assertEquals(UpdateCheck.Ready(emptyList(), updated = 1), s.updates.value)
    }
}
