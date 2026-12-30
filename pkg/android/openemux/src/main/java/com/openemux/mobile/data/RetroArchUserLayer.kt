package com.openemux.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/*
 * What the player changed inside RetroArch's own menu, per game (issue 1567).
 *
 * Every launch writes a fresh retroarch.cfg and core-options.cfg, so a change made in RetroArch's menu used to be gone
 * at the next launch. The engine now writes the settings and core options as they are when its menu first opens in a
 * session (retroarch.baseline.cfg, core-options.baseline.cfg, next to the config), and saves both at exit. What
 * differs between the two is the player's, kept here per game: the "user layer", put over everything OpenEmux writes
 * on the next launch. The order is RetroArch's default, then OpenEmux, then the user.
 *
 * OpenEmux keeps owning what makes the app work ([ownsConfigKey], the launch's own owned core options): a change to
 * those in RetroArch's menu is neither kept nor applied.
 */

/** A game's user layer: config keys and core options, each changed in RetroArch's menu. */
data class UserLayer(val config: Map<String, String> = emptyMap(), val coreOptions: Map<String, String> = emptyMap()) {
    val isEmpty: Boolean get() = config.isEmpty() && coreOptions.isEmpty()
}

/**
 * What a launch wrote, kept in the launch folder for the captures after the session: the game, the values OpenEmux
 * wrote (before the user layer), the keys this launch owns besides the fixed rules, and the files each side was last
 * captured from ([configStamp], [coreStamp]: names, times and sizes), so a capture of files that did not change since
 * does nothing.
 */
data class UserLayerLaunch(
    val romKey: String,
    val appConfig: Map<String, String>,
    val appCoreOptions: Map<String, String>,
    val ownedConfig: Set<String>,
    val ownedCoreOptions: Set<String>,
    val configStamp: String? = null,
    val coreStamp: String? = null,
) {
    fun toJson(): String = JSONObject()
        .put("rom", romKey)
        .put("config", JSONObject(appConfig as Map<*, *>))
        .put("core_options", JSONObject(appCoreOptions as Map<*, *>))
        .put("owned_config", JSONArray(ownedConfig.sorted()))
        .put("owned_core_options", JSONArray(ownedCoreOptions.sorted()))
        .apply { configStamp?.let { put("config_stamp", it) } }
        .apply { coreStamp?.let { put("core_stamp", it) } }
        .toString()

    companion object {
        /** The record in [text]; [JSONException] when it is not one. */
        fun fromJson(text: String): UserLayerLaunch {
            val json = JSONObject(text)
            return UserLayerLaunch(
                json.getString("rom"),
                RetroArchUserLayer.strings(json.optJSONObject("config")),
                RetroArchUserLayer.strings(json.optJSONObject("core_options")),
                RetroArchUserLayer.stringSet(json.optJSONArray("owned_config")),
                RetroArchUserLayer.stringSet(json.optJSONArray("owned_core_options")),
                json.opt("config_stamp") as? String,
                json.opt("core_stamp") as? String,
            )
        }
    }
}

object RetroArchUserLayer {
    const val CONFIG = "retroarch.cfg"
    const val CORE_OPTIONS = "core-options.cfg"
    /** Written by the engine when its menu first opens (retroarch_save_menu_baseline). */
    const val BASELINE_CONFIG = "retroarch.baseline.cfg"
    /**
     * The settings at the session's end, written by the engine on suspend and on quit once there is a baseline
     * (retroarch_save_menu_session_end): the launch config itself is never saved back (`config_save_on_exit` off).
     */
    const val ENDED_CONFIG = "retroarch.ended.cfg"
    const val BASELINE_CORE_OPTIONS = "core-options.baseline.cfg"
    /** The launch's [UserLayerLaunch], next to the config. */
    const val LAUNCH_RECORD = "user-layer-launch.json"

