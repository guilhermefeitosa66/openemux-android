package com.openemux.mobile.netplay

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The join link of the host's QR code (issue 1355). `netplay/link_vectors.json` is OpenEmux's
 * `tests/fixtures/netplay/link_vectors.json` as written by issue 1354, copied as is: our own synthetic data, MIT. The
 * desktop's `tests/test_netplay_link.py` reads the same file, so a QR from either app reads the same on the other.
 */
class JoinLinkTest {
    private val vectors = JSONObject(javaClass.getResource("/netplay/link_vectors.json")!!.readText())

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private val invite = "1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC"

    @Test
    fun `every encode vector is what the writer gives`() {
        for (vector in vectors.getJSONArray("encode").objects()) {
            val link = if (vector.has("invite")) JoinLink.invite(vector.getString("invite"))
                else JoinLink.lan(vector.getString("address"), vector.getString("code"))
            assertEquals(vector.toString(), vector.getString("link"), link)
        }
    }

    @Test
    fun `every valid vector reads as its address and code, or its invite`() {
        for (vector in vectors.getJSONArray("valid").objects()) {
            val expected = if (vector.has("invite")) JoinLink.Target.Internet(vector.getString("invite"))
                else JoinLink.Target.Direct(vector.getString("address"), vector.getString("code"))
            assertEquals(vector.getString("link"), expected, JoinLink.read(vector.getString("link")))
        }
    }

    @Test
    fun `every invalid vector is refused with its reason`() {
        val invalid = vectors.getJSONArray("invalid").objects()
        assertTrue(invalid.any { it.getString("reason") == "version" })
        for (vector in invalid) {
            val e = assertThrows(vector.getString("link"), JoinLinkException::class.java) { JoinLink.read(vector.getString("link")) }
            assertEquals(vector.getString("link"), vector.getString("reason"), e.reason.name.lowercase())
        }
    }

    @Test
    fun `what the writer gives reads back`() {
        assertEquals(JoinLink.Target.Direct("10.0.0.7", "ABCDEF"), JoinLink.read(JoinLink.lan(" 10.0.0.7 ", "abc def")))
        assertEquals(JoinLink.Target.Direct("fe80::1%wlan0", "ABCDEF"), JoinLink.read(JoinLink.lan("fe80::1%wlan0", "ABCDEF")))
        assertEquals(JoinLink.Target.Internet("1 nyc abc def 1zzz zzzz zzzz zzzz zzzz"), JoinLink.read(JoinLink.invite(" 1 nyc abc def 1zzz zzzz zzzz zzzz zzzz ")))
    }

    @Test
    fun `the writer refuses what is not an address, a code or an invite`() {
        assertThrows(IllegalArgumentException::class.java) { JoinLink.lan("", "ABCDEF") }
        assertThrows(IllegalArgumentException::class.java) { JoinLink.lan("a b", "ABCDEF") }
        assertThrows(IllegalArgumentException::class.java) { JoinLink.lan("x".repeat(JoinLink.ADDRESS_MAX + 1), "ABCDEF") }
        assertThrows(IllegalArgumentException::class.java) { JoinLink.lan("10.0.0.7", "ABC") }
        assertThrows(IllegalArgumentException::class.java) { JoinLink.lan("10.0.0.7", "ABCDE0") }
        assertThrows(InviteException::class.java) { JoinLink.invite("1-MADRID-K7M") }
    }

    @Test
    fun `the host's link, or none when there is nothing to carry`() {
        assertEquals("openemux://play?v=1&address=192.168.1.20&code=K7P4QX", JoinLink.host(false, "192.168.1.20", "K7P4QX"))
        assertNull(JoinLink.host(false, null, "K7P4QX"))
        assertNull(JoinLink.host(false, "a b", "K7P4QX"))
        assertNull(JoinLink.host(false, "192.168.1.20", ""))
        assertEquals("openemux://play?v=1&invite=$invite", JoinLink.host(true, "192.168.1.20", "K7P4QX", invite))
        assertNull(JoinLink.host(true, "192.168.1.20", "K7P4QX"))
        assertNull(JoinLink.host(true, null, "", "1-MADRID-K7M"))
    }

    @Test
    fun `a link is read like Python's urlsplit and parse_qs`() {
        // A fragment is not part of the query; tabs and line breaks anywhere are dropped.
        assertEquals(JoinLink.Target.Direct("10.0.0.7", "ABCDEF"), JoinLink.read("openemux://play?v=1&address=10.0.0.7&code=ABCDEF#x"))
        assertEquals(JoinLink.Target.Direct("10.0.0.7", "ABCDEF"), JoinLink.read("openemux://pl\tay?v=1&address=10.0.\n0.7&code=ABCDEF"))
        // Empty pairs are skipped; a name without '=' is a blank value, which a known name refuses.
        assertEquals(JoinLink.Target.Direct("10.0.0.7", "ABCDEF"), JoinLink.read("openemux://play?&v=1&&address=10.0.0.7&code=ABCDEF&flag"))
        assertThrows(JoinLinkException::class.java) { JoinLink.read("openemux://play?v=1&address&code=ABCDEF") }
        // No '//', no query, a port, a scheme that does not start with a letter.
        for (text in listOf("openemux:play?v=1&invite=$invite", "openemux://play", "openemux://play:80?v=1&invite=$invite", "1openemux://play?v=1&invite=$invite", "openemux")) {
            assertEquals(text, JoinLinkException.Reason.INVALID, assertThrows(JoinLinkException::class.java) { JoinLink.read(text) }.reason)
        }
        // An invite in the link that is not one; one given twice.
        assertThrows(JoinLinkException::class.java) { JoinLink.read("openemux://play?v=1&invite=1-MADRID-K7M&invite=$invite") }
    }

    @Test
    fun `percent escapes decode as Python's unquote_plus does`() {
        assertEquals("a b", JoinLink.unquotePlus("a+b"))
        assertEquals("a+b", JoinLink.unquotePlus("a%2Bb"))
        assertEquals("é", JoinLink.unquotePlus("%C3%A9"))
        assertEquals("�", JoinLink.unquotePlus("%C3"))
        assertEquals("%ZZ%4", JoinLink.unquotePlus("%ZZ%4"))
        assertEquals("% 1", JoinLink.unquotePlus("%+1"))
        assertEquals("%-1", JoinLink.unquotePlus("%-1"))
        assertEquals("fe80::1", JoinLink.unquotePlus("fe80%3a%3A1"))
    }
}
