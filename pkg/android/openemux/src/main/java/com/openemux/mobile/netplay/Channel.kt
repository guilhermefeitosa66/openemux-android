package com.openemux.mobile.netplay

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What the host tells the other phone before anything starts (issue 1076): the game by its file's SHA-256 and size,
 * and the emulator by core id, `corename` and `display_version`, so the other phone can find the same file and
 * refuse a different core or version before the engine connects.
 */
data class HostInfo(
    val title: String,
    val console: String,
    val sha256: String,
    val size: Long,
    val core: String,
    val corename: String,
    val version: String,
    val port: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("title", title).put("console", console).put("sha256", sha256).put("size", size)
        .put("core", core).put("corename", corename).put("version", version).put("port", port)

    companion object {
        /** Null when a field is missing or of the wrong kind: an answer from something that is not OpenEmux. */
        fun fromJson(json: JSONObject): HostInfo? = runCatching {
            HostInfo(
                json.getString("title"), json.getString("console"), json.getString("sha256"), json.getLong("size"),
                json.getString("core"), json.getString("corename"), json.getString("version"), json.getInt("port"),
            )
        }.getOrNull()?.takeIf { it.sha256.matches(SHA256) && it.port in 1..65535 && it.size >= 0 }

        private val SHA256 = Regex("[0-9a-f]{64}")
    }
}

/** Why a session ended, as the other phone's app said it or as this one saw it. */
enum class EndReason(val id: String) {
    /** The other player quit the game. */
    LEFT("left"),
    /** The other phone sent OpenEmux to the background. */
    BACKGROUND("background"),
    /** Nothing from the other phone for [Channel.SILENCE_MS]: Wi-Fi gone, phone off. */
    LOST("lost"),
    /** The engine never connected to the host, though the app's check passed. */
    CONNECT_FAILED("connect-failed"),
    /** This phone went to the background, which ends the game for both. */
    SELF_BACKGROUND("self-background"),
    /** The host could not open its channel port: another app holds it. Nobody tried to join. */
    HOST_FAILED("host-failed"),
    /** The host's engine refused the code, though the app's check passed (issue 1103). Shown only to player 2. */
    WRONG_CODE("wrong-code");

    companion object {
        fun of(id: String?): EndReason? = entries.firstOrNull { it.id == id }
    }
}

/** How a first contact with the host can fail, each with its own message. */
enum class ChannelError { UNREACHABLE, NOT_HOSTING, BAD_CODE, BUSY, NOT_OPENEMUX }

class ChannelException(val error: ChannelError, message: String? = null, cause: Throwable? = null) : IOException(message ?: error.name, cause)

/**
 * The app's own channel between the two phones, on the netplay port + 1 (issue 1076): JSON lines, one exchange to
 * prove both know the code without sending it, then either the host's [HostInfo] (role `preflight`) or a session
 * kept alive with pings that carries the other side's goodbye (role `session`).
 *
 * ```
 * client: {"t":"hello","v":1,"n":<client nonce>}
 * host:   {"t":"challenge","n":<host nonce>}
 * client: {"t":"auth","role":"preflight|session","mac":HMAC(code, "c|"+hostNonce+"|"+clientNonce)}
 * host:   {"t":"info","mac":HMAC(code, "s|"+clientNonce+"|"+hostNonce),"info":{...}}  or  {"t":"error","e":"bad-code|busy"}
 * then, in a session: {"t":"ping"} every PING_MS both ways, {"t":"bye","r":<EndReason id>}
 * ```
 */
object Channel {
    const val VERSION = 1
    const val MAX_LINE = 4096
    const val PING_MS = 2_000L
    const val SILENCE_MS = 10_000
    const val CONNECT_MS = 4_000
    const val HANDSHAKE_MS = 5_000

    const val ROLE_PREFLIGHT = "preflight"
    const val ROLE_SESSION = "session"

    fun nonce(random: SecureRandom = SecureRandom()): String = ByteArray(16).also(random::nextBytes).toHex()

    fun mac(code: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
        return mac.doFinal(message.toByteArray()).toHex()
    }

    fun clientMac(code: String, hostNonce: String, clientNonce: String) = mac(code, "c|$hostNonce|$clientNonce")
    fun hostMac(code: String, clientNonce: String, hostNonce: String) = mac(code, "s|$clientNonce|$hostNonce")