    /**
     * Config keys OpenEmux owns: input (bindings, port devices, remaps, the skin overlay), shaders, viewport, paths and
     * folders, drivers, the log, the network command port, netplay, achievements, volume and mute, save and state
     * slots and locations, screenshots, the window, the config machinery, the menu entries the app hides and the
     * session's own behaviour (quit, close content, the runtime log, asset extraction).
     */
    private val OWNED_PREFIXES = listOf(
        "input_", "video_shader", "video_viewport_", "custom_viewport_", "video_fullscreen", "video_window",
        "log_", "network_", "netplay_", "cheevos_", "savestate_", "savefile_", "savestates_", "savefiles_", "sort_",
        "screenshot", "menu_show_", "content_show_", "content_runtime_log", "libretro_", "rgui_config_",
    )
    private val OWNED_SUFFIXES = listOf("_directory", "_path", "_dir", "_driver")
    private val OWNED_KEYS = setOf(
        // Find the best settings turns it off while it measures (BestSettings, SET_OPTION).
        "fastforward_frameskip",
        "audio_volume", "audio_mute_enable", "state_slot", "replay_slot", "stdin_cmd_enable",
        "config_save_on_exit", "config_save_minimal", "core_options_path", "global_core_options", "game_specific_options",
        "auto_overrides_enable", "auto_remaps_enable", "frontend_log_level", "video_notch_write_over_enable",
        "bundle_assets_extract_enable", "confirm_quit", "quit_on_close_content", "load_dummy_on_core_shutdown",
        "apply_cheats_after_load",
    )

    /**
     * Core options OpenEmux owns on every launch: the BIOS lines, the Mega Drive pad, the two-screen layouts the skin
     * and the pause sheet switch, and the Wii Remote's pointer. A launch adds its own (the Graphics page's keys, the
     * GameCube IPL).
     */
    val OWNED_CORE_OPTIONS = setOf(
        "mgba_skip_bios", "mgba_use_bios", "picodrive_input1",
        "desmume_screens_layout", "desmume_screens_gap", "citra_layout_option", "citra_swap_screen",
        "dolphin_ir_mode",
    )

    /** Whether OpenEmux owns the config [key]: never kept from RetroArch's menu, never put over the app's value. */
    fun ownsConfigKey(key: String): Boolean =
        key in OWNED_KEYS || OWNED_PREFIXES.any { key.startsWith(it) } || OWNED_SUFFIXES.any { key.endsWith(it) }

    private val LINE = Regex("""^\s*([A-Za-z0-9_.\-]+)\s*=\s*(.*?)\s*$""")

