package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * RetroArch's side (issue 1179). Playlists (`*.lpl`, JSON) say which console a file belongs to, and
 * `content_favorites.lpl` which games are favorites. Runtime logs (`*.lrtl`, JSON) hold the play time and the last
 * time played: one per game under `logs/` when the aggregate log is on, one per core under `logs/<core>/` when the
 * per-core log is. RetroArch has no rating of its own.
 */
internal object RetroArchReader {
    private const val FAVORITES = "content_favorites.lpl"

    /** RetroArch's playlist names, by console: its database names, the same as the thumbnail folders. */
    private val CONSOLES: Map<String, Console> = buildMap {
        Console.entries.forEach { put(it.artworkDir.replace('_', ' ').lowercase(), it) }
        listOf("mame", "mame 2003-plus", "mame 2003", "mame 2010", "mame 2015", "fbneo - arcade games", "fb neo - arcade games", "fbalpha")
            .forEach { put(it, Console.ARCADE) }
    }

    /** The console a playlist ("Nintendo - Game Boy.lpl") or a `db_name` names; null for anything else. */
    fun consoleOf(playlist: String?): Console? =
        playlist?.trim()?.removeSuffix(".lpl")?.removeSuffix(".LPL")?.lowercase()?.let { CONSOLES[it] }

    /** The names the file at [path] may have in the library: an archive's member gives its archive and itself. */
    fun namesOf(path: String): List<String> {
        val hash = path.indexOf('#')
        val archive = if (hash > 0) path.substring(0, hash) else null
        if (archive != null && ARCHIVE.containsMatchIn(archive)) {
            return listOf(baseName(archive), baseName(path.substring(hash + 1))).filter { it.isNotEmpty() }.distinct()
        }
        return listOf(baseName(path)).filter { it.isNotEmpty() }
    }

    private val ARCHIVE = Regex("""\.(zip|7z)$""", RegexOption.IGNORE_CASE)

    private fun baseName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\').trim()

    /** "H:MM:SS" → seconds; null when it is not that. */
    fun runtimeSeconds(text: String?): Long? {
        val parts = text?.trim()?.split(':') ?: return null
        if (parts.size != 3) return null
        val (h, m, s) = parts.map { it.toLongOrNull() ?: return null }
        if (h < 0 || m !in 0..59 || s !in 0..59) return null
        return h * 3600 + m * 60 + s
    }

    /** "2023-01-02 13:14:15", in the device's time, → epoch milliseconds; 0 when it is not that. */
    fun lastPlayed(text: String?, zone: TimeZone = TimeZone.getDefault()): Long {
        val t = text?.trim().orEmpty()
        if (!LAST_PLAYED.matches(t)) return 0L
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { isLenient = false; timeZone = zone }
        return runCatching { format.parse(t)!!.time }.getOrDefault(0L).coerceAtLeast(0L)
    }

    private val LAST_PLAYED = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")

    private class Entry(val console: Console?, val names: List<String>)

    /** A playlist's entries; throws on a file that is not one. */
    private fun playlist(file: SourceFile, text: String): List<Entry> {
        val items = JSONObject(text).getJSONArray("items")
        val own = consoleOf(file.name)
        return (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val names = namesOf(item.optString("path"))
            if (names.isEmpty()) return@mapNotNull null
            Entry(consoleOf(item.optString("db_name")) ?: own, names)
        }
    }

    private class Log(val name: String, val aggregate: Boolean, val seconds: Long, val lastPlayed: Long)

    /** A runtime log; throws on a file that is not one. */
    private fun log(file: SourceFile, text: String, zone: TimeZone): Log {
        val json = JSONObject(text)
        val seconds = runtimeSeconds(json.optString("runtime")) ?: throw IllegalArgumentException("no runtime")
        // The aggregate log sits right in `logs/`, or at the top when that folder itself was picked; a per-core one is a
        // folder further down.
        val aggregate = file.parent.equals("logs", ignoreCase = true) || '/' !in file.path
        return Log(file.name.dropLast(".lrtl".length), aggregate, seconds, lastPlayed(json.optString("last_played"), zone))
    }

    fun read(files: List<Pair<SourceFile, String>>, zone: TimeZone = TimeZone.getDefault()): ReaderResult {
        var unreadable = 0
        val playlists = files.filter { it.first.name.endsWith(".lpl", ignoreCase = true) }
        val logFiles = files.filter { it.first.name.endsWith(".lrtl", ignoreCase = true) }
        // History playlists list what ran lately, the same files as the others, with nothing more to say.
        val entries = playlists.filterNot { HISTORY.matches(it.first.name.lowercase()) }.associate { (file, text) ->
            file to runCatching { playlist(file, text) }.getOrElse { unreadable++; emptyList() }
        }
        val favorites = entries.filterKeys { it.name.equals(FAVORITES, ignoreCase = true) }.values.flatten()
        // What the playlists say of each stem a runtime log may name: its console, when they agree on one (a log does
        // not say it), and the files it comes in (a log names an archive's member, the library holds the archive).
        val byStem = entries.filterKeys { !it.name.equals(FAVORITES, ignoreCase = true) }.values.flatten()
            .flatMap { e -> e.names.map { stem(it) to e } }
            .groupBy({ it.first }, { it.second })
        val consoleByStem = byStem.mapValues { (_, es) -> es.map { it.console }.distinct().singleOrNull() }
        val namesByStem = byStem.mapValues { (_, es) -> es.flatMap { it.names } }

        val logs = logFiles.mapNotNull { (file, text) -> runCatching { log(file, text, zone) }.getOrElse { unreadable++; null } }
        // One game, one total: the aggregate log when there is one, else the per-core logs added up.
        val played = logs.groupBy { it.name.lowercase() }.map { (_, group) ->
            val aggregate = group.filter { it.aggregate }
            val counted = aggregate.ifEmpty { group }
            val name = group.first().name
            ImportedGame(
                Source.RETROARCH, consoleByStem[name.lowercase()], (listOf(name) + namesByStem[name.lowercase()].orEmpty()).distinct(),
                playSeconds = if (aggregate.isNotEmpty()) aggregate.maxOf { it.seconds } else counted.sumOf { it.seconds },
                lastPlayed = group.maxOf { it.lastPlayed },
            )
        }
        val favored = favorites.map { ImportedGame(Source.RETROARCH, it.console, it.names, favorite = true) }
        return ReaderResult((played + favored).filter { it.hasData }, playlists.isNotEmpty() || logFiles.isNotEmpty(), unreadable)
    }

    private val HISTORY = Regex("""content_(\w+_)?history\.lpl""")

    /** A file name without its extension, lowercased: how a runtime log names a game. */
    private fun stem(name: String): String = name.substringBeforeLast('.').lowercase()
}
