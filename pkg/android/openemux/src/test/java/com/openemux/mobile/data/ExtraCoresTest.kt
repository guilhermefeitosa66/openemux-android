package com.openemux.mobile.data

import com.retroarch.R
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.security.MessageDigest

/** OpenEmux's own cores (PokeDaisy's, issue 1030): the manifest, the SHA-256 check, the install and its update. */
class ExtraCoresTest {
    private lateinit var root: File
    private lateinit var paths: Paths

    @Before
    fun setUp() {
        root = Files.createTempDirectory("extra-cores").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** Answers from [routes] (the first whose key the URL contains): bytes, or an exception to throw. */
    private class FakeFetch(val routes: MutableMap<String, Any> = linkedMapOf()) : CoreFetch {
        val asked = mutableListOf<String>()
        var running = 0
        var mostAtOnce = 0

        override suspend fun fetch(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit) {
            synchronized(this) { asked += url; running++; mostAtOnce = maxOf(mostAtOnce, running) }
            try {
                when (val reply = routes.entries.firstOrNull { url.contains(it.key) }?.value ?: throw HttpError(404)) {
                    is ByteArray -> {
                        Thread.sleep(5)
                        out.write(reply)
                        onProgress(reply.size.toLong(), reply.size.toLong())
                    }
                    is IOException -> throw reply
                    else -> error("bad route")
                }
            } finally {
                synchronized(this) { running-- }
            }
        }
    }

    private val so = "PokeDaisy GBA core".toByteArray()
    private val info = "corename = \"PokeDaisy (Game Boy Advance)\"\ndisplay_version = \"v1.6.2.2\"\n".toByteArray()

    private fun sha(bytes: ByteArray) = ExtraCores.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun manifest(
        soSha: String = sha(so),
        infoSha: String = sha(info),
        arch: String = "x86_64",
        withInfo: Boolean = true,
        release: String = "pokedaisy-v1-b1",
    ): String {
        val cores = JSONArray()
            .put(JSONObject().put("core", "pokedaisy_gba_libretro").put("os", "android").put("arch", arch).put("asset", "pokedaisy_gba_libretro-android-$arch.so").put("sha256", soSha))
            .put(JSONObject().put("core", "pokedaisy_gba_libretro").put("os", "linux").put("arch", "x86_64").put("asset", "pokedaisy_gba_libretro-linux-x86_64.so").put("sha256", soSha))
        val infos = JSONObject()
        if (withInfo) infos.put("pokedaisy_gba_libretro", JSONObject().put("asset", "pokedaisy_gba_libretro.info").put("sha256", infoSha))
        return JSONObject().put("schema", 1).put("release", release).put("cores", cores).put("info", infos).toString()
    }

    private fun fetch(manifest: String = manifest()) = FakeFetch().apply {
        routes["manifest.json"] = manifest.toByteArray()
        routes["-android-x86_64.so"] = so
        routes["pokedaisy_gba_libretro.info"] = info
    }

    private fun extra(fetch: CoreFetch, abi: String? = "x86_64") = ExtraCores(paths, abi, fetch)

    private val core = PokeDaisy.GBA
    private val coreFile get() = File(paths.cores, core.fileName)
    private val infoFile get() = File(paths.info, "pokedaisy_gba_libretro.info")

    private fun leftovers(): List<File> = listOf(paths.cores, paths.info).flatMap { dir -> dir.listFiles()?.toList().orEmpty() }.filter { f -> f.name.endsWith(".part") }

    private suspend fun failure(block: suspend () -> Unit): Setup.SetupException {
        try {
            block()
        } catch (e: Setup.SetupException) {
            return e
        }
        fail("no SetupException")
        error("unreachable")
    }

    @Test
    fun theManifestIsRead() {
        val m = ExtraCores.parse(manifest(soSha = sha(so).uppercase()))
        assertEquals("pokedaisy-v1-b1", m.release)
        assertEquals(2, m.cores.size)
        val entry = m.entryFor("pokedaisy_gba_libretro", "x86_64")!!
        assertEquals("pokedaisy_gba_libretro-android-x86_64.so", entry.asset)
        assertEquals(sha(so), entry.sha256)
        assertNull(m.entryFor("pokedaisy_gba_libretro", "arm64-v8a"))
        assertNull(m.entryFor("pokedaisy_ds_libretro", "x86_64"))
        assertEquals("pokedaisy_gba_libretro.info", m.info["pokedaisy_gba_libretro"]!!.asset)
    }

    @Test
    fun aManifestMissingWhatAnInstallNeedsIsRefused() {
        val good = JSONObject(manifest())
        val bad = listOf(
            "not json",
            JSONObject(good.toString()).put("schema", 2).toString(),
            JSONObject(good.toString()).apply { remove("schema") }.toString(),
            JSONObject(good.toString()).put("release", "").toString(),
            JSONObject(good.toString()).apply { remove("cores") }.toString(),
            JSONObject(good.toString()).apply { remove("info") }.toString(),
        )
        for (text in bad) {
            try {
                ExtraCores.parse(text)
                fail("accepted: $text")
            } catch (_: IOException) {
            }
        }
    }

    @Test
    fun entriesWithoutAnAssetOrAChecksumOrWithAPathAreLeftOut() {
        val json = JSONObject(manifest())
        json.getJSONArray("cores")
            .put("not an object")
            .put(JSONObject().put("core", "a").put("os", "android").put("arch", "x86_64").put("asset", "").put("sha256", "00"))
            .put(JSONObject().put("core", "b").put("os", "android").put("arch", "x86_64").put("asset", "b.so"))
            .put(JSONObject().put("core", "c").put("os", "android").put("arch", "x86_64").put("asset", "../c.so").put("sha256", "00"))
        json.getJSONObject("info")
            .put("x", "not an object")
            .put("y", JSONObject().put("asset", "y.info"))
            .put("z", JSONObject().put("asset", "../z.info").put("sha256", "00"))
        val m = ExtraCores.parse(json.toString())
        assertEquals(2, m.cores.size)
        assertEquals(setOf("pokedaisy_gba_libretro"), m.info.keys)
    }

    @Test
    fun aCoreIsInstalledWithItsInfoAndRecorded() = runBlocking {
        val f = fetch()
        val e = extra(f)
        assertFalse(e.anyInstalled())
        var last = 0L
        e.install(core) { bytes, _ -> last = bytes }
        assertEquals(so.size.toLong(), last)
        assertTrue(coreFile.readBytes().contentEquals(so))
        assertTrue(infoFile.readBytes().contentEquals(info))
        assertTrue(e.anyInstalled())
        assertEquals(sha(so), JSONObject(File(paths.cores, ExtraCores.RECORD).readText()).getJSONObject("cores").getJSONObject("pokedaisy_gba").getString("sha256"))
        assertTrue(leftovers().isEmpty())
        assertTrue(f.asked.any { it.endsWith("/releases/download/pokedaisy-v1-b1/pokedaisy_gba_libretro-android-x86_64.so") })
        assertTrue(f.asked.first().endsWith("/releases/latest/download/manifest.json"))
    }

    @Test
    fun aCoreAlreadyThereIsNotFetchedAgain() = runBlocking {
        val f = fetch()
        coreFile.apply { parentFile!!.mkdirs(); writeText("so") }
        extra(f).install(core) { _, _ -> }
        assertTrue(f.asked.isEmpty())
    }

    @Test
    fun twoInstallsOfOneCoreShareTheDownload() = runBlocking {
        val f = fetch()
        val e = extra(f)
        (1..3).map { async(Dispatchers.Default) { e.install(core) { _, _ -> } } }.awaitAll()
        assertEquals(1, f.asked.count { it.endsWith(".so") })
        assertEquals(1, f.mostAtOnce)
    }

    @Test
    fun aCoreThatDoesNotMatchItsChecksumIsNotInstalled() = runBlocking {
        val error = failure { extra(fetch(manifest(soSha = sha("other".toByteArray())))).install(core) { _, _ -> } }
        assertEquals(R.string.data_setup_mismatch, error.reason)
        assertEquals(core.name, error.item)
        assertFalse(coreFile.exists())
        assertFalse(infoFile.exists())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun anInfoThatDoesNotMatchKeepsTheCoreOutToo() = runBlocking {
        val error = failure { extra(fetch(manifest(infoSha = sha("other".toByteArray())))).install(core) { _, _ -> } }
        assertEquals(R.string.data_setup_mismatch, error.reason)
        assertFalse(coreFile.exists())
        assertFalse(infoFile.exists())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun aReleaseWithoutTheInfoIsNotInstalled() = runBlocking {
        assertEquals(R.string.data_setup_failed, failure { extra(fetch(manifest(withInfo = false))).install(core) { _, _ -> } }.reason)
        assertFalse(coreFile.exists())
        assertFalse(infoFile.exists())
    }

    @Test
    fun aCoreThatCannotReplaceTheOldOneKeepsTheOldInfoToo() = runBlocking {
        extra(fetch()).install(core) { _, _ -> }
        // The core's place is taken by a folder: the update's verified core cannot go in.
        coreFile.delete()
        coreFile.mkdirs()
        File(coreFile, "keep").writeText("x")
        val rebuilt = "rebuilt core".toByteArray()
        val newInfo = "corename = \"PokeDaisy (Game Boy Advance)\"\ndisplay_version = \"v2\"\n".toByteArray()
        val f = fetch(manifest(soSha = sha(rebuilt), infoSha = sha(newInfo))).apply {
            routes["-android-x86_64.so"] = rebuilt
            routes["pokedaisy_gba_libretro.info"] = newInfo
        }
        assertEquals(0, extra(f).updateInstalled())
        assertTrue(infoFile.readBytes().contentEquals(info))
        assertEquals(sha(so), JSONObject(File(paths.cores, ExtraCores.RECORD).readText()).getJSONObject("cores").getJSONObject("pokedaisy_gba").getString("sha256"))
        assertTrue(leftovers().isEmpty())
        assertFalse(File(paths.info, ".pokedaisy_gba_libretro.info.before").exists())
    }

    @Test
    fun installsOfDifferentCoresAtOnceAreAllRecorded() = runBlocking {
        val gb = "gb core".toByteArray()
        val gbInfo = "corename = \"PokeDaisy (Game Boy, Game Boy Color)\"\n".toByteArray()
        val json = JSONObject(manifest())
        json.getJSONArray("cores").put(JSONObject().put("core", "pokedaisy_gbc_libretro").put("os", "android").put("arch", "x86_64").put("asset", "pokedaisy_gbc_libretro-android-x86_64.so").put("sha256", sha(gb)))
        json.getJSONObject("info").put("pokedaisy_gbc_libretro", JSONObject().put("asset", "pokedaisy_gbc_libretro.info").put("sha256", sha(gbInfo)))
        // The GB core's routes first: the first route a URL contains answers it.
        val f = FakeFetch().apply {
            routes["pokedaisy_gbc_libretro-android"] = gb
            routes["pokedaisy_gbc_libretro.info"] = gbInfo
            routes.putAll(fetch(json.toString()).routes)
        }
        val e = extra(f)
        listOf(PokeDaisy.GB, PokeDaisy.GBA).map { c -> async(Dispatchers.Default) { e.install(c) { _, _ -> } } }.awaitAll()
        val recorded = JSONObject(File(paths.cores, ExtraCores.RECORD).readText()).getJSONObject("cores")
        assertEquals(setOf("pokedaisy_gbc", "pokedaisy_gba"), recorded.keys().asSequence().toSet())
    }

    @Test
    fun aDeviceTheReleaseHasNoBuildForIsToldSo() = runBlocking {
        val error = failure { extra(fetch(manifest(arch = "arm64-v8a"))).install(core) { _, _ -> } }
        assertEquals(R.string.data_setup_unavailable, error.reason)
        assertEquals("x86_64", error.detail)
    }

    @Test
    fun anUnsupportedDeviceIsToldSo() = runBlocking {
        val error = failure { extra(fetch(), abi = null).install(core) { _, _ -> } }
        assertEquals(R.string.data_setup_unsupported, error.reason)
    }

    @Test
    fun downloadFailuresGetTheirWords() = runBlocking {
        val missing = FakeFetch()
        val http = failure { extra(missing).install(core) { _, _ -> } }
        assertEquals(R.string.data_setup_http_cores, http.reason)
        assertEquals("404", http.detail)

        val offline = FakeFetch().apply { routes["manifest.json"] = UnknownHostException("github.com") }
        assertEquals(R.string.data_setup_no_internet, failure { extra(offline).install(core) { _, _ -> } }.reason)

        val broken = fetch().apply { routes.clear(); routes["manifest.json"] = "{".toByteArray() }
        assertEquals(R.string.data_setup_failed, failure { extra(broken).install(core) { _, _ -> } }.reason)
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun aCoreThatCannotBeMovedIntoPlaceFails() = runBlocking {
        // A folder where the core's file goes: the verified download cannot take its place.
        coreFile.mkdirs()
        File(coreFile, "keep").writeText("x")
        assertEquals(R.string.data_setup_failed, failure { extra(fetch()).install(core) { _, _ -> } }.reason)
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun anInfoThatCannotBeMovedIntoPlaceFails() = runBlocking {
        infoFile.mkdirs()
        File(infoFile, "keep").writeText("x")
        assertEquals(R.string.data_setup_failed, failure { extra(fetch()).install(core) { _, _ -> } }.reason)
        assertFalse(coreFile.exists())
        assertTrue(leftovers().isEmpty())
    }

    @Test
    fun aRebuiltCoreIsReplacedAtStartUp() = runBlocking {
        extra(fetch()).install(core) { _, _ -> }
        val rebuilt = "rebuilt core".toByteArray()
        val f = fetch(manifest(soSha = sha(rebuilt), release = "pokedaisy-v1-b2")).apply { routes["-android-x86_64.so"] = rebuilt }
        assertEquals(1, extra(f).updateInstalled())
        assertTrue(coreFile.readBytes().contentEquals(rebuilt))
        // The same build again: nothing to do.
        assertEquals(0, extra(f).updateInstalled())
    }

    @Test
    fun anUpdateThatFailsKeepsTheInstalledCore() = runBlocking {
        extra(fetch()).install(core) { _, _ -> }
        val bad = fetch(manifest(soSha = sha("rebuilt".toByteArray()))).apply { routes["-android-x86_64.so"] = "tampered".toByteArray() }
        assertEquals(0, extra(bad).updateInstalled())
        assertTrue(coreFile.readBytes().contentEquals(so))
        val offline = FakeFetch().apply { routes["manifest.json"] = UnknownHostException("github.com") }
        assertEquals(0, extra(offline).updateInstalled())
        assertTrue(coreFile.readBytes().contentEquals(so))
    }

    @Test
    fun theUpdateSkipsWhatItCannotOrNeedNotTouch() = runBlocking {
        val f = fetch()
        // Nothing installed: the network is not asked.
        assertEquals(0, extra(f).updateInstalled())
        assertTrue(f.asked.isEmpty())
        assertEquals(0, extra(f, abi = null).updateInstalled())
        // Recorded, but its file is gone; recorded under an id no console offers; no build for this ABI.
        paths.cores.mkdirs()
        File(paths.cores, ExtraCores.RECORD).writeText(
            JSONObject().put("cores", JSONObject()
                .put("pokedaisy_gba", JSONObject().put("sha256", "old"))
                .put("gone_core", JSONObject().put("sha256", "old"))
                .put("pokedaisy_ds", JSONObject().put("sha256", "old"))
                .put("no_sha", JSONObject())
                .put("not_object", 1)).toString(),
        )
        assertEquals(0, extra(f).updateInstalled())
        File(paths.cores, "gone_core_libretro_android.so").writeText("so")
        File(paths.cores, PokeDaisy.DS.fileName).writeText("so")
        assertEquals(0, extra(f).updateInstalled())
        assertTrue(File(paths.cores, PokeDaisy.DS.fileName).readText() == "so")
    }

    @Test
    fun theStartUpUpdateAsksAtMostOnceAWeekAndHonoursRetryAfter() = runBlocking {
        extra(fetch()).install(core) { _, _ -> }
        var now = 1_797_854_400_000L
        val schedule = CheckSchedule(File(root, "online_checks.json")) { now }
        val f = fetch()
        assertEquals(0, ExtraCores(paths, "x86_64", f, schedule = schedule).updateInstalled())
        assertEquals(0, ExtraCores(paths, "x86_64", f, schedule = schedule).updateInstalled())
        assertEquals(1, f.asked.count { it.endsWith("manifest.json") })
        // A week later GitHub answers 429 with Retry-After: recorded, and nothing goes out before it, not even for
        // a core the player picks.
        now += CheckSchedule.INTERVAL_MS
        val limited = FakeFetch().apply { routes["manifest.json"] = HttpError(429, "3600") }
        assertEquals(0, ExtraCores(paths, "x86_64", limited, schedule = schedule).updateInstalled())
        val later = fetch()
        try {
            ExtraCores(paths, "x86_64", later, schedule = schedule).manifest()
            fail("expected the wait to hold")
        } catch (_: CheckSchedule.RateLimitedException) {
        }
        assertTrue(later.asked.isEmpty())
        // A failure without Retry-After is only a failed run.
        now += 3_600_000 + CheckSchedule.INTERVAL_MS
        val offline = FakeFetch().apply { routes["manifest.json"] = UnknownHostException("github.com") }
        assertEquals(0, ExtraCores(paths, "x86_64", offline, schedule = schedule).updateInstalled())
        assertFalse(schedule.due(CheckSchedule.OPTIONAL_CORES))
    }

    @Test
    fun aDamagedRecordCountsAsNothingInstalled() {
        paths.cores.mkdirs()
        File(paths.cores, ExtraCores.RECORD).writeText("{")
        assertFalse(extra(fetch()).anyInstalled())
        File(paths.cores, ExtraCores.RECORD).writeText("{}")
        assertFalse(extra(fetch()).anyInstalled())
    }

    @Test
    fun theDefaultFetchStreamsAndReportsTheStatus() = runBlocking {
        val body = ByteArray(600 * 1024) { (it % 251).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { ex -> ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
        server.createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val out = ByteArrayOutputStream()
            val seen = mutableListOf<Pair<Long, Long>>()
            UrlCoreFetch.fetch("$base/ok", out) { bytes, total -> seen += bytes to total }
            assertTrue(out.toByteArray().contentEquals(body))
            assertEquals(body.size.toLong() to body.size.toLong(), seen.last())
            assertTrue(seen.size > 1)
            try {
                UrlCoreFetch.fetch("$base/missing", ByteArrayOutputStream()) { _, _ -> }
                fail("no error for a 404")
            } catch (e: HttpError) {
                assertEquals(404, e.code)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun theCatalogIsPokeDaisysThreeCores() {
        assertEquals(listOf("pokedaisy_gbc", "pokedaisy_gba", "pokedaisy_ds"), ExtraCores.CORES.map { it.id })
        assertEquals("pokedaisy_gba_libretro", PokeDaisy.GBA.stem)
        // Never the default: last in each list, never recommended.
        for (c in listOf(Console.GB, Console.GBC, Console.GBA, Console.NDS)) {
            assertEquals(CoreSource.OPENEMUX_CORES, c.cores.last().source)
            assertEquals(CoreSource.BUILDBOT, c.cores.first().source)
            assertFalse(c.cores.last().recommended)
        }
    }
}
