package com.openemux.mobile.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * When each automatic online check last ran, and when it may run again (issue 1423); the twin of the desktop's
 * `check_schedule.py`. Every start used to ask GitHub and the buildbot the same questions again, so a phone opened
 * often (or many devices behind one address) was soon rate limited (HTTP 429).
 *
 * Each check records the time it last ran, success or failure, in [file]; a start asks again only after
 * [INTERVAL_MS]. A missing or unreadable record counts as "never checked", a record in the future (the clock was set
 * back) as due. A 429/503 carrying `Retry-After` holds the check until then, also for a request the player makes
 * ([ensureAllowed]). What a check found can be kept with it ([result]), so the days in between still show it.
 * The new-version check is the exception (issue 1585): the checks in [EVERY_START] are due at every start, still
 * recorded and still held by a `Retry-After`.
 */
class CheckSchedule(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {

    /** A request refused before it was made: the server asked to wait until [until] (epoch ms). */
    class RateLimitedException(val until: Long) : IOException("rate limited, retry after ${java.time.Instant.ofEpochMilli(until)}")

    private fun load(): JSONObject = synchronized(LOCK) {
        try {
            JSONObject(file.readText()).optJSONObject("checks") ?: JSONObject()
        } catch (_: IOException) {
            JSONObject()
        } catch (_: JSONException) {
            JSONObject()
        }
    }

    private fun entry(name: String): JSONObject = load().optJSONObject(name) ?: JSONObject()

    private fun JSONObject.time(key: String): Long? = if (has(key)) optLong(key, -1).takeIf { it > 0 } else null

    /** When [name] last ran (epoch ms), or null. */
    fun lastRun(name: String): Long? = entry(name).time("last_run")

    /** The time a server asked [name] to wait until, while still ahead; capped at [MAX_RETRY_AFTER_MS] from now. */
    fun blockedUntil(name: String): Long? {
        val until = entry(name).time("retry_until") ?: return null
        val now = clock()
        return if (until <= now) null else minOf(until, now + MAX_RETRY_AFTER_MS)
    }

    /** Whether the automatic check [name] should run now; the ones in [EVERY_START] skip the week. */
    fun due(name: String): Boolean {
        if (blockedUntil(name) != null) return false
        if (name in EVERY_START) return true
        val last = lastRun(name) ?: return true
        val now = clock()
        return last > now || now - last >= INTERVAL_MS
    }

    /** Throws [RateLimitedException] while a server's `Retry-After` holds [name]. */
    fun ensureAllowed(name: String) {
        blockedUntil(name)?.let { throw RateLimitedException(it) }
    }

    /** What the last run of [name] kept, or null. */
    fun result(name: String): String? = entry(name).let { if (it.has("result")) it.optString("result") else null }

    /**
     * Notes that [name] just ran; [error] is what made it fail, if anything. A failure counts as a run. [result]
     * replaces what the last run kept, unless [keepResult]. Never throws: a record that cannot be written only means
     * one more check next time.
     */
    fun record(name: String, error: Throwable? = null, result: String? = null, keepResult: Boolean = false) {
        // A refusal made before asking is no run: a player's check refused under a wait must not push the next
        // automatic one back.
        if (error is RateLimitedException) return
        val now = clock()
        val wait = retryAfterSeconds(error, now)
        update(name) { entry ->
            entry.put("last_run", now)
            entry.put("ok", error == null)
            when {
                wait != null && wait > 0 -> entry.put("retry_until", now + minOf(wait * 1000, MAX_RETRY_AFTER_MS))
                // A failure without a wait of its own keeps the one it was under.
                error == null -> entry.remove("retry_until")
            }
            if (!keepResult) {
                if (result == null) entry.remove("result") else entry.put("result", result)
            }
        }
        if (wait != null && wait > 0) Log.i(TAG, "online check $name: the server asked to wait ${wait}s")
    }

    /** Replaces what [name] keeps without counting a run (what an update left on offer). */
    fun keep(name: String, result: String?) = update(name) { entry ->
        if (result == null) entry.remove("result") else entry.put("result", result)
    }

    private fun update(name: String, change: (JSONObject) -> Unit) = synchronized(LOCK) {
        val checks = load()
        val entry = checks.optJSONObject(name) ?: JSONObject()
        change(entry)
        checks.put(name, entry)
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject().put("version", 1).put("checks", checks).toString())
            if (!tmp.renameTo(file)) throw IOException("rename failed")
        } catch (e: IOException) {
            Log.w(TAG, "online checks: record not written", e)
        }
    }

    companion object {
        private const val TAG = "OpenEmuxChecks"
        private val LOCK = Any()

        const val APP_UPDATE = "app_update"
        const val OPTIONAL_CORES = "optional_cores"
        const val CORE_INDEX = "core_index"

        /** The checks the week does not apply to: asked at every start, unless a `Retry-After` holds them (issue 1585). */
        val EVERY_START = setOf(APP_UPDATE)

        /** How long an automatic check waits after its last run: a week. */
        const val INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

        /** The longest `Retry-After` taken at its word. */
        const val MAX_RETRY_AFTER_MS = 30L * 24 * 60 * 60 * 1000

        /** The file beside the app's other private state. */
        fun forPaths(paths: Paths) = CheckSchedule(File(paths.internal, "online_checks.json"))
    }
}

/** The wait a 429/503 asked for, in seconds, following [error]'s causes; null when it asked for none. */
fun retryAfterSeconds(error: Throwable?, now: Long = System.currentTimeMillis()): Long? {
    var e = error
    val seen = HashSet<Throwable>()
    while (e != null && seen.add(e)) {
        if (e is HttpError && e.code in RETRY_AFTER_STATUSES) return parseRetryAfter(e.retryAfter, now)
        e = e.cause
    }
    return null
}

/** A `Retry-After` value, a number of seconds or an HTTP date, as seconds from [now]; null when it is neither. */
fun parseRetryAfter(value: String?, now: Long = System.currentTimeMillis()): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    text.toLongOrNull()?.let { return it.coerceAtLeast(0) }
    return try {
        val at = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        ((at - now) / 1000).coerceAtLeast(0)
    } catch (_: DateTimeParseException) {
        null
    }
}

// GitHub answers its secondary rate limit with a 403 that carries one.
private val RETRY_AFTER_STATUSES = setOf(403, 429, 503)

/**
 * Runs a start-up online check so it can never take the app down (issue 1423): whatever it throws, but a
 * cancellation, is logged and swallowed. Returns whether it finished.
 */
suspend fun runQuietly(what: String, log: (String, Throwable) -> Unit = { m, e -> Log.w("OpenEmuxChecks", m, e) }, block: suspend () -> Unit): Boolean =
    try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("$what failed", e)
        false
    }
