package com.openemux.mobile.netplay

import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.Locale

/**
 * The join link a host shows as a QR code (issue 1355): everything the other player types, in one line a camera reads.
 *
 * - on the same network, `openemux://play?v=1&address=192.168.1.20&code=K7P4QX`;
 * - over the internet, `openemux://play?v=1&invite=1-MADRID-K7P-4QX-…`.
 *
 * The format is the desktop's (`core/netplay_link.py` in OpenEmux, issue 1354; `docs/NETPLAY_PROTOCOL.md`), pinned on
 * both sides by the same test vectors (`link_vectors.json`). `v` comes first and is required, so a later format is
 * refused by name rather than misread; unknown parameters are ignored; a link carries either an address and a code or
 * an invite, never both. The reader follows Python's `urlsplit`/`parse_qs` where a link could be read two ways.
 */
object JoinLink {
    const val VERSION = "1"
    const val SCHEME = "openemux"
    const val HOST = "play"

    /** The longest address a link carries: a DNS name's limit. */
    const val ADDRESS_MAX = 253
    private val ADDRESS = Regex("""[A-Za-z0-9.:\-\[\]%_]+""")
    private val SCHEME_PART = Regex("""^([A-Za-z][A-Za-z0-9+.\-]*):(.*)$""", RegexOption.DOT_MATCHES_ALL)

    /** What a link says to join. */
    sealed interface Target {
        /** On the same network: the host's [address] and its one-time [code], normalized (`K7P4QX`). */
        data class Direct(val address: String, val code: String) : Target

        /** Over the internet: the relay's [invite], as the host showed it. */
        data class Internet(val invite: String) : Target
    }

    /** The link to join on the same network; [IllegalArgumentException] when [address] or [code] cannot be one. */
    fun lan(address: String, code: String): String {
        val host = cleanAddress(address) ?: throw IllegalArgumentException("not an address")
        val normalized = cleanCode(code) ?: throw IllegalArgumentException("not a one-time code")
        return link(listOf("address" to host, "code" to normalized))
    }

    /** The link to join over the internet; [InviteException] when [invite] is not one. */
    fun invite(invite: String): String {
        val text = invite.trim()
        Invite.decode(text)
        return link(listOf("invite" to text))
    }

    /**
     * What the host's QR carries now, or null when there is nothing to carry: over the internet ([internet]) the
     * [invite] once the relay opened a session; on the same network this phone's [address] and the [code].
     */
    fun host(internet: Boolean, address: String?, code: String, invite: String? = null): String? = when {
        internet -> invite?.let { runCatching { invite(it) }.getOrNull() }
        address == null || cleanAddress(address) == null -> null
        else -> runCatching { lan(address, code) }.getOrNull()
    }

    /** What a scanned [text] says to join; [JoinLinkException] (`VERSION` for a link, or an invite, of a newer format). */
    fun read(text: String): Target {
        // urlsplit drops tabs and line breaks anywhere, and the reader trims the rest.
        val flat = text.trim().filterNot { it == '\t' || it == '\r' || it == '\n' }
        val (scheme, rest) = SCHEME_PART.find(flat)?.destructured ?: throw invalid()
        if (!rest.startsWith("//")) throw invalid()
        val afterSlashes = rest.substring(2)
        val hostEnd = afterSlashes.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) afterSlashes.length else it }
        val host = afterSlashes.substring(0, hostEnd)
        val tail = afterSlashes.substring(hostEnd).substringBefore('#')
        val path = tail.substringBefore('?')
        val query = if ('?' in tail) tail.substringAfter('?') else ""
        if (scheme.lowercase(Locale.ROOT) != SCHEME || host.lowercase(Locale.ROOT) != HOST || path !in setOf("", "/")) throw invalid()
        val params = parseQuery(query)

        val version = params["v"]
        if (version == null || version.size != 1 || version[0].isEmpty()) throw invalid()
        if (version[0] != VERSION) throw JoinLinkException(JoinLinkException.Reason.VERSION)

        fun one(name: String): String? {
            val values = params[name] ?: return null
            if (values.size != 1) throw invalid()
            return values[0]
        }

        val address = one("address")
        val code = one("code")
        val invite = one("invite")
        if (invite != null) {
            if (address != null || code != null) throw invalid()
            try {
                Invite.decode(invite)
            } catch (e: InviteException) {
                throw JoinLinkException(
                    if (e.reason == InviteException.Reason.VERSION) JoinLinkException.Reason.VERSION else JoinLinkException.Reason.INVALID,
                )
            }
            return Target.Internet(invite.trim())
        }
        val where = address?.let(::cleanAddress) ?: throw invalid()
        val normalized = code?.let(::cleanCode) ?: throw invalid()
        return Target.Direct(where, normalized)
    }

    private fun invalid() = JoinLinkException(JoinLinkException.Reason.INVALID)

    private fun cleanAddress(address: String): String? =
        address.trim().takeIf { it.isNotEmpty() && it.length <= ADDRESS_MAX && ADDRESS.matches(it) }

    private fun cleanCode(code: String): String? =
        NetplayCheck.normalizeCode(code).takeIf { it.length == NetplayCode.LENGTH && it.all { c -> c in NetplayCode.ALPHABET } }

    private fun link(params: List<Pair<String, String>>): String =
        "$SCHEME://$HOST?" + (listOf("v" to VERSION) + params).joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

    /** Python's `parse_qs(query, keep_blank_values=True)`: `&`-separated, a name without `=` has an empty value. */
    private fun parseQuery(query: String): Map<String, List<String>> {
        val params = LinkedHashMap<String, MutableList<String>>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val name = unquotePlus(pair.substringBefore('='))
            val value = if ('=' in pair) unquotePlus(pair.substringAfter('=')) else ""
            params.getOrPut(name) { mutableListOf() }.add(value)
        }
        return params
    }

    /**
     * Python's `unquote_plus`: `+` is a space, `%XX` a byte, the bytes read as UTF-8 (a bad sequence becomes U+FFFD),
     * and a `%` not followed by two hex digits stays as it is, where `URLDecoder` would throw.
     */
    internal fun unquotePlus(text: String): String {
        val out = StringBuilder()
        val bytes = ByteArrayOutputStream()
        fun flush() {
            if (bytes.size() > 0) {
                out.append(String(bytes.toByteArray(), Charsets.UTF_8))
                bytes.reset()
            }
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%' && i + 3 <= text.length && isHex(text[i + 1]) && isHex(text[i + 2])) {
                bytes.write(text.substring(i + 1, i + 3).toInt(16))
                i += 3
                continue
            }
            flush()
            out.append(if (c == '+') ' ' else c)
            i++
        }
        flush()
        return out.toString()
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

/** Not a join link this app reads: [Reason.VERSION] for one of a newer format, [Reason.INVALID] for anything else. */
class JoinLinkException(val reason: Reason) : IllegalArgumentException(reason.name) {
    enum class Reason { INVALID, VERSION }
}
