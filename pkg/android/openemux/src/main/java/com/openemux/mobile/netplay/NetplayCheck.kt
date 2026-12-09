package com.openemux.mobile.netplay

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The play-together check both OpenEmux apps speak before RetroArch connects them (issue 1285): protocol 2 of
 * OpenEmux's `docs/NETPLAY_PROTOCOL.md`, the desktop's `netplay_check.py` on the other side. The host speaks first
 * (a nonce), the joiner proves the code, the host offers its game and core, the joiner answers a status, and only
 * after `ready` does the host give RetroArch's port:
 *
 * ```
 * host:   {"hello": 2, "nonce": "<32 hex>"}                  or {"error": "wrong_code"} (code locked)
 * joiner: {"proof": HMAC-SHA256(code, nonce)}
 * host:   {"offer": {"game": {...}, "core": {...}, "nick"}}  or {"error": "wrong_code"}
 * joiner: {"status": "ready|missing_game|...", "nick": "<name>"}
 * host:   {"go": <port>}                                     or {"error": "host_failed"}
 * ```
 *
 * Every message is one JSON object on one UTF-8 line. The exchange runs over any connected stream (a plain socket
 * today, a relay link later), the way the desktop's `serve_connection` and `check_over` do.
 */
object NetplayCheck {
    const val PROTOCOL = 2
    const val MAX_LINE = 8192
    const val IO_TIMEOUT_MS = 10_000
    /** The host waiting for the joiner's status, the joiner judging (it may hash files, download a core). */
    const val JUDGE_TIMEOUT_MS = 120_000
    /** The joiner waiting for `go`: a desktop host starts its game only now, and waits for RetroArch to listen. */
    const val GO_TIMEOUT_MS = 200_000
    const val CONNECT_MS = 4_000
    const val MAX_FAILED_PROOFS = 20
    /** RetroArch's nickname field holds 32 bytes with the terminator. */
    const val NICK_MAX = 31

    const val WRONG_CODE = "wrong_code"
    const val HOST_FAILED = "host_failed"
    /** A peer of another version says so with this error, never counted as a wrong code. */
    const val PROTOCOL_MISMATCH = "protocol"

    /** The code as it is compared: every whitespace and dash removed, upper case. */
    fun normalizeCode(text: String): String = text.filterNot { it == '-' || it.isWhitespace() }.uppercase(java.util.Locale.ROOT)

    /**
     * The joiner's answer to [nonce]: HMAC-SHA256 keyed by the normalized code, as lowercase hex. HMAC pads its key
     * with zeros, so an empty code is the one-zero-byte key (Java refuses an empty one).
     */
    fun proof(code: String, nonce: String): String {
        val key = normalizeCode(code).toByteArray(Charsets.UTF_8).takeIf { it.isNotEmpty() } ?: ByteArray(1)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(nonce.toByteArray(Charsets.US_ASCII)).toHex()
    }

    /** Whether [proof] is the one expected, compared in constant time. */
    fun sameProof(proof: String, expected: String): Boolean = MessageDigest.isEqual(proof.toByteArray(), expected.toByteArray())

    /** A fresh nonce: 16 random bytes as 32 lowercase hex digits. */
    fun nonce(random: SecureRandom = SecureRandom()): String = ByteArray(16).also(random::nextBytes).toHex()

    /** A nickname that came over the network, made safe to show: no control characters, trimmed, at most 31. */
    fun cleanNick(value: Any?): String {
        val name = (value as? String).orEmpty().filterNot { it < ' ' || it == '\u007f' }.trim()
        return if (name.codePointCount(0, name.length) <= NICK_MAX) name else name.substring(0, name.offsetByCodePoints(0, NICK_MAX))
    }

    /** A JSON integer (never a fraction nor a boolean), or null. */
    internal fun integer(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }
}

