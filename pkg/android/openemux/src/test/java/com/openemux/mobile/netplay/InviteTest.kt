package com.openemux.mobile.netplay

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The invite (issue 1278). `netplay/invite_vectors.json` is OpenEmux's `tests/fixtures/netplay/invite_vectors.json`
 * as merged by issue 1283 (commit f050b4de), copied as is: our own synthetic data, MIT. The desktop's
 * `tests/test_netplay_internet.py` reads the same file, so an invite from either app reads the same on the other.
 */
class InviteTest {
    private val vectors = JSONObject(javaClass.getResource("/netplay/invite_vectors.json")!!.readText())

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `every valid vector reads as its region, session and code`() {
        for (vector in vectors.getJSONArray("valid").objects()) {
            val parts = Invite.read(vector.getString("invite"))
            assertEquals(vector.getString("invite"), vector.getString("region"), parts.region)
            assertEquals(vector.getString("invite"), vector.getString("session_id"), parts.sessionId.toHex())
            assertEquals(vector.getString("invite"), vector.getString("code"), parts.code)
        }
    }

    @Test
    fun `the canonical ones are what the encoder writes`() {
        for (vector in vectors.getJSONArray("valid").objects().filterNot { it.has("note") }) {
            assertEquals(vector.getString("invite"), Invite.encode(vector.getString("region"), hex(vector.getString("session_id")), vector.getString("code")))
        }
    }

    @Test
    fun `every invalid vector is refused with its reason`() {
        val invalid = vectors.getJSONArray("invalid").objects()
        assertTrue(invalid.any { it.getString("reason") == "version" })
        for (vector in invalid) {
            val e = assertThrows(vector.getString("invite"), InviteException::class.java) { Invite.read(vector.getString("invite")) }
            assertEquals(vector.getString("invite"), vector.getString("reason"), e.reason.name.lowercase())
        }
    }

    @Test
    fun `every region fits an invite`() {
        for (region in RelayLookup.REGIONS) {
            assertEquals(region, Invite.decode(Invite.encode(region, ByteArray(12) { (it + 1).toByte() }, "K7MQ2P")).region)
        }
    }

    @Test
    fun `decode alone takes any relay name, read only libretro's`() {
        val invite = Invite.encode("relay2", ByteArray(12) { 7 }, "k7m-q2p")
        assertEquals("relay2", Invite.decode(invite).region)
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.read(invite) }.reason)
    }

    @Test
    fun `a letter that is not a version, or a non-ascii text, is invalid`() {
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.decode("X-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC") }.reason)
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.decode("1-MADRÍD-K7M-Q2P-0082-0C20-A1G7-104G-M2RC") }.reason)
        // A code letter outside the code's alphabet (no 0, 1, I, L, O).
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.decode("1-MADRID-K7M-Q2O-0082-0C20-A1G7-104G-M2RC") }.reason)
        // No room for a relay name.
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.decode("1-K7M-Q2P-0082-0C20-A1G7-104G-M2RC") }.reason)
        // A session character outside base32 after the aliases (U).
        assertEquals(InviteException.Reason.INVALID, assertThrows(InviteException::class.java) { Invite.decode("1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RU") }.reason)
    }

    @Test
    fun `the encoder refuses what is not an invite's`() {
        val id = ByteArray(12) { 1 }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("", id, "K7MQ2P") }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("much-too-long-name", id, "K7MQ2P") }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("madrid", ByteArray(12), "K7MQ2P") }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("madrid", ByteArray(11) { 1 }, "K7MQ2P") }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("madrid", id, "K7MQ2") }
        assertThrows(IllegalArgumentException::class.java) { Invite.encode("madrid", id, "K7MQ2O") }
    }

    @Test
    fun `parts compare by value`() {
        val a = Invite.Parts("madrid", ByteArray(12) { 1 }, "K7MQ2P")
        val b = Invite.Parts("madrid", ByteArray(12) { 1 }, "K7MQ2P")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, a.copy(code = "ABCDEF"))
        assertNotEquals(a, a.copy(sessionId = ByteArray(12) { 2 }))
        assertNotEquals(a, a.copy(region = "nyc"))
        assertFalse(a.equals("madrid"))
    }

    @Test
    fun `addresses are not invites`() {
        for (text in listOf(
            "192.168.1.20", "fe80::1", "my-desktop.local", "", "living-room",
            "guilherme-alienware-m16", "living-room-desktop-computer", "1-2-3-4-5-6-7-8-9-10-11-12",
        )) assertFalse(text, Invite.looksLikeInvite(text))
    }

    @Test
    fun `invites and their mangled copies are`() {
        val invite = Invite.encode("madrid", ByteArray(12) { (it + 1).toByte() }, "K7MQ2P")
        assertTrue(Invite.looksLikeInvite(invite))
        assertTrue(Invite.looksLikeInvite(invite.dropLast(3)))
        assertTrue(Invite.looksLikeInvite(invite.lowercase().replace("-", " ")))
        assertTrue(Invite.looksLikeInvite("  $invite"))
    }

    @Test
    fun `an invite pasted with the message's punctuation around it still reads`() {
        val invite = Invite.encode("madrid", ByteArray(12) { (it + 1).toByte() }, "K7MQ2P")
        for (text in listOf("$invite.", "($invite)", "\"$invite\",", "$invite!")) {
            assertTrue(text, Invite.looksLikeInvite(text))
            assertEquals(text, "madrid", Invite.read(text).region)
        }
    }
}
