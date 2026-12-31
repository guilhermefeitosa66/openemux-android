package com.openemux.mobile.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.CRC32

/**
 * What "Update emulators" (issue 1361) asks the buildbot, without downloading what is already current: the core
 * index, the tail of an archive (its zip directory) and a file's size.
 */
interface BuildbotHttp {
    /** The body of [url] as text; an [HttpError] for an answer other than 200. */
    fun text(url: String): String

    /** The last [bytes] of [url] with the file's whole size; null when the server sent the whole file instead. */
    fun tail(url: String, bytes: Long): Tail?

    /** The size of [url] (a HEAD), or -1 when the server does not say. */
    fun size(url: String): Long

    class Tail(val bytes: ByteArray, val total: Long)
}

/** The plain [HttpURLConnection] requests, with the timeouts the downloads use. */
object UrlBuildbotHttp : BuildbotHttp {
    private fun open(url: String, method: String = "GET"): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        requestMethod = method
        setRequestProperty("User-Agent", "OpenEmux")
    }

    override fun text(url: String): String {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) throw httpError(conn)
            return conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    override fun tail(url: String, bytes: Long): BuildbotHttp.Tail? {
        val conn = open(url)
        conn.setRequestProperty("Range", "bytes=-$bytes")
        try {
            val code = conn.responseCode
            // A server that ignores the range sends the whole archive: not read, the item is left unchecked.
            if (code == 200) return null
            if (code != 206) throw httpError(conn)
            val total = conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: return null
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > bytes) return null
                }
            }
            return BuildbotHttp.Tail(out.toByteArray(), total)
        } finally {
            conn.disconnect()
        }
    }

    override fun size(url: String): Long {
        val conn = open(url, "HEAD")
        try {
            if (conn.responseCode != 200) throw httpError(conn)
            return conn.contentLengthLong
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * The buildbot's `.index-extended`: one `date crc32 file` line per core, the CRC32 being that of the core inside the
 * zip, as RetroArch's own core updater reads it. Lines that do not have that shape are skipped.
 */
fun parseCoreIndex(text: String): Map<String, Long> = text.lineSequence().mapNotNull { line ->
    val parts = line.trim().split(Regex("\\s+"))
    if (parts.size != 3 || parts[1].length != 8 || !parts[2].endsWith(".zip")) return@mapNotNull null
    val crc = parts[1].toLongOrNull(16) ?: return@mapNotNull null
    parts[2] to crc
}.toMap()

/** [crc] as the index writes it: eight hex digits. */
fun crcHex(crc: Long): String = "%08x".format(crc)

/**
 * Which entry of the buildbot's core index each core was last updated against (issue 1370): one small file per
 * core in [dir], holding the index CRC and the installed file's CRC. The index's CRC is not always that of the file
 * it serves (PPSSPP on arm64-v8a, 2026-12), and comparing the two alone offered the same build forever. The record
 * counts only while the file is still the one installed then; a new index entry is an update again.
 */
class CoreIndexRecords(private val dir: File) {
    private fun file(core: String) = File(dir, "core-$core.index")

    /** Whether [core], whose file has CRC [local], was installed against the index entry [remote]. */
    fun matches(core: String, remote: Long, local: Long?): Boolean {
        if (local == null) return false
        val words = file(core).takeIf { it.isFile }?.readText()?.trim()?.split(' ') ?: return false
        return words.size == 2 && words[0].toLongOrNull(16) == remote && words[1].toLongOrNull(16) == local
    }

    /** Records that [core], now with CRC [local], was installed against the index entry [remote]. */
    fun record(core: String, remote: Long, local: Long) {
        dir.mkdirs()
        file(core).writeText("${crcHex(remote)} ${crcHex(local)}")
    }
}

/** The CRC32 of [file], or null when it is not there. */
fun crc32(file: File): Long? {
    if (!file.isFile) return null
    val crc = CRC32()
    file.inputStream().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            crc.update(buf, 0, n)
        }
    }
    return crc.value
}

/** A zip's central directory read from the end of the archive alone, so a check costs kilobytes, not the archive. */
object ZipDirectory {
    data class Entry(val name: String, val crc: Long, val size: Long) {
        val directory get() = name.endsWith("/")
    }

