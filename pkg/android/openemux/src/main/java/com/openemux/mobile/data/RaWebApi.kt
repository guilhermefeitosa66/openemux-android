package com.openemux.mobile.data

import android.util.Log
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder

/** A Web API call failed. Never carries the key or the URL: [status] is the HTTP code, -1 for no answer. */
class RaWebError(message: String, val status: Int = 0) : Exception(message)

/** A console's games with achievements: `md5 → game id`, `game id → achievement count` and `game id → title`. */
data class RaGameList(val hashes: Map<String, Int>, val totals: Map<Int, Int>, val titles: Map<Int, String> = emptyMap())

/** One version of a game RetroAchievements supports (issue 1178): its file name and, when it needs one, a patch. */
data class RaGameVersion(val md5: String, val name: String, val labels: List<String>, val patchUrl: String?)

/**
 * RetroAchievements' median times for a game (issue 1178), in seconds; null where it has none. [beat] is the
 * softcore median, the hardcore one when only that exists.
 */
data class RaGameTimes(val beat: Long?, val complete: Long?, val master: Long?) {
    val isEmpty: Boolean get() = beat == null && complete == null && master == null
}

/**
 * The user's standing in one game, from the completion list. [award] is its `HighestAwardKind` ("beaten-softcore",
 * "beaten-hardcore", "completed", "mastered"), null for none (issue 1177).
 */
data class RaGameProgress(val title: String, val total: Int, val awarded: Int, val awardedHardcore: Int, val award: String? = null)

/** One achievement of a game, with the user's unlock dates ("" when locked). */
data class RaAchievement(
    val id: Int,
    val title: String,
    val description: String,
    val points: Int,
    val badge: String,
    val order: Int,
    val earned: String,
    val earnedHardcore: String,
) {
    val unlocked: Boolean get() = earned.isNotEmpty() || earnedHardcore.isNotEmpty()
    val hardcore: Boolean get() = earnedHardcore.isNotEmpty()

    /** When it was unlocked, the hardcore date first, for the "most recent" order. */
    val unlockedAt: String get() = earnedHardcore.ifEmpty { earned }
}

/**
 * A game's summary from `API_GetGame` (issue 1280): developer, publisher, genre, its release date and how precise that
 * date is ("day", "month" or "year"); "" where RetroAchievements has none.
 */
data class RaGameFacts(
    val developer: String = "",
    val publisher: String = "",
    val genre: String = "",
    val released: String = "",
    val granularity: String = "",
)

/** One game's full list, as the game page and See all show it. */
data class RaGameDetail(
    val title: String,
    val total: Int,
    val awarded: Int,
    val awardedHardcore: Int,
    val achievements: List<RaAchievement>,
)

/**
 * The RetroAchievements Web API, for the library's progress (issue 1041; the desktop's `retroachievements_web.py`).
 *
 * RetroAchievements documents the Web API (`/API/API_*.php`) for apps and front-ends, and sends emulators to
 * rcheevos: the library reads the user's progress here, while unlocking stays RetroArch's. It authenticates with
 * the user's **Web API key** (`y`), from the Keys section of their RetroAchievements settings.
 *
 * The key goes in the query string, which is why nothing here logs a URL: an error says which call failed and how,
 * never the request. The docs ask clients to cache and not to burst: every call is spaced [MIN_INTERVAL_MS] from the
 * previous one, and one client is used by one refresh at a time.
 */
