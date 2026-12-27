package com.openemux.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/*
 * Cheats, per game (issue 1043; the desktop's is issue 1042).
 *
 * The app keeps each game's cheat list -- a name, one or more codes and an on/off switch per cheat -- and
 * RetroArch applies them: nothing here emulates anything. Two formats meet here:
 *
 *  - the store, `cheats.json`, keyed by the game's key like `meta.json`: what the Cheats screen edits, in the
 *    player's order;
 *  - RetroArch's `.cht` file: what a launch hands to RetroArch, and what import and export read and write, so a
 *    list moves between the phone and the desktop app, which reads and writes the same file.
 *
 * The rules (caps, quotes, the `+` between codes, entries with no code) are the desktop's, so the same file reads
 * the same on both.
 */

/** One cheat: what the player named it, its codes (each one line of a code format), and whether it is on. */
data class Cheat(val name: String, val codes: List<String>, val enabled: Boolean = true)

/** What a `.cht` text held: the cheats with a code, and how many entries had none (memory-search cheats). */
data class ChtParse(val cheats: List<Cheat>, val skipped: Int, val truncated: Int = 0)

object Cheats {
    /** Caps that keep a hand-edited or imported file from growing without bound. */
    const val MAX_NAME_LENGTH = 200
    // Long enough for libretro's cheat database (issue 1261): its PSP and DS codes run long; the desktop's caps.
    const val MAX_CODE_LENGTH = 1000
    const val MAX_CODES_PER_CHEAT = 256
    const val MAX_CHEATS_PER_GAME = 500

    /** A `.cht` larger than this is not a cheat list. */
    const val MAX_FILE_BYTES = 4L * 1024 * 1024

    /** How RetroArch's `.cht` joins the codes of one cheat; the cores split on it. */
    const val CODE_SEPARATOR = "+"

    /** The two keys a launch with cheats adds to its config. */
    const val DATABASE_KEY = "cheat_database_path"
    const val APPLY_AFTER_LOAD_KEY = "apply_cheats_after_load"

    private val NES = listOf("Game Genie", "Pro Action Replay", "raw")
    private val SEGA = listOf("Game Genie", "Action Replay")

    /** The code formats each console's cores accept, for the editor's hint. Product names: never translated. */
    val CODE_FORMATS: Map<Console, List<String>> = mapOf(
        Console.FC to NES,
        Console.FDS to NES,
        Console.SFC to listOf("Game Genie", "Pro Action Replay", "raw"),
        Console.GB to listOf("Game Genie", "GameShark"),
        Console.GBC to listOf("Game Genie", "GameShark"),
        Console.GBA to listOf("GameShark", "Action Replay", "CodeBreaker"),
        Console.MD to SEGA,
        Console.MCD to SEGA,
        Console.S32X to SEGA,
        Console.SMS to SEGA,
        Console.GG to SEGA,
        Console.SG1000 to SEGA,
        Console.PS to listOf("GameShark", "Game Buster", "Xploder"),
        Console.SATURN to listOf("Action Replay"),
        Console.N64 to listOf("GameShark"),
        Console.NDS to listOf("Action Replay"),
        Console.PSP to listOf("CWCheat"),
    )

    /**
     * Consoles whose games list no "Cheats": the 3DS's Azahar takes none (issue 1391), and the PS2's pcsx2 reads only
     * its own patch files, with no code list for RetroArch to send (issue 1414). The Wii's are left out too (issue 1511):
     * dolphin applies a code only with its own "Internal Cheats" option on, and the Wii's Gecko codes are not a format
     * the editor knows. PokeMini takes none (its `.info` says `cheats = "false"`, issue 1512).
     */
    private val NO_CHEATS = setOf(Console.WII, Console.N3DS, Console.PS2, Console.POKEMINI)

    /** Whether [console]'s games offer cheats. */
    fun offered(console: Console): Boolean = console !in NO_CHEATS

