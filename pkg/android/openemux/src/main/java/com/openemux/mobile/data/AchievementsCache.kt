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

/** A game's supported versions in the cache (issue 1178), with when they were fetched (epoch ms). */
data class RaCachedVersions(val fetchedAt: Long, val versions: List<RaGameVersion>)

/** A game's summary in the cache (issue 1280), with when it was fetched (epoch ms). */
data class RaCachedFacts(val fetchedAt: Long, val facts: RaGameFacts)

/** A game's median times in the cache (issue 1178), with when they were fetched (epoch ms). */
data class RaCachedTimes(val fetchedAt: Long, val times: RaGameTimes)

/** A file RetroAchievements does not recognize, which looks like [gameId] ([title]), a game with a set (issue 1178). */
data class RaUnsupported(val gameId: Int, val title: String)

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
    private data class ConsoleIndex(
        val fetchedAt: Long,
        val hashes: Map<String, Int>,
        val totals: Map<Int, Int>,
        val titles: Map<Int, String> = emptyMap(),
    )

    private val roms = HashMap<String, RomEntry>()
    private val index = HashMap<Int, ConsoleIndex>()
    private val games = HashMap<Int, RaGameProgress>()
    private var progressAt = 0L
    private val details = HashMap<Int, RaCachedDetail>()
    private val versions = HashMap<Int, RaCachedVersions>()
    private val times = HashMap<Int, RaCachedTimes>()
    private val facts = HashMap<Int, RaCachedFacts>()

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
        index[console] = ConsoleIndex(now, list.hashes, list.totals, list.titles)
        changed()
    }

    /** The RetroAchievements game of the ROM at [path], or null when it has no set (or is not identified yet). */
    @Synchronized
    fun gameIdFor(path: String): Int? {
        val e = roms[path] ?: return null
        val hash = e.hash ?: return null
        return index[e.console]?.hashes?.get(hash)
    }

    /**
     * What the ROM at [path] looks like when RetroAchievements does not recognize its file but [romTitle] (or its
     * file name) names one game with a set on its console; null otherwise, and while the file or the console's
     * list is not known yet. [knownName], the file's verified dump name (issue 1279), is tried first.
     */
    @Synchronized
    fun unsupportedFor(path: String, romTitle: String, knownName: String? = null): RaUnsupported? {
        val e = roms[path] ?: return null
        val hash = e.hash ?: return null
        val list = index[e.console] ?: return null
        if (hash in list.hashes) return null
        val id = AchievementsMatch.match(romTitle, File(path).nameWithoutExtension, list.titles, list.totals, knownName) ?: return null
        return RaUnsupported(id, list.titles.getValue(id))
    }

    // -- a game's supported versions and times (public data, kept on sign-out) ------------------------------------

    @Synchronized
    fun versions(gameId: Int): RaCachedVersions? = versions[gameId]

    @Synchronized
    fun setVersions(gameId: Int, list: List<RaGameVersion>, now: Long) {
        versions[gameId] = RaCachedVersions(now, list)
        changed()
    }

    @Synchronized
    fun times(gameId: Int): RaCachedTimes? = times[gameId]

    @Synchronized
    fun setTimes(gameId: Int, value: RaGameTimes, now: Long) {
        times[gameId] = RaCachedTimes(now, value)
        changed()
    }

    @Synchronized
    fun facts(gameId: Int): RaCachedFacts? = facts[gameId]

    @Synchronized
    fun setFacts(gameId: Int, value: RaGameFacts, now: Long) {
        facts[gameId] = RaCachedFacts(now, value)
        changed()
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

    /** The highest RetroAchievements award the user holds for the ROM at [path]'s game (issue 1177), or null. */
    @Synchronized
    fun awardFor(path: String): String? = gameIdFor(path)?.let { games[it]?.award }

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

    /**
     * Forgets the account's data (sign-out); the public data stays: the console lists, the hashes, and the games'
     * versions and times. True when it had any.
     */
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
        val snapshot = synchronized(this) {
            Snapshot(HashMap(roms), HashMap(index), HashMap(games), progressAt, HashMap(details), HashMap(versions), HashMap(times), HashMap(facts))
        }
        synchronized(writing) { write(snapshot) }
    }

    private data class Snapshot(
        val roms: Map<String, RomEntry>,
        val index: Map<Int, ConsoleIndex>,
        val games: Map<Int, RaGameProgress>,
        val progressAt: Long,
        val details: Map<Int, RaCachedDetail>,
        val versions: Map<Int, RaCachedVersions>,
        val times: Map<Int, RaCachedTimes>,
        val facts: Map<Int, RaCachedFacts>,
    )

    private fun write(snapshot: Snapshot) {
        val (roms, index, games, progressAt, details) = snapshot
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
                    .put("totals", JSONObject().apply { i.totals.forEach { (id, n) -> put(id.toString(), n) } })
                    .put("titles", JSONObject().apply { i.titles.forEach { (id, t) -> put(id.toString(), t) } }))
            }
        })
        json.put("games", JSONObject().apply {
            games.forEach { (id, g) ->
                put(id.toString(), JSONObject().put("title", g.title).put("total", g.total)
                    .put("awarded", g.awarded).put("awardedHardcore", g.awardedHardcore).apply { g.award?.let { put("award", it) } })
            }
        })
        json.put("progressAt", progressAt)
        json.put("details", JSONObject().apply {
            details.forEach { (id, c) -> put(id.toString(), detailJson(c)) }
        })
        json.put("versions", JSONObject().apply {
            snapshot.versions.forEach { (id, c) ->
                put(id.toString(), JSONObject().put("fetchedAt", c.fetchedAt).put("list", JSONArray().apply {
                    c.versions.forEach { v ->
                        put(JSONObject().put("md5", v.md5).put("name", v.name).put("labels", JSONArray(v.labels)).put("patch", v.patchUrl ?: ""))
                    }
                }))
            }
        })
        json.put("times", JSONObject().apply {
            snapshot.times.forEach { (id, c) ->
                put(id.toString(), JSONObject().put("fetchedAt", c.fetchedAt)
                    .put("beat", c.times.beat ?: 0).put("complete", c.times.complete ?: 0).put("master", c.times.master ?: 0))
            }
        })
        json.put("facts", JSONObject().apply {
            snapshot.facts.forEach { (id, c) ->
                put(id.toString(), JSONObject().put("fetchedAt", c.fetchedAt).put("developer", c.facts.developer)
                    .put("publisher", c.facts.publisher).put("genre", c.facts.genre).put("released", c.facts.released)
                    .put("granularity", c.facts.granularity))
            }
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
        val versions = HashMap<Int, RaCachedVersions>()
        val times = HashMap<Int, RaCachedTimes>()
        val facts = HashMap<Int, RaCachedFacts>()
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
                val titles = HashMap<Int, String>()
                val named = e.optJSONObject("titles")
                named?.let { t -> t.keys().forEach { k -> k.toIntOrNull()?.let { titles[it] = t.stringOf(k) } } }
                // A list saved before titles were kept (issue 1178) is fetched again on the next refresh.
                index[console] = ConsoleIndex(if (named == null) 0L else e.optLong("fetchedAt"), hashes, totals, titles)
            }
        }
        json.optJSONObject("games")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                val g = o.optJSONObject(key) ?: return@forEach
                games[id] = RaGameProgress(g.stringOf("title"), g.intOf("total"), g.intOf("awarded"), g.intOf("awardedHardcore"), g.stringOf("award").ifEmpty { null })
            }
        }
        val progressAt = json.optLong("progressAt")
        json.optJSONObject("details")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                o.optJSONObject(key)?.let { details[id] = parseDetail(it) }
            }
        }
        json.optJSONObject("versions")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                val c = o.optJSONObject(key) ?: return@forEach
                val list = c.optJSONArray("list") ?: JSONArray()
                versions[id] = RaCachedVersions(c.optLong("fetchedAt"), (0 until list.length()).mapNotNull { i ->
                    val v = list.optJSONObject(i) ?: return@mapNotNull null
                    val labels = v.optJSONArray("labels")?.let { l -> (0 until l.length()).mapNotNull { l.opt(it) as? String } } ?: emptyList()
                    RaGameVersion(v.stringOf("md5"), v.stringOf("name"), labels, RaWebApi.safePatchUrl(v.stringOf("patch")))
                })
            }
        }
        json.optJSONObject("times")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                val c = o.optJSONObject(key) ?: return@forEach
                times[id] = RaCachedTimes(c.optLong("fetchedAt"), RaGameTimes(c.secondsOf("beat"), c.secondsOf("complete"), c.secondsOf("master")))
            }
        }
        json.optJSONObject("facts")?.let { o ->
            o.keys().forEach { key ->
                val id = key.toIntOrNull() ?: return@forEach
                val c = o.optJSONObject(key) ?: return@forEach
                facts[id] = RaCachedFacts(c.optLong("fetchedAt"), RaGameFacts(
                    c.stringOf("developer"), c.stringOf("publisher"), c.stringOf("genre"), c.stringOf("released"), c.stringOf("granularity"),
                ))
            }
        }
        synchronized(this) {
            this.roms.putAll(roms)
            this.index.putAll(index)
            this.games.putAll(games)
            this.progressAt = progressAt
            this.details.putAll(details)
            this.versions.putAll(versions)
            this.times.putAll(times)
            this.facts.putAll(facts)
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
