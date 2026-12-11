package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import java.net.Inet4Address
import java.net.InetAddress
import java.security.SecureRandom

/**
 * Playing a game together on the same Wi-Fi (issue 1076): two phones, the host is player 1 and the one who joins
 * player 2. The engine does the netplay itself (RetroArch's rollback netplay, joined through the fork's
 * NETPLAY_CONNECT extra); the app decides who may play what, keeps every session private, and checks before the
 * engine connects that both phones run the very same file with the very same emulator.
 */
object Netplay {
    /** RetroArch's own netplay port, on both phones. */
    const val PORT = 55435

    /**
     * The consoles and the cores that play together (the netplay study in issue 830): each one deterministic and seen
     * holding a session. A console's other cores, and every other console, are never offered.
     */
    val ALLOWED: Map<Console, List<String>> = mapOf(
        Console.FC to listOf("nestopia", "fceumm", "mesen"),
        Console.SFC to listOf("snes9x"),
        Console.MD to listOf("genesis_plus_gx", "picodrive"),
        Console.SMS to listOf("genesis_plus_gx", "gearsystem"),
    )

    /** The other names a peer may give an allowed console (the desktop's aliases), all in capitals. */
    private val ALIASES: Map<String, Console> = mapOf(
        "NES" to Console.FC, "FAMICOM" to Console.FC,
        "SNES" to Console.SFC, "SUPERFAMICOM" to Console.SFC,
        "GENESIS" to Console.MD, "MEGADRIVE" to Console.MD,
        "MASTERSYSTEM" to Console.SMS,
    )

    /** The console a peer names by its id or one of its aliases, any case; null for one this app does not know. */
    fun console(id: String): Console? {
        val key = id.trim().uppercase(java.util.Locale.ROOT)
        return ALIASES[key] ?: Console.entries.firstOrNull { it.id.equals(key, ignoreCase = true) }
    }

    /**
     * A core file's platform-neutral stem (the protocol's section 7.1): the last path part without `.so`, `.dll` or
     * `.dylib`, and without Android's `_android` after `_libretro`: `snes9x_libretro` on every platform.
     */
    fun coreStem(filename: String): String {
        var stem = filename.substringAfterLast('/').substringAfterLast('\\')
        for (ext in listOf(".so", ".dll", ".dylib")) if (stem.endsWith(ext)) stem = stem.removeSuffix(ext)
        if (stem.endsWith("_libretro_android")) stem = stem.removeSuffix("_android")
        return stem
    }

    /** This phone's core of [console] that is the same core as the peer's file [filename], when they play together. */
    fun coreFor(console: Console, filename: String): CoreDef? {
        val stem = coreStem(filename)
        if (!stem.endsWith("_libretro")) return null
        val id = stem.removeSuffix("_libretro")
        return console.cores.firstOrNull { it.id == id }?.takeIf { allowed(console, id) }
    }

    /** [console]'s allowed cores by stem, as the shared table names them. */
    fun allowedStems(console: Console): List<String> = ALLOWED[console].orEmpty().map { "${it}_libretro" }

    /** Whether "Play together" is offered for a game of [console] at all. */
    fun offered(console: Console): Boolean = console in ALLOWED

    /** Whether [console] plays together with the core [coreId]. */
    fun allowed(console: Console, coreId: String): Boolean = ALLOWED[console]?.contains(coreId) == true

    /** The cores of [console] that play together, in the console's own order; empty for a console never offered. */
    fun allowedCores(console: Console): List<CoreDef> {
        val ids = ALLOWED[console] ?: return emptyList()
        return console.cores.filter { it.id in ids }
    }

    /**
     * The core a game should switch to so it can play together: the first allowed one [installed] says is on the
     * phone, else the first allowed one; null for a console never offered.
     */
    fun suggestedCore(console: Console, installed: (CoreDef) -> Boolean): CoreDef? {
        val cores = allowedCores(console)
        return cores.firstOrNull(installed) ?: cores.firstOrNull()
    }

