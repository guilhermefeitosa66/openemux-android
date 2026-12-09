package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The library's achievements cache (issue 1041): what it remembers, which answer wins, and that it survives a restart. */
class AchievementsCacheTest {
    private val dir = Files.createTempDirectory("cheevos-cache").toFile()
    private val file = File(dir, "achievements/cache.json")

    private fun detail(awarded: Int, total: Int = 4) = RaGameDetail(
        "Game", total, awarded, 0,
        listOf(RaAchievement(1, "A", "first", 5, "111", 1, "2026-11-01 00:00:00", ""), RaAchievement(2, "B", "", 10, "222", 2, "", "")),
    )

    @Test
    fun `a rom's hash is known while its size and date stay`() {
        val cache = AchievementsCache(file)
        assertEquals(false to null, cache.hashFor("/r/a.nes", 10, 1))
        cache.rememberHash("/r/a.nes", 7, 10, 1, "abc")
        assertEquals(true to "abc", cache.hashFor("/r/a.nes", 10, 1))
        assertEquals(false to null, cache.hashFor("/r/a.nes", 11, 1))
        assertEquals(false to null, cache.hashFor("/r/a.nes", 10, 2))
        cache.rememberHash("/r/b.nes", 7, 10, 1, null)
        assertEquals(true to null, cache.hashFor("/r/b.nes", 10, 1))
        assertNull(cache.gameIdFor("/r/b.nes"))
        assertNull(cache.gameIdFor("/r/none.nes"))
    }

    @Test
    fun `progress comes from the newest answer`() {
        val cache = AchievementsCache(file)
        cache.rememberHash("/r/a.nes", 7, 10, 1, "abc")
        // Known to the cache but no list for its console yet: no set.
        assertNull(cache.progressFor("/r/a.nes"))
        cache.setIndex(7, RaGameList(mapOf("abc" to 42), mapOf(42 to 4)), 100)
        assertEquals(RaProgress(42, 4, 0, 0), cache.progressFor("/r/a.nes"))
        cache.setProgress(mapOf(42 to RaGameProgress("Game", 0, 1, 1)), 200)
        // A total of 0 in the completion list falls back on the console list's.
        assertEquals(RaProgress(42, 4, 1, 1), cache.progressFor("/r/a.nes"))
        cache.setDetails(42, detail(2), 300)
        assertEquals(RaProgress(42, 4, 2, 0), cache.progressFor("/r/a.nes"))
        // A whole-library refresh after the page was opened knows more.
        cache.setProgress(mapOf(42 to RaGameProgress("Game", 4, 3, 0)), 400)
        assertEquals(RaProgress(42, 4, 3, 0), cache.progressFor("/r/a.nes"))
        assertEquals(300L, cache.details(42)?.fetchedAt)
    }

    @Test
    fun `a game in the list without achievements has no progress`() {
        val cache = AchievementsCache(file)
        cache.rememberHash("/r/a.nes", 7, 10, 1, "abc")
        cache.setIndex(7, RaGameList(mapOf("abc" to 42), mapOf(42 to 0)), 100)
        assertNull(cache.progressFor("/r/a.nes"))
    }

    @Test
    fun `ages, forgetting files and signing out`() {
        val cache = AchievementsCache(file)
        assertNull(cache.indexAge(7, 1000))
        assertNull(cache.progressAge(1000))
        cache.setIndex(7, RaGameList(emptyMap(), emptyMap()), 400)
        assertEquals(600L, cache.indexAge(7, 1000))
        cache.rememberHash("/r/a.nes", 7, 1, 1, "x")
        cache.rememberHash("/r/b.nes", 7, 1, 1, "y")
        val before = cache.revision.value
        cache.keepOnly(setOf("/r/a.nes", "/r/a.nes"))
        assertTrue(cache.revision.value > before)
        assertEquals(false to null, cache.hashFor("/r/b.nes", 1, 1))
        val same = cache.revision.value
        cache.keepOnly(setOf("/r/a.nes"))
        assertEquals(same, cache.revision.value)

        // Hashes are quiet until the run is over, then one change for all of them.
        val hashing = cache.revision.value
        cache.rememberHash("/r/c.nes", 7, 1, 1, "z")
        assertEquals(hashing, cache.revision.value)
        cache.markChanged()
        assertEquals(hashing + 1, cache.revision.value)
        assertTrue(cache.keepOnly(setOf("/r/a.nes")))
        assertFalse(cache.keepOnly(setOf("/r/a.nes")))

        val quiet = cache.revision.value
        assertFalse(cache.clearProgress())
        assertEquals(quiet, cache.revision.value)
        cache.setProgress(mapOf(1 to RaGameProgress("t", 1, 1, 0)), 500)
        cache.setDetails(1, detail(1), 500)
        assertEquals(500L, cache.progressAge(1000))
        assertTrue(cache.clearProgress())
        assertNull(cache.progressAge(1000))
        assertNull(cache.details(1))
        // The public list stays.
        assertEquals(600L, cache.indexAge(7, 1000))
    }

