package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest

/** A core's name with its version wherever it is listed or chosen (issue 1406): "melonDS v1.1". */
class CoreVersionsTest {
    private lateinit var root: File
    private lateinit var paths: Paths
    private lateinit var bot: FakeBuildbot

    @Before
    fun setUp() {
        root = Files.createTempDirectory("core-versions").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
        bot = FakeBuildbot()
    }

    @After
    fun tearDown() {
        bot.close()
        root.deleteRecursively()
    }

    private val core = Console.FC.cores.first { it.source == CoreSource.BUILDBOT }

    private fun info(def: CoreDef, text: String) = File(paths.info, "${def.stem}.info").apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun aNumericVersionGetsALowercaseV() {
        assertEquals("melonDS v1.1", coreLabel("melonDS", "1.1"))
        assertEquals("Snes9x v1.63", coreLabel("Snes9x", "  1.63 "))
    }

    @Test
    fun aVersionThatAlreadyStartsWithAVIsNotPrefixedAgain() {
        assertEquals("PokeDaisy v1.6.2.2", coreLabel("PokeDaisy", "v1.6.2.2"))
        assertEquals("mGBA V0.10", coreLabel("mGBA", "V0.10"))
    }

    @Test
    fun aVersionThatIsNotANumberIsShownAsGiven() {
        assertEquals("Mupen64Plus-Next Git", coreLabel("Mupen64Plus-Next", "Git"))
    }

    @Test
    fun noVersionLeavesTheNameAloneWithNothingTrailing() {
        assertEquals("melonDS", coreLabel("melonDS", ""))
        assertEquals("melonDS", coreLabel("melonDS", "   "))
        assertEquals("melonDS", coreLabel("melonDS", "null"))
        assertEquals("melonDS", coreLabel("melonDS", "NULL"))
    }

    @Test
    fun aLongVersionIsCutSoTheRowKeepsItsShape() {
        assertEquals("PPSSPP v2.0-a1b2c3d4e5…", coreLabel("PPSSPP", "2.0-a1b2c3d4e5f6a7b8c9d0"))
        assertEquals(16, coreLabel("x", "1234567890123456789").removePrefix("x ").length)
        // Exactly the longest that fits: nothing cut.
        assertEquals("x v123456789012345", coreLabel("x", "123456789012345"))
    }

    @Test
    fun theVersionComesFromTheCoresInfo() {
        info(core, "display_name = \"Nintendo - NES (FCEUmm)\"\ncorename = \"FCEUmm\"\ndisplay_version = \"SVN\"\n")
        val versions = CoreVersions(paths)
        assertEquals("SVN", versions.versionOf(core))
        assertEquals("${core.name} SVN", versions.label(core))
    }

    @Test
    fun aMissingInfoOrOneWithoutAVersionGivesTheNameAlone() {
        val versions = CoreVersions(paths)
        assertEquals("", versions.versionOf(core))
        assertEquals(core.name, versions.label(core))
        val other = Console.SFC.cores.first()
        info(other, "corename = \"Snes9x\"\n")
        assertEquals(other.name, versions.label(other))
    }

    @Test
    fun theVersionIsReadOnceUntilInvalidated() {
        info(core, "display_version = \"1.0\"\n")
        val versions = CoreVersions(paths)
        assertEquals("${core.name} v1.0", versions.label(core))
        info(core, "display_version = \"2.0\"\n")
        assertEquals("${core.name} v1.0", versions.label(core))
        versions.invalidate()
        assertEquals("${core.name} v2.0", versions.label(core))
    }

    @Test
    fun aReadOverlappingAnInvalidateIsNotKept() {
        val file = info(core, "display_version = \"1.0\"\n")
        lateinit var versions: CoreVersions
        var first = true
        versions = CoreVersions(paths) { f ->
            val text = f.readText()
            // An update lands while this read is under way: the new .info is written and the cache cleared.
            if (first) { first = false; file.writeText("display_version = \"1.1\"\n"); versions.invalidate() }
            text
        }
        assertEquals("${core.name} v1.0", versions.label(core))
        assertEquals("${core.name} v1.1", versions.label(core))
    }

