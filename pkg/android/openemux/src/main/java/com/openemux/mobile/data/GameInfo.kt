package com.openemux.mobile.data

import org.json.JSONObject
import java.text.Normalizer

/**
 * What the player knows about a game beyond its file (issue 1028): version, region, developer, the ROM hack it is...
 * The same keys, groups and limits as the desktop's `core/game_metadata.py` (issues 1023, 1082 and 1086), so Share
 * nearby carries them between the two as `metadata.info` (`docs/share-protocol.md`). Every field is optional; a
 * missing one is "empty".
 *
 * [TITLE] is the game's display title (issue 1146, the desktop's 1082): the library shows it instead of the file's
 * name, which it never changes. [RATING] is the player's own score, "1" to "5". [ROM_HACK] is "1" for a game marked
 * as a ROM hack: the switch that shows the hack fields and decides where a version goes.
 */
object GameInfo {
    enum class Group { TITLE, GAME, RELEASE, HACK, PERSONAL }

    const val TITLE = "title"
    const val RATING = "rating"
    const val ROM_HACK = "rom_hack"
    const val NOTES = "notes"

    /** Where the player is with the game ([PlayStatus.id], issue 1177): set by hand or by a RetroAchievements award. */
    const val STATUS = "status"

    /** Every field, in the order the details show them, with its section. */
    val FIELD_GROUPS: List<Pair<String, Group>> = listOf(
        TITLE to Group.TITLE,
        "subtitle" to Group.TITLE,
        "genre" to Group.GAME,
        "series" to Group.GAME,
        "players" to Group.GAME,
        "developer" to Group.GAME,
        "publisher" to Group.GAME,
        "version" to Group.RELEASE,
        "region" to Group.RELEASE,
        "languages" to Group.RELEASE,
        "release_date" to Group.RELEASE,
        "product_code" to Group.RELEASE,
        ROM_HACK to Group.HACK,
        // The hack first, then what it is based on (the desktop's issue 1086).
        "hack_author" to Group.HACK,
        "hack_version" to Group.HACK,
        "base_game" to Group.HACK,
        "base_rom_version" to Group.HACK,
        STATUS to Group.PERSONAL,
        RATING to Group.PERSONAL,
        NOTES to Group.PERSONAL,
    )

    val FIELDS: List<String> = FIELD_GROUPS.map { it.first }

    /** The fields typed in for a ROM hack, in order ([ROM_HACK] is the switch that shows them). */
    val HACK_FIELDS: List<String> = FIELD_GROUPS.filter { it.second == Group.HACK && it.first != ROM_HACK }.map { it.first }

    /**
     * The fields the Table view can show, in the desktop's order: all but the notes (free text), the title (the row
     * shows it already) and the ROM hack flag.
     */
    val TABLE_FIELDS: List<String> = listOf(
        RATING, "subtitle", "genre", "series", "players", "version", "region", "languages", "developer", "publisher",
        "release_date", "product_code", "base_game", "hack_author", "hack_version", "base_rom_version",
    )

    /** At most this many fields show in the Table view: a phone row has room for two more lines. */
    const val MAX_TABLE_FIELDS = 2

    /** The ratings a game can have, lowest first; empty is unrated. */
    val RATINGS = listOf("1", "2", "3", "4", "5")

    /**
     * Left out of the search: a rating of "4" would match every game with a 4 in its name, and a status is stored as
     * an id ("want_to_play"), not the name the player reads.
     */
    private val UNSEARCHED = setOf(RATING, ROM_HACK, STATUS)

    /** A field is a line of text; the notes may be a few paragraphs. The caps keep meta.json and a manifest small. */
    const val MAX_FIELD_LENGTH = 512
    const val MAX_NOTES_LENGTH = 4000

    fun fieldsOf(group: Group): List<String> = FIELD_GROUPS.filter { it.second == group }.map { it.first }

    fun maxLength(field: String): Int = if (field == NOTES) MAX_NOTES_LENGTH else MAX_FIELD_LENGTH

    /**
     * [value] as it may be stored for [field]: trimmed and capped, a rating 1 to 5, the hack flag "1", a known
     * [PlayStatus] id; "" means none.
     */
    fun cleanValue(field: String, value: String?): String {
        val text = value.orEmpty().trim()
        return when (field) {
            RATING -> text.takeIf { it in RATINGS }.orEmpty()
            ROM_HACK -> if (text.lowercase() in setOf("1", "true", "yes")) "1" else ""
            STATUS -> PlayStatus.parse(text)?.id.orEmpty()
            else -> text.take(maxLength(field))
        }
    }

    /** The known, non-empty fields of [fields], cleaned, in field order. */
    fun cleanFields(fields: Map<String, String?>): Map<String, String> =
        FIELDS.mapNotNull { f -> fields[f]?.let { cleanValue(f, it) }?.takeIf { it.isNotEmpty() }?.let { f to it } }.toMap()

    /**
     * The known, non-empty text fields of a JSON object (meta.json, or a peer's manifest), cleaned. Anything else,
     * an unknown key, a number, a nested object, is dropped. Never throws.
     */
    fun fromJson(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val texts = FIELDS.mapNotNull { f -> (obj.opt(f) as? String)?.let { f to it } }.toMap()
        return cleanFields(texts)
    }

    fun toJson(info: Map<String, String>): JSONObject = JSONObject().apply { cleanFields(info).forEach { (k, v) -> put(k, v) } }

    /** [current] with every empty field filled from [incoming]: what the player typed always wins. */
    fun fillEmpty(current: Map<String, String>, incoming: Map<String, String>): Map<String, String> =
        cleanFields(cleanFields(incoming) + cleanFields(current))

    /** Whether [info] describes a ROM hack: the flag, or a hack field filled in (data from before the flag). */
    fun isRomHack(info: Map<String, String>): Boolean = info[ROM_HACK] == "1" || HACK_FIELDS.any { !info[it].isNullOrEmpty() }

    /**
     * [info] with the version moved to Hack version for a ROM hack ([hack], or the flag set): a version read off a
     * hack's name or found by a lookup is the hack's own ("1.2"), not the game's revision ("Rev 1", which stays). A
     * Hack version already there wins.
     */
    fun routeHackVersion(info: Map<String, String>, hack: Boolean): Map<String, String> {
        if (!(hack || info[ROM_HACK] == "1")) return info
        val version = info["version"] ?: return info
        if (!RomNaming.isHackVersion(version)) return info
        val out = info - "version"
        return if (out["hack_version"].isNullOrEmpty()) out + ("hack_version" to version) else out
    }

    /** A rating as five stars, "4" → "★★★★☆"; "" when unrated. */
    fun stars(rating: String?): String {
        val n = rating?.takeIf { it in RATINGS }?.toInt() ?: return ""
        return "★".repeat(n) + "☆".repeat(RATINGS.size - n)
    }

    /** [text] lowercased and without accents, so "Pokémon" matches "pokemon". */
    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING, "").lowercase()

    /** Whether a game titled [title], with [info], matches the search [query]: every field counts, not only the title. */
    fun matches(title: String, info: Map<String, String>, query: String): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty()) return true
        if (fold(title).contains(q)) return true
        return info.any { (k, v) -> k !in UNSEARCHED && fold(v).contains(q) }
    }

    private val COMBINING = Regex("\\p{Mn}+")
}
