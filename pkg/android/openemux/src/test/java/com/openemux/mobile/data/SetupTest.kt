package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The emulator downloads without a gate (issue 922): what is known about them without touching the network. */
class SetupTest {
    private lateinit var root: File
    private lateinit var paths: Paths

    @Before
    fun setUp() {
        root = Files.createTempDirectory("setup").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun setup() = Setup(paths, listOf("x86_64"))
    /** The buildbot's cores: OpenEmux's own (PokeDaisy's) are installed only when chosen (issue 1030). */
    private val allCores = Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.BUILDBOT && !it.onRequest }.distinctBy { it.id }

    @Test
    fun aFreshInstallIsIdleWithItsCoresUncounted_thenCountedOnRefresh() {
        val s = setup()
        assertEquals(Setup.State.Idle(-1), s.state.value)
        s.refresh()
        assertEquals(Setup.State.Idle(allCores.size), s.state.value)
        assertEquals(allCores.size, s.missingCores())
        assertFalse(s.infoInstalled())
    }

    @Test
    fun anInstalledCoreCountsAsPresentOnlyWithContent() {
        val s = setup()
        val core = Console.FC.cores.first()
        assertFalse(s.coreInstalled(core))
        File(paths.cores, core.fileName).apply { parentFile!!.mkdirs(); writeText("") }
        assertFalse(s.coreInstalled(core))
        File(paths.cores, core.fileName).writeText("so")
        assertTrue(s.coreInstalled(core))
        s.refresh()
        assertEquals(Setup.State.Idle(allCores.size - 1), s.state.value)
    }

    @Test
    fun ensureCoreNeedsNoNetworkWhenEverythingIsThere() = runBlocking {
        val s = setup()
        val core = Console.FC.cores.first()
        File(paths.cores, core.fileName).apply { parentFile!!.mkdirs(); writeText("so") }
        File(paths.internal, "setup/info.ok").apply { parentFile!!.mkdirs(); writeText("") }
        var reported = 0
        s.ensureCore(core) { _, _ -> reported++ }
        assertEquals(0, reported)
        assertTrue(s.infoInstalled())
    }

    @Test
    fun aStampWithoutItsCoresIsNotDone_theTabletRestoredFromABackup() {
        // Issue 1393: Android's backup brought a phone's stamp onto a tablet with no core on it.
        File(paths.internal, "setup.done").apply { parentFile!!.mkdirs(); writeText("2/x86_64") }
        val s = setup()
        assertEquals(Setup.State.Idle(-1), s.state.value)
        s.refresh()
        assertEquals(Setup.State.Idle(allCores.size), s.state.value)
    }

    @Test
    fun everyFileOnTheDeviceMeansDone_noStampNeeded() {
        allCores.forEach { File(paths.cores, it.fileName).apply { parentFile!!.mkdirs(); writeText("so") } }
        val s = setup()
        s.refresh()
        // The info files and the system packs are still missing.
        assertEquals(Setup.State.Idle(0), s.state.value)
        listOf("info", "system-PPSSPP", "system-Dolphin").forEach { File(paths.internal, "setup/$it.ok").apply { parentFile!!.mkdirs(); writeText("") } }
        s.refresh()
        assertEquals(Setup.State.Done, s.state.value)
        assertFalse(File(paths.internal, "setup.done").exists())
    }

    @Test
    fun anUnsupportedDeviceCountsNothingAndOffersNothing() {
        val s = Setup(paths, listOf("armeabi"))
        s.refresh()
        assertEquals(Setup.State.Idle(0), s.state.value)
        assertEquals(emptyList<CoreDef>(), s.missingCores(Console.FC))
        assertEquals(emptyList<Console>(), s.consolesWithoutEmulator(listOf(Console.FC)))
    }

    @Test
    fun aConsoleDownloadsItsBuildbotCoresButNotThoseOnRequestOrOpenEmuxsOwn() {
        val s = setup()
        assertEquals(listOf("mgba", "gpsp"), s.downloadableCores(Console.GBA).map { it.id })
        assertEquals(emptyList<CoreDef>(), s.downloadableCores(Console.ARCADE))
        assertEquals(listOf("mgba", "gpsp"), s.missingCores(Console.GBA).map { it.id })
        File(paths.cores, Console.GBA.cores.first().fileName).apply { parentFile!!.mkdirs(); writeText("so") }
        assertEquals(listOf("gpsp"), s.missingCores(Console.GBA).map { it.id })
    }

    @Test
    fun aConsolePageOffersItsCoresOnlyWhileItCannotPlay() {
        val s = setup()
        assertEquals(listOf("mgba", "gpsp"), s.coresToOffer(Console.GBA).map { it.id })
        assertEquals(emptyList<CoreDef>(), s.coresToOffer(Console.ARCADE))
        // One core is enough to play: the others are a choice, not a banner (issue 1393's review).
        File(paths.cores, PokeDaisy.GBA.fileName).apply { parentFile!!.mkdirs(); writeText("so") }
        assertEquals(emptyList<CoreDef>(), s.coresToOffer(Console.GBA))
    }

