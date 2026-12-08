package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import java.io.InputStream

/**
 * Bringing over what the player had in another frontend (issue 1179, the desktop's 1173): RetroArch's playlists and
 * runtime logs, ES-DE's game lists. Everything here is plain Kotlin, so it runs as JVM tests; only [TreeFiles] talks
 * to the Storage Access Framework.
 */
enum class Source(val label: String) { RETROARCH("RetroArch"), ESDE("ES-DE") }

/** One file of the picked folder: its path inside the folder ("gamelists/snes/gamelist.xml") and how to read it. */
class SourceFile(val path: String, val size: Long, val open: () -> InputStream?) {
    val name: String get() = path.substringAfterLast('/')

    /** The folder holding the file, "" at the top of the picked folder. */
    val parent: String get() = path.substringBeforeLast('/', "").substringAfterLast('/')
}

/** What another frontend knows of one game. Empty values are "unknown"; nothing here has been matched yet. */
data class ImportedGame(
    val source: Source,
    /** Null when the file does not say (a runtime log, a game list in a folder with no system name). */
    val console: Console?,
    /** The names the game's file may have in the library, most likely first. */
    val names: List<String>,
    val playSeconds: Long = 0L,
    /** Epoch milliseconds; 0 is never. */
    val lastPlayed: Long = 0L,
    val favorite: Boolean = false,
    /** [com.openemux.mobile.data.GameInfo] fields, the rating among them, already cleaned. */
    val info: Map<String, String> = emptyMap(),
) {
    /** Whether the entry carries anything worth bringing over. */
    val hasData: Boolean get() = playSeconds > 0 || lastPlayed > 0 || favorite || info.isNotEmpty()

    /** The name the preview lists it under. */
    val label: String get() = names.firstOrNull().orEmpty()
}

/** Everything read from a folder; [truncated] when the folder was too big to walk to the end. */
data class ReadResult(val games: List<ImportedGame>, val sources: Set<Source>, val unreadable: Int, val truncated: Boolean = false)

object CarryOverFiles {
    /** A file bigger than this is not read: no game list or log comes near it, and it would only fill the memory. */
    const val MAX_BYTES = 32L shl 20

    /** Folders that never hold a list or a log and can hold thousands of files (media, ROMs, cores...). */
    private val SKIPPED_DIRS = setOf(
        "media", "downloaded_media", "roms", "thumbnails", "cores", "system", "saves", "states", "screenshots",
        "shaders", "assets", "overlays", "downloads", "database", "info", "autoconfig", "themes", "bios",
    )

    /** Whether the walk goes into a folder named [name]. */
    fun walksInto(name: String): Boolean = name.lowercase() !in SKIPPED_DIRS && !name.startsWith(".")

    /** Whether a file named [name] is one this feature reads. */
    fun wanted(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".lpl") || n.endsWith(".lrtl") || n == "gamelist.xml"
    }

    /** Reads every file this feature knows in [files]; a file that cannot be read is counted, never thrown. */
    fun read(files: List<SourceFile>, truncated: Boolean = false): ReadResult {
        var unreadable = 0
        val texts = files.filter { wanted(it.name) }.mapNotNull { f ->
            val text = readText(f)
            if (text == null) unreadable++
            text?.let { f to it }
        }
        val retroArch = RetroArchReader.read(texts.filter { !it.first.name.equals("gamelist.xml", ignoreCase = true) })
        val esDe = EsDeReader.read(texts.filter { it.first.name.equals("gamelist.xml", ignoreCase = true) })
        val sources = buildSet {
            if (retroArch.found) add(Source.RETROARCH)
            if (esDe.found) add(Source.ESDE)
        }
        return ReadResult(retroArch.games + esDe.games, sources, unreadable + retroArch.unreadable + esDe.unreadable, truncated)
    }

    /** The whole file as text; null when it is too big or cannot be opened. */
    internal fun readText(file: SourceFile): String? {
        if (file.size > MAX_BYTES) return null
        return runCatching {
            file.open()?.use { input ->
                val bytes = input.readNBytesCapped(MAX_BYTES)
                bytes?.toString(Charsets.UTF_8)
            }
        }.getOrNull()
    }

    /** Up to [cap] bytes; null when the stream has more (a size the provider did not report). */
    private fun InputStream.readNBytesCapped(cap: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) return out.toByteArray()
            total += n
            if (total > cap) return null
            out.write(buffer, 0, n)
        }
    }
}

/** One reader's share of a folder: the games, whether any of its files was there at all, and the files it could not parse. */
internal data class ReaderResult(val games: List<ImportedGame>, val found: Boolean, val unreadable: Int)