/** How a check ended without a game, on the joiner. The joiner's own refusals are [JoinStatus]es instead. */
enum class CheckError {
    /** Nothing answered, or the host went quiet past a timeout. */
    UNREACHABLE,
    /** The address answered with nothing listening: a device there, not hosting (Android's own wording). */
    NOT_HOSTING,
    WRONG_CODE,
    HOST_FAILED,
    /** Another version, a malformed line or offer, a hang-up before the first line: "update both". */
    PROTOCOL_ERROR,
    /** Over the internet (issue 1278): neither libretro's lobby nor the invite's relay answered. */
    RELAY_UNREACHABLE,
    /** Over the internet: the relay has no such session any more (the host cancelled, or the invite was used). */
    INVITE_USED,
    /** Over the internet: the text pasted is not a whole invite. */
    INVITE_INVALID,
    /** Over the internet: an invite of a newer format. */
    INVITE_VERSION,
}

class CheckException(val error: CheckError, message: String? = null, cause: Throwable? = null) : IOException(message ?: error.name, cause)

/** The joiner's verdict on an offer (step 4), by its id on the wire. */
enum class JoinStatus(val id: String) {
    READY("ready"),
    MISSING_GAME("missing_game"),
    DIFFERENT_GAME("different_game"),
    OTHER_GAME("other_game"),
    CORE_MISSING("core_missing"),
    CORE_VERSION("core_version");

    companion object {
        fun of(id: Any?): JoinStatus? = entries.firstOrNull { it.id == id }
    }
}

/**
 * What the host offers (step 3): the game by its file's SHA-256 and size, the core by its file as this platform names
 * it and by its `.info` `corename` and `display_version`, and the host's player name.
 */
data class Offer(
    val title: String,
    val console: String,
    val sha256: String,
    val size: Long,
    val coreFile: String,
    val coreName: String,
    val coreVersion: String,
    val nick: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("game", JSONObject().put("title", title).put("console", console).put("sha256", sha256).put("size", size))
        .put("core", JSONObject().put("filename", coreFile).put("name", coreName).put("version", coreVersion))
        .put("nick", nick)

    companion object {
        private val HEX64 = Regex("[0-9a-fA-F]{64}")

        /**
         * The offer in [value], or null when a required field is missing or of the wrong type (the title, the core's
         * name and version and the nick may be absent: empty).
         */
        fun fromJson(value: Any?): Offer? {
            val offer = value as? JSONObject ?: return null
            val game = offer.opt("game") as? JSONObject ?: return null
            val core = offer.opt("core") as? JSONObject ?: return null
            val sha = (game.opt("sha256") as? String)?.takeIf(HEX64::matches) ?: return null
            val size = NetplayCheck.integer(game.opt("size"))?.takeIf { it >= 0 } ?: return null
            val console = game.opt("console") as? String ?: return null
            val file = core.opt("filename") as? String ?: return null
            fun optional(obj: JSONObject, key: String): String? = if (obj.has(key)) obj.opt(key) as? String else ""
            return Offer(
                optional(game, "title") ?: return null, console, sha.lowercase(), size, file,
                optional(core, "name") ?: return null, optional(core, "version") ?: return null,
                NetplayCheck.cleanNick(offer.opt("nick")),
            )
        }
    }
}

/**
 * One end of the check's stream: bounded JSON lines in and out. [timeout] sets how long the next reads may wait (a
 * socket's `soTimeout`; nothing for a stream that has none). [closed] is the error a hang-up before a whole line is.
 */
class CheckLine(
    private val input: InputStream,
    private val output: OutputStream,
    private val timeout: (Int) -> Unit = {},
    var closed: CheckError = CheckError.PROTOCOL_ERROR,
) {
    fun send(json: JSONObject) {
        output.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
        output.flush()
    }

    fun timeout(ms: Int) = timeout.invoke(ms)

    /**
     * The next line as a JSON object. A line over [NetplayCheck.MAX_LINE] bytes, not UTF-8, not JSON or not an object
     * is a [CheckError.PROTOCOL_ERROR]; the other end hanging up first is [closed].
     */
    fun receive(): JSONObject {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw CheckException(closed, "closed")
            if (b == '\n'.code) break
            if (bytes.size() >= NetplayCheck.MAX_LINE) throw CheckException(CheckError.PROTOCOL_ERROR, "line too long")
            bytes.write(b)
        }
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            throw CheckException(CheckError.PROTOCOL_ERROR, "not UTF-8")
        }
        return runCatching { JSONObject(text) }.getOrElse { throw CheckException(CheckError.PROTOCOL_ERROR, "not a JSON object") }
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