    @Test
    fun onlyConsolesThatCannotPlayAtAllNeedAnEmulator() {
        val s = setup()
        val consoles = listOf(Console.FC, Console.GBA, Console.ARCADE, Console.PSP)
        // Arcade's only core comes on request: never offered here.
        assertEquals(listOf(Console.FC, Console.GBA, Console.PSP), s.consolesWithoutEmulator(consoles))
        File(paths.cores, Console.FC.cores.last().fileName).apply { parentFile!!.mkdirs(); writeText("so") }
        // PokeDaisy alone plays the Game Boy Advance.
        File(paths.cores, PokeDaisy.GBA.fileName).writeText("so")
        assertEquals(listOf(Console.PSP), s.consolesWithoutEmulator(consoles))
    }

    @Test
    fun aCheckFindsUpdatesForAConsolesOwnCoresOnly() {
        val fc = Console.FC.cores.first()
        val gba = Console.GBA.cores.first()
        fun update(core: CoreDef?) = Setup.Update(Setup.Step.CORES, core?.name, 1, Setup.Item(Setup.Step.CORES, core?.name, "", { true }) {}, null, core?.id)
        val found = listOf(update(fc), update(gba), update(null))
        assertEquals(listOf(gba.name), found.forConsole(Console.GBA).map { it.name })
        assertEquals(listOf(fc.name), found.forConsole(Console.FC).map { it.name })
        assertEquals(emptyList<Setup.Update>(), found.forConsole(Console.PSP))
    }

    @Test
    fun anUnsupportedDeviceFailsTheLaunchWithWords() = runBlocking {
        val s = Setup(paths, listOf("armeabi"))
        val core = Console.FC.cores.first()
        val error = runCatching { s.ensureCore(core) { _, _ -> } }.exceptionOrNull()
        assertTrue(error is Setup.SetupException)
        assertEquals(core.name, (error as Setup.SetupException).item)
        assertEquals("armeabi", error.detail)
    }

    @Test
    fun aPokeDaisyCoreComesFromOpenEmuxsOwnReleaseNotTheBuildbot() = runBlocking {
        val asked = mutableListOf<String>()
        val s = Setup(paths, listOf("x86_64"), CoreFetch { url, _, _ -> asked += url; throw HttpError(404) })
        val error = runCatching { s.ensureCore(PokeDaisy.GBA) { _, _ -> } }.exceptionOrNull() as Setup.SetupException
        assertEquals(com.retroarch.R.string.data_setup_http_cores, error.reason)
        assertEquals(listOf("${ExtraCores.BASE}/releases/latest/download/manifest.json"), asked)
        // Not part of "Download all emulators" nor of the pill's count.
        s.refresh()
        assertEquals(Setup.State.Idle(allCores.size), s.state.value)
    }

    @Test
    fun anOnRequestCoreIsNeverCountedNorFetchedByALaunch() = runBlocking {
        val asked = mutableListOf<String>()
        val s = Setup(paths, listOf("x86_64"), CoreFetch { url, _, _ -> asked += url; throw HttpError(404) })
        val fbneo = Console.ARCADE.cores.single()
        assertTrue(fbneo.onRequest)
        assertFalse(allCores.any { it.id == fbneo.id })
        // A launch refuses, with words pointing at the console's settings, and touches no network.
        val error = runCatching { s.ensureCore(fbneo) { _, _ -> } }.exceptionOrNull() as Setup.SetupException
        assertEquals(com.retroarch.R.string.data_setup_on_request, error.reason)
        assertEquals(fbneo.name, error.item)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun anOnRequestCoreAlreadyThereLaunchesAndNeedsNoDownload() = runBlocking {
        val s = setup()
        val fbneo = Console.ARCADE.cores.single()
        File(paths.cores, fbneo.fileName).apply { parentFile!!.mkdirs(); writeText("so") }
        File(paths.internal, "setup/info.ok").apply { parentFile!!.mkdirs(); writeText("") }
        var reported = 0
        s.ensureCore(fbneo) { _, _ -> reported++ }
        s.installOnRequest(fbneo) { _, _ -> reported++ }
        assertEquals(0, reported)
    }

    @Test
    fun anOnRequestCoreOnAnUnsupportedDeviceSaysSo() = runBlocking {
        val error = runCatching { Setup(paths, listOf("armeabi")).installOnRequest(Console.ARCADE.cores.single()) { _, _ -> } }
            .exceptionOrNull() as Setup.SetupException
        assertEquals(com.retroarch.R.string.data_setup_unsupported, error.reason)
    }
}
