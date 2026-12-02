package com.openemux.mobile.data

import org.json.JSONObject
import java.text.Normalizer

/**
 * What the player knows about a game beyond its file (issue 1028): version, region, developer, the ROM hack it is...
 * The same keys, groups and limits as the desktop's `core/game_metadata.py` (issue 1023), so Share nearby carries them
 * between the two as `metadata.info` (`docs/share-protocol.md`). Every field is optional; a missing one is "empty".
 *
 * The game's title is not one of them: it is the game's name in the library, which comes from its file name and
 * changes only through a rename.
 */
object GameInfo {
    enum class Group { GAME, RELEASE, HACK, NOTES }

    /** Every field, in the order the form shows them, with its section. */
    val FIELD_GROUPS: List<Pair<String, Group>> = listOf(
        "subtitle" to Group.GAME,
        "genre" to Group.GAME,
        "series" to Group.GAME,
        "players" to Group.GAME,
        "version" to Group.RELEASE,
        "region" to Group.RELEASE,
        "languages" to Group.RELEASE,
        "developer" to Group.RELEASE,
        "publisher" to Group.RELEASE,
        "release_date" to Group.RELEASE,
        "product_code" to Group.RELEASE,
        "base_game" to Group.HACK,
        "hack_author" to Group.HACK,
        "hack_version" to Group.HACK,
        "base_rom_version" to Group.HACK,
        "notes" to Group.NOTES,
    )

    val FIELDS: List<String> = FIELD_GROUPS.map { it.first }

    /** The fields the Table view can show: all but the notes, free text that would not fit a line. */
    val TABLE_FIELDS: List<String> = FIELDS - NOTES

    /** At most this many fields show in the Table view: a phone row has room for two more lines. */
    const val MAX_TABLE_FIELDS = 2

    const val NOTES = "notes"

    /** A field is a line of text; the notes may be a few paragraphs. The caps keep meta.json and a manifest small. */
    const val MAX_FIELD_LENGTH = 512
    const val MAX_NOTES_LENGTH = 4000

    fun fieldsOf(group: Group): List<String> = FIELD_GROUPS.filter { it.second == group }.map { it.first }

    fun maxLength(field: String): Int = if (field == NOTES) MAX_NOTES_LENGTH else MAX_FIELD_LENGTH

    /** [value] as it may be stored for [field]: trimmed and capped; "" means no value. */
    fun cleanValue(field: String, value: String?): String = value.orEmpty().trim().take(maxLength(field))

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

    /** [text] lowercased and without accents, so "Pokémon" matches "pokemon". */
    fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(COMBINING, "").lowercase()

    /** Whether a game titled [title], with [info], matches the search [query]: every field counts, not only the title. */
    fun matches(title: String, info: Map<String, String>, query: String): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty()) return true
        if (fold(title).contains(q)) return true
        return info.values.any { fold(it).contains(q) }
    }

    private val COMBINING = Regex("\\p{Mn}+")
}
