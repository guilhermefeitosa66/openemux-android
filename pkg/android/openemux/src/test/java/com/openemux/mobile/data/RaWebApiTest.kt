package com.openemux.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The Web API client (issue 1041): what it asks, how it reads the answers, and that the key never leaks. */
class RaWebApiTest {
    private val key = "SECRETkey123"

    private fun api(http: HttpGet, clock: () -> Long = { 0L }, pause: suspend (Long) -> Unit = {}) =
        RaWebApi(" player ", " $key ", http, clock, pause)

    private suspend fun failure(block: suspend () -> Unit): RaWebError {
        try {
            block()
        } catch (e: RaWebError) {
            return e
        }
        fail("no error")
        throw AssertionError()
    }

    @Test
    fun `the game list maps hashes to games and counts achievements`() = runBlocking {
        val http = FakeHttp().on(
            "API_GetGameList.php",
            FakeHttp.ok("""[{"ID":1,"NumAchievements":"24","Hashes":["ABC","def",""]},{"ID":"2","NumAchievements":3},{"ID":0},"junk",{"ID":3,"Hashes":[5]}]"""),
        )
        val list = api(http).gameList(7)
        assertEquals(mapOf("abc" to 1, "def" to 1), list.hashes)
        assertEquals(mapOf(1 to 24, 2 to 3, 3 to 0), list.totals)
        val url = http.asked.single()
        assertTrue(url.startsWith("https://retroachievements.org/API/API_GetGameList.php?"))
        assertTrue(url.contains("i=7") && url.contains("h=1") && url.contains("f=1") && url.endsWith("y=$key"))
    }

    @Test
    fun `completion progress pages until the total is reached`() = runBlocking {
        val replies = ArrayDeque(listOf(
            """{"Total":3,"Results":[{"GameID":1,"Title":"A","MaxPossible":10,"NumAwarded":4,"NumAwardedHardcore":2,"HighestAwardKind":"beaten-hardcore"},{"GameID":0}]}""",
            """{"Total":3,"Results":[{"GameID":"2","Title":"B","MaxPossible":"5","NumAwarded":5,"NumAwardedHardcore":null,"HighestAwardKind":null},"x"]}""",
        ))
        val asked = mutableListOf<String>()
        val http = HttpGet { url -> asked += url; FakeHttp.ok(replies.removeFirst()) }
        val games = api(http).completionProgress()
        // The highest award is kept (issue 1177); null when there is none.
        assertEquals(RaGameProgress("A", 10, 4, 2, "beaten-hardcore"), games[1])
        assertEquals(RaGameProgress("B", 5, 5, 0), games[2])
        assertEquals(2, asked.size)
        assertTrue(asked[0].contains("u=player") && asked[0].contains("c=500") && asked[0].contains("o=0"))
        assertTrue(asked[1].contains("o=2"))
    }

    @Test
    fun `completion progress stops on an empty page and on the page cap`() = runBlocking {
        val empty = FakeHttp().on("Completion", FakeHttp.ok("""{"Total":99}"""))
        assertTrue(api(empty).completionProgress().isEmpty())
        var calls = 0
        val endless = HttpGet { calls++; FakeHttp.ok("""{"Total":999999,"Results":[{"GameID":$calls}]}""") }
        assertEquals(RaWebApi.MAX_PAGES, api(endless).completionProgress().size)
        assertEquals(RaWebApi.MAX_PAGES, calls)
    }

    @Test
    fun `a game's progress lists achievements in display order`() = runBlocking {
        val http = FakeHttp().on("API_GetGameInfoAndUserProgress.php", FakeHttp.ok(
            """{"Title":"Game","NumAchievements":0,"NumAwardedToUser":1,"NumAwardedToUserHardcore":1,"Achievements":{
              "9":{"ID":9,"Title":"Second","Description":"d2","Points":10,"BadgeName":"222","DisplayOrder":2},
              "5":{"ID":5,"Title":"First","Description":"d1","Points":5,"BadgeName":"111","DisplayOrder":1,"DateEarned":"2026-11-30 10:00:00","DateEarnedHardcore":"2026-11-30 10:00:00"},
              "bad":3}}""",
        ))
        val detail = api(http).gameProgress(42)
        assertEquals("Game", detail.title)
        // NumAchievements 0: the list's own size.
        assertEquals(2, detail.total)
        assertEquals(listOf("First", "Second"), detail.achievements.map { it.title })
        val first = detail.achievements[0]
        assertTrue(first.unlocked && first.hardcore)
        assertEquals("2026-11-30 10:00:00", first.unlockedAt)
        assertFalse(detail.achievements[1].unlocked)
        assertTrue(http.asked.single().contains("g=42"))
    }

