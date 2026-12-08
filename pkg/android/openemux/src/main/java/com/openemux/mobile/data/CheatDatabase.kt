package com.openemux.mobile.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.util.zip.ZipFile

/*
 * libretro's cheat database, offered in a game's Cheats screen (issue 1261; the desktop's is issue 1214).
 *
 * libretro collects cheat codes in libretro-database's `cht/` folder: one folder per system, named like the thumbnail
 * folders (`Nintendo - Super Nintendo Entertainment System`), and one or more `.cht` files per game, named after its
 * No-Intro or Redump name. A game often has one file per cheat device: `Super Mario World (USA).cht` holds raw codes,
 * `Super Mario World (USA) (Game Genie).cht` the Game Genie ones.
 *
 * The RetroArch buildbot serves the whole folder as one zip, the file RetroArch's own "Update Cheats" fetches. It is
 * downloaded only when the player asks for it, kept whole and read in place: 40 MB instead of 180 MB in 28,000 small
 * files. The data is CC BY-SA 4.0 (libretro-database's licence); the screen names the source.
 *
 * A game's file is found by name, best first: the ROM's file name, then the cleaned title compared with every game of
 * the console, the region of the ROM's file name winning ties. What a match gets wrong, the player fixes by picking
 * the game, which [CheatPicks] remembers. Nothing here touches the player's cheats: a code they add becomes an
 * ordinary cheat in `cheats.json`. The rules are the desktop's (`cheat_database.py`), so both find the same file.
 */

/** One entry of a database `.cht`: [codes] `+`-joined as the file has them; a [heading] groups the codes after it. */
data class DbEntry(val name: String, val codes: String, val heading: Boolean, val fits: Boolean)

/** One file of a game: its [stem] and the cheat [device] its codes are for (null: raw codes). */
data class DbFile(val stem: String, val device: String?)

/** The database cannot be downloaded or read. */
class CheatDatabaseException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** How the database is fetched: a GET written to an output, and a HEAD for the server's date. */
interface CheatFetch {
    /**
     * Writes [url]'s body to [out]; [onProgress] gets the bytes so far and the size (0 while unknown). Returns the
     * reply's `Last-Modified` in epoch milliseconds, or null. Throws an [IOException] on any failure.
     */
    suspend fun get(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit): Long?

    /** The `Last-Modified` of [url] by a HEAD request, or null when the server does not say. */
    suspend fun lastModified(url: String): Long?
}

/** The plain [HttpURLConnection] fetch, cancellable between chunks. */
object UrlCheatFetch : CheatFetch {
    private fun open(url: String, method: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15000
        readTimeout = 30000
        setRequestProperty("User-Agent", "OpenEmux")
    }

    override suspend fun get(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit): Long? {
        val conn = open(url, "GET")
        try {
            if (conn.responseCode != 200) throw HttpError(conn.responseCode)
            val total = conn.contentLengthLong.coerceAtLeast(0)
            var read = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(CheatDatabase.CHUNK_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    onProgress(read, total)
                }
            }
            return conn.lastModified.takeIf { it > 0 }
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun lastModified(url: String): Long? {
        val conn = open(url, "HEAD")
        try {
            if (conn.responseCode != 200) throw HttpError(conn.responseCode)
            return conn.lastModified.takeIf { it > 0 }
        } finally {
            conn.disconnect()
        }
    }
}

/** Names, matching and parsing: the desktop's rules, with no file or network. */
object CheatDbNames {
    /** Cheat devices as the file names spell them, and the name shown for each. Product names: never translated. */
    val DEVICES = mapOf(
        "game genie" to "Game Genie",
        "gamegenie" to "Game Genie",
        "action replay" to "Action Replay",
        "pro action replay" to "Pro Action Replay",
        "gameshark" to "GameShark",
        "code breaker" to "Code Breaker",
        "codebreaker" to "Code Breaker",
        "game buster" to "Game Buster",
        "xploder" to "Xploder",
    )

    /** The region tags of No-Intro and Redump names. */
    val REGIONS = setOf(
        "usa", "europe", "japan", "world", "australia", "brazil", "canada", "china",
        "france", "germany", "italy", "korea", "netherlands", "spain", "sweden",
        "taiwan", "uk", "asia", "scandinavia", "russia", "hong kong",
        "u", "e", "j", "ue", "ju", "eu",
    )

    /** The short region tags the PSP files use (`[US]`), by the region word. */
    private val SHORT_REGIONS = mapOf("usa" to "us", "europe" to "eu", "japan" to "jp")

    /** The order regions win in when the ROM's file name names none. */
    val REGION_PRIORITY = listOf("USA", "Europe", "Japan", "World")

    /** How many games a search lists. */
    const val SEARCH_LIMIT = 200