    /** The `key = "value"` entries of a RetroArch config or core options [text], in order; a repeated key's last. */
    fun parse(text: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("#")) continue
            val match = LINE.matchEntire(line) ?: continue
            val raw = match.groupValues[2]
            val value = if (raw.length >= 2 && raw.startsWith("\"")) raw.substring(1, raw.indexOf('"', 1).takeIf { it > 0 } ?: raw.length)
            else raw.substringBefore('#').trim()
            out[match.groupValues[1]] = value
        }
        return out
    }

    /** [entries] as a RetroArch config text. */
    fun format(entries: Map<String, String>): String = entries.entries.joinToString("") { (k, v) -> "$k = \"$v\"\n" }

    /**
     * The keys of the [baseline] whose value at the session's end differs, minus the [owned] ones. A key only the end
     * has (one the app writes that the engine does not know, another core's option) is not a change.
     */
    fun changes(baseline: Map<String, String>, ended: Map<String, String>, owned: (String) -> Boolean): Map<String, String> =
        ended.filter { (k, v) -> k in baseline && baseline[k] != v && !owned(k) }

    /**
     * [layer] with [changes] in it: a change back to the value OpenEmux writes ([app]) leaves the layer, since the
     * app's value is what the game gets without it.
     */
    fun merged(layer: Map<String, String>, changes: Map<String, String>, app: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap(layer)
        for ((k, v) in changes) if (app[k] == v) out.remove(k) else out[k] = v
        return out
    }

    /** The launch config: [app] (OpenEmux's), then the [layer]'s keys that neither the rules nor [owned] give the app. */
    fun applyConfig(app: Map<String, String>, layer: Map<String, String>, owned: Set<String>): Map<String, String> {
        val out = LinkedHashMap(app)
        for ((k, v) in layer) if (!ownsConfigKey(k) && k !in owned) out[k] = v
        return out
    }

    /**
     * The core options file: [app]'s text (OpenEmux's lines), each line of a key the [layer] sets left out, then the
     * layer's lines last; a key in [owned] stays the app's. No key is written twice for the layer.
     */
    fun applyCoreOptions(app: String, layer: Map<String, String>, owned: Set<String>): String {
        val used = layer.filterKeys { it !in owned }
        if (used.isEmpty()) return app
        val kept = app.lineSequence().filter { line -> LINE.matchEntire(line)?.groupValues?.get(1) !in used.keys }
            .joinToString("\n").trimEnd('\n')
        return (if (kept.isEmpty()) "" else kept + "\n") + format(used)
    }

    /** What a capture found: each side's changes, or null for a side with nothing new to compare, and its files' stamp. */
    data class SessionChanges(
        val config: Map<String, String>?,
        val coreOptions: Map<String, String>?,
        val configStamp: String?,
        val coreStamp: String?,
    )

    /** What RetroArch saved under the folder from its Quick Menu (game options, overrides), oldest first. */
    private fun saved(dir: File, extension: String): List<File> = dir.listFiles().orEmpty().filter { it.isDirectory }
        .flatMap { it.listFiles().orEmpty().filter { f -> f.isFile && f.name.endsWith(extension) } }
        .sortedBy { it.lastModified() }

    /** Which versions of [files] a capture read: names, times and sizes. */
    fun stamp(files: List<File>): String = files.filter { it.isFile }.joinToString("|") { "${it.name}:${it.lastModified()}:${it.length()}" }

    /** The entries of [file], without a last line the engine has not finished writing. */
    private fun readComplete(file: File): Map<String, String> {
        val text = file.readText()
        return parse(if (text.endsWith("\n")) text else text.substringBeforeLast('\n', ""))
    }

    /**
     * What the session in [dir] changed in RetroArch's menu since the last capture of [record]: a side is compared
     * when its baseline is there (the menu opened) and its files changed since ([UserLayerLaunch.configStamp],
     * [UserLayerLaunch.coreStamp]). A game-specific options file or override RetroArch saved under the folder (Quick
     * Menu) counts as the session's end too.
     */
    fun sessionChanges(dir: File, record: UserLayerLaunch): SessionChanges {
        val baseConfig = File(dir, BASELINE_CONFIG)
        val baseCore = File(dir, BASELINE_CORE_OPTIONS)
        val ended = File(dir, ENDED_CONFIG)
        val configFiles = listOf(ended) + saved(dir, ".cfg")
        val coreFiles = listOf(File(dir, CORE_OPTIONS)) + saved(dir, ".opt")
        val configStamp = stamp(configFiles)
        val coreStamp = stamp(coreFiles)
        val config = if (baseConfig.isFile && ended.isFile && configStamp != record.configStamp) {
            val end = configFiles.fold(emptyMap<String, String>()) { acc, f -> acc + readComplete(f) }
            changes(readComplete(baseConfig), end) { ownsConfigKey(it) || it in record.ownedConfig }
        } else null
        val core = if (baseCore.isFile && coreFiles[0].isFile && coreStamp != record.coreStamp) {
            val end = coreFiles.fold(emptyMap<String, String>()) { acc, f -> acc + readComplete(f) }
            changes(readComplete(baseCore), end) { it in OWNED_CORE_OPTIONS || it in record.ownedCoreOptions }
        } else null
        return SessionChanges(config, core, if (config != null) configStamp else record.configStamp, if (core != null) coreStamp else record.coreStamp)
    }

    internal fun strings(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (k in json.keys()) (json.opt(k) as? String)?.let { out[k] = it }
        return out
    }

    internal fun stringSet(json: JSONArray?): Set<String> =
        if (json == null) emptySet() else (0 until json.length()).mapNotNull { json.opt(it) as? String }.toSet()

    /** The store's JSON: `{"<game key>": {"config": {...}, "core_options": {...}}}`. */
    fun toJson(entries: Map<String, UserLayer>): String = JSONObject().apply {
        entries.toSortedMap().forEach { (key, layer) ->
            put(key, JSONObject().put("config", JSONObject(layer.config as Map<*, *>)).put("core_options", JSONObject(layer.coreOptions as Map<*, *>)))
        }
    }.toString(2)

    /** The entries of the store's [text], empty layers dropped; [JSONException] when it is not an object. */
    fun fromJson(text: String): Map<String, UserLayer> {
        val json = JSONObject(text)
        val out = linkedMapOf<String, UserLayer>()
        for (key in json.keys()) {
            val o = json.optJSONObject(key) ?: continue
            val layer = UserLayer(strings(o.optJSONObject("config")), strings(o.optJSONObject("core_options")))
            if (!layer.isEmpty) out[key] = layer
        }
        return out
    }
}

