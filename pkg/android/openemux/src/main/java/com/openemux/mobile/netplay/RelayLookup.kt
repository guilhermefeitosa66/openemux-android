package com.openemux.mobile.netplay

import java.io.IOException
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Which of libretro's relays to use (issue 1278), asked of libretro's lobby the way RetroArch and the desktop
 * (`lookup_relay`, `rank_regions` in OpenEmux's `core/netplay_relay.py`) ask it. The region is always automatic: every
 * region is looked up and probed at once, and the fastest to connect to is used.
 */
object RelayLookup {
    /** RetroArch's own relay regions (`netplay_mitm_server_list`), in its order. */
    val REGIONS = listOf("nyc", "madrid", "saopaulo", "singapore")
    /** Plain HTTP, as RetroArch asks it: the lobby has no HTTPS (network_security_config allows this one domain). */
    const val LOBBY_TUNNEL_URL = "http://lobby.libretro.com/tunnel?name=%s"
    const val LOOKUP_TIMEOUT_MS = 5_000
    const val LOOKUP_MAX_BYTES = 4096
    /** How long a region's relay gets to accept the probe connection. */
    const val PROBE_TIMEOUT_MS = 3_000
    private val HOSTNAME = Regex("""(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*""")

    /** The first [LOOKUP_MAX_BYTES] + 1 bytes at [url]; throws [IOException] on any failure. */
    fun fetch(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = LOOKUP_TIMEOUT_MS
            connection.readTimeout = LOOKUP_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "OpenEmux")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use { it.readNBytesCompat(LOOKUP_MAX_BYTES + 1) }
        } finally {
            connection.disconnect()
        }
    }

    /** The relay's address from the lobby's `tunnel_addr=` and `tunnel_port=` lines, or null. */
    fun parseTunnel(text: String): RelayAddress? {
        val fields = text.lines().mapNotNull { line ->
            val sep = line.indexOf('=')
            if (sep < 0) null else line.substring(0, sep).trim() to line.substring(sep + 1).trim()
        }.toMap()
        val host = fields["tunnel_addr"].orEmpty()
        val port = fields["tunnel_port"].orEmpty()
        if (!HOSTNAME.matches(host) || port.isEmpty() || !port.all(Char::isDigit) || port.length > 5) return null
        val number = port.toInt()
        return if (number in 1..65535) RelayAddress(host, number) else null
    }

    /** [region]'s relay address as libretro's lobby gives it; throws [RelayException]. */
    fun lookup(region: String, fetch: (String) -> ByteArray = ::fetch): RelayAddress {
        if (region !in REGIONS) throw RelayException("no relay region $region")
        val data = try {
            fetch(LOBBY_TUNNEL_URL.format(region))
        } catch (e: Exception) {
            throw RelayException("cannot ask the lobby for the $region relay: ${e.message}")
        }
        if (data.size > LOOKUP_MAX_BYTES) throw RelayException("the lobby's answer for $region is too long")
        return parseTunnel(String(data, Charsets.ISO_8859_1)) ?: throw RelayException("the lobby did not give an address for $region")
    }

    /**
     * The relays that answered, the fastest to connect to first: every region looked up and probed at once (a TCP
     * connection opened and closed, nothing sent). Those that fail are left out; empty when none can be reached.
     */
    fun rank(
        regions: List<String> = REGIONS,
        lookup: (String) -> RelayAddress = { RelayLookup.lookup(it) },
        connector: Connector = Connector.TCP,
        clock: () -> Long = System::nanoTime,
        timeoutMs: Int = PROBE_TIMEOUT_MS,
    ): List<Pair<String, RelayAddress>> {
        val results = ConcurrentHashMap<String, Pair<Long, RelayAddress>>()
        val threads = regions.map { region ->
            Thread({
                try {
                    val address = lookup(region)
                    val started = clock()
                    connector.connect(address, timeoutMs).close()
                    results[region] = (clock() - started) to address
                } catch (e: IOException) {
                    Relay.log("$region is out: ${e.message}")
                }
            }, "netplay-relay-probe").apply { isDaemon = true; start() }
        }
        threads.forEach { it.join((LOOKUP_TIMEOUT_MS + timeoutMs + 1000).toLong()) }
        return regions.withIndex().filter { results.containsKey(it.value) }
            .sortedWith(compareBy({ results.getValue(it.value).first }, { it.index }))
            .map { it.value to results.getValue(it.value).second }
    }

    /** The first relay of [ranked] that opens a session, with its region; throws [RelayException] when none does. */
    fun openSession(
        ranked: List<Pair<String, RelayAddress>>,
        onLink: (Socket) -> Unit,
        onClosed: ((String) -> Unit)? = null,
        factory: (RelayAddress, (Socket) -> Unit, ((String) -> Unit)?) -> RelaySession = { a, l, c -> RelaySession(a, l, c) },
    ): Pair<String, RelaySession> {
        for ((region, address) in ranked) {
            val session = factory(address, onLink, onClosed)
            try {
                session.open()
            } catch (e: RelayException) {
                Relay.log("$region did not open a session: ${e.message}")
                continue
            }
            Relay.log("hosting through $region")
            return region to session
        }
        throw RelayException("no relay opened a session")
    }
}

/** Up to [max] bytes of the stream (InputStream.readNBytes is API 33). */
internal fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val chunk = ByteArray(1024)
    while (out.size() < max) {
        val n = read(chunk, 0, minOf(chunk.size, max - out.size()))
        if (n < 0) break
        out.write(chunk, 0, n)
    }
    return out.toByteArray()
}
