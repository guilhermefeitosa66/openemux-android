package com.openemux.mobile.data

import java.io.File
import java.util.zip.CRC32

/**
 * ROM hacks and translations from patch files (issue 1175, the Android side of the desktop's issue 1169). A `.ips`,
 * `.bps`, `.ups` or `.xdelta` in a console's folder is a game of its own: it plays its base ROM, patched in memory by
 * the engine (`PATCH` extra, GameLauncher), and the ROM file is never changed. Pure: no Android here, so the JVM
 * tests cover it all.
 */
enum class PatchFormat(val extension: String) {
    IPS("ips"),
    BPS("bps"),
    UPS("ups"),
    XDELTA("xdelta");

    /** Whether the app can apply it itself, for a core that loads the game from its file ([Patcher]). */
    val appliedHere: Boolean get() = this != XDELTA

    companion object {
        fun of(name: String): PatchFormat? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { it.extension == ext }
        }
    }
}

/** The patch files' extensions. */
val PATCH_EXTENSIONS: Set<String> = PatchFormat.entries.map { it.extension }.toSet()

/** Whether [name] is a patch file. */
fun isPatchName(name: String): Boolean = PatchFormat.of(name) != null

/** Whether this entry is a patch file, played on top of its base ROM. */
val Rom.isPatch: Boolean get() = isPatchName(file.name)

/**
 * Whether a file named [name] in [console]'s folder is one of its games: one of its extensions, or a patch. Arcade
 * takes no patches: a set is a zip of chips, not one ROM.
 */
fun takesFile(console: Console, name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in console.extensions || (ext in PATCH_EXTENSIONS && console != Console.ARCADE)
}

/** What a BPS or UPS patch says about the ROM it was made for: its size and CRC32. */
data class PatchSource(val size: Long, val crc32: Long) {
    /** The CRC32 as ROM tools print it: eight upper-case hex digits. */
    val crcText: String get() = "%08X".format(crc32)
}

/** A patch that cannot be applied: unreadable, or made for another ROM. */
class PatchException(message: String) : Exception(message)

