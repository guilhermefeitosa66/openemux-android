package com.openemux.mobile.data.metadata

import android.util.Log
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.RomIdentity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * The offline database (issue 1280, the desktop's `metadata_sources/libretro.py`): libretro-database's facts by
 * console and CRC32. `assets/metadata/game_facts.tsv.gz` is the desktop's `data/game_facts.tsv`, gzipped in git (the
 * APK build unpacks it to `metadata/game_facts.tsv`, so either form is read): built by
 * its `tools/build_game_facts.py` from libretro-database's `metadat/` (CC BY-SA 4.0, credited in the file's header and
 * in About › Notices). One line per console and CRC32: developer, publisher, genre, franchise, release year and month,
 * and the number of players.
 *
 * No network, no account and no quota, so a lookup still fills those fields when ScreenScraper is off, out of quota
 * or unreachable. The file is read once, on the first lookup, and kept in memory.
 */
class OfflineSource(
    /** Opens the file, plain or gzipped; null when this installation has none. */
    private val open: () -> InputStream?,
    private val crcOf: (File, Set<String>) -> String? = { file, extensions ->
        runCatching { RomIdentity.of(file, extensions).crc }.getOrNull()
    },
) : MetadataSource {
    override val id = SourceId.LIBRETRO
    override val fields = setOf("developer", "publisher", "genre", "series", "players", "release_date")

    private var table: Map<String, Map<String, Map<String, String>>>? = null

    /** Whether the file is there: asked from the UI, so it never waits on [table]'s lock while the file is read. */
    private val present: Boolean by lazy {
        try {
            open()?.use { true } ?: false
        } catch (_: IOException) {
            false
        }
    }

    override fun unavailable(): Unavailable? = if (present) null else Unavailable.NO_DATA

    /** The whole file, read on first use; empty when it cannot be. */
    @Synchronized
    fun table(): Map<String, Map<String, Map<String, String>>> = table ?: (try {
        open()?.use { stream -> unpacked(stream).bufferedReader().useLines { parse(it) } } ?: emptyMap()
    } catch (e: IOException) {
        Log.w(TAG, "offline game info unreadable: ${e.message}")
        emptyMap()
    }).also { table = it }

    override suspend fun lookUp(game: GameQuery, ids: Map<String, String>, run: SourceRun): Answer {
        val file = game.file
        val games = table()[game.console.id]
        if (games == null || file == null || game.console == Console.ARCADE || file.extension.lowercase() in DISC_EXTENSIONS) {
            return Answer(status = LookupStatus.NOT_FOUND)
        }
        val fields = crcOf(file, game.console.extensions)?.let { games[it.uppercase()] } ?: return Answer(status = LookupStatus.NOT_FOUND)
        return Answer(fields, by = MatchBy.CHECKSUM, status = LookupStatus.FOUND)
    }

    companion object {
        private const val TAG = "OpenEmux"

        /** [stream] as text: through gzip when it starts with gzip's magic bytes, as it is otherwise. */
        fun unpacked(stream: InputStream): InputStream {
            val buffered = stream.buffered()
            buffered.mark(2)
            val gzip = buffered.read() == 0x1f && buffered.read() == 0x8b
            buffered.reset()
            return if (gzip) GZIPInputStream(buffered) else buffered
        }

        /** The file's columns after the console and the CRC. */
        val COLUMNS = listOf("developer", "publisher", "genre", "franchise", "releaseyear", "releasemonth", "maxusers")

        /**
         * Disc images and their sheets are never hashed: a .chd or .iso is gigabytes to read, and its checksum (or a
         * sheet's) is not a track CRC the database lists, so it could only ever come back "not found".
         */
        val DISC_EXTENSIONS = setOf("chd", "cue", "gdi", "cdi", "iso", "m3u", "ccd", "pbp", "cso", "rvz", "gcm", "ciso")

        /** Our fields from one line's columns (`{column: value}`), the desktop's `facts_fields`. */
        fun factsFields(row: Map<String, String>): Map<String, String> {
            val fields = linkedMapOf(
                "developer" to row["developer"].orEmpty(),
                "publisher" to row["publisher"].orEmpty(),
                "genre" to row["genre"].orEmpty(),
                "series" to row["franchise"].orEmpty(),
            )
            val year = row["releaseyear"].orEmpty()
            if (year.length == 4 && year.all { it.isDigit() }) {
                val month = row["releasemonth"].orEmpty().takeIf { m -> m.isNotEmpty() && m.length <= 2 && m.all { it.isDigit() } }?.toInt()
                fields["release_date"] = if (month != null && month in 1..12) "$year-%02d".format(month) else year
            }
            val users = row["maxusers"].orEmpty().takeIf { u -> u.isNotEmpty() && u.length <= 3 && u.all { it.isDigit() } }?.toInt() ?: 0
            // Written the way ScreenScraper writes it: "1-4", or "1".
            if (users > 0) fields["players"] = if (users == 1) "1" else "1-$users"
            return fields.filterValues { it.isNotEmpty() }
        }

        /** `{console: {crc32: fields}}` from the file's lines; comments, the column header and malformed lines skipped. */
        fun parse(lines: Sequence<String>): Map<String, Map<String, Map<String, String>>> {
            val table = HashMap<String, HashMap<String, Map<String, String>>>()
            for (line in lines) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.trimEnd('\n', '\r').split('\t')
                if (parts.size != 2 + COLUMNS.size || parts[0] == "console") continue
                val fields = factsFields(COLUMNS.zip(parts.drop(2)).toMap())
                if (fields.isNotEmpty()) table.getOrPut(parts[0]) { HashMap() }[parts[1].uppercase()] = fields
            }
            return table
        }
    }
}
