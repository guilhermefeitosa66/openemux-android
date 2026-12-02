package com.openemux.mobile.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A game's progress as the library shows it: [awarded] of [total], [awardedHardcore] of those in hardcore. */
data class RaProgress(val gameId: Int, val total: Int, val awarded: Int, val awardedHardcore: Int) {
    /** Unlocked out of the set, in [0, 1]; 0 for an empty set. */
    val fraction: Float get() = if (total <= 0) 0f else (awarded.toFloat() / total).coerceIn(0f, 1f)
    val mastered: Boolean get() = total > 0 && awarded >= total
}

/** One game's list in the cache, with when it was fetched (epoch ms). */
data class RaCachedDetail(val fetchedAt: Long, val detail: RaGameDetail)

/**
 * What the library knows about RetroAchievements (issue 1041; the desktop's `achievements_cache.py`), in one JSON
 * file in app storage so the library works offline: the hash of each ROM (by path, valid while its size and mtime
 * stay), each console's hash list, the user's progress and the lists of the games opened.
 *
 * Thread-safe: every access holds the object's lock. [revision] moves on every change, for the UI to recompose.
 * [load] reads the file (off the main thread, before the first refresh); until then the cache is empty. A damaged
 * file is ignored and replaced on the next save; nothing in it is precious.
 */
class AchievementsCache(private val file: File) {
    private data class RomEntry(val size: Long, val mtime: Long, val console: Int, val hash: String?)
    private data class ConsoleIndex(val fetchedAt: Long, val hashes: Map<String, Int>, val totals: Map<Int, Int>)

    private val roms = HashMap<String, RomEntry>()
    private val index = HashMap<Int, ConsoleIndex>()
    private val games = HashMap<Int, RaGameProgress>()
    private var progressAt = 0L
    private val details = HashMap<Int, RaCachedDetail>()

    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun changed() {
        _revision.value = _revision.value + 1
    }

    // -- ROM hashes ----------------------------------------------------------------------------------------------

    /** The hash remembered for [path] while it has this [size] and [mtime]: `(known, hash)`; hash null = none. */
    @Synchronized
    fun hashFor(path: String, size: Long, mtime: Long): Pair<Boolean, String?> {
        val e = roms[path] ?: return false to null
        if (e.size != size || e.mtime != mtime) return false to null
        return true to e.hash
    }

    /** Quiet: a library being hashed would recompose once per file; the caller calls [markChanged] once at the end. */
    @Synchronized
    fun rememberHash(path: String, console: Int, size: Long, mtime: Long, hash: String?) {
        roms[path] = RomEntry(size, mtime, console, hash)
    }

    /** Tells the UI that what [rememberHash] stored is there. */
    @Synchronized
    fun markChanged() = changed()

    /** Forgets the files that are no longer in the library (renames, deletions); true when any went. */
    @Synchronized
    fun keepOnly(paths: Set<String>): Boolean {
        val gone = roms.keys.retainAll(paths)
        if (gone) changed()
        return gone
    }

    // -- console lists -------------------------------------------------------------------------------------------

    /** How old [console]'s list is, in ms at [now]; null when there is none. */
    @Synchronized
    fun indexAge(console: Int, now: Long): Long? = index[console]?.let { now - it.fetchedAt }

    @Synchronized
    fun setIndex(console: Int, list: RaGameList, now: Long) {
        index[console] = ConsoleIndex(now, list.hashes, list.totals)
        changed()
    }

    /** The RetroAchievements game of the ROM at [path], or null when it has no set (or is not identified yet). */
    @Synchronized
    fun gameIdFor(path: String): Int? {
        val e = roms[path] ?: return null
        val hash = e.hash ?: return null
        return index[e.console]?.hashes?.get(hash)
    }

    // -- the user's progress -------------------------------------------------------------------------------------

    @Synchronized
    fun progressAge(now: Long): Long? = if (progressAt == 0L) null else now - progressAt

    @Synchronized
    fun setProgress(progress: Map<Int, RaGameProgress>, now: Long) {
        games.clear()
        games.putAll(progress)
        progressAt = now
        changed()
    }

    /** The progress of the ROM at [path]'s game, or null when it has no set. */
    @Synchronized
    fun progressFor(path: String): RaProgress? {
        val id = gameIdFor(path) ?: return null
        val console = roms[path]!!.console
        val catalog = index[console]?.totals?.get(id) ?: 0
        val detail = details[id]
        val row = games[id]
        // The newer answer wins: a refresh of the whole library after the page was last opened knows more than
        // the page's copy, and the page's copy is newer than a refresh before it.
        if (detail != null && (row == null || detail.fetchedAt >= progressAt)) {
            val d = detail.detail
            return RaProgress(id, d.total, d.awarded, d.awardedHardcore)
        }
        if (row != null) return RaProgress(id, row.total.takeIf { it > 0 } ?: catalog, row.awarded, row.awardedHardcore)
        if (catalog <= 0) return null
        return RaProgress(id, catalog, 0, 0)
    }

    // -- one game's list -----------------------------------------------------------------------------------------

    @Synchronized
    fun details(gameId: Int): RaCachedDetail? = details[gameId]

    @Synchronized
    fun setDetails(gameId: Int, detail: RaGameDetail, now: Long) {
        details[gameId] = RaCachedDetail(now, detail)
        changed()
    }

    /** Forgets the account's data (sign-out); the public console lists and the hashes stay. True when it had any. */
    @Synchronized
    fun clearProgress(): Boolean {
        if (games.isEmpty() && details.isEmpty() && progressAt == 0L) return false
        games.clear()
        details.clear()
        progressAt = 0L
        changed()
        return true
    }

    // -- persistence ---------------------------------------------------------------------------------------------

    private val writing = Any()