    private val DEVICE_SUFFIX = Regex("""^(.*?)\s*\(([^()]*)\)\s*$""")
    private val TAG_GROUP = Regex("""[\(\[][^\)\]]*[\)\]]""")
    private val THE = Regex("""^(.*?),\s*the\b(.*)$""", RegexOption.IGNORE_CASE)
    private val NOT_WORD = Regex("[^0-9a-z]+")
    private val SPACES = Regex("\\s+")
    private val MARKS = Regex("\\p{M}+")
    private val CHT_LINE = Regex("""^\s*([A-Za-z0-9_]+)\s*=\s*(.*?)\s*$""")
    private val CHT_KEY = Regex("""^cheat(\d+)_([a-z_]+)$""")
    private val QUOTED = Regex("""^"([^"]*)"\s*(?:#.*)?$""")

    /** `(game, device)` of a file stem; `device` is null for raw codes. */
    fun splitDevice(stem: String): Pair<String, String?> {
        val match = DEVICE_SUFFIX.matchEntire(stem)
        if (match != null) {
            val device = DEVICES[match.groupValues[2].trim().lowercase()]
            if (device != null) return match.groupValues[1] to device
        }
        return stem to null
    }

    /** A name reduced to what two spellings of a title share: "Zelda, The - X (USA)" and "The Zelda: X" agree. */
    fun cleanTitle(name: String?): String {
        var text = TAG_GROUP.replace(name ?: "", " ").replace('_', ' ').replace(SPACES, " ").trim()
        THE.matchEntire(text)?.let { text = "The ${it.groupValues[1]}${it.groupValues[2]}" }
        text = MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "").lowercase()
        return NOT_WORD.replace(text, " ").trim()
    }

    /** The lowercased tags of a No-Intro or Redump name: "Sonic (USA, Europe) [!]" gives usa, europe and "!". */
    fun fileTags(name: String?): Set<String> =
        TAG_GROUP.findAll(name ?: "").flatMap { g -> g.value.substring(1, g.value.length - 1).split(",") }
            .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    private fun priorityIndex(name: String, priority: List<String>): Int {
        val tags = fileTags(name)
        priority.forEachIndexed { i, region ->
            val word = region.trim().lowercase()
            if (word in tags || SHORT_REGIONS[word] in tags) return i
        }
        return priority.size
    }

    /** The file name of [romPath] without its folders, whichever separator they use. */
    private fun fileName(romPath: String) = romPath.replace('\\', '/').substringAfterLast('/')

    private fun stem(name: String) = if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name

    /**
     * The games of [games] the ROM may be, best first; empty for none. [identifiedName], an exact No-Intro or Redump
     * name, wins outright when the database has it; then the ROM's file name, exact; then every game whose cleaned
     * title equals the ROM's cleaned [title] or file name, ranked by the regions they share with the file name, then
     * [regionPriority], then the tags they share.
     */
    fun matchGames(
        games: Collection<String>, romPath: String, title: String? = null, identifiedName: String? = null,
        regionPriority: List<String> = emptyList(),
    ): List<String> {
        val byFolded = LinkedHashMap<String, String>()
        for (game in games) byFolded.putIfAbsent(game.lowercase(), game)
        val name = fileName(romPath)
        val stem = stem(name)
        for (exact in listOf(identifiedName, stem)) {
            if (!exact.isNullOrEmpty()) byFolded[exact.lowercase()]?.let { return listOf(it) }
        }
        val wanted = listOfNotNull(title, stem).filter { it.isNotEmpty() }.map(::cleanTitle).filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return emptyList()
        val mine = fileTags(name)
        val byGame = games.filter { cleanTitle(it) in wanted }.associateWith { fileTags(it) }
        return byGame.keys.sortedWith(
            compareBy<String> { -((mine intersect byGame.getValue(it)) intersect REGIONS).size }
                .thenBy { priorityIndex(it, regionPriority) }
                .thenBy { -(mine intersect byGame.getValue(it)).size }
                .thenBy { ((mine - byGame.getValue(it)) + (byGame.getValue(it) - mine)).size }
                .thenBy { it.lowercase() },
        )
    }

    /** The games holding every word of [query], by name; all of them (up to [limit]) for no words. */
    fun searchGames(games: Collection<String>, query: String, limit: Int = SEARCH_LIMIT): List<String> {
        val words = cleanTitle(query).split(" ").filter { it.isNotEmpty() }
        return games.filter { game -> cleanTitle(game).let { t -> words.all { it in t } } }
            .sortedBy { it.lowercase() }.take(limit.coerceAtLeast(0))
    }

    private fun unquote(value: String): String = QUOTED.matchEntire(value)?.groupValues?.get(1) ?: value.substringBefore('#').trim()