    @Test
    fun `everything survives a save and a reload`() {
        val cache = AchievementsCache(file)
        cache.rememberHash("/r/a.nes", 7, 10, 1, "abc")
        cache.rememberHash("/r/none.nes", 7, 3, 4, null)
        cache.setIndex(7, RaGameList(mapOf("abc" to 42), mapOf(42 to 4)), 100)
        cache.setProgress(mapOf(42 to RaGameProgress("Game", 4, 1, 1)), 200)
        cache.setDetails(42, detail(2), 300)
        cache.save()

        val again = AchievementsCache(file).apply { load() }
        assertEquals(true to "abc", again.hashFor("/r/a.nes", 10, 1))
        assertEquals(true to null, again.hashFor("/r/none.nes", 3, 4))
        assertEquals(RaProgress(42, 4, 2, 0), again.progressFor("/r/a.nes"))
        assertEquals(200L - 0, 400L - again.progressAge(400)!!)
        assertEquals(detail(2), again.details(42)?.detail)
        assertEquals(300L, again.details(42)?.fetchedAt)
        // A second save replaces the file.
        again.save()
        assertTrue(file.isFile)
        assertFalse(File(file.path + ".tmp").exists())
    }

    @Test
    fun `a missing or damaged file is an empty cache`() {
        AchievementsCache(file).apply { load() }.let { assertNull(it.progressAge(0)) }
        file.parentFile!!.mkdirs()
        file.writeText("{not json")
        val damaged = AchievementsCache(file).apply { load() }
        assertNull(damaged.progressAge(0))
        file.writeText("""{"roms":{"/a":"x"},"index":{"x":{},"7":{"hashes":{"a":1},"totals":{"n":1,"1":2}},"8":1},"games":{"x":{},"1":2,"2":{"total":3}},"details":{"x":{},"3":{"achievements":[1,{"id":4}]},"4":5}}""")
        val odd = AchievementsCache(file).apply { load() }
        assertEquals(1, odd.details(3)?.detail?.achievements?.size)
        assertNull(odd.details(4))
    }

    @Test
    fun `a save that cannot write is quiet`() {
        val blocked = File(dir, "blocked")
        blocked.writeText("a file where the folder should be")
        AchievementsCache(File(blocked, "cache.json")).save()
        // A folder where the file goes: unreadable, still an empty cache.
        val folder = File(dir, "folder.json").apply { mkdirs() }
        AchievementsCache(folder).apply { load() }.let { assertNull(it.progressAge(0)) }
    }

    @Test
    fun `progress fractions and mastery`() {
        assertEquals(0.5f, RaProgress(1, 4, 2, 0).fraction)
        assertEquals(0f, RaProgress(1, 0, 2, 0).fraction)
        assertEquals(1f, RaProgress(1, 2, 5, 0).fraction)
        assertTrue(RaProgress(1, 2, 2, 0).mastered)
        assertFalse(RaProgress(1, 0, 0, 0).mastered)
        assertFalse(RaProgress(1, 3, 2, 0).mastered)
    }

    @Test
    fun `an unrecognized file that names a game with a set is an unsupported version`() {
        val cache = AchievementsCache(file)
        val titles = mapOf(42 to "Sonic the Hedgehog", 43 to "Empty Game")
        // Not hashed yet, then no hash, then no list for the console: nothing to say.
        assertNull(cache.unsupportedFor("/r/Sonic the Hedgehog (Europe).md", "Sonic the Hedgehog"))
        cache.rememberHash("/r/none.md", 1, 1, 1, null)
        assertNull(cache.unsupportedFor("/r/none.md", "Sonic the Hedgehog"))
        cache.rememberHash("/r/Sonic the Hedgehog (Europe).md", 1, 1, 1, "bad")
        assertNull(cache.unsupportedFor("/r/Sonic the Hedgehog (Europe).md", "Sonic the Hedgehog"))
        cache.setIndex(1, RaGameList(mapOf("good" to 42), mapOf(42 to 30, 43 to 0), titles), 100)
        assertEquals(RaUnsupported(42, "Sonic the Hedgehog"), cache.unsupportedFor("/r/Sonic the Hedgehog (Europe).md", "Whatever"))
        // A recognized file is not unsupported; a title with no set or no match says nothing.
        cache.rememberHash("/r/ok.md", 1, 1, 1, "good")
        assertNull(cache.unsupportedFor("/r/ok.md", "Sonic the Hedgehog"))
        cache.rememberHash("/r/empty.md", 1, 1, 1, "x")
        assertNull(cache.unsupportedFor("/r/empty.md", "Empty Game"))
        assertNull(cache.unsupportedFor("/r/empty.md", "Homebrew"))
    }