    /**
     * Writes the cache. The maps are copied under the lock and written outside it, so the tiles reading the cache
     * while the library draws never wait for the file; two saves write one after the other.
     */
    fun save() {
        val (roms, index, games, progressAt, details) = synchronized(this) {
            Snapshot(HashMap(roms), HashMap(index), HashMap(games), progressAt, HashMap(details))
        }
        synchronized(writing) { write(roms, index, games, progressAt, details) }
    }

    private data class Snapshot(
        val roms: Map<String, RomEntry>,
        val index: Map<Int, ConsoleIndex>,
        val games: Map<Int, RaGameProgress>,
        val progressAt: Long,
        val details: Map<Int, RaCachedDetail>,
    )

    private fun write(
        roms: Map<String, RomEntry>,
        index: Map<Int, ConsoleIndex>,
        games: Map<Int, RaGameProgress>,
        progressAt: Long,
        details: Map<Int, RaCachedDetail>,
    ) {
        val json = JSONObject()
        json.put("v", 1)
        json.put("roms", JSONObject().apply {
            roms.forEach { (path, e) ->
                put(path, JSONObject().put("size", e.size).put("mtime", e.mtime).put("console", e.console).put("hash", e.hash ?: ""))
            }
        })
        json.put("index", JSONObject().apply {
            index.forEach { (console, i) ->
                put(console.toString(), JSONObject()
                    .put("fetchedAt", i.fetchedAt)
                    .put("hashes", JSONObject().apply { i.hashes.forEach { (h, id) -> put(h, id) } })
                    .put("totals", JSONObject().apply { i.totals.forEach { (id, n) -> put(id.toString(), n) } }))
            }
        })
        json.put("games", JSONObject().apply {
            games.forEach { (id, g) ->
                put(id.toString(), JSONObject().put("title", g.title).put("total", g.total)
                    .put("awarded", g.awarded).put("awardedHardcore", g.awardedHardcore))
            }
        })
        json.put("progressAt", progressAt)
        json.put("details", JSONObject().apply {
            details.forEach { (id, c) -> put(id.toString(), detailJson(c)) }
        })
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (_: IOException) {
            // A full disk loses the cache, not the library: the next refresh writes it again.
        }
    }

    /** Reads the file: parsed outside the lock, then put in place under it. */
    fun load() {
        val roms = HashMap<String, RomEntry>()
        val index = HashMap<Int, ConsoleIndex>()
        val games = HashMap<Int, RaGameProgress>()
        val details = HashMap<Int, RaCachedDetail>()
        val text = try {
            if (!file.isFile) return
            file.readText()
        } catch (_: IOException) {
            return
        }
        val json = try { JSONObject(text) } catch (_: JSONException) { return }
        json.optJSONObject("roms")?.let { o ->
            o.keys().forEach { path ->
                val e = o.optJSONObject(path) ?: return@forEach
                roms[path] = RomEntry(e.optLong("size"), e.optLong("mtime"), e.intOf("console"), e.stringOf("hash").ifEmpty { null })
            }
        }
        json.optJSONObject("index")?.let { o ->
            o.keys().forEach { key ->
                val console = key.toIntOrNull() ?: return@forEach
                val e = o.optJSONObject(key) ?: return@forEach
                val hashes = HashMap<String, Int>()
                e.optJSONObject("hashes")?.let { h -> h.keys().forEach { k -> hashes[k] = h.intOf(k) } }
                val totals = HashMap<Int, Int>()
                e.optJSONObject("totals")?.let { t -> t.keys().forEach { k -> k.toIntOrNull()?.let { totals[it] = t.intOf(k) } } }
                index[console] = ConsoleIndex(e.optLong("fetchedAt"), hashes, totals)
            }
        }
        json.optJSONObject("games")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                val g = o.optJSONObject(key) ?: return@forEach
                games[id] = RaGameProgress(g.stringOf("title"), g.intOf("total"), g.intOf("awarded"), g.intOf("awardedHardcore"))
            }
        }
        val progressAt = json.optLong("progressAt")
        json.optJSONObject("details")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                o.optJSONObject(key)?.let { details[id] = parseDetail(it) }
            }
        }
        synchronized(this) {
            this.roms.putAll(roms)
            this.index.putAll(index)
            this.games.putAll(games)
            this.progressAt = progressAt
            this.details.putAll(details)
            changed()
        }
    }

    private fun detailJson(c: RaCachedDetail): JSONObject {
        val d = c.detail
        return JSONObject()
            .put("fetchedAt", c.fetchedAt)
            .put("title", d.title).put("total", d.total).put("awarded", d.awarded).put("awardedHardcore", d.awardedHardcore)
            .put("achievements", JSONArray().apply {
                d.achievements.forEach { a ->
                    put(JSONObject().put("id", a.id).put("title", a.title).put("description", a.description)
                        .put("points", a.points).put("badge", a.badge).put("order", a.order)
                        .put("earned", a.earned).put("earnedHardcore", a.earnedHardcore))
                }
            })
    }

    private fun parseDetail(o: JSONObject): RaCachedDetail {
        val list = o.optJSONArray("achievements") ?: JSONArray()
        val achievements = (0 until list.length()).mapNotNull { i ->
            val a = list.optJSONObject(i) ?: return@mapNotNull null
            RaAchievement(a.intOf("id"), a.stringOf("title"), a.stringOf("description"), a.intOf("points"),
                a.stringOf("badge"), a.intOf("order"), a.stringOf("earned"), a.stringOf("earnedHardcore"))
        }
        return RaCachedDetail(
            o.optLong("fetchedAt"),
            RaGameDetail(o.stringOf("title"), o.intOf("total"), o.intOf("awarded"), o.intOf("awardedHardcore"), achievements),
        )
    }
}
