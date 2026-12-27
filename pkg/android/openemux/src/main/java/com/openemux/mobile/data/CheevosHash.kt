package com.openemux.mobile.data

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Identifies a game the way RetroAchievements does (issue 1041, the desktop's `core/cheevos_hash.py` of issue 1026).
 *
 * RetroAchievements does not use the plain MD5 of the file for every console: cartridge dumps lose a copier or
 * emulator header first, Nintendo 64 images are hashed in big-endian byte order, and a disc is identified by a few
 * sectors of its data track rather than by the whole image. These are the rules of RetroAchievements' game
 * identification, as rcheevos implements them: https://docs.retroachievements.org/developer-docs/game-identification.html
 *
 * [gameHash] answers with the lowercase MD5 RetroAchievements lists for a game, or null when the file cannot be
 * identified (unreadable, too big for a cartridge, a disc format not read here such as CHD, a console whose rule is
 * not implemented). Null only means "no badge". The rules and the console table match the desktop's line by line, so
 * both apps agree on every game.
 */
object CheevosHash {
    /** OpenEmux console id → RetroAchievements console id (`ConsoleID` in the Web API). */
    val RA_CONSOLE_IDS: Map<String, Int> = mapOf(
        "MD" to 1, "N64" to 2, "SFC" to 3, "GB" to 4, "GBA" to 5, "GBC" to 6, "FC" to 7, "PCE" to 8, "MCD" to 9,
        "S32X" to 10, "SMS" to 11, "PS" to 12, "LYNX" to 13, "NGP" to 14, "GG" to 15, "GC" to 16, "NDS" to 18,
        "O2" to 23, "A2600" to 25, "VB" to 28, "SG1000" to 33, "SATURN" to 39, "PSP" to 41, "CV" to 44, "INTV" to 45,
        "VECTREX" to 46, "A7800" to 51, "WS" to 53, "PCECD" to 76, "FDS" to 81, "POKEMINI" to 24,
    )

    /** Above this a cartridge is not a cartridge: the largest real ones (N64) are 64 MiB. */
    const val CARTRIDGE_CAP_BYTES = 64L * 1024 * 1024

    /** The cap on a disc's boot executable, as rcheevos applies it. */
    const val EXECUTABLE_CAP_BYTES = 64L * 1024 * 1024

    /** A directory listing larger than this is a damaged image, not a disc. */
    const val DIRECTORY_CAP_BYTES = 1L * 1024 * 1024

    /** Consoles whose hash is the MD5 of the whole file. */
    private val PLAIN = setOf("MD", "GB", "GBA", "GBC", "S32X", "SMS", "NGP", "GG", "O2", "A2600", "VB", "SG1000", "CV", "INTV", "VECTREX", "WS", "POKEMINI")

    /** Cartridge consoles with a rule of their own. */
    private val RULES = setOf("FC", "FDS", "SFC", "PCE", "A7800", "LYNX", "N64")

    /** Disc consoles identified here. */
    private val DISCS = setOf("MCD", "SATURN", "PS")

    private val SEGA_MAGIC = mapOf("MCD" to "SEGADISCSYSTEM  ", "SATURN" to "SEGA SEGASATURN ")

    /** True when a game of this console can be identified at all. */
    fun isSupported(consoleId: String): Boolean = consoleId in PLAIN || consoleId in RULES || consoleId in DISCS

    /**
     * The RetroAchievements hash of [file], lowercase hex, or null. [extensions] are the console's, to find the ROM
     * inside a zip. Never throws.
     */
    fun gameHash(file: File, consoleId: String, extensions: Set<String> = emptySet()): String? {
        if (!isSupported(consoleId)) return null
        return try {
            if (consoleId in DISCS) return discHash(file, consoleId)
            val data = cartridgeBytes(file, extensions) ?: return null
            val body = cartridgeRule(consoleId, data) ?: return null
            md5Hex(body)
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // A damaged image read past its end, or a header with nonsense offsets: no badge, nothing else.
            null
        }
    }

    // ----- cartridges -------------------------------------------------------------------------------------------

    internal fun cartridgeRule(consoleId: String, data: ByteArray): ByteArray? = when (consoleId) {
        // iNES / NES 2.0: a 16-byte header the emulator reads, not the game.
        "FC" -> if (data.startsWith("NES\u001a")) data.copyOfRange(16, data.size) else data
        "FDS" -> if (data.startsWith("FDS\u001a")) data.copyOfRange(16, data.size) else data
        // A copier header: 512 bytes on top of a multiple of 8 KiB.
        "SFC" -> if (data.size % 8192 == 512) data.copyOfRange(512, data.size) else data
        // rcheevos tests the size's 512 bit, not a remainder.
        "PCE" -> if (data.size and 512 != 0) data.copyOfRange(512, data.size) else data
        "A7800" -> if (data.size >= 10 && String(data, 1, 9, Charsets.ISO_8859_1) == "ATARI7800") data.copyOfRange(128.coerceAtMost(data.size), data.size) else data
        "LYNX" -> if (data.startsWith("LYNX\u0000")) data.copyOfRange(64.coerceAtMost(data.size), data.size) else data
        "N64" -> n64(data)
        else -> data
    }

    /** The big-endian (`.z64`) form, whatever order the dump is in; null when the first byte is none of the three. */
    private fun n64(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        return when (data[0].toInt() and 0xFF) {
            0x80 -> data
            0x37 -> ByteArray(data.size).also { out ->
                // .v64: every 16-bit word byte-swapped.
                var i = 0
                while (i + 1 < data.size) { out[i] = data[i + 1]; out[i + 1] = data[i]; i += 2 }
                if (i < data.size) out[i] = data[i]
            }
            0x40 -> ByteArray(data.size).also { out ->
                // .n64: little-endian 32-bit words.
                val whole = data.size - data.size % 4
                var i = 0
                while (i < whole) { for (k in 0 until 4) out[i + k] = data[i + 3 - k]; i += 4 }
                for (j in whole until data.size) out[j] = data[j]
            }
            else -> null
        }
    }

    /** The ROM's bytes, the entry's for a `.zip`; null when too big or nothing matches. */
    private fun cartridgeBytes(file: File, extensions: Set<String>): ByteArray? {
        if (file.extension.equals("zip", ignoreCase = true)) {
            try {
                ZipFile(file).use { zip ->
                    val entry = zip.entries().asSequence().firstOrNull { e ->
                        !e.isDirectory && e.name.substringAfterLast('.', "").lowercase() in extensions
                    } ?: return null
                    if (entry.size !in 0..CARTRIDGE_CAP_BYTES) return null
                    return zip.getInputStream(entry).use { it.readBytes() }
                }
            } catch (_: ZipException) {
                return null
            }
        }
        if (file.length() > CARTRIDGE_CAP_BYTES) return null
        return file.readBytes()
    }

    // ----- discs ------------------------------------------------------------------------------------------------

    /**
     * The first data track of a disc image. [sectorSize] is 2352 for a raw image and 2048 for a cooked one;
     * [dataOffset] is where the 2048 bytes of user data start in a sector (16 for Mode 1, 24 for Mode 2 Form 1,
     * 0 for cooked); [start] is the byte offset of the track's first sector in [file].
     */
    internal class Track(val file: File, val sectorSize: Int, val dataOffset: Int, val start: Long = 0) {
        /** [length] bytes of user data from [sector] on (relative to the track). */
        fun read(handle: RandomAccessFile, sector: Long, length: Int = 2048): ByteArray {
            // Grows as it reads: a damaged image's size field must not allocate gigabytes up front.
            val out = java.io.ByteArrayOutputStream(minOf(length, 64 * 1024))
            var s = sector
            val buf = ByteArray(2048)
            while (out.size() < length) {
                handle.seek(start + s * sectorSize + dataOffset)
                val want = minOf(2048, length - out.size())
                val n = handle.read(buf, 0, want)
                if (n <= 0) break
                out.write(buf, 0, n)
                s++
            }
            return out.toByteArray()
        }
    }

    private val MODES = mapOf(
        "MODE1/2048" to (2048 to 0),
        "MODE1/2352" to (2352 to 16),
        "MODE2/2352" to (2352 to 24),
        "MODE2/2336" to (2336 to 8),
    )

    private val SYNC = byteArrayOf(0) + ByteArray(10) { 0xFF.toByte() } + byteArrayOf(0)

    /**
     * `(sectorSize, dataOffset)` of an image, the way rcheevos' reader finds it: the ISO 9660 volume descriptor at
     * sector 16 first, then the file's size, then what the cue sheet said.
     */
    internal fun detectLayout(file: File, fallback: Pair<Int, Int>? = null): Pair<Int, Int>? {
        val raw = ByteArray(32)
        val cooked = ByteArray(8)
        val size: Long
        RandomAccessFile(file, "r").use { h ->
            size = h.length()
            h.seek(16L * 2352); val nr = h.read(raw).coerceAtLeast(0)
            h.seek(16L * 2048); val nc = h.read(cooked).coerceAtLeast(0)
            if (nr < 32) raw.fill(0, nr)
            if (nc < 8) cooked.fill(0, nc)
        }
        if (raw.copyOfRange(0, 12).contentEquals(SYNC)) {
            return 2352 to (if (String(raw, 25, 5, Charsets.ISO_8859_1) == "CD001") 24 else 16)
        }
        if (String(cooked, 1, 5, Charsets.ISO_8859_1) == "CD001") return 2048 to 0
        if (fallback != null) return fallback
        if (size > 0 && size % 2352 == 0L) return 2352 to 24
        if (size > 0 && size % 2048 == 0L) return 2048 to 0
        if (size > 0 && size % 2336 == 0L) return 2336 to 8
        return null
    }

    /** The first data track a `.cue` sheet describes, or null. */
    internal fun cueTrack(cue: File): Track? {
        var currentFile: String? = null
        for (raw in cue.readText(Charsets.UTF_8).lines()) {
            val line = raw.trim()
            val upper = line.uppercase()
            if (upper.startsWith("FILE ")) {
                val rest = line.substring(5).trim()
                currentFile = if (rest.startsWith("\"")) rest.substring(1).substringBefore('"')
                else rest.substringBeforeLast(' ')
            } else if (upper.startsWith("TRACK ") && currentFile != null) {
                val parts = upper.split(Regex("\\s+"))
                val mode = parts.getOrElse(2) { "" }
                if (mode.startsWith("MODE")) {
                    val image = File(cue.parentFile, currentFile)
                    val layout = detectLayout(image, MODES[mode]) ?: return null
                    return Track(image, layout.first, layout.second)
                }
            }
        }
        return null
    }

    private fun openTrack(file: File): Track? = when (file.extension.lowercase()) {
        "cue" -> cueTrack(file)
        "iso", "bin", "img" -> detectLayout(file)?.let { Track(file, it.first, it.second) }
        else -> null // CHD, PBP, CSO...: compressed formats not read here
    }

    private fun discHash(file: File, consoleId: String): String? {
        val track = openTrack(file) ?: return null
        RandomAccessFile(track.file, "r").use { h ->
            if (consoleId == "PS") return playStationHash(track, h)
            val header = track.read(h, 0, 512)
            if (header.size < 512 || String(header, 0, 16, Charsets.ISO_8859_1) != SEGA_MAGIC[consoleId]) return null
            return md5Hex(header)
        }
    }

    /** `(name, sector, size, isDir)` of each record in an ISO 9660 directory. */
    internal fun directoryRecords(data: ByteArray): List<DirRecord> {
        val out = mutableListOf<DirRecord>()
        var offset = 0
        while (offset < data.size) {
            val length = data[offset].toInt() and 0xFF
            if (length == 0) {
                // Records never cross a sector: skip to the next one.
                offset = (offset / 2048 + 1) * 2048
                continue
            }
            val end = minOf(offset + length, data.size)
            val record = data.copyOfRange(offset, end)
            offset += length
            if (record.size < 34) break
            val nameLength = record[32].toInt() and 0xFF
            val name = String(record, 33, minOf(nameLength, record.size - 33), Charsets.ISO_8859_1)
            out += DirRecord(name, le32(record, 2), le32(record, 10), record[25].toInt() and 0x02 != 0)
        }
        return out
    }

    internal data class DirRecord(val name: String, val sector: Long, val size: Long, val isDir: Boolean)

    /**
     * `(sector, size)` of a file on an ISO 9660 track, or null. [path] uses backslashes between folders, as
     * `SYSTEM.CNF` writes it; names compare case-insensitively and without the `;1` version.
     */
    internal fun findFile(track: Track, h: RandomAccessFile, path: String): Pair<Long, Long>? {
        val volume = track.read(h, 16)
        if (volume.size < 190 || String(volume, 1, 5, Charsets.ISO_8859_1) != "CD001") return null
        var sector = le32(volume, 156 + 2)
        var size = le32(volume, 156 + 10)
        val parts = path.replace('/', '\\').split('\\').filter { it.isNotEmpty() }
        for ((index, part) in parts.withIndex()) {
            val wanted = part.uppercase().substringBefore(';')
            val listing = track.read(h, sector, size.coerceIn(0, DIRECTORY_CAP_BYTES).toInt())
            val hit = directoryRecords(listing).firstOrNull {
                it.name.uppercase().substringBefore(';') == wanted && it.isDir == (index < parts.size - 1)
            } ?: return null
            sector = hit.sector
            size = hit.size
        }
        return sector to size
    }

    /** The executable `SYSTEM.CNF` boots: `cdrom:` and leading `\` gone. */
    internal fun bootExecutable(config: String, key: String = "BOOT"): String? {
        for (raw in config.lines()) {
            val line = raw.trim()
            if (!line.startsWith(key)) continue
            val rest = line.substring(key.length).trimStart()
            if (!rest.startsWith("=")) continue
            var value = rest.substring(1).trim()
            if (value.lowercase().startsWith("cdrom:")) value = value.substring(6)
            value = value.trimStart('\\')
            var end = 0
            while (end < value.length && !value[end].isWhitespace() && value[end] != ';') end++
            return value.substring(0, end).take(63).ifEmpty { null }
        }
        return null
    }

    /** The boot executable's name, then its contents (rcheevos' PlayStation rule). */
    private fun playStationHash(track: Track, h: RandomAccessFile): String? {
        val config = findFile(track, h, "SYSTEM.CNF")
        var name: String? = config?.let { (s, n) ->
            bootExecutable(String(track.read(h, s, n.coerceAtMost(64 * 1024).toInt()), Charsets.ISO_8859_1))
        }
        var found = name?.let { findFile(track, h, it) }
        if (found == null) {
            // What rcheevos falls back to when SYSTEM.CNF names nothing usable.
            name = "PSX.EXE"
            found = findFile(track, h, name) ?: return null
        }
        val (sector, listed) = found
        var size = listed
        val header = track.read(h, sector, 32)
        if (header.size >= 32 && String(header, 0, 8, Charsets.ISO_8859_1) == "PS-X EXE") {
            // The header's text size plus the 2 KiB header itself.
            size = le32(header, 28) + 2048
        }
        size = size.coerceAtMost(EXECUTABLE_CAP_BYTES)
        val digest = MessageDigest.getInstance("MD5")
        digest.update(name!!.toByteArray(Charsets.ISO_8859_1))
        digest.update(track.read(h, sector, size.toInt()))
        return hex(digest.digest())
    }

    // ----- helpers ----------------------------------------------------------------------------------------------

    private fun ByteArray.startsWith(prefix: String): Boolean =
        size >= prefix.length && prefix.indices.all { this[it] == prefix[it].code.toByte() }

    private fun le32(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)

    internal fun md5Hex(data: ByteArray): String = hex(MessageDigest.getInstance("MD5").digest(data))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