object Patcher {
    /** The ROM a BPS or UPS patch expects, read from its header and footer; null for IPS, xdelta or an unreadable file. */
    fun source(file: File): PatchSource? {
        val format = PatchFormat.of(file.name) ?: return null
        if (format != PatchFormat.BPS && format != PatchFormat.UPS) return null
        return runCatching {
            val length = file.length()
            if (length < MIN_BEAT_SIZE) return null
            val head = ByteArray(minOf(length, 32L).toInt())
            val tail = ByteArray(12)
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.readFully(head)
                raf.seek(length - 12)
                raf.readFully(tail)
            }
            source(format, head, tail)
        }.getOrNull()
    }

    /** The same, from a whole patch held in memory (an import, before the file is placed); [name] gives the format. */
    fun source(name: String, bytes: ByteArray): PatchSource? {
        val format = PatchFormat.of(name) ?: return null
        if (bytes.size < MIN_BEAT_SIZE) return null
        return runCatching { source(format, bytes.copyOf(minOf(bytes.size, 32)), bytes.copyOfRange(bytes.size - 12, bytes.size)) }.getOrNull()
    }

    private fun source(format: PatchFormat, head: ByteArray, tail: ByteArray): PatchSource? {
        val magic = when (format) {
            PatchFormat.BPS -> "BPS1"
            PatchFormat.UPS -> "UPS1"
            else -> return null
        }
        val reader = Reader(head)
        if (!reader.magic(magic)) return null
        return PatchSource(reader.number(), le32(tail, 0))
    }

    /** [source] with [patch] applied; throws [PatchException] when the patch is broken or not for this ROM. */
    fun apply(format: PatchFormat, source: ByteArray, patch: ByteArray): ByteArray = when (format) {
        PatchFormat.IPS -> ips(source, patch)
        PatchFormat.BPS -> bps(source, patch)
        PatchFormat.UPS -> ups(source, patch)
        PatchFormat.XDELTA -> throw PatchException("xdelta is applied by the engine only")
    }

    fun crc32(bytes: ByteArray, length: Int = bytes.size): Long = CRC32().apply { update(bytes, 0, length) }.value

    private fun ips(source: ByteArray, patch: ByteArray): ByteArray {
        val r = Reader(patch)
        if (!r.magic("PATCH")) throw PatchException("not an IPS patch")
        var out = source.copyOf()
        var size = out.size
        fun ensure(end: Int) {
            if (end > out.size) out = out.copyOf(maxOf(end, out.size * 2))
            if (end > size) size = end
        }
        while (true) {
            if (r.remaining < 3) throw PatchException("IPS patch ends before EOF")
            val offset = r.u24()
            if (offset == IPS_EOF) break
            val length = r.u16()
            if (length == 0) {
                val run = r.u16()
                val value = r.byte()
                ensure(offset + run)
                out.fill(value, offset, offset + run)
            } else {
                ensure(offset + length)
                r.copyTo(out, offset, length)
            }
        }
        // An optional truncation after EOF: the patched ROM's size.
        if (r.remaining >= 3) size = r.u24()
        return out.copyOf(size)
    }

    private fun bps(source: ByteArray, patch: ByteArray): ByteArray {
        if (patch.size < MIN_BEAT_SIZE) throw PatchException("BPS patch too short")
        val r = Reader(patch, end = patch.size - 12)
        if (!r.magic("BPS1")) throw PatchException("not a BPS patch")
        checkFooter(source, patch)
        val sourceSize = r.number()
        val targetSize = r.number()
        r.skip(r.number().toInt()) // metadata
        if (sourceSize != source.size.toLong()) throw PatchException("BPS patch is for another ROM (size)")
        val out = ByteArray(checkedSize(targetSize))
        var written = 0
        var sourceRel = 0
        var targetRel = 0
        while (r.remaining > 0) {
            val data = r.number()
            val length = ((data shr 2) + 1).toInt()
            if (written + length > out.size) throw PatchException("BPS patch writes past the end")
            when ((data and 3L).toInt()) {
                0 -> { // SourceRead
                    if (written + length > source.size) throw PatchException("BPS patch reads past the ROM")
                    System.arraycopy(source, written, out, written, length)
                }
                1 -> r.copyTo(out, written, length) // TargetRead
                2 -> { // SourceCopy
                    sourceRel += signed(r.number())
                    if (sourceRel < 0 || sourceRel + length > source.size) throw PatchException("BPS patch reads past the ROM")
                    System.arraycopy(source, sourceRel, out, written, length)
                    sourceRel += length
                }
                else -> { // TargetCopy, byte by byte: it may copy what it is writing
                    targetRel += signed(r.number())
                    if (targetRel < 0 || targetRel + length > out.size) throw PatchException("BPS patch reads past the end")
                    repeat(length) { out[written + it] = out[targetRel + it] }
                    targetRel += length
                }
            }
            written += length
        }
        if (written != out.size) throw PatchException("BPS patch is incomplete")
        if (crc32(out) != le32(patch, patch.size - 8)) throw PatchException("BPS result does not match its checksum")
        return out
    }

    private fun ups(source: ByteArray, patch: ByteArray): ByteArray {
        if (patch.size < MIN_BEAT_SIZE) throw PatchException("UPS patch too short")
        val r = Reader(patch, end = patch.size - 12)
        if (!r.magic("UPS1")) throw PatchException("not a UPS patch")
        checkFooter(source, patch)
        val sourceSize = r.number()
        val targetSize = r.number()
        if (sourceSize != source.size.toLong()) throw PatchException("UPS patch is for another ROM (size)")
        val out = ByteArray(checkedSize(targetSize))
        System.arraycopy(source, 0, out, 0, minOf(source.size, out.size))
        var pointer = 0L
        while (r.remaining > 0) {
            pointer += r.number()
            while (true) {
                if (r.remaining <= 0) throw PatchException("UPS patch ends inside a block")
                val x = r.byte()
                if (pointer < out.size) out[pointer.toInt()] = (out[pointer.toInt()].toInt() xor x.toInt()).toByte()
                pointer++
                if (x.toInt() == 0) break
            }
        }
        if (crc32(out) != le32(patch, patch.size - 8)) throw PatchException("UPS result does not match its checksum")
        return out
    }

    /** A BPS or UPS footer: the ROM's CRC32 must match, and the patch's own. */
    private fun checkFooter(source: ByteArray, patch: ByteArray) {
        if (crc32(patch, patch.size - 4) != le32(patch, patch.size - 4)) throw PatchException("patch file is damaged")
        if (crc32(source) != le32(patch, patch.size - 12)) throw PatchException("patch is for another ROM (checksum)")
    }

    private fun checkedSize(size: Long): Int {
        if (size < 0 || size > MAX_PATCHED_BYTES) throw PatchException("patched ROM too large")
        return size.toInt()
    }

    private fun signed(data: Long): Int = ((if (data and 1L != 0L) -1 else 1) * (data shr 1)).toInt()

    private fun le32(bytes: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { acc, i -> acc or ((bytes[at + i].toLong() and 0xFF) shl (8 * i)) }

    /** Reads a patch from [start] up to [end]. */
    private class Reader(val bytes: ByteArray, var pos: Int = 0, val end: Int = bytes.size) {
        val remaining: Int get() = end - pos

        fun magic(text: String): Boolean {
            if (remaining < text.length) return false
            val ok = text.indices.all { bytes[pos + it] == text[it].code.toByte() }
            if (ok) pos += text.length
            return ok
        }

        fun byte(): Byte {
            if (pos >= end) throw PatchException("patch ends early")
            return bytes[pos++]
        }

        private fun u(n: Int): Int = (0 until n).fold(0) { acc, _ -> (acc shl 8) or (byte().toInt() and 0xFF) }
        fun u16(): Int = u(2)
        fun u24(): Int = u(3)

        fun skip(n: Int) {
            if (n < 0 || n > remaining) throw PatchException("patch ends early")
            pos += n
        }

        fun copyTo(out: ByteArray, at: Int, length: Int) {
            if (length > remaining) throw PatchException("patch ends early")
            System.arraycopy(bytes, pos, out, at, length)
            pos += length
        }

        /** byuu's variable-length number, as BPS and UPS write sizes and offsets. */
        fun number(): Long {
            var data = 0L
            var shift = 1L
            while (true) {
                val x = byte().toInt() and 0xFF
                data += (x and 0x7F) * shift
                if (x and 0x80 != 0) return data
                shift = shift shl 7
                data += shift
                if (shift > (1L shl 56)) throw PatchException("number too large")
            }
        }
    }

    private const val IPS_EOF = 0x454F46
    /** Magic, two sizes and the three CRC32s at the end. */
    private const val MIN_BEAT_SIZE = 4 + 2 + 12
    /** No cartridge comes near; a disc is never patched here (the engine does it in memory, or the patch can't play). */
    const val MAX_PATCHED_BYTES = 64L * 1024 * 1024
}

