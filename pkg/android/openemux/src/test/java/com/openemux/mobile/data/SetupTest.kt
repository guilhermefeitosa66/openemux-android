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
    fun theStampFromAFullDownloadMeansDone() {
        File(paths.internal, "setup.done").apply { parentFile!!.mkdirs(); writeText("2/x86_64") }
        assertEquals(Setup.State.Done, setup().state.value)
        File(paths.internal, "setup.done").writeText("2/arm64-v8a")
        assertEquals(Setup.State.Idle(-1), setup().state.value)
        // A stamp from before Flycast joined the downloads (issue 1146) asks for them again.
        File(paths.internal, "setup.done").writeText("1/x86_64")
        assertEquals(Setup.State.Idle(-1), setup().state.value)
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