    /**
     * The entries of a database `.cht` text, in file order. An entry with no code is a heading when it has a name, no
     * address and no handler (the DS files group codes under those); RetroArch's memory-search cheats (an address and
     * no code) are left out, since only RetroArch's own handler applies them.
     */
    fun parseEntries(text: String?): List<DbEntry> {
        val entries = sortedMapOf<Int, MutableMap<String, String>>()
        var declared: Int? = null
        for (line in (text ?: "").lineSequence()) {
            if (line.trimStart().startsWith("#")) continue
            val match = CHT_LINE.matchEntire(line) ?: continue
            if (match.groupValues[1] == "cheats") {
                declared = unquote(match.groupValues[2]).toIntOrNull()
                continue
            }
            val key = CHT_KEY.matchEntire(match.groupValues[1]) ?: continue
            val index = key.groupValues[1].toIntOrNull() ?: continue
            entries.getOrPut(index) { mutableMapOf() }[key.groupValues[2]] = unquote(match.groupValues[2])
        }
        val result = mutableListOf<DbEntry>()
        for ((index, entry) in entries) {
            if (declared != null && index >= declared) continue
            val name = entry["desc"].orEmpty().split(SPACES).filter { it.isNotEmpty() }.joinToString(" ").take(Cheats.MAX_NAME_LENGTH)
            val codes = entry["code"].orEmpty().trim()
            if (codes.isEmpty()) {
                if (name.isNotEmpty() && "address" !in entry && entry["handler"].orEmpty() in setOf("", "0")) {
                    result += DbEntry(name, "", heading = true, fits = false)
                }
                continue
            }
            result += DbEntry(name.ifEmpty { "Cheat ${index + 1}" }, codes, heading = false, fits = Cheats.fits(codes))
        }
        return result
    }
}

/**
 * The downloaded `cheats.zip` in [file]: what it holds, and how to get it from [url] through [fetch]. Reads block:
 * call them off the main thread. Safe from two threads.
 */