    /** The code formats [console]'s cores accept, or empty when unknown. */
    fun codeFormats(console: Console): List<String> = CODE_FORMATS[console].orEmpty()

    /**
     * A single line of text RetroArch's config parser can carry. It has no escaping, so a double quote would end
     * the value early: it becomes a single one. Runs of white space become one space.
     */
    fun cleanText(value: String?, limit: Int): String =
        (value ?: "").replace('"', '\'').split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ").take(limit)

    /** The codes in [text]: one per line or `+`-joined, stripped, empties dropped, capped. */
    fun splitCodes(text: String?): List<String> =
        (text ?: "").replace("\r", "\n").split("\n")
            .flatMap { it.split(CODE_SEPARATOR) }
            .map { cleanText(it, MAX_CODE_LENGTH) }
            .filter { it.isNotEmpty() }
            .take(MAX_CODES_PER_CHEAT)

    /**
     * Whether every code of [text] (a `.cht` code value, `+`-joined, or the editor's text) survives the caps uncut. A
     * cheat that does not fit would be stored cut short, which breaks it: the database's codes offer it as "too long"
     * instead (issue 1261, the desktop's issue 1214).
     */
    fun fits(text: String?): Boolean {
        val codes = (text ?: "").replace("\r", "\n").split("\n")
            .flatMap { it.split(CODE_SEPARATOR) }
            .map { it.replace('"', '\'').split(WHITESPACE).filter { w -> w.isNotEmpty() }.joinToString(" ") }
            .filter { it.isNotEmpty() }
        return codes.size in 1..MAX_CODES_PER_CHEAT && codes.all { it.length <= MAX_CODE_LENGTH }
    }

    /** A cheat as the store keeps it. */
    fun make(name: String?, codes: String?, enabled: Boolean = true): Cheat =
        Cheat(cleanText(name, MAX_NAME_LENGTH), splitCodes(codes), enabled)

    /** [cheat] cleaned; null when it has no code left, which leaves the core nothing to apply. */
    fun clean(cheat: Cheat): Cheat? =
        make(cheat.name, cheat.codes.joinToString("\n"), cheat.enabled).takeIf { it.codes.isNotEmpty() }

    /** The valid cheats of [cheats], cleaned and capped. */
    fun cleanAll(cheats: List<Cheat>): List<Cheat> = cheats.mapNotNull(::clean).take(MAX_CHEATS_PER_GAME)

    // ----- the .cht file ---------------------------------------------------------------------------------------
    private val WHITESPACE = Regex("\\s+")
    private val CHT_LINE = Regex("""^\s*([A-Za-z0-9_]+)\s*=\s*(.*?)\s*$""")
    private val CHT_KEY = Regex("""^cheat(\d+)_(desc|code|enable)$""")
    private val QUOTED = Regex("""^"([^"]*)"\s*(?:#.*)?$""")

    private fun unquote(value: String): String =
        QUOTED.matchEntire(value)?.groupValues?.get(1)
            // Unquoted: a trailing comment is not part of the value.
            ?: value.substringBefore('#').trim()

