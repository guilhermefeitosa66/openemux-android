package com.openemux.mobile.netplay

import java.math.BigInteger
import java.util.Locale

/**
 * The invite of a game over the internet (issue 1278): what the host sends the other player by message,
 * `1-MADRID-K7P-4QX-HX4K-…`. The format is the desktop's (`encode_invite`/`decode_invite` in OpenEmux's
 * `core/netplay_relay.py`, issue 1283), pinned on both sides by the same test vectors: the version, the relay's
 * region, the one-time code and the relay's 12-byte session in Crockford's base32. Case, spaces and dashes do not
 * matter; I and L in the session read as 1, O as 0.
 */
object Invite {
    const val VERSION = '1'
    /** Crockford's base32: no I, L, O or U, which read as 1, 1, 0 and V. */
    private const val BASE32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    /** 12 bytes = 96 bits = 19.2 base32 characters. */
    private const val SESSION_CHARS = 20
    private val RELAY = Regex("[A-Z0-9]{1,12}")
    private val INVITE_START = Regex("""^\s*[0-9][\s\-]+[A-Za-z]""")

    /** An invite read back: the relay's region (lower case), its session and the code the check proves. */
    data class Parts(val region: String, val sessionId: ByteArray, val code: String) {
        override fun equals(other: Any?) =
            other is Parts && region == other.region && sessionId.contentEquals(other.sessionId) && code == other.code

        override fun hashCode() = (region.hashCode() * 31 + sessionId.contentHashCode()) * 31 + code.hashCode()
    }

    /**
     * The invite of [sessionId] on [region]'s relay with the one-time [code]. [region] is letters and digits, twelve at
     * most; the version comes first, so a later format is refused by name rather than misread.
     */
    fun encode(region: String, sessionId: ByteArray, code: String): String {
        val relay = region.uppercase(Locale.ROOT)
        require(RELAY.matches(relay)) { "a relay name is 1 to 12 letters or digits" }
        val session = base32(Relay.checkId(sessionId))
        val normalized = NetplayCheck.normalizeCode(code)
        require(normalized.length == NetplayCode.LENGTH && normalized.all { it in NetplayCode.ALPHABET }) { "not a one-time code" }
        val groups = session.chunked(4)
        return (listOf(VERSION.toString(), relay, NetplayCode.format(normalized)) + groups).joinToString("-")
    }

    /** [text] without the punctuation a message puts around a pasted invite ("Join: (1-MADRID-…)."). */
    fun clean(text: String): String = text.trim().trimEnd('.', ',', ';', '!', '?', ')', '"', '\'').trimStart('(', '"', '\'').trim()

    /** The parts of an invite as typed or pasted; throws [InviteException] (`VERSION` for a newer format). */
    fun decode(text: String): Parts {
        val flat = clean(text).filterNot { it == '-' || it.isWhitespace() }.uppercase(Locale.ROOT)
        if (flat.isEmpty() || !flat.all { it in 'A'..'Z' || it in '0'..'9' }) throw InviteException(InviteException.Reason.INVALID)
        if (flat[0] != VERSION) {
            throw InviteException(if (flat[0].isDigit()) InviteException.Reason.VERSION else InviteException.Reason.INVALID)
        }
        val body = flat.substring(1)
        if (body.length < NetplayCode.LENGTH + SESSION_CHARS + 1) throw InviteException(InviteException.Reason.INVALID)
        val sessionText = body.takeLast(SESSION_CHARS)
        val code = body.dropLast(SESSION_CHARS).takeLast(NetplayCode.LENGTH)
        val relay = body.dropLast(SESSION_CHARS + NetplayCode.LENGTH)
        if (!RELAY.matches(relay) || !code.all { it in NetplayCode.ALPHABET }) throw InviteException(InviteException.Reason.INVALID)
        val session = unbase32(sessionText)
        if (session.all { it == 0.toByte() }) throw InviteException(InviteException.Reason.INVALID)
        return Parts(relay.lowercase(Locale.ROOT), session, code)
    }

    /** [decode], also refusing a relay that is not one of libretro's regions ([RelayLookup.REGIONS]). */
    fun read(text: String): Parts {
        val parts = decode(text)
        if (parts.region !in RelayLookup.REGIONS) throw InviteException(InviteException.Reason.INVALID)
        return parts
    }

    /**
     * Whether [text] was meant as an invite rather than an address: it starts with its version and a dash before the
     * relay's name, is long, and has no dots or colons (`living-room-pc` does not start with a digit and a dash).
     */
    fun looksLikeInvite(text: String): Boolean {
        val cleaned = clean(text)
        val flat = cleaned.filterNot { it == '-' || it.isWhitespace() }
        return INVITE_START.containsMatchIn(cleaned) && flat.length > SESSION_CHARS && '.' !in flat && ':' !in flat
    }

    private fun base32(data: ByteArray): String {
        var number = BigInteger(1, data)
        val thirtyTwo = BigInteger.valueOf(32)
        val chars = CharArray(SESSION_CHARS)
        for (i in SESSION_CHARS - 1 downTo 0) {
            val (quotient, digit) = number.divideAndRemainder(thirtyTwo)
            chars[i] = BASE32[digit.toInt()]
            number = quotient
        }
        return String(chars)
    }

    private fun unbase32(text: String): ByteArray {
        var number = BigInteger.ZERO
        for (c in text) {
            val digit = BASE32.indexOf(
                when (c) {
                    'I', 'L' -> '1'
                    'O' -> '0'
                    else -> c
                },
            )
            if (digit < 0) throw InviteException(InviteException.Reason.INVALID)
            number = number.shiftLeft(5).add(BigInteger.valueOf(digit.toLong()))
        }
        if (number.bitLength() > Relay.ID_SIZE * 8) throw InviteException(InviteException.Reason.INVALID)
        val bytes = number.toByteArray().takeLast(Relay.ID_SIZE).toByteArray()
        return ByteArray(Relay.ID_SIZE - bytes.size) + bytes
    }
}

/** Not an invite this app reads: [Reason.VERSION] for one of a newer format, [Reason.INVALID] for anything else. */
class InviteException(val reason: Reason) : IllegalArgumentException(reason.name) {
    enum class Reason { INVALID, VERSION }
}