    @Test
    fun `an achievements array is read too, and a softcore unlock is not hardcore`() = runBlocking {
        val http = FakeHttp().on("GameInfo", FakeHttp.ok(
            """{"Title":"G","NumAchievements":5,"Achievements":[{"ID":1,"Title":"T","DateEarned":"2026-01-02 03:04:05"},7]}""",
        ))
        val detail = api(http).gameProgress(1)
        assertEquals(5, detail.total)
        val a = detail.achievements.single()
        assertTrue(a.unlocked)
        assertFalse(a.hardcore)
        assertEquals("2026-01-02 03:04:05", a.unlockedAt)
        val none = api(FakeHttp().on("GameInfo", FakeHttp.ok("""{"Title":"G"}"""))).gameProgress(1)
        assertTrue(none.achievements.isEmpty())
    }

    @Test
    fun `errors say what failed and never carry the key`() = runBlocking {
        val noKey = RaWebApi("u", "  ", FakeHttp())
        assertEquals("No Web API key", failure { noKey.gameList(1) }.message)
        val offline = failure { api(FakeHttp().apply { fallback = HttpReply(-1, null) }).gameList(1) }
        assertEquals(-1, offline.status)
        val limited = failure { api(FakeHttp().on("API_", HttpReply(429, null))).completionProgress() }
        assertEquals(429, limited.status)
        val empty = failure { api(FakeHttp().on("API_", HttpReply(200, null))).gameProgress(1) }
        assertEquals("Empty answer", empty.message)
        for (e in listOf(offline, limited, empty)) assertFalse(e.message.orEmpty().contains(key))
        val garbage = FakeHttp().on("API_", FakeHttp.ok("<html>"))
        assertEquals("Unexpected answer", failure { api(garbage).gameList(1) }.message)
        assertEquals("Unexpected answer", failure { api(garbage).completionProgress() }.message)
        assertEquals("Unexpected answer", failure { api(garbage).gameProgress(1) }.message)
    }

    @Test
    fun `calls are spaced out`() = runBlocking {
        var now = 1000L
        val waits = mutableListOf<Long>()
        val client = api(FakeHttp().on("API_", FakeHttp.ok("[]")), { now }, { waits += it; now += it })
        client.gameList(1)
        now += 100
        client.gameList(2)
        now += 900
        client.gameList(3)
        assertEquals(listOf(400L), waits)
    }

    @Test
    fun `badge urls take plain names only`() {
        assertEquals("https://media.retroachievements.org/Badge/12345.png", RaWebApi.badgeUrl("12345"))
        assertEquals("https://media.retroachievements.org/Badge/12345_lock.png", RaWebApi.badgeUrl("12345", locked = true))
        assertNull(RaWebApi.badgeUrl(""))
        assertNull(RaWebApi.badgeUrl("../evil"))
        assertNull(RaWebApi.badgeUrl("a b"))
    }

    @Test
    fun `json helpers read numbers and text however they come`() {
        val o = org.json.JSONObject("""{"a":"12","b":3.0,"c":"x","d":null,"e":7}""")
        assertEquals(12, o.intOf("a"))
        assertEquals(3, o.intOf("b"))
        assertEquals(0, o.intOf("c"))
        assertEquals(0, o.intOf("d"))
        assertEquals("", o.stringOf("d"))
        assertEquals("7", o.stringOf("e"))
        assertEquals("", o.stringOf("missing"))
    }

    @Test
    fun `the game list keeps each game's title`() = runBlocking {
        val http = FakeHttp().on("API_GetGameList.php", FakeHttp.ok("""[{"ID":1,"Title":"Sonic the Hedgehog"},{"ID":2,"Title":" "},{"ID":3}]"""))
        assertEquals(mapOf(1 to "Sonic the Hedgehog"), api(http).gameList(1).titles)
    }

