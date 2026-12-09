package com.openemux.mobile.data.dumps

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * What a dump list (No-Intro, Redump) compares: the size, CRC32 and SHA-1 (uppercase hex) of the dump itself, with
 * any header left out ([skipped] bytes) and a Nintendo 64 image in big-endian order. [sha1] is null for a zipped
 * entry too big to inflate.
 */
data class DumpHash(val size: Long, val crc32: String, val sha1: String?, val skipped: Int = 0)

/** Reads the [DumpHash]es of a file: the desktop's `hasher.dump_hashes` (issue 1211). */
object DumpHashing {
    /** Above this uncompressed size a zipped ROM is described by the CRC and size of its directory alone. */
    const val MAX_ZIP_READ = 64L * 1024 * 1024

    private const val CHUNK = 64 * 1024

    /**
     * The hashes a dump list may know a cartridge (or a disc track, [consoleId] null) by, best first: the dump
     * without its header first, then, when a header was skipped, the whole file, since some lists carry headered
     * entries. A `.zip` is described by the ROM inside it, the first entry with one of [extensions].
     *
     * Empty when nothing could be read. [active] is asked between two blocks: false stops the read with a
     * [CancellationException].
     */
    fun of(file: File, consoleId: String?, extensions: Set<String>, active: () -> Boolean = { true }): List<DumpHash> {
        if (file.extension.equals("zip", ignoreCase = true)) zipped(file, consoleId, extensions, active)?.let { return it }
        return try {
            file.inputStream().use { stream(it, file.length(), file.extension, consoleId, active) }
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Null when [file] is not a readable zip holding a ROM: it is then hashed as the plain file it is. */
    private fun zipped(file: File, consoleId: String?, extensions: Set<String>, active: () -> Boolean): List<DumpHash>? = try {
        ZipFile(file).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull { e ->
                !e.isDirectory && !isJunk(e.name) && e.name.substringAfterLast('.', "").lowercase() in extensions
            }
            when {
                entry == null -> emptyList()
                entry.size !in 0..MAX_ZIP_READ -> listOf(DumpHash(entry.size, hex(entry.crc), null))
                else -> zip.getInputStream(entry).use {
                    stream(it, entry.size, entry.name.substringAfterLast('.', ""), consoleId, active)
                }
            }
        }
    } catch (_: IOException) {
        null
    }

    private fun isJunk(name: String): Boolean = name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith(".")

    /** One read of [input] for the dump's hashes and, when a header is skipped, the whole file's. */
    internal fun stream(input: InputStream, size: Long, extension: String, consoleId: String?, active: () -> Boolean): List<DumpHash> {
        val head = readUpTo(input, RomHeaders.HEAD_BYTES)
        val id = consoleId.orEmpty()
        val skip = RomHeaders.headerSize(id, head, size, extension)
        val order = RomHeaders.n64Order(id, head)
        val bodyCrc = CRC32()
        val bodySha = sha1()
        val wholeCrc = CRC32().apply { update(head) }
        val wholeSha = sha1().apply { update(head) }
        var pending = if (skip < head.size) head.copyOfRange(skip, head.size) else ByteArray(0)
        if (skip > head.size) {
            val rest = readUpTo(input, skip - head.size)
            wholeCrc.update(rest)
            wholeSha.update(rest)
        }
        val buf = ByteArray(CHUNK)
        while (true) {
            if (!active()) throw CancellationException("dump read abandoned")
            val n = input.read(buf).coerceAtLeast(0)
            if (skip > 0 && n > 0) {
                wholeCrc.update(buf, 0, n)
                wholeSha.update(buf, 0, n)
            }
            val data = if (pending.isEmpty()) buf.copyOf(n) else pending + buf.copyOf(n)
            if (data.isEmpty()) break
            var cut = data.size
            pending = ByteArray(0)
            if (order != null && n > 0) {
                // Whole words only, so a word is never split between two reads.
                cut = data.size - data.size % 4
                pending = data.copyOfRange(cut, data.size)
            }
            RomHeaders.toBigEndian(data, cut, order)
            bodyCrc.update(data, 0, cut)
            bodySha.update(data, 0, cut)
            if (n == 0 && pending.isEmpty()) break
        }
        val found = mutableListOf(DumpHash(size - skip, hex(bodyCrc.value), hexOf(bodySha.digest()), skip))
        if (skip > 0) found += DumpHash(size, hex(wholeCrc.value), hexOf(wholeSha.digest()))
        return found
    }

    private fun readUpTo(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var got = 0
        while (got < count) {
            val n = input.read(out, got, count - got)
            if (n < 0) break
            got += n
        }
        return if (got == count) out else out.copyOf(got)
    }

    private fun sha1(): MessageDigest = MessageDigest.getInstance("SHA-1")

    internal fun hex(crc: Long): String = "%08X".format(crc and 0xFFFFFFFFL)

    private fun hexOf(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }
}