    /**
     * The cheats in a RetroArch `.cht` text. Reads `cheatN_desc`, `cheatN_code` and `cheatN_enable` in index order,
     * the first `cheats` of them as RetroArch does; every other key is ignored. An entry with no code (a
     * memory-search cheat, which only RetroArch's own handler can apply) is counted in [ChtParse.skipped]; past
     * [MAX_CHEATS_PER_GAME], in [ChtParse.truncated]. Never throws on content.
     */
    fun parseCht(text: String, defaultName: (Int) -> String = { "Cheat $it" }): ChtParse {
        val entries = sortedMapOf<Int, MutableMap<String, String>>()
        var declared: Int? = null
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("#")) continue
            val match = CHT_LINE.matchEntire(line) ?: continue
            val key = match.groupValues[1]
            if (key == "cheats") {
                declared = unquote(match.groupValues[2]).toIntOrNull()
                continue
            }
            val parts = CHT_KEY.matchEntire(key) ?: continue
            val index = parts.groupValues[1].toIntOrNull() ?: continue
            entries.getOrPut(index) { mutableMapOf() }[parts.groupValues[2]] = unquote(match.groupValues[2])
        }
        val cheats = mutableListOf<Cheat>()
        var skipped = 0
        for ((index, entry) in entries) {
            // RetroArch loads only the first `cheats` entries: leftovers past the count are not part of the list.
            if (declared != null && index >= declared) continue
            var cheat = make(entry["desc"], entry["code"], entry["enable"].orEmpty().trim().lowercase() in setOf("true", "1"))
            if (cheat.codes.isEmpty()) {
                skipped++
                continue
            }
            if (cheat.name.isEmpty()) cheat = cheat.copy(name = cleanText(defaultName(index + 1), MAX_NAME_LENGTH))
            cheats += cheat
        }
        val truncated = (cheats.size - MAX_CHEATS_PER_GAME).coerceAtLeast(0)
        return ChtParse(cheats.take(MAX_CHEATS_PER_GAME), skipped, truncated)
    }

    /** The `.cht` text for [cheats]: what RetroArch and the desktop app read. */
    fun formatCht(cheats: List<Cheat>): String {
        val clean = cleanAll(cheats)
        val out = StringBuilder("cheats = ${clean.size}\n\n")
        clean.forEachIndexed { i, cheat ->
            out.append("cheat${i}_desc = \"${cheat.name}\"\n")
            out.append("cheat${i}_code = \"${cheat.codes.joinToString(CODE_SEPARATOR)}\"\n")
            out.append("cheat${i}_enable = ${if (cheat.enabled) "true" else "false"}\n\n")
        }
        return out.toString().trimEnd('\n') + "\n"
    }

    /**
     * Writes [cheats] (the enabled ones of a game) where RetroArch looks for a game's own cheat file when content
     * loads -- `<cheat_database_path>/<core library name>/<content name>.cht`, built by
     * `cheat_manager_get_game_specific_filename()` -- and returns the config keys that point it there with
     * `apply_cheats_after_load` on, so the codes are active from the first frame.
     *
     * Empty, and nothing written, when there is no cheat, while RetroAchievements hardcore is active (RetroArch
     * would quietly turn the session into softcore; the Cheats screen says why instead), or when no library name is
     * usable. Each of [libraryNames] gets the file, so a core whose runtime name differs from its `.info` one still
     * finds it.
     */
    fun launchKeys(cheats: List<Cheat>, hardcore: Boolean, launchDir: File, contentStem: String, libraryNames: List<String>): Map<String, String> {
        val enabled = cleanAll(cheats.filter { it.enabled })
        if (enabled.isEmpty() || hardcore) return emptyMap()
        val names = libraryNames.map { it.trim() }.filter(::safeFolderName).distinct()
        if (names.isEmpty() || !safeFolderName(contentStem)) return emptyMap()
        val database = File(launchDir, "cheats")
        val text = formatCht(enabled)
        val written = names.count { name ->
            try {
                val file = File(File(database, name), "$contentStem.cht")
                file.parentFile!!.mkdirs()
                file.writeText(text)
                true
            } catch (_: IOException) {
                false
            }
        }
        if (written == 0) return emptyMap()
        return linkedMapOf(DATABASE_KEY to database.absolutePath, APPLY_AFTER_LOAD_KEY to "true")
    }

    /** A name that stays one folder (or file) under the cheat database. */
    private fun safeFolderName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\\' !in name && '\u0000' !in name

    // ----- editing a list --------------------------------------------------------------------------------------------
    /** [list] with the cheat at [index] moved [step] places (-1 up, 1 down); unchanged at an end. */
    fun moved(list: List<Cheat>, index: Int, step: Int): List<Cheat> {
        val to = index + step
        if (index !in list.indices || to !in list.indices) return list
        return list.toMutableList().apply { add(to, removeAt(index)) }
    }

    /** [list] with [new] in place of [old] at [index]; unchanged when that cheat is no longer there. */
    fun replaced(list: List<Cheat>, index: Int, old: Cheat, new: Cheat): List<Cheat> =
        if (list.getOrNull(index) == old) list.toMutableList().also { it[index] = new } else list

    /** [list] with [imported] after it, capped: the new list and how many imported cheats did not fit. */
    fun appended(list: List<Cheat>, imported: List<Cheat>): Pair<List<Cheat>, Int> {
        val room = (MAX_CHEATS_PER_GAME - list.size).coerceAtLeast(0)
        return (list + imported.take(room)) to (imported.size - room).coerceAtLeast(0)
    }

    /** What a game's Cheats row says. */
    enum class Summary { NONE, ENABLED, NONE_ENABLED, OFF_IN_HARDCORE }

    fun summary(total: Int, enabled: Int, hardcore: Boolean): Summary = when {
        total == 0 -> Summary.NONE
        enabled == 0 -> Summary.NONE_ENABLED
        hardcore -> Summary.OFF_IN_HARDCORE
        else -> Summary.ENABLED
    }

    /** The bytes of [input], at most [max]; [IOException] past it, since such a file is not a cheat list. */
    fun readCapped(input: InputStream, max: Long = MAX_FILE_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) throw IOException("larger than $max bytes")
            out.write(buffer, 0, n)
        }
    }

    /** The text of a `.cht` file's bytes: UTF-8, without a byte order mark. */
    fun decode(bytes: ByteArray): String = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")

    // ----- the store's JSON ----------------------------------------------------------------------------------------
    /** `cheats.json`: `{"<game key>": [{"name", "codes": [...], "enabled"}]}`. */
    fun toJson(entries: Map<String, List<Cheat>>): String = JSONObject().apply {
        entries.toSortedMap().forEach { (key, cheats) ->
            put(key, JSONArray().apply {
                cheats.forEach { c ->
                    put(JSONObject().put("name", c.name).put("codes", JSONArray(c.codes)).put("enabled", c.enabled))
                }
            })
        }
    }.toString(2)

    /** The entries of a `cheats.json` text, cleaned; [JSONException] when it is not an object. */
    fun fromJson(text: String): Map<String, List<Cheat>> {
        val json = JSONObject(text)
        val out = linkedMapOf<String, List<Cheat>>()
        for (key in json.keys()) {
            val list = json.optJSONArray(key) ?: continue
            val cheats = (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                val codes = o.optJSONArray("codes")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.orEmpty()
                Cheat(o.optString("name", ""), codes, o.opt("enabled") != false)
            }
            cleanAll(cheats).takeIf { it.isNotEmpty() }?.let { out[key] = it }
        }
        return out
    }
}