    @Test
    fun `a game's supported versions keep https patch links only`() = runBlocking {
        val http = FakeHttp().on("API_GetGameHashes.php", FakeHttp.ok(
            """{"Results":[
              {"MD5":"ABC","Name":"Game (USA).md","Labels":["nointro",3],"PatchUrl":null},
              {"MD5":"def","Name":"Game (Europe).md","Labels":[],"PatchUrl":"https://github.com/RetroAchievements/RAPatches/raw/main/MD/1.zip"},
              {"MD5":"g","Name":"Game (Japan).md","PatchUrl":"http://example.com/p.zip"},
              {"MD5":"h","Name":"  "},
              "junk"]}""",
        ))
        val list = api(http).gameHashes(7)
        assertEquals(listOf(
            RaGameVersion("abc", "Game (USA).md", listOf("nointro"), null),
            RaGameVersion("def", "Game (Europe).md", emptyList(), "https://github.com/RetroAchievements/RAPatches/raw/main/MD/1.zip"),
            RaGameVersion("g", "Game (Japan).md", emptyList(), null),
        ), list)
        assertTrue(http.asked.single().contains("i=7"))
        assertTrue(api(FakeHttp().on("Hashes", FakeHttp.ok("{}"))).gameHashes(1).isEmpty())
    }

    @Test
    fun `patch links are plain https urls or nothing`() {
        assertEquals("https://x.org/p.zip", RaWebApi.safePatchUrl(" https://x.org/p.zip "))
        assertEquals("HTTPS://x.org/p", RaWebApi.safePatchUrl("HTTPS://x.org/p"))
        assertNull(RaWebApi.safePatchUrl(""))
        assertNull(RaWebApi.safePatchUrl("https://"))
        assertNull(RaWebApi.safePatchUrl("javascript:alert(1)"))
        assertNull(RaWebApi.safePatchUrl("file:///sdcard/x"))
        assertNull(RaWebApi.safePatchUrl("https://x.org/a b"))
        assertNull(RaWebApi.safePatchUrl("https://x.org/a\u0001"))
    }

    @Test
    fun `a game's median times are read in seconds, softcore beat first`() = runBlocking {
        val http = FakeHttp().on("API_GetGameProgression.php", FakeHttp.ok(
            """{"MedianTimeToBeat":"18000","MedianTimeToBeatHardcore":20000,"MedianTimeToComplete":64800.0,"MedianTimeToMaster":null}""",
        ))
        assertEquals(RaGameTimes(18000, 64800, null), api(http).gameTimes(9))
        assertTrue(http.asked.single().contains("i=9"))
        val hardcoreOnly = FakeHttp().on("Progression", FakeHttp.ok("""{"MedianTimeToBeat":0,"MedianTimeToBeatHardcore":2700}"""))
        assertEquals(RaGameTimes(2700, null, null), api(hardcoreOnly).gameTimes(1))
        val none = api(FakeHttp().on("Progression", FakeHttp.ok("""{"MedianTimeToBeat":-5,"MedianTimeToMaster":"x"}"""))).gameTimes(1)
        assertTrue(none.isEmpty)
        assertFalse(RaGameTimes(null, null, 1).isEmpty)
    }

    @Test
    fun `the new calls fail like the others`() = runBlocking {
        val garbage = FakeHttp().on("API_", FakeHttp.ok("<html>"))
        assertEquals("Unexpected answer", failure { api(garbage).gameHashes(1) }.message)
        assertEquals("Unexpected answer", failure { api(garbage).gameTimes(1) }.message)
        val offline = FakeHttp().apply { fallback = HttpReply(-1, null) }
        assertEquals(-1, failure { api(offline).gameHashes(1) }.status)
        assertEquals(-1, failure { api(offline).gameTimes(1) }.status)
    }

    @Test
    fun `a game's summary is read, and an odd answer is an error`() = runBlocking {
        val http = FakeHttp().on("API_GetGame.php", FakeHttp.ok("""{"Developer":"Camelot","Publisher":null,"Genre":"RPG","Released":"2001","ReleasedAtGranularity":"year"}"""))
        assertEquals(RaGameFacts("Camelot", "", "RPG", "2001", "year"), api(http).gameFacts(42))
        assertTrue(http.asked.single().contains("i=42"))
        val odd = FakeHttp().on("API_GetGame.php", FakeHttp.ok("[]"))
        assertEquals("Unexpected answer", failure { api(odd).gameFacts(1) }.message)
    }
}