class CheatDatabase(
    val file: File,
    private val url: String = DEFAULT_URL,
    private val fetch: CheatFetch = UrlCheatFetch,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
    private val maxDownloadBytes: Long = MAX_DOWNLOAD_BYTES,
) {
    private val lock = Any()
    private var index: Map<String, Map<String, List<String>>>? = null
    private var indexStamp: Pair<Long, Long>? = null

    /** Whether the database has been downloaded. */
    fun available(): Boolean = file.isFile

    /** Days since the buildbot last rebuilt the copy kept; null without one. */
    fun ageDays(): Double? {
        if (!file.isFile) return null
        return ((clock() - file.lastModified()) / DAY_MS).coerceAtLeast(0.0)
    }

    /** Whether the copy kept is old enough to look for a newer one. */
    fun stale(): Boolean = (ageDays() ?: 0.0) > STALE_AFTER_DAYS

    /**
     * Fetches the database, replacing the copy kept only once it is whole and holds cheat files; dated like the
     * server's. Throws [CheatDatabaseException] on any failure, and the coroutine's cancellation when cancelled;
     * either way the copy kept, if any, is untouched and nothing half-written is left.
     */
    suspend fun download(onProgress: (Long, Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val part = File(file.path + ".part")
        try {
            file.parentFile?.mkdirs()
            val stamp = Capped(FileOutputStream(part), maxDownloadBytes).use { out -> fetch.get(url, out, onProgress) }
            ZipFile(part).use { zip ->
                if (zip.entries().asSequence().none { it.name.endsWith(".cht") }) throw CheatDatabaseException("the download holds no cheat files")
            }
            if (stamp != null) part.setLastModified(stamp)
            if (!part.renameTo(file)) throw CheatDatabaseException("cannot replace ${file.name}")
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: CheatDatabaseException) {
            part.delete()
            throw e
        } catch (e: IOException) {
            part.delete()
            throw CheatDatabaseException(e.message ?: e.javaClass.simpleName, e)
        }
        synchronized(lock) { index = null }
        log("cheat database downloaded: ${file.length()} bytes")
    }

    /**
     * Whether the buildbot has a newer database than the copy kept, by one HEAD request. No copy counts as newer; a
     * server that does not date its file counts as not. [CheatDatabaseException] when it cannot be reached.
     */
    suspend fun newerAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext true
        val mtime = file.lastModified()
        val stamp = try {
            fetch.lastModified(url)
        } catch (e: IOException) {
            throw CheatDatabaseException(e.message ?: e.javaClass.simpleName, e)
        }
        stamp != null && stamp > mtime + 1000
    }

    /** `{folder: {game: [stem, ...]}}`, read once per copy of the zip; empty without one or when it is unreadable. */
    private fun gamesByFolder(): Map<String, Map<String, List<String>>> {
        if (!file.isFile) return emptyMap()
        val stamp = file.lastModified() to file.length()
        synchronized(lock) {
            index?.takeIf { indexStamp == stamp }?.let { return it }
            val names = try {
                ZipFile(file, Charsets.UTF_8).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
            } catch (e: Exception) {
                if (e !is IOException && e !is IllegalArgumentException) throw e
                log("cheat database unreadable: ${e.message}")
                emptyList()
            }
            val built = HashMap<String, MutableMap<String, MutableList<String>>>()
            for (name in names) {
                val parts = name.split("/")
                if (parts.size != 2 || !parts[1].lowercase().endsWith(".cht")) continue
                val stem = parts[1].dropLast(".cht".length)
                val game = CheatDbNames.splitDevice(stem).first
                built.getOrPut(parts[0]) { HashMap() }.getOrPut(game) { mutableListOf() } += stem
            }
            index = built
            indexStamp = stamp
            return built
        }
    }

    /** Whether the database has a folder for [console]. */
    fun hasConsole(console: Console): Boolean = folder(console) in gamesByFolder()

    /** Every game the database has codes for on [console], by name. */
    fun games(console: Console): List<String> = gamesByFolder()[folder(console)].orEmpty().keys.sortedBy { it.lowercase() }

    /** The files of one game: raw codes first, then by device. */
    fun files(console: Console, game: String): List<DbFile> =
        gamesByFolder()[folder(console)]?.get(game).orEmpty()
            .map { DbFile(it, CheatDbNames.splitDevice(it).second) }
            .sortedWith(compareBy<DbFile> { it.device != null }.thenBy { it.device.orEmpty().lowercase() }.thenBy { it.stem.lowercase() })

    /** [CheatDbNames.matchGames] over [console]'s games. */
    fun match(console: Console, romPath: String, title: String? = null, regionPriority: List<String> = CheatDbNames.REGION_PRIORITY): List<String> =
        CheatDbNames.matchGames(games(console), romPath, title, null, regionPriority)

    /** [CheatDbNames.searchGames] over [console]'s games. */
    fun search(console: Console, query: String, limit: Int = CheatDbNames.SEARCH_LIMIT): List<String> =
        CheatDbNames.searchGames(games(console), query, limit)

    /** The entries of one file; [CheatDatabaseException] when it cannot be read. */
    fun read(console: Console, stem: String): List<DbEntry> {
        val member = "${folder(console)}/$stem.cht"
        val bytes = try {
            ZipFile(file, Charsets.UTF_8).use { zip ->
                val entry = zip.getEntry(member) ?: throw CheatDatabaseException("$member: not in the database")
                if (entry.size > MAX_MEMBER_BYTES) throw CheatDatabaseException("$member: too big for a cheat file")
                zip.getInputStream(entry).use { Cheats.readCapped(it, MAX_MEMBER_BYTES) }
            }
        } catch (e: CheatDatabaseException) {
            throw e
        } catch (e: Exception) {
            // A damaged copy fails as a ZipException, a bad name or a compression the platform lacks: still
            // "unreadable", never a crash.
            if (e !is IOException && e !is IllegalArgumentException && e !is IllegalStateException) throw e
            throw CheatDatabaseException(e.message ?: e.javaClass.simpleName, e)
        }
        return CheatDbNames.parseEntries(Cheats.decode(bytes))
    }

    /** An output that refuses to grow past [max] bytes: a download that big is not the cheat database. */
    private class Capped(out: OutputStream, private val max: Long) : FilterOutputStream(out) {
        private var written = 0L

        override fun write(b: Int) {
            grow(1)
            out.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            grow(len)
            out.write(b, off, len)
        }

        private fun grow(by: Int) {
            written += by
            if (written > max) throw CheatDatabaseException("the download is too big for the cheat database")
        }
    }

    companion object {
        /** Where the buildbot serves the database: RetroArch's `cheats.zip`. */
        const val DEFAULT_URL = "https://buildbot.libretro.com/assets/frontend/cheats.zip"

        /** The download's size as the screen states it before asking (39.4 MB measured on 2026-12-08). */
        const val APPROX_SIZE_MB = 40

        /** Past this age the screen offers to check for new codes. */
        const val STALE_AFTER_DAYS = 30

        /** A member bigger than this is not a cheat file (the biggest is 3 MB). */
        const val MAX_MEMBER_BYTES = 16L * 1024 * 1024

        /** A download bigger than this is not the cheat database: it stops rather than fill the storage. */
        const val MAX_DOWNLOAD_BYTES = 512L * 1024 * 1024

        const val CHUNK_BYTES = 256 * 1024

        private const val DAY_MS = 86_400_000.0

        /** The database's folder for [console]: the name of its libretro thumbnail folder. */
        fun folder(console: Console): String = console.artworkDir.replace('_', ' ')
    }
}
