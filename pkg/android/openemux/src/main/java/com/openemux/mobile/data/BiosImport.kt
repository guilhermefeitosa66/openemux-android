package com.openemux.mobile.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * The per-console BIOS import, with no Android types so plain JUnit tests it.
 * A picked file is accepted only for the console it was imported for: by its
 * name (any case, any alternative of an entry, saved under the catalog
 * spelling, which is what the cores look up), or by its MD5 when that console
 * knows one. A bad file never stops the batch: each one gets its own outcome.
 */

/** One picked file: its display name, its size (-1 when the provider does not say) and how to read it. */
class BiosSource(val name: String, val size: Long, val open: () -> InputStream?)

data class BiosImportReport(val console: Console, val imported: List<Imported>, val rejected: List<Rejected>) {
    /** What became of one picked file. */
    sealed interface Outcome

    /** A file that landed in the system folder as [savedAs]. */
    data class Imported(val source: String, val savedAs: String, val byContent: Boolean, val replaced: Boolean) : Outcome

    data class Rejected(val source: String, val reason: Reason)

    enum class Reason : Outcome { WRONG_NAME, IO, TOO_LARGE, NOT_BIOS }

    val total: Int get() = imported.size + rejected.size
    val allImported: Boolean get() = rejected.isEmpty() && imported.isNotEmpty()
    val noneImported: Boolean get() = imported.isEmpty()
}

/**
 * Every file name [console]'s entries take, lowercase, to the catalog spelling. A catalog entry may sit in a folder
 * of the system directory (Dreamcast's `dc/dc_boot.bin`, issue 1146): it is matched by its own name.
 */
fun biosNamesFor(console: Console): Map<String, String> =
    KNOWN_BIOS.filter { it.console == console }.flatMap { it.files }.associateBy { it.substringAfterLast('/').lowercase() }

/**
 * The catalog BIOS of [console] that [systemDir] holds, as `(catalog name, file)`
 * sorted by name: matched without regard to case, a file with the exact
 * catalog spelling winning over a case variant. Nothing else in the folder.
 */
fun biosFilesIn(systemDir: File, console: Console): List<Pair<String, File>> {
    val names = biosNamesFor(console)
    val found = sortedMapOf<String, File>()
    val folders = listOf("") + names.values.filter { '/' in it }.map { it.substringBeforeLast('/') }.distinct()
    for (folder in folders) for (file in File(systemDir, folder).listFiles().orEmpty().sortedBy { it.name }) {
        val canonical = names[file.name.lowercase()] ?: continue
        if (!file.isFile || canonical.substringBeforeLast('/', "") != folder) continue
        if (canonical !in found || file.name == canonical) found[canonical] = file
    }
    return found.map { (name, file) -> name to file }
}

/** Where the PS2's BIOS goes, under any name (issue 1414): pcsx2's own folder in the system directory. */
const val PS2_BIOS_FOLDER = "pcsx2/bios"

/**
 * The PS2 BIOS names the screens show (issue 1414): the last revision of each region's dump, as libretro-database's
 * System.dat names them (Americas, Europe, Japan, Asia). Names only: no hash, no file, no link.
 */
val PS2_BIOS_NAMES = listOf(
    "ps2-0230a-20080220.bin", "ps2-0230e-20080220.bin", "ps2-0230j-20080220.bin", "ps2-0230h-20080220.bin",
)

/** The folder of the system directory where [console] takes a BIOS under any name, or null (issue 1414). */
fun biosFolderFor(console: Console): String? = KNOWN_BIOS.firstOrNull { it.console == console && it.folder != null }?.folder

/** A PS2 BIOS dump is 4 MB; a file in a BIOS folder larger than this is not one. */
const val BIOS_FOLDER_MAX_BYTES = 16L * 1024 * 1024

/** How far into a file pcsx2 looks for the ROM directory: 512 Ki entries of 16 bytes. */
private const val ROMDIR_SCAN_BYTES = 512L * 1024 * 16

/**
 * pcsx2's own test of a BIOS (Bios.cpp, `LoadBiosVersion`): the ROM directory, read as 16-byte entries from the
 * start of the file, has one whose name begins with `RESET` within the first 8 MiB. A zip, a text file or a disc
 * image has none, so it neither counts as the PS2's BIOS nor is imported as one (issue 1414).
 */
fun looksLikePs2Bios(file: File): Boolean = try {
    file.inputStream().buffered().use { looksLikePs2Bios(it) }
} catch (e: IOException) {
    false
}

fun looksLikePs2Bios(input: InputStream): Boolean {
    val entry = ByteArray(16)
    var read = 0L
    while (read < ROMDIR_SCAN_BYTES) {
        var n = 0
        while (n < entry.size) {
            val got = input.read(entry, n, entry.size - n)
            if (got < 0) return false
            n += got
        }
        read += entry.size
        if (entry[0] == 'R'.code.toByte() && entry[1] == 'E'.code.toByte() && entry[2] == 'S'.code.toByte() &&
            entry[3] == 'E'.code.toByte() && entry[4] == 'T'.code.toByte()) return true
    }
    return false
}

/** Whether [file], in [console]'s BIOS folder, is a BIOS the core would boot. */
fun folderBiosLooksRight(console: Console, file: File): Boolean = when (console) {
    Console.PS2 -> looksLikePs2Bios(file)
    else -> true
}

/** The known MD5s of [console]'s entries, to the name the file is saved under. */
fun biosHashesFor(console: Console): Map<String, String> =
    KNOWN_BIOS.filter { it.console == console }.flatMap { def -> def.md5.map { it to def.files.first() } }.toMap()