    /**
     * The phone's address on the local network, as the other player types it: a private IPv4 address of a Wi-Fi or
     * Ethernet network, never the mobile network's (carriers hand out 10.x addresses too); null without one.
     */
    @Suppress("DEPRECATION") // allNetworks: the one call that lists every network, Wi-Fi beside cellular.
    fun localAddress(context: android.content.Context): String? = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return null
        cm.allNetworks.filter { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@filter false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
        }.flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
            .map { it.address }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress.orEmpty() }
            .let(::pickLocalAddress)
    }.getOrNull()

    /** Of [addresses], the one another phone on the same Wi-Fi reaches: a private range one, Wi-Fi's 192.168 first. */
    fun pickLocalAddress(addresses: List<String>): String? {
        val private = addresses.filter(::isPrivate)
        return private.firstOrNull { it.startsWith("192.168.") } ?: private.firstOrNull()
    }

    /** An IPv4 address of a private range (10/8, 172.16/12, 192.168/16). */
    fun isPrivate(address: String): Boolean {
        val parts = address.split('.').map { it.toIntOrNull() ?: return false }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return parts[0] == 10 || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168)
    }
}

/** Which side of a session this phone is: the host is player 1, the one who joined player 2. */
enum class NetplayRole(val id: String) {
    HOST("host"), CLIENT("client");

    companion object {
        fun of(id: String?): NetplayRole? = entries.firstOrNull { it.id == id }
    }
}

/**
 * The one-time code the host shows and the other player types: six characters with none that read alike (no 0/O,
 * 1/I/L), shown in two groups. It keys the play-together check (NetplayCheck); the engine itself has no password.
 */
object NetplayCode {
    const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    const val LENGTH = 6

    fun generate(random: java.util.Random = SecureRandom()): String =
        String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /** The code as typed (any case, spaces and dashes anywhere), or null when it cannot be one. */
    fun normalize(text: String): String? {
        val code = text.uppercase().filterNot { it == '-' || it.isWhitespace() }
        return code.takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
    }

    /** `K7P4QX` as `K7P-4QX`. */
    fun format(code: String): String = if (code.length == LENGTH) code.substring(0, 3) + "-" + code.substring(3) else code

    /** Where the dash goes when the code is shown: after the third character. */
    const val DASH_AT = 3

    /**
     * The code field's value from what was typed or pasted (issue 1104): capitals, only the code's own characters (no
     * 0/O, 1/I/L, no dash or space: the dash is only drawn), at most [LENGTH] of them. A pasted text with a code in it
     * ("Code: K7P-4QX") gives that code, not the letters around it.
     */
    fun mask(text: String): String {
        val upper = text.uppercase()
        val pasted = CODE_IN_TEXT.find(upper)?.value
        return (pasted ?: upper).filter { it in ALPHABET }.take(LENGTH)
    }

    /** A whole code inside other text: three characters, maybe a dash, three more, with no letter or digit around. */
    private val CODE_IN_TEXT = Regex("(?<![A-Z0-9])[$ALPHABET]{3}-?[$ALPHABET]{3}(?![A-Z0-9])")
}

/**
 * Where the host is, as the other player types it: an address, and the netplay port when it is not the usual one.
 * The app's own channel listens on the next port.
 */
data class NetplayAddress(val host: String, val port: Int = Netplay.PORT) {
    val channelPort: Int get() = port + 1

    /** As RetroArch's --connect takes it: `host|port`. */
    fun connectArg(): String = "$host|$port"

    companion object {
        /** Where a joiner over the internet connects its RetroArch: its own bridge into the relay (issue 1278). */
        const val LOOPBACK = "127.0.0.1"

        /**
         * [LOOPBACK] as an address to bind or connect, never `InetAddress.getLoopbackAddress()`: on Android that is
         * `::1`, where RetroArch, told `127.0.0.1`, does not look (issue 1342). Numeric, so no lookup.
         */
        fun loopbackInet(): InetAddress = InetAddress.getByName(LOOPBACK)
        private val HOST = Regex("""[A-Za-z0-9.\-]{1,253}""")

        /** The typed address, or null when it is not one: `192.168.1.20`, `192.168.1.20:55435`, a host name. */
        fun parse(text: String): NetplayAddress? {
            val value = text.trim()
            if (value.isEmpty()) return null
            val colon = value.lastIndexOf(':')
            val host = if (colon >= 0) value.substring(0, colon) else value
            val port = if (colon >= 0) value.substring(colon + 1).toIntOrNull() ?: return null else Netplay.PORT
            if (!HOST.matches(host) || port !in 1..65534) return null
            return NetplayAddress(host, port)
        }
    }
}