/**
 * The game of libretro's cheat database picked by hand for each of the library's games (issue 1261), kept in [file]
 * (`filesDir/cheat_picks.json`, `{"<game key>": "<database game>"}`), written by [background] like [CheatStore].
 * Renames and deletes carry the picks along. An unreadable file starts empty: a pick is only a shortcut.
 */
class CheatPicks(
    private val file: File,
    private val log: (String) -> Unit = {},
    private val background: (Runnable) -> Unit = { it.run() },
) {
    private var picks: Map<String, String> = load()

    private fun load(): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            val json = JSONObject(file.readText())
            json.keys().asSequence().mapNotNull { k -> (json.opt(k) as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            log("cheat picks: unreadable ${file.name} (${e.message}), starting empty")
            emptyMap()
        }
    }

    /** The database game picked for [key], or null. */
    @Synchronized
    fun get(key: String): String? = picks[key]

    /** Remembers [game] for [key]; null or blank forgets the pick. */
    fun set(key: String, game: String?) {
        val clean = game?.trim().orEmpty()
        change { if (clean.isEmpty()) it - key else it + (key to clean) }
    }

    /** Follows a renamed game. */
    fun renamed(old: String, new: String) = change { map -> map[old]?.let { (map - old) + (new to it) } ?: map }

    /** Drops the picks of deleted games. */
    fun forget(keys: Collection<String>) = change { it - keys.toSet() }

    @Synchronized
    private fun change(edit: (Map<String, String>) -> Map<String, String>) {
        val after = edit(picks)
        if (after == picks) return
        picks = after
        background { write(after) }
    }

    private fun write(picks: Map<String, String>) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject(picks.toSortedMap() as Map<*, *>).toString(2))
            if (!tmp.renameTo(file)) throw IOException("cannot replace ${file.name}")
        } catch (e: IOException) {
            log("cheat picks not saved: ${e.message}")
        }
    }
}