/** A BIOS dump this large is a game, a disc or a video. The NDS's dsi_nand.bin (~240 MB) is the largest we know. */
const val BIOS_MAX_BYTES = 512L * 1024 * 1024

/** Only files up to this size are hashed to recognise one by its content; every known hash is far below. */
const val BIOS_HASH_CAP = 32L * 1024 * 1024

fun importBiosFiles(
    console: Console,
    sources: List<BiosSource>,
    systemDir: File,
    maxBytes: Long = BIOS_MAX_BYTES,
    hashCap: Long = BIOS_HASH_CAP,
    hashes: Map<String, String> = biosHashesFor(console),
    folder: String? = biosFolderFor(console),
): BiosImportReport {
    val names = biosNamesFor(console)
    val imported = mutableListOf<BiosImportReport.Imported>()
    val rejected = mutableListOf<BiosImportReport.Rejected>()
    systemDir.mkdirs()
    for (source in sources) {
        val outcome = try {
            if (folder != null) importToFolder(console, source, folder, systemDir) else importOne(source, names, hashes, systemDir, maxBytes, hashCap)
        } catch (e: IOException) {
            BiosImportReport.Reason.IO
        } catch (e: SecurityException) {
            BiosImportReport.Reason.IO
        }
        when (outcome) {
            is BiosImportReport.Imported -> imported += outcome
            is BiosImportReport.Reason -> rejected += BiosImportReport.Rejected(source.name, outcome)
        }
    }
    return BiosImportReport(console, imported, rejected)
}

private class TooLarge : IOException()

/**
 * A file for a console that takes any name in [folder] (issue 1414): kept under its own name there, up to
 * [BIOS_FOLDER_MAX_BYTES]. A name with no letters or digits, or a hidden one, is refused: it is not a dump. Nor is a
 * file the core would not take for a BIOS ([folderBiosLooksRight]): a zip of one is refused, not stored.
 */
private fun importToFolder(console: Console, source: BiosSource, folder: String, systemDir: File): BiosImportReport.Outcome {
    val name = source.name.substringAfterLast('/').trim()
    if (name.startsWith(".") || name.none { it.isLetterOrDigit() }) return BiosImportReport.Reason.WRONG_NAME
    if (source.size > BIOS_FOLDER_MAX_BYTES) return BiosImportReport.Reason.TOO_LARGE
    val dir = File(systemDir, folder)
    dir.mkdirs()
    val part = File(dir, ".bios-import.part")
    try {
        val input = source.open() ?: return BiosImportReport.Reason.IO
        val hash = try {
            input.use { copyCapped(it, part, BIOS_FOLDER_MAX_BYTES) }
        } catch (e: TooLarge) {
            return BiosImportReport.Reason.TOO_LARGE
        }
        if (!folderBiosLooksRight(console, part)) return BiosImportReport.Reason.NOT_BIOS
        val dest = File(dir, name)
        val replaced = dest.isFile && (dest.length() != part.length() || md5Of(dest) != hash)
        if (dest.isDirectory || !part.renameTo(dest)) return BiosImportReport.Reason.IO
        return BiosImportReport.Imported(source.name, "$folder/$name", byContent = false, replaced)
    } finally {
        part.delete()
    }
}

private fun importOne(
    source: BiosSource,
    names: Map<String, String>,
    hashes: Map<String, String>,
    systemDir: File,
    maxBytes: Long,
    hashCap: Long,
): BiosImportReport.Outcome {
    if (source.size > maxBytes) return BiosImportReport.Reason.TOO_LARGE
    val named = names[source.name.lowercase()]
    // Only a console that knows a hash, and only a file small enough to be the one it knows.
    if (named == null && (hashes.isEmpty() || source.size > hashCap)) return BiosImportReport.Reason.WRONG_NAME
    // One read: the copy is hashed as it lands, so what is recognized is exactly what is saved.
    val part = File(systemDir, ".bios-import.part")
    try {
        val input = source.open() ?: return BiosImportReport.Reason.IO
        val hash = try {
            input.use { copyCapped(it, part, if (named != null) maxBytes else hashCap) }
        } catch (e: TooLarge) {
            // Past the hash cap (the size the provider gave can be wrong), it cannot be the file we know.
            return if (named != null) BiosImportReport.Reason.TOO_LARGE else BiosImportReport.Reason.WRONG_NAME
        }
        val target = named ?: hashes[hash] ?: return BiosImportReport.Reason.WRONG_NAME
        val dest = File(systemDir, target)
        dest.parentFile?.mkdirs()
        val replaced = dest.exists() && (dest.isDirectory || dest.length() != part.length() || md5Of(dest) != hash)
        if (!part.renameTo(dest)) {
            // rename(2) will not put a file over a folder: clear an empty one and try again.
            // An existing file is never deleted first, so a failed rename keeps the BIOS that was there.
            if (!dest.isDirectory || !dest.delete() || !part.renameTo(dest)) return BiosImportReport.Reason.IO
        }
        return BiosImportReport.Imported(source.name, target, byContent = named == null, replaced)
    } finally {
        part.delete()
    }
}

/** Streams [input] into [out], hashing it, and gives up past [max] bytes. */
private fun copyCapped(input: InputStream, out: File, max: Long): String {
    val digest = MessageDigest.getInstance("MD5")
    var total = 0L
    out.outputStream().use { sink ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw TooLarge()
            digest.update(buf, 0, n)
            sink.write(buf, 0, n)
        }
    }
    return hex(digest.digest())
}

private fun md5Of(file: File): String = file.inputStream().use { input ->
    val digest = MessageDigest.getInstance("MD5")
    val buf = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf, 0, n)
    }
    hex(digest.digest())
}

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
