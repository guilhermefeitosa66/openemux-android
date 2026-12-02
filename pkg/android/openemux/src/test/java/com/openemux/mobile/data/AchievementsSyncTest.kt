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
}
