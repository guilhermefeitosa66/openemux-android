package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** The refresh runs (issue 1041): what they ask, when they skip, and that a failure keeps the cache. */
class AchievementsSyncTest {
    private val dir = Files.createTempDirectory("cheevos-sync").toFile()

    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    private fun rom(console: Console, name: String, bytes: ByteArray): Rom {
        val file = File(dir, name).apply { writeBytes(bytes) }
        return Rom("${console.id}/$name", console, file, file.nameWithoutExtension)
    }

    private val gba = byteArrayOf(1, 2, 3, 4)
    private val gbaHash get() = md5(gba)

    private fun http(): FakeHttp = FakeHttp()
        .on("API_GetGameList.php", FakeHttp.ok("""[{"ID":42,"NumAchievements":10,"Hashes":["$gbaHash"]}]"""))
        .on("API_GetUserCompletionProgress.php", FakeHttp.ok("""{"Total":1,"Results":[{"GameID":42,"Title":"G","MaxPossible":10,"NumAwarded":3,"NumAwardedHardcore":0}]}"""))
        .on("API_GetGameInfoAndUserProgress.php", FakeHttp.ok(
            """{"Title":"G","NumAchievements":10,"NumAwardedToUser":4,"Achievements":{"1":{"ID":1,"Points":5,"DateEarned":"2026-01-01 00:00:00"},"2":{"ID":2,"Points":10}}}""",
        ))

    private fun client(http: HttpGet) = RaWebApi("player", "KEY", http, { 0L }, {})

    @Test
    fun `a refresh hashes the library, fetches the console list and the progress`() = runBlocking {
        val cache = AchievementsCache(File(dir, "c.json"))
        val http = http()
        val game = rom(Console.GBA, "game.gba", gba)
        val unsupported = rom(Console.NDS, "game.nds", byteArrayOf(9))
        val missing = Rom("GBA/gone.gba", Console.GBA, File(dir, "gone.gba"), "gone")
        assertNull(AchievementsSync.runRefresh(cache, client(http), listOf(game, unsupported, missing), now = { 1000L }))
        assertEquals(RaProgress(42, 10, 3, 0), cache.progressFor(game.file.path))
        assertEquals(2, http.asked.size)
        assertTrue(http.asked[0].contains("i=5"))

        // Within the TTLs nothing is asked again; forced, only the progress.
        http.asked.clear()
        assertNull(AchievementsSync.runRefresh(cache, client(http), listOf(game), now = { 2000L }))
        assertTrue(http.asked.isEmpty())
        assertNull(AchievementsSync.runRefresh(cache, client(http), listOf(game), force = true, now = { 3000L }))
        assertEquals(1, http.asked.size)
        assertTrue(http.asked[0].contains("Completion"))

        // Past the TTLs both are asked again.
        http.asked.clear()
        assertNull(AchievementsSync.runRefresh(cache, client(http), listOf(game), now = { 3000L + AchievementsSync.INDEX_TTL_MS }))
        assertEquals(2, http.asked.size)
        assertTrue(File(dir, "c.json").isFile)
    }

    @Test
    fun `a failure keeps what the cache had`() = runBlocking {
        val cache = AchievementsCache(File(dir, "c.json"))
        val game = rom(Console.GBA, "game.gba", gba)
        AchievementsSync.runRefresh(cache, client(http()), listOf(game), now = { 1000L })
        val offline = FakeHttp().apply { fallback = HttpReply(-1, null) }
        val error = AchievementsSync.runRefresh(cache, client(offline), listOf(game), force = true, now = { 2000L })
        assertEquals(-1, error?.status)
        assertEquals(RaProgress(42, 10, 3, 0), cache.progressFor(game.file.path))
    }