/**
 * Which ROM a patch entry plays: the one the player picked ([pick], a library key), else the one a BPS/UPS header
 * names by size and CRC32 ([crcOf], asked only of ROMs of that size), else the one whose title matches the patch's.
 * [candidates] are the patch's console's games; patches among them are skipped.
 */
fun pairPatchBase(patch: Rom, candidates: List<Rom>, pick: String?, source: PatchSource?, crcOf: (File) -> Long?): Rom? {
    val roms = candidates.filter { !it.isPatch && it.console == patch.console }
    pick?.let { key -> roms.firstOrNull { it.key == key }?.let { return it } }
    source?.let { s ->
        roms.firstOrNull { it.file.length() == s.size && crcOf(it.file) == s.crc32 }?.let { return it }
    }
    roms.firstOrNull { it.baseName == patch.baseName }?.let { return it }
    val title = RomNaming.baseTitle(patch.baseName).lowercase()
    return roms.firstOrNull { RomNaming.baseTitle(it.baseName).lowercase() == title }
}

/**
 * The console a patch named [name] belongs to, from the games [roms] holds (any console): the one whose ROM it was
 * made for ([source], by size and CRC32), else the one with a game of its title. Null when none tells.
 */
fun patchConsole(name: String, source: PatchSource?, roms: List<Rom>, crcOf: (File) -> Long?): Console? {
    val games = roms.filter { !it.isPatch && it.console != Console.ARCADE }
    source?.let { s -> games.firstOrNull { it.file.length() == s.size && crcOf(it.file) == s.crc32 }?.let { return it.console } }
    val stem = name.substringBeforeLast('.')
    val title = RomNaming.baseTitle(stem).lowercase()
    return games.firstOrNull { RomNaming.baseTitle(it.baseName).lowercase() == title }?.console
}

