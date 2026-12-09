package com.openemux.mobile.data.dumps

import java.io.File
import java.io.IOException

/** The files a disc sheet names (the desktop's `core/disc_sheets.py`): `.cue` and `.gdi` tracks, `.m3u` discs. */
object DiscSheets {
    private val CUE_FILE = Regex("""(?im)^\s*FILE\s+(?:"([^"]+)"|(\S+))""")
    private val GDI_FIELD = Regex(""""([^"]*)"|(\S+)""")

    val TRACK_SHEETS = setOf("cue", "gdi")
    val SHEETS = TRACK_SHEETS + "m3u"

    fun isSheet(file: File): Boolean = file.extension.lowercase() in SHEETS

    /** The names [sheet] lists, as written in it (relative to its folder), or null when it cannot be read. */
    fun references(sheet: File): List<String>? = try {
        when (sheet.extension.lowercase()) {
            "cue" -> CUE_FILE.findAll(sheet.readText()).map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }
                .filter { it.isNotEmpty() }.toList()
            // A .gdi: the track count, then one line per track (number, LBA, type, sector size, file, offset).
            "gdi" -> sheet.readLines().drop(1).mapNotNull { line ->
                GDI_FIELD.findAll(line).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList().takeIf { it.size >= 6 }?.get(4)
            }.filter { it.isNotEmpty() }
            "m3u" -> sheet.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            else -> null
        }
    } catch (_: IOException) {
        null
    }

    /** The files [sheet] names, in order, a missing one as null. Empty when it names nothing or cannot be read. */
    fun listed(sheet: File): List<File?> {
        val dir = sheet.parentFile ?: return emptyList()
        return references(sheet).orEmpty().map { name -> File(dir, name).takeIf { it.isFile } }
    }
}