    /** Compares two MACs in constant time. */
    fun sameMac(a: String?, b: String): Boolean = a != null && MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    fun write(out: OutputStream, json: JSONObject) {
        out.write((json.toString() + "\n").toByteArray())
        out.flush()
    }

    /**
     * The next line as JSON; null at the end of the stream. A line longer than [MAX_LINE], or one that is not a
     * JSON object, is an error: the other side is not OpenEmux.
     */
    fun read(input: InputStream): JSONObject? {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (bytes.size() == 0) return null
                break
            }
            if (b == '\n'.code) break
            if (bytes.size() >= MAX_LINE) throw ChannelException(ChannelError.NOT_OPENEMUX, "line too long")
            bytes.write(b)
        }
        return runCatching { JSONObject(bytes.toString(Charsets.UTF_8.name())) }.getOrElse {
            throw ChannelException(ChannelError.NOT_OPENEMUX, "not JSON")
        }
    }

    fun hello(nonce: String): JSONObject = JSONObject().put("t", "hello").put("v", VERSION).put("n", nonce)
    fun challenge(nonce: String): JSONObject = JSONObject().put("t", "challenge").put("n", nonce)
    fun auth(role: String, mac: String): JSONObject = JSONObject().put("t", "auth").put("role", role).put("mac", mac)
    fun info(mac: String, info: HostInfo): JSONObject = JSONObject().put("t", "info").put("mac", mac).put("info", info.toJson())
    fun error(code: String): JSONObject = JSONObject().put("t", "error").put("e", code)
    fun ping(): JSONObject = JSONObject().put("t", "ping")
    fun bye(reason: EndReason): JSONObject = JSONObject().put("t", "bye").put("r", reason.id)

    /**
     * The client's half of the exchange, over a connected stream: answers the host's [HostInfo] once it proved it
     * knows [code] too. Throws [ChannelException] for a wrong code, a host already playing, or a peer that is not
     * OpenEmux.
     */
    fun clientHandshake(input: InputStream, out: OutputStream, code: String, role: String, nonce: String = nonce()): HostInfo {
        write(out, hello(nonce))
        val challenge = read(input) ?: throw ChannelException(ChannelError.NOT_OPENEMUX, "closed before the challenge")
        if (challenge.optString("t") != "challenge") throw ChannelException(ChannelError.NOT_OPENEMUX, "no challenge")
        val hostNonce = challenge.optString("n")
        if (hostNonce.isEmpty()) throw ChannelException(ChannelError.NOT_OPENEMUX, "no host nonce")
        write(out, auth(role, clientMac(code, hostNonce, nonce)))
        val answer = read(input) ?: throw ChannelException(ChannelError.BAD_CODE, "closed after auth")
        when (answer.optString("t")) {
            "error" -> throw ChannelException(if (answer.optString("e") == "busy") ChannelError.BUSY else ChannelError.BAD_CODE)
            "info" -> Unit
            else -> throw ChannelException(ChannelError.NOT_OPENEMUX, "unexpected answer")
        }
        // A host that does not know the code is not the one the player meant.
        if (!sameMac(answer.optString("mac", ""), hostMac(code, nonce, hostNonce))) throw ChannelException(ChannelError.NOT_OPENEMUX, "host MAC")
        return answer.optJSONObject("info")?.let(HostInfo::fromJson) ?: throw ChannelException(ChannelError.NOT_OPENEMUX, "bad info")
    }

    /** What the host's half of the exchange concluded about a client. */
    sealed interface Admission {
        data class Accepted(val role: String) : Admission
        data object BadCode : Admission
        data object Malformed : Admission
    }

    /**
     * The host's half, up to its verdict on the client's MAC: the caller answers with [info] or [error] (it alone
     * knows whether a session is already under way).
     */
    fun hostHandshake(input: InputStream, out: OutputStream, code: String, nonce: String = nonce()): Pair<Admission, String> {
        val hello = read(input)
        if (hello == null || hello.optString("t") != "hello" || hello.optString("n").isEmpty()) return Admission.Malformed to ""
        val clientNonce = hello.getString("n")
        write(out, challenge(nonce))
        val auth = read(input)
        if (auth == null || auth.optString("t") != "auth") return Admission.Malformed to clientNonce
        val role = auth.optString("role")
        if (role != ROLE_PREFLIGHT && role != ROLE_SESSION) return Admission.Malformed to clientNonce
        if (!sameMac(auth.optString("mac", ""), clientMac(code, nonce, clientNonce))) return Admission.BadCode to clientNonce
        return Admission.Accepted(role) to clientNonce
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
