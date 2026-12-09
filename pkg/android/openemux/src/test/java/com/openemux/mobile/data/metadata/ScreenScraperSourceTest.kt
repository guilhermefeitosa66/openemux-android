package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.FakeHttp
import com.openemux.mobile.data.HttpReply
import com.openemux.mobile.data.RomIdentity
import com.openemux.mobile.data.ScreenScraper
import com.openemux.mobile.data.ScreenScraperAccount
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ScreenScraper as a game info source (issue 1280): by its kept id first, then checksum, then name. */
class ScreenScraperSourceTest {
    private val http = FakeHttp()
    private val identity = RomIdentity("ABCD1234", "MD5", "Sun (USA).gba", 1024)
    private val game = GameQuery(Console.GBA, "Sun (USA)", File("/roms/GBA/Sun (USA).gba"))

    private fun jeu(id: String, developer: String) = FakeHttp.ok("""{"response":{"jeu":{"id":"$id","developpeur":{"text":"$developer"},"noms":[{"region":"us","text":"Golden Sun"}]}}}""")

    private fun source(devId: String = "dev", known: RomIdentity? = identity) =
        ScreenScraperSource(ScreenScraper(http, { ScreenScraperAccount() }, devId, "pw", pace = 0), { _, _ -> known })

    @Test
    fun `a match by checksum keeps the id, and the next lookup asks by it alone`() = runBlocking {
        http.on("crc=", jeu("5678", "Camelot"))
        val first = source().lookUp(game, emptyMap(), SourceRun())
        assertEquals(LookupStatus.FOUND, first.status)
        assertEquals(MatchBy.CHECKSUM, first.by)
        assertEquals(mapOf("screenscraper" to "5678"), first.ids)
        assertEquals(mapOf("developer" to "Camelot"), first.fields)

        http.asked.clear()
        http.on("gameid=5678", jeu("5678", "Camelot"))
        val again = source().lookUp(game, first.ids, SourceRun())
        assertEquals(MatchBy.ID, again.by)
        assertEquals(1, http.asked.size)
        val url = http.asked.single()
        assertTrue(url.contains("gameid=5678"))
        assertFalse(url.contains("crc=") || url.contains("romnom=") || url.contains("systemeid="))
    }

    @Test
    fun `a match by name keeps no id, and a stale id is dropped`() = runBlocking {
        http.on("gameid=", HttpReply(404, null))
        http.on("crc=", HttpReply(404, null))
        http.on("jeuInfos.php", jeu("999", "Someone"))
        val byName = source().lookUp(game, mapOf("screenscraper" to "1"), SourceRun())
        assertEquals(MatchBy.NAME, byName.by)
        assertEquals(mapOf("screenscraper" to ""), byName.ids)
        assertEquals(3, http.asked.size)
        // Without a kept id, a name match keeps nothing at all.
        assertTrue(source().lookUp(game, emptyMap(), SourceRun()).ids.isEmpty())
        // A checksum match after a stale id replaces it.
        http.on("crc=", jeu("5678", "Camelot"))
        assertEquals(mapOf("screenscraper" to "5678"), source().lookUp(game, mapOf("screenscraper" to "1"), SourceRun()).ids)
    }

    @Test
    fun `not found drops a kept id, other failures keep it and the quota closes the run`() = runBlocking {
        val notFound = source().lookUp(game, mapOf("screenscraper" to "1"), SourceRun())
        assertEquals(LookupStatus.NOT_FOUND, notFound.status)
        assertEquals(mapOf("screenscraper" to ""), notFound.ids)
        assertTrue(source().lookUp(game, emptyMap(), SourceRun()).ids.isEmpty())

        http.fallback = HttpReply(430, null)
        val run = SourceRun()
        val quota = source().lookUp(game, mapOf("screenscraper" to "1"), run)
        assertEquals(LookupStatus.QUOTA, quota.status)
        assertTrue(quota.ids.isEmpty())
        assertTrue(run.closed)
        http.fallback = HttpReply(-1, null)
        val offline = SourceRun()
        assertEquals(LookupStatus.ERROR, source().lookUp(game, emptyMap(), offline).status)
        assertFalse(offline.closed)
        // A refused account, and no developer account at all, say so rather than "no answer".
        http.fallback = HttpReply(401, null)
        assertEquals(LookupStatus.REFUSED, source().lookUp(game, emptyMap(), SourceRun()).status)
        assertEquals(LookupStatus.REFUSED, source(devId = "").lookUp(game, emptyMap(), SourceRun()).status)
    }

    @Test
    fun `asked by id alone, the dump's own fields are left out, unless ScreenScraper names the dump`() = runBlocking {
        val roms = ""","roms":[{"romserial":"AGS-J","romfilename":"Sun (Japan) (Rev 1).gba","hack":"1","regions":{"regions_en":["Japan"]}}]"""
        http.on("gameid=5678", FakeHttp.ok("""{"response":{"jeu":{"id":"5678","developpeur":{"text":"Camelot"}$roms}}}"""))
        val byId = source().lookUp(game, mapOf("screenscraper" to "5678"), SourceRun())
        assertEquals(mapOf("developer" to "Camelot"), byId.fields)
        http.on("crc=", FakeHttp.ok("""{"response":{"jeu":{"id":"5678","developpeur":{"text":"Camelot"}$roms}}}"""))
        val byChecksum = source().lookUp(game, emptyMap(), SourceRun())
        assertEquals("Japan", byChecksum.fields["region"])
        http.on("gameid=77", FakeHttp.ok("""{"response":{"jeu":{"id":"77","rom":{"romserial":"AGS-E"}}}}"""))
        assertEquals(mapOf("product_code" to "AGS-E"), source().lookUp(game, mapOf("screenscraper" to "77"), SourceRun()).fields)
    }

    @Test
    fun `arcade and patches go by name, and no account makes it unavailable`() = runBlocking {
        http.on("jeuInfos.php", jeu("1", "Capcom"))
        assertEquals(MatchBy.NAME, source().lookUp(GameQuery(Console.ARCADE, "sf2", File("/roms/ARCADE/sf2.zip")), emptyMap(), SourceRun()).by)
        assertTrue(http.asked.last().contains("romnom=sf2.zip"))
        assertEquals(MatchBy.NAME, source().lookUp(GameQuery(Console.GBA, "Sun Hack", null), emptyMap(), SourceRun()).by)
        assertTrue(http.asked.last().contains("romnom=Sun+Hack"))
        // A file that cannot be read is asked for by name.
        assertEquals(MatchBy.NAME, source(known = null).lookUp(game, emptyMap(), SourceRun()).by)
        assertNull(source().unavailable())
        assertEquals(Unavailable.NO_ACCOUNT, source(devId = "").unavailable())
    }

    @Test
    fun `the game id is ScreenScraper's digits or nothing`() {
        assertEquals("12", ScreenScraperSource.gameId(org.json.JSONObject().put("id", 12)))
        assertEquals("", ScreenScraperSource.gameId(org.json.JSONObject().put("id", "x1")))
        assertEquals("", ScreenScraperSource.gameId(org.json.JSONObject()))
    }
}