class RaWebApi(
    username: String,
    apiKey: String,
    private val http: HttpGet,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val username = username.trim()
    private val apiKey = apiKey.trim()
    private var last: Long? = null

    private suspend fun pace() {
        last?.let { previous ->
            val wait = MIN_INTERVAL_MS - (clock() - previous)
            if (wait > 0) pause(wait)
        }
        last = clock()
    }

    /** The raw JSON text of `API_<endpoint>.php`. */
    private suspend fun call(endpoint: String, params: List<Pair<String, Any>>): String {
        if (apiKey.isEmpty()) throw RaWebError("No Web API key")
        val query = (params + ("y" to apiKey)).joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v.toString(), "UTF-8") }
        pace()
        val reply = http.get("${API_BASE}API_$endpoint.php?$query")
        if (reply.code == -1) {
            Log.w(TAG, "retroachievements web: $endpoint failed")
            throw RaWebError("No connection", -1)
        }
        if (reply.code != 200) {
            Log.w(TAG, "retroachievements web: $endpoint answered HTTP ${reply.code}")
            throw RaWebError("HTTP ${reply.code}", reply.code)
        }
        return reply.text ?: throw RaWebError("Empty answer")
    }

    /** A console's games with achievements. */
    suspend fun gameList(consoleId: Int): RaGameList {
        val payload = try {
            JSONArray(call("GetGameList", listOf("i" to consoleId, "h" to 1, "f" to 1)))
        } catch (_: JSONException) {
            throw RaWebError("Unexpected answer")
        }
        val hashes = HashMap<String, Int>()
        val totals = HashMap<Int, Int>()
        val titles = HashMap<Int, String>()
        for (i in 0 until payload.length()) {
            val game = payload.optJSONObject(i) ?: continue
            val id = game.intOf("ID")
            if (id <= 0) continue
            totals[id] = game.intOf("NumAchievements")
            game.stringOf("Title").takeIf { it.isNotBlank() }?.let { titles[id] = it }
            val list = game.optJSONArray("Hashes") ?: continue
            for (j in 0 until list.length()) {
                val hash = list.opt(j) as? String ?: continue
                if (hash.isNotEmpty()) hashes[hash.lowercase()] = id
            }
        }
        return RaGameList(hashes, totals, titles)
    }

    /** The versions of a game RetroAchievements supports, in its order (issue 1178). */
    suspend fun gameHashes(gameId: Int): List<RaGameVersion> {
        val payload = try {
            JSONObject(call("GetGameHashes", listOf("i" to gameId)))
        } catch (_: JSONException) {
            throw RaWebError("Unexpected answer")
        }
        val results = payload.optJSONArray("Results") ?: JSONArray()
        return (0 until results.length()).mapNotNull { i ->
            val row = results.optJSONObject(i) ?: return@mapNotNull null
            val name = row.stringOf("Name").trim()
            if (name.isEmpty()) return@mapNotNull null
            val labels = row.optJSONArray("Labels")?.let { l -> (0 until l.length()).mapNotNull { l.opt(it) as? String } } ?: emptyList()
            RaGameVersion(row.stringOf("MD5").lowercase(), name, labels, safePatchUrl(row.stringOf("PatchUrl")))
        }
    }

    /** RetroAchievements' median times to beat, complete and master a game (issue 1178). */
    suspend fun gameTimes(gameId: Int): RaGameTimes {
        val payload = try {
            JSONObject(call("GetGameProgression", listOf("i" to gameId)))
        } catch (_: JSONException) {
            throw RaWebError("Unexpected answer")
        }
        return RaGameTimes(
            beat = payload.secondsOf("MedianTimeToBeat") ?: payload.secondsOf("MedianTimeToBeatHardcore"),
            complete = payload.secondsOf("MedianTimeToComplete"),
            master = payload.secondsOf("MedianTimeToMaster"),
        )
    }

    /** `game id → progress` of every game the user has played. */
    suspend fun completionProgress(): Map<Int, RaGameProgress> {
        val games = HashMap<Int, RaGameProgress>()
        var offset = 0
        repeat(MAX_PAGES) {
            val payload = try {
                JSONObject(call("GetUserCompletionProgress", listOf("u" to username, "c" to PAGE_SIZE, "o" to offset)))
            } catch (_: JSONException) {
                throw RaWebError("Unexpected answer")
            }
            val results = payload.optJSONArray("Results") ?: JSONArray()
            for (i in 0 until results.length()) {
                val row = results.optJSONObject(i) ?: continue
                val id = row.intOf("GameID")
                if (id <= 0) continue
                games[id] = RaGameProgress(
                    row.optString("Title"),
                    row.intOf("MaxPossible"),
                    row.intOf("NumAwarded"),
                    row.intOf("NumAwardedHardcore"),
                    row.stringOf("HighestAwardKind").ifEmpty { null },
                )
            }
            offset += results.length()
            if (results.length() == 0 || offset >= payload.intOf("Total")) return games
        }
        return games
    }

    /** A game's developer, publisher, genre and release date (issue 1280, the desktop's `game_facts`). */
    suspend fun gameFacts(gameId: Int): RaGameFacts {
        val payload = try {
            JSONObject(call("GetGame", listOf("i" to gameId)))
        } catch (_: JSONException) {
            throw RaWebError("Unexpected answer")
        }
        return RaGameFacts(
            payload.stringOf("Developer").trim(), payload.stringOf("Publisher").trim(), payload.stringOf("Genre").trim(),
            payload.stringOf("Released").trim(), payload.stringOf("ReleasedAtGranularity").trim(),
        )
    }

    /** One game's achievements and the user's unlocks in it. */
    suspend fun gameProgress(gameId: Int): RaGameDetail {
        val payload = try {
            JSONObject(call("GetGameInfoAndUserProgress", listOf("g" to gameId, "u" to username)))
        } catch (_: JSONException) {
            throw RaWebError("Unexpected answer")
        }
        val rows = mutableListOf<JSONObject>()
        when (val raw = payload.opt("Achievements")) {
            is JSONObject -> raw.keys().forEach { k -> raw.optJSONObject(k)?.let(rows::add) }
            is JSONArray -> for (i in 0 until raw.length()) raw.optJSONObject(i)?.let(rows::add)
        }
        val achievements = rows.map { item ->
            RaAchievement(
                id = item.intOf("ID"),
                title = item.stringOf("Title"),
                description = item.stringOf("Description"),
                points = item.intOf("Points"),
                badge = item.stringOf("BadgeName"),
                order = item.intOf("DisplayOrder"),
                earned = item.stringOf("DateEarned"),
                earnedHardcore = item.stringOf("DateEarnedHardcore"),
            )
        }.sortedWith(compareBy({ it.order }, { it.id }))
        return RaGameDetail(
            title = payload.stringOf("Title"),
            total = payload.intOf("NumAchievements").takeIf { it > 0 } ?: achievements.size,
            awarded = payload.intOf("NumAwardedToUser"),
            awardedHardcore = payload.intOf("NumAwardedToUserHardcore"),
            achievements = achievements,
        )
    }

    companion object {
        const val API_BASE = "https://retroachievements.org/API/"
        const val BADGE_BASE = "https://media.retroachievements.org/Badge/"
        const val MIN_INTERVAL_MS = 500L

        /** The most rows `API_GetUserCompletionProgress` returns per request. */
        const val PAGE_SIZE = 500

        /** A ceiling on pages, so a misbehaving answer cannot loop forever. */
        const val MAX_PAGES = 40

        /** Where the user finds the Web API key ("Keys" section). */
        const val KEYS_PAGE = "https://retroachievements.org/controlpanel.php"

        private const val TAG = "OpenEmux"

        private val SAFE_BADGE = Regex("[A-Za-z0-9_-]+")

        /** A patch link as RetroAchievements gives it, kept only when it is a plain https URL; null otherwise. */
        fun safePatchUrl(raw: String): String? {
            val url = raw.trim()
            if (!url.startsWith("https://", ignoreCase = true) || url.length <= "https://".length) return null
            return url.takeIf { u -> u.none { it.isWhitespace() || it.code < 0x20 } }
        }

        /**
         * The image of a badge, its dimmed `_lock` form when [locked]; null for a name that is not a plain token,
         * which is refused rather than put in a URL. Badges are RetroAchievements' own images, loaded and cached by
         * the image loader, never shipped.
         */
        fun badgeUrl(badge: String, locked: Boolean = false): String? =
            if (SAFE_BADGE.matches(badge)) "$BADGE_BASE$badge${if (locked) "_lock" else ""}.png" else null
    }
}

/** An integer field that may come as a number or a numeric string; 0 otherwise. */
internal fun JSONObject.intOf(key: String): Int = when (val v = opt(key)) {
    is Number -> v.toInt()
    is String -> v.trim().toIntOrNull() ?: 0
    else -> 0
}

/** A text field; "" for null, missing or not text. */
internal fun JSONObject.stringOf(key: String): String = when (val v = opt(key)) {
    is String -> v
    is Number -> v.toString()
    else -> ""
}

/** A duration in seconds, as a number or a numeric string; null for null, missing, zero or negative. */
internal fun JSONObject.secondsOf(key: String): Long? = when (val v = opt(key)) {
    is Number -> v.toLong()
    is String -> v.trim().toDoubleOrNull()?.toLong()
    else -> null
}?.takeIf { it > 0 }