/** A file's CRC32, streamed; null when it cannot be read. */
fun fileCrc32(file: File): Long? = runCatching {
    val crc = CRC32()
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            crc.update(buffer, 0, n)
        }
    }
    crc.value
}.getOrNull()

/** Disc and multi-file formats: a core that loads them from their file can't be given a patched copy. */
val DISC_EXTENSIONS = setOf("cue", "gdi", "chd", "iso", "cso", "pbp", "m3u", "rvz", "gcz", "ciso", "wbfs", "cdi", "ccd", "img", "mds", "toc", "elf")

/** How a patch entry is launched (GameLauncher). */
sealed interface PatchLaunch {
    /** A plain game: the engine is told never to pick up a same-name patch. */
    data object Unpatched : PatchLaunch
    /** No base ROM found: the player picks one. */
    data object MissingBase : PatchLaunch
    /** The base ROM, linked under the patch's name, patched in memory by the engine. */
    data class Soft(val base: Rom) : PatchLaunch
    /** The core loads the game from its file: a patched copy is written under the patch's name. */
    data class Copy(val base: Rom) : PatchLaunch
    /** The core loads the game from its file and this patch can't be applied to a copy here. */
    data object Unplayable : PatchLaunch
}

/** How [rom] launches with a core that does ([fullPath]) or doesn't load the game from its file; [base] its pairing. */
fun patchLaunch(rom: Rom, base: Rom?, fullPath: Boolean): PatchLaunch {
    if (!rom.isPatch) return PatchLaunch.Unpatched
    if (base == null) return PatchLaunch.MissingBase
    if (!fullPath) return PatchLaunch.Soft(base)
    val format = PatchFormat.of(rom.file.name)!!
    val disc = base.file.extension.lowercase() in DISC_EXTENSIONS
    return if (format.appliedHere && !disc && base.file.length() <= Patcher.MAX_PATCHED_BYTES) PatchLaunch.Copy(base) else PatchLaunch.Unplayable
}

/** Whether a core's `.info` text says it loads the game from its file: `needs_fullpath = "true"`. */
fun needsFullPath(info: String): Boolean =
    Regex("""(?m)^\s*needs_fullpath\s*=\s*"?true"?\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(info)

/**
 * The file the engine loads for [rom] with [plan] (issue 1175), put in [dir]: the ROM itself for a plain game; for a
 * patch, a file named after the patch with the base ROM's extension, so the engine names the battery save, the states
 * and the screenshots after the hack. A link to the base ROM when the engine patches it ([PatchLaunch.Soft]; a copy
 * where links can't be made), the patched bytes when the core reads the file itself ([PatchLaunch.Copy]).
 */
fun patchedContent(rom: Rom, plan: PatchLaunch, dir: File): File {
    val base = when (plan) {
        is PatchLaunch.Soft -> plan.base
        is PatchLaunch.Copy -> plan.base
        else -> return rom.file
    }
    dir.mkdirs()
    val content = File(dir, rom.baseName + "." + base.file.extension)
    content.delete()
    if (plan is PatchLaunch.Copy) {
        val patched = Patcher.apply(PatchFormat.of(rom.file.name)!!, base.file.readBytes(), rom.file.readBytes())
        content.writeBytes(patched)
        return content
    }
    try {
        java.nio.file.Files.createSymbolicLink(content.toPath(), base.file.absoluteFile.toPath())
    } catch (_: Exception) {
        base.file.copyTo(content, overwrite = true)
    }
    return content
}
