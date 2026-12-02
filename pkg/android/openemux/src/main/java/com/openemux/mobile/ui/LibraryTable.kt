package com.openemux.mobile.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openemux.mobile.data.GameInfo
import com.retroarch.R

/** How the library shows its games. [Table] was the List view until issue 1028; [id] is what the setting stores. */
internal enum class ViewMode(val id: String) {
    Carts("carts"),
    Covers("covers"),
    Table("table");

    companion object {
        /** A stored id, or [Carts] (the view a new install opens on) for none or one this version does not know. */
        fun parse(stored: String?): ViewMode = entries.firstOrNull { it.id == stored } ?: Carts
    }
}

/** The library's view, kept across screens and launches (issue 1028; before, every launch opened on cartridges). */
internal object LibraryViewPref {
    private const val KEY = "library_view"

    var value by mutableStateOf(ViewMode.Carts)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("openemux", Context.MODE_PRIVATE)

    fun load(context: Context) {
        value = ViewMode.parse(prefs(context).getString(KEY, null))
    }

    fun set(context: Context, mode: ViewMode) {
        value = mode
        prefs(context).edit().putString(KEY, mode.id).apply()
    }
}

/** The metadata fields the Table view shows under each title (issue 1028), saved as their keys. */
internal object TableFieldsPref {
    private const val KEY = "library_table_fields"

    var value by mutableStateOf(emptyList<String>())
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("openemux", Context.MODE_PRIVATE)

    fun load(context: Context) {
        value = parseTableFields(prefs(context).getString(KEY, null))
    }

    fun set(context: Context, fields: List<String>) {
        value = parseTableFields(fields.joinToString(","))
        prefs(context).edit().putString(KEY, value.joinToString(",")).apply()
    }
}

/**
 * The fields a stored value names, in the order they were picked: keys this version can show only, each once, at most
 * [GameInfo.MAX_TABLE_FIELDS]. Anything else (a hand-edited or a newer build's value) is dropped, never an error.
 */
internal fun parseTableFields(stored: String?): List<String> =
    stored.orEmpty().split(',').map { it.trim() }.filter { it in GameInfo.TABLE_FIELDS }.distinct().take(GameInfo.MAX_TABLE_FIELDS)

/** [current] with [field] ticked or unticked; a third pick is refused, so the two already chosen stay. */
internal fun toggleTableField(current: List<String>, field: String): List<String> = when {
    field in current -> current - field
    current.size >= GameInfo.MAX_TABLE_FIELDS || field !in GameInfo.TABLE_FIELDS -> current
    else -> current + field
}

/** A metadata field's name, as the form and the table show it. */
@StringRes
internal fun gameInfoLabel(field: String): Int = when (field) {
    "subtitle" -> R.string.metadata_field_subtitle
    "genre" -> R.string.metadata_field_genre
    "series" -> R.string.metadata_field_series
    "players" -> R.string.metadata_field_players
    "version" -> R.string.metadata_field_version
    "region" -> R.string.metadata_field_region
    "languages" -> R.string.metadata_field_languages
    "developer" -> R.string.metadata_field_developer
    "publisher" -> R.string.metadata_field_publisher
    "release_date" -> R.string.metadata_field_release_date
    "product_code" -> R.string.metadata_field_product_code
    "base_game" -> R.string.metadata_field_base_game
    "hack_author" -> R.string.metadata_field_hack_author
    "hack_version" -> R.string.metadata_field_hack_version
    "base_rom_version" -> R.string.metadata_field_base_rom_version
    else -> R.string.metadata_field_notes
}

/** A form section's heading. */
@StringRes
internal fun gameInfoSection(group: GameInfo.Group): Int = when (group) {
    GameInfo.Group.GAME -> R.string.metadata_section_game
    GameInfo.Group.RELEASE -> R.string.metadata_section_release
    GameInfo.Group.HACK -> R.string.metadata_section_hack
    GameInfo.Group.NOTES -> R.string.metadata_section_notes
}

/** The Table view's chosen fields as one stable value, so a game's row recomposes only when they change. */
@androidx.compose.runtime.Immutable
internal data class TableFields(val keys: List<String>)

/** What a row shows for [field] of a game with [info]: its value, or a dash so every row keeps its lines. */
internal fun tableValue(info: Map<String, String>, field: String): String = info[field]?.takeIf { it.isNotBlank() } ?: "—"