    @Test
    fun theInfoPackComingDownAtFirstRunRefreshesTheLabels() = runBlocking {
        val s = Setup(paths, listOf("x86_64"), base = bot.base)
        assertEquals(core.name, s.versions.label(core))
        bot.files["/assets/frontend/info.zip"] = FakeBuildbot.zip(mapOf("${core.stem}.info" to "display_version = \"2.1\"\n".toByteArray()))
        val before = s.installed.value
        s.ensureInfo()
        assertEquals(before + 1, s.installed.value)
        assertEquals("${core.name} v2.1", s.versions.label(core))
        // Already there: nothing fetched, nothing moves.
        s.ensureInfo()
        assertEquals(before + 1, s.installed.value)
    }

    @Test
    fun anInfoPackThatCannotComeDownChangesNothing() = runBlocking {
        val s = Setup(paths, listOf("x86_64"), base = bot.base)
        val before = s.installed.value
        s.ensureInfo()
        assertEquals(before, s.installed.value)
    }

    @Test
    fun anUpdateOfTheCoresAndTheirInfoShowsTheNewVersion() = runBlocking {
        val old = "old".toByteArray()
        val new = "rebuilt".toByteArray()
        File(paths.cores, core.fileName).apply { parentFile!!.mkdirs(); writeBytes(old) }
        info(core, "display_version = \"1.0\"\n")
        File(paths.internal, "setup/info.ok").apply { parentFile!!.mkdirs(); writeText("") }
        bot.files["/nightly/android/latest/x86_64/.index-extended"] = "2026-12-20 ${FakeBuildbot.crc(new).toString(16)} ${core.fileName}.zip".toByteArray()
        bot.files["/nightly/android/latest/x86_64/${core.fileName}.zip"] = FakeBuildbot.zip(mapOf(core.fileName to new))
        bot.files["/assets/frontend/info.zip"] = FakeBuildbot.zip(mapOf("${core.stem}.info" to "display_version = \"1.1\"\n".toByteArray()))
        val s = Setup(paths, listOf("x86_64"), base = bot.base)
        assertEquals("${core.name} v1.0", s.versions.label(core))
        val found = s.checkUpdates() as Setup.UpdateCheck.Ready
        s.update(found.items)
        assertEquals("${core.name} v1.1", s.versions.label(core))
    }

    /** Serves one PokeDaisy release: its manifest, its core and its `.info` saying [version]. */
    private class Release(so: ByteArray, version: String, name: String) : CoreFetch {
        val info = "corename = \"PokeDaisy (Game Boy Advance)\"\ndisplay_version = \"$version\"\n".toByteArray()
        val routes = mapOf(
            "manifest.json" to JSONObject().put("schema", 1).put("release", name)
                .put("cores", JSONArray().put(JSONObject().put("core", "pokedaisy_gba_libretro").put("os", "android").put("arch", "x86_64").put("asset", "pokedaisy_gba_libretro-android-x86_64.so").put("sha256", sha(so))))
                .put("info", JSONObject().put("pokedaisy_gba_libretro", JSONObject().put("asset", "pokedaisy_gba_libretro.info").put("sha256", sha(info))))
                .toString().toByteArray(),
            "-android-x86_64.so" to so,
            "pokedaisy_gba_libretro.info" to info,
        )

        override suspend fun fetch(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit) {
            out.write(routes.entries.first { url.contains(it.key) }.value)
        }

        companion object {
            fun sha(bytes: ByteArray) = ExtraCores.hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        }
    }

    @Test
    fun aPokeDaisyCoreReplacedAtStartShowsItsNewVersion() = runBlocking {
        val gba = PokeDaisy.GBA
        Setup(paths, listOf("x86_64"), Release("b1".toByteArray(), "v1.0", "r1")).extra.install(gba) { _, _ -> }
        val s = Setup(paths, listOf("x86_64"), Release("b2".toByteArray(), "v1.1", "r2"))
        assertEquals("${gba.name} v1.0", s.versions.label(gba))
        val before = s.installed.value
        s.updateExtraCores()
        assertEquals(before + 1, s.installed.value)
        assertEquals("${gba.name} v1.1", s.versions.label(gba))
        // The same build again: nothing replaced, nothing moves.
        s.updateExtraCores()
        assertEquals(before + 1, s.installed.value)
    }

    @Test
    fun withNoPokeDaisyCoreTheStartLooksForNothing() = runBlocking {
        val s = Setup(paths, listOf("x86_64"), CoreFetch { _, _, _ -> error("not asked") })
        s.updateExtraCores()
        assertEquals(0, s.installed.value)
    }
}