    @Test
    fun `versions and times are public data, kept on sign-out and across a restart`() {
        val cache = AchievementsCache(file)
        val versions = listOf(RaGameVersion("abc", "Game (USA).md", listOf("nointro"), "https://x.org/p.zip"), RaGameVersion("d", "Game (EU).md", emptyList(), null))
        assertNull(cache.versions(42))
        assertNull(cache.times(42))
        val before = cache.revision.value
        cache.setVersions(42, versions, 100)
        cache.setTimes(42, RaGameTimes(18000, null, 72000), 200)
        assertEquals(before + 2, cache.revision.value)
        cache.setIndex(1, RaGameList(mapOf("abc" to 42), mapOf(42 to 3), mapOf(42 to "Game")), 50)
        cache.setProgress(mapOf(42 to RaGameProgress("Game", 3, 1, 0)), 60)
        assertTrue(cache.clearProgress())
        assertEquals(versions, cache.versions(42)?.versions)
        cache.save()

        val again = AchievementsCache(file).apply { load() }
        assertEquals(RaCachedVersions(100, versions), again.versions(42))
        assertEquals(RaCachedTimes(200, RaGameTimes(18000, null, 72000)), again.times(42))
        // The titles came back with their list, which is still fresh.
        assertEquals(50L, again.indexAge(1, 100))
        again.rememberHash("/r/Game (Japan).md", 1, 1, 1, "zzz")
        assertEquals(RaUnsupported(42, "Game"), again.unsupportedFor("/r/Game (Japan).md", "Game"))
    }

    @Test
    fun `a list saved before titles were kept is fetched again, and odd entries are skipped`() {
        file.parentFile!!.mkdirs()
        file.writeText("""{"index":{"7":{"fetchedAt":900,"hashes":{"a":1},"totals":{"1":2}},"8":{"fetchedAt":900,"titles":{"1":"T","x":"y"}}},
            "versions":{"x":{},"1":2,"3":{"fetchedAt":5,"list":[1,{"name":"N","labels":["a",2],"patch":"http://no"},{"md5":"m","name":"O"}]},"4":{"fetchedAt":6}},
            "times":{"x":{},"1":2,"3":{"fetchedAt":7,"beat":60,"complete":0}}}""")
        val cache = AchievementsCache(file).apply { load() }
        assertEquals(1000L, cache.indexAge(7, 1000))
        assertEquals(100L, cache.indexAge(8, 1000))
        assertEquals(listOf(RaGameVersion("", "N", listOf("a"), null), RaGameVersion("m", "O", emptyList(), null)), cache.versions(3)?.versions)
        assertEquals(RaCachedVersions(6, emptyList()), cache.versions(4))
        assertEquals(RaCachedTimes(7, RaGameTimes(60, null, null)), cache.times(3))
        assertNull(cache.times(1))

    }

    @Test
    fun `a game's highest award is known by its rom and survives a reload`() {
        val cache = AchievementsCache(file)
        cache.rememberHash("/r/a.nes", 7, 10, 1, "abc")
        cache.rememberHash("/r/b.nes", 7, 10, 1, "def")
        assertNull(cache.awardFor("/r/a.nes"))
        cache.setIndex(7, RaGameList(mapOf("abc" to 42, "def" to 43), mapOf(42 to 4, 43 to 4)), 1)
        cache.setProgress(mapOf(42 to RaGameProgress("G", 4, 4, 4, "mastered"), 43 to RaGameProgress("H", 4, 1, 0)), 1)
        assertEquals("mastered", cache.awardFor("/r/a.nes"))
        assertNull(cache.awardFor("/r/b.nes"))
        assertNull(cache.awardFor("/r/none.nes"))
        cache.save()
        val again = AchievementsCache(file).apply { load() }
        assertEquals("mastered", again.awardFor("/r/a.nes"))
        assertNull(again.awardFor("/r/b.nes"))
    }

    @Test
    fun `game info summaries survive a reload, malformed ones are skipped`() {
        val cache = AchievementsCache(file)
        cache.setFacts(42, RaGameFacts("Camelot", "Nintendo", "RPG", "2001-08-01", "day"), 9)
        cache.save()
        assertEquals(RaCachedFacts(9, RaGameFacts("Camelot", "Nintendo", "RPG", "2001-08-01", "day")), AchievementsCache(file).apply { load() }.facts(42))
        file.writeText("""{"facts":{"x":{},"1":2,"3":{"fetchedAt":4,"developer":5}}}""")
        val odd = AchievementsCache(file).apply { load() }
        assertEquals(RaCachedFacts(4, RaGameFacts(developer = "5")), odd.facts(3))
        assertNull(odd.facts(1))
    }
}
