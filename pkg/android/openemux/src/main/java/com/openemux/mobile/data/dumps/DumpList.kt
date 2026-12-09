package com.openemux.mobile.data.dumps

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** A read-only SQL connection: every value comes back as text, null for SQL NULL. Throws on any failure. */
interface SqlSource : Closeable {
    fun rows(sql: String, args: List<String> = emptyList()): List<List<String?>>
}

/**
 * The dump list (issue 1279): the desktop's `identity.db` (built by its `tools/generate_identity_db.py` from the
 * No-Intro and Redump DATs), shipped zipped in the APK and extracted once to [dbFile]. It is extracted again only
 * when the shipped member's CRC and size differ from the ones recorded beside it, as on the desktop.
 *
 * Never throws to callers: without a usable list [version] is "" and every query answers nothing.
 */
class DumpList(
    private val dbFile: File,
    /** The shipped `identity.db.zip`, or null when this build has none. */
    private val shipped: () -> InputStream?,
    private val open: (File) -> SqlSource,
    private val log: (String) -> Unit = {},
) {
    @Volatile private var version: String? = null
    private var source: SqlSource? = null
    private val lock = Any()

    private val marker: File get() = File(dbFile.path + ".source")

    /** The list's version, read once (extracting it the first time); "" when there is no list it can read. */
    fun version(): String = synchronized(lock) { version ?: readVersion()?.also { version = it }.orEmpty() }

    /** What [version] read, or null when it was not read yet. Opens nothing, so the main thread may ask. */
    fun loadedVersion(): String? = version

    fun available(): Boolean = version().isNotEmpty()

    /** The version, "" for no usable list, or null for a failure worth trying again (extraction, opening). */
    private fun readVersion(): String? {
        if (!extract()) return if (extractionFailed) null else ""
        var sql: SqlSource? = null
        return try {
            sql = open(dbFile)
            val meta = sql.rows("SELECT key, value FROM meta").associate { it[0].orEmpty() to it[1].orEmpty() }
            sql.rows("SELECT 1 FROM dumps LIMIT 1")
            sql.rows("SELECT 1 FROM files LIMIT 1")
            if (meta["format"] != FORMAT_VERSION) {
                log("dump list of another format: ${meta["format"]}")
                runCatching { sql.close() }
                ""
            } else {
                source = sql
                meta["version"].orEmpty().ifEmpty { "unversioned" }
            }
        } catch (e: Exception) {
            log("dump list unreadable: $e")
            runCatching { sql?.close() }
            ""
        }
    }

    /** Whether the last extraction failed (storage full...): the next use tries again. */
    @Volatile private var extractionFailed = false

    /** Puts the shipped list where it is read from. False when there is none. */
    private fun extract(): Boolean {
        val zip = try {
            shipped()?.let(::ZipInputStream)
        } catch (e: Exception) {
            log("dump list not shipped: $e")
            null
        } ?: return dbFile.isFile
        val tmp = File(dbFile.path + ".tmp")
        extractionFailed = false
        return try {
            zip.use { input ->
                val entry = generateSequence { input.nextEntry }.firstOrNull { it.name == DB_FILENAME } ?: return dbFile.isFile
                val recorded = runCatching { marker.readText().trim() }.getOrNull()?.takeIf { dbFile.isFile }
                // A zip written by Python carries the CRC and size before the data; a streamed one only after it.
                if (entry.crc >= 0 && entry.size >= 0 && stampOf(entry) == recorded) return true
                dbFile.parentFile?.mkdirs()
                tmp.outputStream().use { input.copyTo(it) }
                val stamp = stampOf(entry)
                if (stamp == recorded) {
                    tmp.delete()
                    return true
                }
                if (!tmp.renameTo(dbFile)) throw java.io.IOException("cannot move ${tmp.name}")
                marker.writeText(stamp)
                log("dump list extracted: $dbFile")
                true
            }
        } catch (e: Exception) {
            log("dump list extraction failed: $e")
            tmp.delete()
            extractionFailed = !dbFile.isFile
            dbFile.isFile
        }
    }

    private fun stampOf(entry: java.util.zip.ZipEntry) = "%08X:%d".format(entry.crc and 0xFFFFFFFFL, entry.size)

    /** Rows for [sql], or none when there is no list or the query fails. */
    fun query(sql: String, args: List<String> = emptyList()): List<List<String?>> {
        if (!available()) return emptyList()
        return try {
            synchronized(lock) { source?.rows(sql, args) }.orEmpty()
        } catch (e: Exception) {
            log("dump list query failed: $e")
            emptyList()
        }
    }

    /** `(dump id, sha1)` of the dumps of [system] holding a file of that size and CRC, with [tracks] files. */
    fun dumpsWithFile(system: String, size: Long, crc32: String, tracks: Int): List<Pair<Long, String?>> =
        query(
            "SELECT files.dump_id, files.sha1 FROM files JOIN dumps ON dumps.id = files.dump_id" +
                " WHERE files.crc32 = ? AND files.size = ? AND dumps.system = ? AND dumps.tracks = ? ORDER BY files.dump_id",
            listOf(crc32.uppercase(), size.toString(), system, tracks.toString()),
        ).mapNotNull { row -> row[0]?.toLongOrNull()?.let { it to row[1] } }

    /** `(size, crc32, sha1)` of one dump's files. */
    fun filesOf(dumpId: Long): List<DumpHash> =
        query("SELECT size, crc32, sha1 FROM files WHERE dump_id = ? ORDER BY rowid", listOf(dumpId.toString()))
            .mapNotNull { row -> row[0]?.toLongOrNull()?.let { DumpHash(it, row[1].orEmpty(), row[2]) } }

    /** The [Identification] of a dump: verified, or unknown when the id is not there. */
    fun describe(dumpId: Long): Identification {
        val row = query(
            "SELECT name, region, languages, revision, source FROM dumps WHERE id = ?", listOf(dumpId.toString()),
        ).firstOrNull() ?: return Identification(Identification.Status.UNKNOWN)
        return Identification(Identification.Status.VERIFIED, row[0].orEmpty(), row[1].orEmpty(), row[2].orEmpty(), row[3].orEmpty(), row[4].orEmpty())
    }

    companion object {
        /** The schema's version in `meta`: a list of another one is not read. */
        const val FORMAT_VERSION = "1"
        const val DB_FILENAME = "identity.db"
        /** Where the APK carries it (the `src/main/dumplist` assets folder). */
        const val ASSET = "identity.db.zip"
    }
}