    @Test
    fun `an answer for an account that left is dropped`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        val cache = AchievementsCache(File(dir, "c.json"))
        assertNull(AchievementsSync.runRefresh(cache, client(http()), listOf(game), now = { 1000L }, current = { false }))
        assertNull(cache.indexAge(5, 1000L))
        // The list arrives, the account goes while the progress is on its way.
        var answers = 0
        assertNull(AchievementsSync.runRefresh(cache, client(http()), listOf(game), now = { 1000L }, current = { ++answers < 2 }))
        assertNotNull(cache.indexAge(5, 1000L))
        assertNull(cache.progressAge(1000L))
        assertNull(AchievementsSync.refreshGame(cache, client(http()), 42, current = { false }))
        assertNull(cache.details(42))
    }

    @Test
    fun `a game's list is fetched, and its failure reported`() = runBlocking {
        val cache = AchievementsCache(File(dir, "c.json"))
        assertNull(AchievementsSync.refreshGame(cache, client(http()), 42, now = { 5L }))
        val cached = cache.details(42)!!
        assertEquals(5L, cached.fetchedAt)
        assertEquals(5 to 15, AchievementsSync.points(cached.detail))
        val error = AchievementsSync.refreshGame(cache, client(FakeHttp().on("API_", HttpReply(500, null))), 42)
        assertEquals(500, error?.status)
    }

    @Test
    fun `the badge row puts the latest unlocks first, then the locked ones`() {
        fun a(id: Int, earned: String = "", hardcore: String = "") = RaAchievement(id, "t$id", "", 1, "$id", id, earned, hardcore)
        val detail = RaGameDetail("G", 5, 3, 1, listOf(
            a(1), a(2, earned = "2026-01-01 00:00:00"), a(3), a(4, hardcore = "2026-03-01 00:00:00"), a(5, earned = "2026-02-01 00:00:00"),
        ))
        assertEquals(listOf(4, 5, 2, 1), AchievementsSync.badgeRow(detail, 4).map { it.id })
        assertEquals(listOf(4, 5, 2, 1, 3), AchievementsSync.badgeRow(detail, 10).map { it.id })
    }

    @Test
    fun `the library refreshes only with an account and a key, one game when its copy is old`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        var state = AchievementsState(username = "player", token = "t")
        var clock = 1000L
        val http = http()
        val library = AchievementsLibrary(AchievementsCache(File(dir, "l.json")), { state }, http) { clock }
        assertFalse(state.libraryEnabled)
        assertNull(library.refresh(listOf(game)))
        assertNull(library.refreshGame(game.file.path))
        assertTrue(http.asked.isEmpty())

        state = state.copy(webApiKey = "KEY")
        assertTrue(state.libraryEnabled)
        assertNull(library.refresh(listOf(game)))
        assertFalse(library.refreshing.value)
        assertEquals(RaProgress(42, 10, 3, 0), library.progress(game.file.path))
        // No set for a game the lists do not know.
        assertNull(library.refreshGame("/elsewhere.gba"))

        http.asked.clear()
        assertNull(library.refreshGame(game.file.path))
        assertEquals(1, http.asked.size)
        // Fresh: not asked again unless forced.
        assertNull(library.refreshGame(game.file.path))
        assertEquals(1, http.asked.size)
        clock += AchievementsSync.DETAIL_TTL_MS
        assertNull(library.refreshGame(game.file.path))
        assertEquals(2, http.asked.size)
        assertNull(library.refreshGame(game.file.path, force = true))
        assertEquals(3, http.asked.size)
        assertEquals(RaProgress(42, 10, 4, 0), library.progress(game.file.path))

        // The key removed: nothing shows; signed out: the account's data goes.
        state = state.copy(webApiKey = "")
        assertNull(library.progress(game.file.path))
        state = state.copy(webApiKey = "KEY")
        library.signedOut()
        assertNull(library.cache.details(42))
        assertEquals(RaProgress(42, 10, 0, 0), library.progress(game.file.path))
        // A new account gets a client of its own.
        state = state.copy(username = "other")
        assertNull(library.refresh(listOf(game), force = true))
        assertTrue(http.asked.last().contains("u=other"))
    }

    @Test
    fun `a refused key is reported until an answer goes through or the account leaves`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        var state = AchievementsState(username = "player", token = "t", webApiKey = "BAD")
        val refused = FakeHttp().on("API_", HttpReply(401, null))
        val library = AchievementsLibrary(AchievementsCache(File(dir, "r.json")), { state }, refused) { 1000L }
        assertEquals(401, library.refresh(listOf(game))?.status)
        assertTrue(library.keyRefused.value)
        // Offline is not a refusal: the flag stays as it was.
        val offline = AchievementsLibrary(AchievementsCache(File(dir, "o.json")), { state }, FakeHttp().apply { fallback = HttpReply(-1, null) }) { 1000L }
        assertEquals(-1, offline.refresh(listOf(game))?.status)
        assertFalse(offline.keyRefused.value)
        library.signedOut()
        assertFalse(library.keyRefused.value)

        val good = AchievementsLibrary(AchievementsCache(File(dir, "g.json")), { state }, http()) { 1000L }
        state = state.copy(webApiKey = "KEY")
        assertNull(good.refresh(listOf(game)))
        assertFalse(good.keyRefused.value)
        val forbidden = AchievementsLibrary(AchievementsCache(File(dir, "f.json")), { state }, FakeHttp().on("API_", HttpReply(403, null))) { 1000L }
        forbidden.refresh(listOf(game))
        assertTrue(forbidden.keyRefused.value)
    }

    @Test
    fun `signing out with nothing to forget writes nothing`() = runBlocking {
        val file = File(dir, "quiet.json")
        val library = AchievementsLibrary(AchievementsCache(file), { AchievementsState() }, FakeHttp())
        library.signedOut()
        assertFalse(file.exists())
    }

    @Test
    fun `the web api key is kept only when it looks like one`() {
        assertEquals("AbC123", cleanWebApiKey("  AbC123 \n"))
        assertNull(cleanWebApiKey(""))
        assertNull(cleanWebApiKey("has space"))
        assertNull(cleanWebApiKey("quote\""))
        assertNull(cleanWebApiKey("a".repeat(65)))
        assertFalse(AchievementsState(username = "u", token = "", webApiKey = "k").libraryEnabled)
        assertTrue(AchievementsState(username = "u", token = "t", webApiKey = "k").libraryEnabled)
        assertTrue(AchievementsSync.libraryEnabled(AchievementsState(username = "u", token = "t", webApiKey = "k")))
    }

    private fun extras(): FakeHttp = http()
        .on("API_GetGameHashes.php", FakeHttp.ok("""{"Results":[{"MD5":"aa","Name":"G (USA).gba","PatchUrl":null}]}"""))
        .on("API_GetGameProgression.php", FakeHttp.ok("""{"MedianTimeToBeat":3600,"MedianTimeToMaster":36000}"""))

    @Test
    fun `a game's versions and times are fetched, and their failure reported`() = runBlocking {
        val cache = AchievementsCache(File(dir, "x.json"))
        assertNull(AchievementsSync.refreshVersions(cache, client(extras()), 42, now = { 5L }))
        assertEquals(RaCachedVersions(5, listOf(RaGameVersion("aa", "G (USA).gba", emptyList(), null))), cache.versions(42))
        assertNull(AchievementsSync.refreshTimes(cache, client(extras()), 42, now = { 6L }))
        assertEquals(RaCachedTimes(6, RaGameTimes(3600, null, 36000)), cache.times(42))
        assertTrue(File(dir, "x.json").isFile)
        val broken = client(FakeHttp().on("API_", HttpReply(500, null)))
        assertEquals(500, AchievementsSync.refreshVersions(cache, broken, 42)?.status)
        assertEquals(500, AchievementsSync.refreshTimes(cache, broken, 42)?.status)
        // A failure keeps the copy; an answer for an account that left is dropped.
        assertEquals(5L, cache.versions(42)?.fetchedAt)
        assertNull(AchievementsSync.refreshVersions(cache, client(extras()), 7, current = { false }))
        assertNull(AchievementsSync.refreshTimes(cache, client(extras()), 7, current = { false }))
        assertNull(cache.versions(7))
        assertNull(cache.times(7))
    }

    @Test
    fun `the library fetches versions and times only with a key, and again once a week`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        val other = rom(Console.GBA, "G (Europe).gba", byteArrayOf(7, 7))
        var state = AchievementsState(username = "player", token = "t")
        var clock = 1000L
        val http = extras().on("API_GetGameList.php", FakeHttp.ok("""[{"ID":42,"Title":"G","NumAchievements":10,"Hashes":["$gbaHash"]}]"""))
        val library = AchievementsLibrary(AchievementsCache(File(dir, "w.json")), { state }, http) { clock }
        assertNull(library.refreshVersions(42))
        assertNull(library.refreshTimes(game.file.path))
        assertNull(library.unsupported(other.file.path, other.title))
        assertTrue(http.asked.isEmpty())

        state = state.copy(webApiKey = "KEY")
        assertNull(library.refresh(listOf(game, other)))
        assertEquals(RaUnsupported(42, "G"), library.unsupported(other.file.path, other.title))
        assertNull(library.unsupported(game.file.path, game.title))
        // No set for a game the lists do not know.
        assertNull(library.refreshTimes("/elsewhere.gba"))

        http.asked.clear()
        assertNull(library.refreshVersions(42))
        assertNull(library.refreshTimes(game.file.path))
        assertEquals(2, http.asked.size)
        assertNull(library.refreshVersions(42))
        assertNull(library.refreshTimes(game.file.path))
        assertEquals(2, http.asked.size)
        clock += AchievementsSync.EXTRA_TTL_MS
        assertNull(library.refreshVersions(42))
        assertNull(library.refreshTimes(game.file.path))
        assertEquals(4, http.asked.size)
        assertNull(library.refreshVersions(42, force = true))
        assertNull(library.refreshTimes(game.file.path, force = true))
        assertEquals(6, http.asked.size)
        // A copy from the future (a clock set back) is fetched again.
        clock = 0L
        assertNull(library.refreshVersions(42))
        assertEquals(7, http.asked.size)

        // Signed out: the public data stays.
        library.signedOut()
        assertNotNull(library.cache.versions(42))
        assertNotNull(library.cache.times(42))
    }

    @Test
    fun `a refused key on the new calls is reported too`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        val state = AchievementsState(username = "player", token = "t", webApiKey = "KEY")
        val cache = AchievementsCache(File(dir, "k.json"))
        AchievementsLibrary(cache, { state }, http()) { 1000L }.refresh(listOf(game))
        val library = AchievementsLibrary(cache, { state }, FakeHttp().on("API_", HttpReply(401, null))) { 1000L }
        assertEquals(401, library.refreshVersions(42)?.status)
        assertTrue(library.keyRefused.value)
        assertEquals(401, library.refreshTimes(game.file.path)?.status)
    }

    @Test
    fun `a refresh that went through hands its roms on, and the award reads only while enabled`() = runBlocking {
        val game = rom(Console.GBA, "award.gba", gba)
        var state = AchievementsState(username = "player", token = "t", webApiKey = "KEY")
        val http = FakeHttp()
            .on("API_GetGameList.php", FakeHttp.ok("""[{"ID":42,"NumAchievements":10,"Hashes":["$gbaHash"]}]"""))
            .on("API_GetUserCompletionProgress.php", FakeHttp.ok(
                """{"Total":1,"Results":[{"GameID":42,"Title":"G","MaxPossible":10,"NumAwarded":10,"NumAwardedHardcore":0,"HighestAwardKind":"completed"}]}""",
            ))
        val handed = mutableListOf<List<Rom>>()
        val library = AchievementsLibrary(AchievementsCache(File(dir, "award.json")), { state }, http, { handed += it }) { 1000L }
        assertNull(library.refresh(listOf(game)))
        assertEquals(listOf(listOf(game)), handed)
        assertEquals("completed", library.award(game.file.path))
        state = state.copy(webApiKey = "")
        assertNull(library.award(game.file.path))

        // A failed refresh hands nothing on.
        state = state.copy(webApiKey = "KEY")
        val failing = AchievementsLibrary(AchievementsCache(File(dir, "fail.json")), { state }, FakeHttp().on("API_", HttpReply(500, null)), { handed += it }) { 1000L }
        assertNotNull(failing.refresh(listOf(game)))
        assertEquals(1, handed.size)

        // The account changed while the answer was on its way: the cache still holds the old one's awards.
        val switching = HttpGet { url ->
            if ("Completion" in url) state = state.copy(username = "other")
            http.get(url)
        }
        val moving = AchievementsLibrary(AchievementsCache(File(dir, "switch.json")), { state }, switching, { handed += it }) { 1000L }
        assertNull(moving.refresh(listOf(game)))
        assertEquals(1, handed.size)
    }

    @Test
    fun `game info comes from the cache inside a week, else fetched, and an old copy stands in for a failure`() = runBlocking {
        val game = rom(Console.GBA, "game.gba", gba)
        var state = AchievementsState(username = "player", token = "t", webApiKey = "KEY")
        var clock = 1000L
        val http = http()
            .on("API_GetGameList.php", FakeHttp.ok("""[{"ID":42,"Title":"G","NumAchievements":10,"Hashes":["$gbaHash"]}]"""))
            .on("API_GetGame.php", FakeHttp.ok("""{"Developer":" Camelot ","Publisher":"Nintendo","Genre":"RPG","Released":"2001-08-01 00:00:00","ReleasedAtGranularity":"day"}"""))
        val library = AchievementsLibrary(AchievementsCache(File(dir, "facts.json")), { state }, http) { clock }
        assertTrue(library.signedIn)
        assertNull(library.refresh(listOf(game)))
        assertEquals(42, library.gameIdFor(game.file.path))

        http.asked.clear()
        val facts = RaGameFacts("Camelot", "Nintendo", "RPG", "2001-08-01 00:00:00", "day")
        assertEquals(facts, library.facts(42))
        assertEquals(facts, library.facts(42))
        assertEquals(1, http.asked.size)
        assertTrue(http.asked.single().contains("API_GetGame.php?i=42"))
        assertEquals(RaCachedFacts(1000L, facts), AchievementsCache(File(dir, "facts.json")).apply { load() }.facts(42))

        // Old: fetched again; a failure then gives the old copy, and with none, nothing.
        clock += AchievementsSync.EXTRA_TTL_MS
        http.on("API_GetGame.php", HttpReply(500, null))
        assertEquals(facts, library.facts(42))
        assertEquals(2, http.asked.size)
        assertNull(library.facts(7))
        // Signed out: only a copy, never a request.
        state = state.copy(webApiKey = "")
        assertFalse(library.signedIn)
        assertEquals(facts, library.facts(42))
        assertNull(library.facts(8))
        assertEquals(3, http.asked.size)
    }
}