    sealed interface Parsed {
        data class Entries(val entries: List<Entry>) : Parsed
        /** The directory starts before the tail: this many bytes from the end hold it. */
        data class Needs(val bytes: Long) : Parsed
        /** Not a zip this can read (no end record, ZIP64, damaged). */
        data object Unreadable : Parsed
    }

    private const val END = 0x06054b50L
    private const val HEADER = 0x02014b50L
    private const val END_SIZE = 22

    /** [tail] is the last bytes of an archive of [total] bytes. */
    fun parse(tail: ByteArray, total: Long): Parsed {
        val end = (tail.size - END_SIZE downTo 0).firstOrNull { u32(tail, it) == END } ?: return Parsed.Unreadable
        val count = u16(tail, end + 10)
        val size = u32(tail, end + 12)
        val offset = u32(tail, end + 16)
        if (count == 0xFFFF || size == 0xFFFFFFFFL || offset == 0xFFFFFFFFL) return Parsed.Unreadable
        val tailStart = total - tail.size
        if (offset < tailStart) return Parsed.Needs(total - offset)
        var at = (offset - tailStart).toInt()
        val entries = ArrayList<Entry>(count)
        repeat(count) {
            if (at + 46 > tail.size || u32(tail, at) != HEADER) return Parsed.Unreadable
            val nameLength = u16(tail, at + 28)
            if (at + 46 + nameLength > tail.size) return Parsed.Unreadable
            val name = String(tail, at + 46, nameLength, Charsets.UTF_8)
            entries += Entry(name, u32(tail, at + 16), u32(tail, at + 24))
            at += 46 + nameLength + u16(tail, at + 30) + u16(tail, at + 32)
        }
        return Parsed.Entries(entries)
    }

    private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, at: Int) = (u16(b, at).toLong()) or (u16(b, at + 2).toLong() shl 16)
}

/**
 * Whether an archive the app installed differs from the copy on the server: every file [keep] would extract (under
 * the name it gives) is compared with the one in [dir] by size and CRC32. Null when it cannot be told (the server
 * ignored the range, the directory could not be read), and the archive's size with the answer.
 */
fun archiveOutdated(http: BuildbotHttp, url: String, dir: File, keep: (String) -> String?): Pair<Boolean, Long>? {
    var tail = http.tail(url, FIRST_TAIL) ?: return null
    var parsed = ZipDirectory.parse(tail.bytes, tail.total)
    if (parsed is ZipDirectory.Parsed.Needs) {
        tail = http.tail(url, parsed.bytes + 1024) ?: return null
        parsed = ZipDirectory.parse(tail.bytes, tail.total)
    }
    val entries = (parsed as? ZipDirectory.Parsed.Entries)?.entries ?: return null
    val outdated = entries.any { entry ->
        if (entry.directory) return@any false
        val name = keep(entry.name) ?: return@any false
        val local = File(dir, name)
        local.length() != entry.size || crc32(local) != entry.crc
    }
    return outdated to tail.total
}

private const val FIRST_TAIL = 64L * 1024

/** An answer other than 200; [retryAfter] is its `Retry-After` header, if any (issue 1423). */
class HttpError(val code: Int, val retryAfter: String? = null) : IOException("HTTP $code")

/**
 * The [HttpError] for [conn]'s answer, with its `Retry-After` or, when GitHub's primary rate limit is spent (it sends
 * no `Retry-After` then), the wait until its `X-RateLimit-Reset` (issue 1585).
 */
fun httpError(conn: HttpURLConnection): HttpError = conn.responseCode.let {
    HttpError(
        it,
        waitHeader(conn.getHeaderField("Retry-After"), conn.getHeaderField("X-RateLimit-Remaining"), conn.getHeaderField("X-RateLimit-Reset")),
    )
}

/**
 * [retryAfter] when the server sent one; otherwise, once a rate limit is spent ([remaining] is 0), the seconds until
 * [reset] (epoch seconds), as a `Retry-After` would say them; null when nothing says to wait.
 */
internal fun waitHeader(retryAfter: String?, remaining: String?, reset: String?, now: Long = System.currentTimeMillis()): String? {
    if (retryAfter != null) return retryAfter
    if (remaining?.trim() != "0") return null
    val at = reset?.trim()?.toLongOrNull() ?: return null
    return maxOf(0L, at - now / 1000).toString()
}
