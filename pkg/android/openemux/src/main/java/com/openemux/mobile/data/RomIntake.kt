package com.openemux.mobile.data

import java.io.File
import java.io.InputStream

/**
 * Which files the app takes in, and how one lands in a console's folder: the
 * rules shared by the in-app import, "Open with"/"Share" (ImportActivity) and
 * the manifest's intent filters, all derived from [Console].
 */
object RomIntake {
    /**
     * Extensions common outside emulation, left out of the manifest's name
     * filter so OpenEmux is never offered for a README.md or any .bin: they
     * still arrive through the MIME filter (octet-stream, zip, ISO types).
     */
    val GENERIC = setOf("bin", "iso", "zip", "rom", "md", "raw", "m3u", "7z")

    /** How many dots a name may carry before its extension and still match: pathPattern does not backtrack. */
    const val PATH_DEPTH = 4

    /** Every extension the import takes: each console's, plus .zip, a Dreamcast disc's `.raw` tracks and patches (issue 1175). */
    fun importableExtensions(): Set<String> = Console.entries.flatMap { it.extensions }.toSet() + "zip" + "raw" + PATCH_EXTENSIONS

    /** The extensions matched by name in the manifest, whatever MIME type the file manager sends. */
    fun pathFilterExtensions(): Set<String> = importableExtensions() - GENERIC

    /** `.*\\.nes`, `.*\\..*\\.nes`, …: one per dot depth, as the manifest writes them (XML-escaped backslash). */
    fun pathPatterns(ext: String): List<String> = (0..PATH_DEPTH).map { depth -> ".*\\\\.".repeat(depth + 1) + ext }

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** A disc's sheet, whose track files follow it: a `.cue`, or a Dreamcast `.gdi` (issue 1146). */
    fun isSheet(name: String): Boolean = extensionOf(name) in SHEETS

    private val SHEETS = setOf("cue", "gdi")

    /** A `.gdi` line: track number, start, type, sector size, file (quoted or not), offset. */
    private val GDI_LINE = Regex("""^\s*\d+\s+\d+\s+\d+\s+\d+\s+(?:"([^"]+)"|(\S+))""")

    /** The track files [name] (a `.cue` or `.gdi`) names in [text]. */
    fun sheetTracks(name: String, text: String): List<String> = when (extensionOf(name)) {
        "cue" -> CUE_FILE.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }.toList()
        "gdi" -> text.lineSequence().drop(1).mapNotNull { GDI_LINE.find(it) }.map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }.toList()
        else -> emptyList()
    }

    /** Whether a file of extension [ext] is a disc track of a console taking [extensions]: `.bin` for a cue, `.raw`/`.bin` for a gdi. */
    fun isTrackOf(ext: String, extensions: Set<String>): Boolean =
        (ext == "bin" && ("cue" in extensions || "gdi" in extensions)) || (ext == "raw" && "gdi" in extensions)

    fun isImportable(name: String): Boolean = extensionOf(name) in importableExtensions()

    enum class Placed { COPIED, DUPLICATE }

    /**
     * Copies [input] to [name] in [dir], through a hidden `.part` file so a
     * broken copy never shows up as a game. A file of that name already there
     * is the same game: it is kept as it is, never overwritten.
     */
    fun place(dir: File, name: String, input: InputStream): Placed {
        dir.mkdirs()
        val target = File(dir, name.replace('/', '_'))
        if (target.exists()) return Placed.DUPLICATE
        val tmp = File(dir, ".${target.name}.part")
        try {
            tmp.outputStream().use { input.copyTo(it) }
            if (!tmp.renameTo(target)) throw java.io.IOException("cannot rename ${tmp.name}")
        } finally {
            tmp.delete()
        }
        return Placed.COPIED
    }
}
