package com.openemux.mobile.data.metadata

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** One source's place in Settings › Game info: on or off. */
data class SourceSetting(val source: SourceId, val enabled: Boolean = true)

/**
 * Settings › Game info (issue 1280, the desktop's `metadata.sources`): the order Look Up asks the sources in, and
 * which of them it may ask. The topmost source fills a field first; the ones below fill what it leaves empty.
 */
data class SourceSettings(val order: List<SourceSetting> = DEFAULT) {
    /** The sources that are on, in order. */
    val enabled: List<SourceId> get() = order.filter { it.enabled }.map { it.source }

    fun isEnabled(source: SourceId) = order.any { it.source == source && it.enabled }

    fun setEnabled(source: SourceId, on: Boolean) = copy(order = order.map { if (it.source == source) it.copy(enabled = on) else it })

    /** Moves [source] one place up ([step] -1) or down (+1); at either end nothing moves. */
    fun move(source: SourceId, step: Int): SourceSettings {
        val i = order.indexOfFirst { it.source == source }
        val j = i + step
        if (i < 0 || j !in order.indices) return this
        return copy(order = order.toMutableList().apply { add(j, removeAt(i)) })
    }

    fun toJson(): String = JSONArray().apply {
        order.forEach { put(JSONObject().put("id", it.source.id).put("enabled", it.enabled)) }
    }.toString()

    companion object {
        /** The desktop's default: ScreenScraper, then the offline database, then RetroAchievements, all on. */
        val DEFAULT = listOf(
            SourceSetting(SourceId.SCREENSCRAPER),
            SourceSetting(SourceId.LIBRETRO),
            SourceSetting(SourceId.RETROACHIEVEMENTS),
        )

        /**
         * Reads what [toJson] wrote. An unknown or repeated source is dropped, a missing one is added at the end with
         * its default, and anything unreadable gives the defaults. With nothing stored, ScreenScraper starts on only
         * when it is on as an artwork provider ([screenScraperArt]), as Look Up did before there were sources.
         */
        fun parse(raw: String?, screenScraperArt: Boolean = true): SourceSettings {
            val fresh = SourceSettings(DEFAULT.map { if (it.source == SourceId.SCREENSCRAPER) it.copy(enabled = screenScraperArt) else it })
            if (raw.isNullOrBlank()) return fresh
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return fresh
            val read = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val source = SourceId.of(o.optString("id")) ?: return@mapNotNull null
                SourceSetting(source, o.optBoolean("enabled", true))
            }.distinctBy { it.source }
            val missing = DEFAULT.filter { d -> read.none { it.source == d.source } }
            return SourceSettings(read + missing)
        }
    }
}

/** The game info sources' settings, in a preferences file of their own. */
class SourceSettingsStore(context: Context, screenScraperArt: () -> Boolean) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(SourceSettings.parse(prefs.getString(KEY, null), screenScraperArt()))
    val settings: StateFlow<SourceSettings> = _settings.asStateFlow()

    fun update(change: (SourceSettings) -> SourceSettings) {
        val next = change(_settings.value)
        _settings.value = next
        prefs.edit { putString(KEY, next.toJson()) }
    }

    private companion object {
        const val PREFS = "metadata"
        const val KEY = "sources"
    }
}