/**
 * Every game's cheats, kept in [file] (`filesDir/cheats.json`). Each change is in memory at once and written by
 * [background] (the library's writer thread; the caller's thread by default), atomically and in order. A file that
 * cannot be read is moved (or copied) aside rather than lost, and the store starts empty; when neither works, the
 * store never writes, so the only copy is never replaced.
 */
class CheatStore(
    private val file: File,
    private val log: (String) -> Unit = {},
    private val background: (Runnable) -> Unit = { it.run() },
) {
    /** False when an unreadable file could not be put aside: writing would replace it. */
    private var writable = true

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<Map<String, List<Cheat>>> = _entries.asStateFlow()

    private fun load(): Map<String, List<Cheat>> {
        if (!file.exists()) return emptyMap()
        return try {
            Cheats.fromJson(file.readText())
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            // The only copy of what the player typed: keep it aside.
            val aside = File(file.path + ".bad-" + System.currentTimeMillis())
            val kept = file.renameTo(aside) || runCatching { file.copyTo(aside); true }.getOrDefault(false)
            if (kept) log("cheats: unreadable ${file.name} (${e.message}), kept as ${aside.name}")
            else {
                writable = false
                log("cheats: unreadable ${file.name} (${e.message}) and it cannot be kept aside: changes are not saved")
            }
            emptyMap()
        }
    }

    /** A game's cheats, in order. */
    fun get(key: String): List<Cheat> = _entries.value[key].orEmpty()

    /** `(total, enabled)` for a game. */
    fun counts(key: String): Pair<Int, Int> = get(key).let { list -> list.size to list.count { it.enabled } }

    /** Replaces a game's cheats; an empty list removes the game's entry. */
    fun set(key: String, cheats: List<Cheat>) {
        val clean = Cheats.cleanAll(cheats)
        change { if (clean.isEmpty()) it - key else it + (key to clean) }
    }

    /** Changes a game's cheats from what they are now: [transform] runs under the store's lock, so no edit is lost. */
    fun edit(key: String, transform: (List<Cheat>) -> List<Cheat>) = change { map ->
        val clean = Cheats.cleanAll(transform(map[key].orEmpty()))
        if (clean.isEmpty()) map - key else map + (key to clean)
    }

    /** Follows a renamed game, so its cheats are not orphaned. */
    fun renamed(old: String, new: String) = change { map ->
        val list = map[old] ?: return@change map
        (map - old) + (new to list)
    }

    /** Drops the cheats of deleted games. */
    fun forget(keys: Collection<String>) = change { it - keys.toSet() }

    @Synchronized
    private fun change(edit: (Map<String, List<Cheat>>) -> Map<String, List<Cheat>>) {
        val before = _entries.value
        val after = edit(before)
        if (after == before) return
        _entries.update { after }
        if (writable) background { write(after) }
    }

    private fun write(entries: Map<String, List<Cheat>>) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(Cheats.toJson(entries))
            if (!tmp.renameTo(file)) throw IOException("cannot replace ${file.name}")
        } catch (e: IOException) {
            log("cheats not saved: ${e.message}")
        }
    }
}