/**
 * Every game's user layer (issue 1567), kept in [file] (`filesDir/retroarch-user-layer.json`) like [CheatStore]: each
 * change in memory at once, written by [background] atomically. An unreadable file starts empty (the layer only
 * holds settings the player can make again; Discard changes is what clears it on purpose).
 */
class UserLayerStore(
    private val file: File,
    private val log: (String) -> Unit = {},
    private val background: (Runnable) -> Unit = { it.run() },
) {
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<Map<String, UserLayer>> = _entries.asStateFlow()

    private fun load(): Map<String, UserLayer> {
        if (!file.exists()) return emptyMap()
        return try {
            RetroArchUserLayer.fromJson(file.readText())
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            log("user layer: unreadable ${file.name} (${e.message}), starting empty")
            emptyMap()
        }
    }

    /** A game's layer; empty when it has none. */
    fun get(key: String): UserLayer = _entries.value[key] ?: UserLayer()

    /** Whether the player changed anything for the game in RetroArch's menu. */
    fun hasChanges(key: String): Boolean = !get(key).isEmpty

    /** Puts a session's [config] and [coreOptions] changes in the game's layer; [record] has what the app wrote. */
    fun merge(key: String, config: Map<String, String>, coreOptions: Map<String, String>, record: UserLayerLaunch) = change { map ->
        val before = map[key] ?: UserLayer()
        val after = UserLayer(
            RetroArchUserLayer.merged(before.config, config, record.appConfig),
            RetroArchUserLayer.merged(before.coreOptions, coreOptions, record.appCoreOptions),
        )
        if (after.isEmpty) map - key else map + (key to after)
    }

    /** Throws the game's layer away: its next launch plays OpenEmux's settings. */
    fun discard(key: String) = change { it - key }

    /** Follows a renamed game. */
    fun renamed(old: String, new: String) = change { map -> map[old]?.let { (map - old) + (new to it) } ?: map }

    /** Drops the layers of removed games. */
    fun forget(keys: Collection<String>) = change { it - keys.toSet() }

    /**
     * Keeps what the session in [dir] changed in RetroArch's menu. The launch record stays until the next launch wipes
     * the folder, with the stamps of the files read, so capturing again (on the library's return, then before the next
     * launch) reads only files the engine wrote since: a Discard in between is not undone. Whether anything was read.
     */
    fun capture(dir: File): Boolean {
        val recordFile = File(dir, RetroArchUserLayer.LAUNCH_RECORD)
        if (!recordFile.isFile) return false
        val record = try {
            UserLayerLaunch.fromJson(recordFile.readText())
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            log("user layer: unreadable launch record (${e.message})")
            recordFile.delete()
            return false
        }
        val found = RetroArchUserLayer.sessionChanges(dir, record)
        if (found.config == null && found.coreOptions == null) return false
        merge(record.romKey, found.config.orEmpty(), found.coreOptions.orEmpty(), record)
        try {
            val tmp = File(recordFile.path + ".tmp")
            tmp.writeText(record.copy(configStamp = found.configStamp, coreStamp = found.coreStamp).toJson())
            if (!tmp.renameTo(recordFile)) throw IOException("cannot replace ${recordFile.name}")
        } catch (e: IOException) {
            log("user layer: launch record not updated (${e.message})")
        }
        return true
    }

    @Synchronized
    private fun change(edit: (Map<String, UserLayer>) -> Map<String, UserLayer>) {
        val before = _entries.value
        val after = edit(before)
        if (after == before) return
        _entries.update { after }
        background { write(after) }
    }

    private fun write(entries: Map<String, UserLayer>) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(RetroArchUserLayer.toJson(entries))
            if (!tmp.renameTo(file)) throw IOException("cannot replace ${file.name}")
        } catch (e: IOException) {
            log("user layer not saved: ${e.message}")
        }
    }
}
