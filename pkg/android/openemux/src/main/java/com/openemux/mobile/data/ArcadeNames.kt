package com.openemux.mobile.data

import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * The Arcade system's game names (issue 1146, the desktop's issue 1142). An arcade game is a zip named by a short
 * code, `sf2.zip`: the library shows "Street Fighter II: The World Warrior (World 910522)" instead. The list ships in
 * the APK (`assets/arcade/names.tsv.gz`, made by tools/gen-arcade-names.py from libretro-database, CC-BY-SA-4.0) and
 * is read once, on first use. Nothing is looked up online. A title the player types still wins ([GameInfo.TITLE]).
 */
object ArcadeNames {
    /** One game of the list. */
    data class Entry(val title: String, val year: String, val publisher: String)

    /**
     * The sets FinalBurn Neo uses as a BIOS or a board's internal ROM: not games, so the library leaves them out. They
     * stay where the player keeps them, next to the games, which is where FinalBurn Neo looks for them.
     */
    val BIOS_SETS = setOf(
        "neogeo", "neocdz", "pgm", "decocass", "isgsm", "skns", "bubsys", "namcoc69", "namcoc70", "namcoc75",
        "cchip", "midssio", "nmk004", "ym2608",
    )

    @Volatile private var source: (() -> InputStream?)? = null
    @Volatile private var loaded: Map<String, Entry>? = null

    /** Where the list is read from: the APK's asset, set once at start; a test points it at the file. */
    fun install(open: () -> InputStream?) {
        source = open
        loaded = null
    }

    /** The list, read on first use; empty when it cannot be read (the zip's own name shows then). */
    val entries: Map<String, Entry>
        get() = loaded ?: synchronized(this) {
            loaded ?: (runCatching { source?.invoke()?.use { parse(GZIPInputStream(it).bufferedReader().readText()) } }.getOrNull() ?: emptyMap())
                .also { if (source != null) loaded = it }
        }

    /** `set<TAB>title<TAB>year<TAB>publisher` lines; `#` lines are comments. */
    fun parse(text: String): Map<String, Entry> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2 || parts[0].isEmpty() || parts[1].isEmpty()) null
            else parts[0].lowercase() to Entry(parts[1], parts.getOrElse(2) { "" }, parts.getOrElse(3) { "" })
        }.toMap()

    /** The set name of an arcade file: its name without the extension, lower-case. */
    fun setOf(fileName: String): String = fileName.substringBeforeLast('.').lowercase()

    fun isBios(fileName: String): Boolean = setOf(fileName) in BIOS_SETS

    /** Whether [fileName] names a set of the list (a game or a BIOS set): what makes an imported zip an arcade game. */
    fun isKnown(fileName: String): Boolean = setOf(fileName).let { it in BIOS_SETS || it in entries }

    /** The game's real name, or null when the list does not know the set. */
    fun title(fileName: String): String? = entries[setOf(fileName)]?.title
}

/** The title a game shows before the player gives it one: Arcade's from the list, every other the file's name cleaned. */
fun romTitle(console: Console, fileName: String): String =
    (if (console == Console.ARCADE) ArcadeNames.title(fileName) else null) ?: titleFromFileName(fileName)
