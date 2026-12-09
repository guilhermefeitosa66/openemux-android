package com.openemux.mobile.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Brings the library's RetroAchievements data up to date (issue 1041; the desktop's `achievements_sync.py`).
 *
 * [runRefresh] hashes what is new, fetches the game list of each console the library holds when its copy is old,
 * then the user's progress; [refreshGame] fetches one game's list. A failure keeps what the cache had: offline, the
 * library goes on showing the last answer. Cancelling the coroutine stops a run between two steps.
 */
object AchievementsSync {
    /** How long a console's list is trusted: it changes when a set is published, rarely next to app starts. */
    const val INDEX_TTL_MS = 7L * 24 * 3600 * 1000

    /** How long the user's progress is trusted on start; the end of a session and a manual refresh do not wait. */
    const val PROGRESS_TTL_MS = 15L * 60 * 1000

    /** How long a game's list is trusted when its page opens. */
    const val DETAIL_TTL_MS = 15L * 60 * 1000

    /** How long a game's supported versions and median times are trusted (issue 1178): they change rarely. */
    const val EXTRA_TTL_MS = 7L * 24 * 3600 * 1000

    /** True when the library may show achievements: signed in, with a key. */
    fun libraryEnabled(state: AchievementsState): Boolean = state.libraryEnabled

    /**
     * Hashes every ROM of a console RetroAchievements knows; returns the RetroAchievements console ids present.
     * Unchanged files are not read again; files gone from the library are forgotten.
     */
    suspend fun hashRoms(cache: AchievementsCache, roms: List<Rom>): Set<Int> {
        val consoles = HashSet<Int>()
        var hashed = false
        for (rom in roms) {
            coroutineContext.ensureActive()
            val consoleId = CheevosHash.RA_CONSOLE_IDS[rom.console.id] ?: continue
            if (!CheevosHash.isSupported(rom.console.id)) continue
            // A patch file is not the game: the engine hashes the patched game in play (issue 1175).
            if (rom.isPatch) continue
            val file = rom.file
            if (!file.isFile) continue
            consoles += consoleId
            val size = file.length()
            val mtime = file.lastModified()
            val (known, _) = cache.hashFor(file.path, size, mtime)
            if (!known) {
                cache.rememberHash(file.path, consoleId, size, mtime, CheevosHash.gameHash(file, rom.console.id, rom.console.extensions))
                hashed = true
            }
        }
        if (hashed) cache.markChanged()
        if (cache.keepOnly(roms.mapTo(HashSet()) { it.file.path }) || hashed) cache.save()
        return consoles
    }

    /**
     * Brings the cache up to date for [roms]; null when it went through, the error otherwise. [force] asks for the
     * user's progress even when the copy is recent. [current] is asked after every answer: false (the account
     * changed while it was on its way) drops it rather than writing another account's unlocks.
     */
    suspend fun runRefresh(
        cache: AchievementsCache,
        client: RaWebApi,
        roms: List<Rom>,
        force: Boolean = false,
        now: () -> Long = System::currentTimeMillis,
        current: () -> Boolean = { true },
    ): RaWebError? {
        val consoles = hashRoms(cache, roms)
        try {
            for (console in consoles.sorted()) {
                val age = cache.indexAge(console, now())
                if (age != null && age in 0 until INDEX_TTL_MS) continue
                val list = client.gameList(console)
                if (!current()) return null
                cache.setIndex(console, list, now())
            }
            val age = cache.progressAge(now())
            if (force || age == null || age !in 0 until PROGRESS_TTL_MS) {
                val progress = client.completionProgress()
                if (!current()) return null
                cache.setProgress(progress, now())
            }
        } catch (e: RaWebError) {
            Log.i(TAG, "achievements refresh stopped: ${e.message}")
            return e
        } finally {
            cache.save()
        }
        return null
    }

    /** Fetches one game's list into the cache; null when it went through, the error otherwise. */
    suspend fun refreshGame(
        cache: AchievementsCache,
        client: RaWebApi,
        gameId: Int,
        now: () -> Long = System::currentTimeMillis,
        current: () -> Boolean = { true },
    ): RaWebError? {
        val detail = try {
            client.gameProgress(gameId)
        } catch (e: RaWebError) {
            Log.i(TAG, "achievements of a game not refreshed: ${e.message}")
            return e
        }
        if (!current()) return null
        cache.setDetails(gameId, detail, now())
        cache.save()
        return null
    }

    /** Fetches the versions RetroAchievements supports for a game into the cache (issue 1178); null when it went through. */
    suspend fun refreshVersions(
        cache: AchievementsCache,
        client: RaWebApi,
        gameId: Int,
        now: () -> Long = System::currentTimeMillis,
        current: () -> Boolean = { true },
    ): RaWebError? {
        val list = try {
            client.gameHashes(gameId)
        } catch (e: RaWebError) {
            Log.i(TAG, "supported versions of a game not refreshed: ${e.message}")
            return e
        }
        if (!current()) return null
        cache.setVersions(gameId, list, now())
        cache.save()
        return null
    }

    /** Fetches a game's median times into the cache (issue 1178); null when it went through. */
    suspend fun refreshTimes(
        cache: AchievementsCache,
        client: RaWebApi,
        gameId: Int,
        now: () -> Long = System::currentTimeMillis,
        current: () -> Boolean = { true },
    ): RaWebError? {
        val times = try {
            client.gameTimes(gameId)
        } catch (e: RaWebError) {
            Log.i(TAG, "times of a game not refreshed: ${e.message}")
            return e
        }
        if (!current()) return null
        cache.setTimes(gameId, times, now())
        cache.save()
        return null
    }

    /** `(earned, total)` points of a game's list. */
    fun points(detail: RaGameDetail): Pair<Int, Int> {
        var earned = 0
        var total = 0
        for (a in detail.achievements) {
            total += a.points
            if (a.unlocked) earned += a.points
        }
        return earned to total
    }

    /** The badges the game page shows in its row: unlocked ones, most recent first, then locked ones in order. */
    fun badgeRow(detail: RaGameDetail, max: Int): List<RaAchievement> {
        val unlocked = detail.achievements.filter { it.unlocked }.sortedByDescending { it.unlockedAt }
        val locked = detail.achievements.filter { !it.unlocked }
        return (unlocked + locked).take(max)
    }

    private const val TAG = "OpenEmux"
}

/**
 * The app's single owner of the cache and the network for the library's achievements: one run at a time, one paced
 * client per account. [state] is the account as it is now; [http] the app's GET. [onRefreshed] runs after every
 * refresh that went through, with its ROMs: the library fills in play statuses from the awards there (issue 1177).
 */
class AchievementsLibrary(
    val cache: AchievementsCache,
    private val state: () -> AchievementsState,
    private val http: HttpGet,
    private val onRefreshed: (List<Rom>) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private var client: Pair<Pair<String, String>, RaWebApi>? = null

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _keyRefused = MutableStateFlow(false)

    /** True when the last answer refused the key (HTTP 401 or 403): Settings says so instead of "Key saved" alone. */
    val keyRefused: StateFlow<Boolean> = _keyRefused.asStateFlow()

    private fun noted(error: RaWebError?): RaWebError? {
        when {
            error == null -> _keyRefused.value = false
            error.status == 401 || error.status == 403 -> _keyRefused.value = true
        }
        return error
    }

    private fun account(s: AchievementsState) = s.username to s.webApiKey

    private fun clientFor(s: AchievementsState): RaWebApi {
        val key = account(s)
        client?.let { (k, c) -> if (k == key) return c }
        return RaWebApi(s.username, s.webApiKey, http).also { client = key to it }
    }

    /** The highest award the user holds for the ROM at [path]'s game, or null; null too when the feature is off. */
    fun award(path: String): String? = if (state().libraryEnabled) cache.awardFor(path) else null

    /** The progress of the ROM at [path], or null; null too when the feature is off. */
    fun progress(path: String): RaProgress? = if (state().libraryEnabled) cache.progressFor(path) else null

    /** Brings the library up to date; null when it went through or the feature is off, the error otherwise. */
    suspend fun refresh(roms: List<Rom>, force: Boolean = false): RaWebError? = withContext(Dispatchers.IO) {
        val s = state()
        if (!s.libraryEnabled) return@withContext null
        val error = mutex.withLock {
            _refreshing.value = true
            try {
                noted(AchievementsSync.runRefresh(cache, clientFor(s), roms, force, now) { account(state()) == account(s) && state().libraryEnabled })
            } finally {
                _refreshing.value = false
            }
        }
        // Only for the account it ran for: one that changed on the way leaves the cache holding the other's awards.
        if (error == null && account(state()) == account(s) && state().libraryEnabled) onRefreshed(roms)
        error
    }

    /**
     * Fetches the list of the game at [path] when it has a set and the copy is missing, older than
     * [AchievementsSync.DETAIL_TTL_MS] or [force]d. Null when it went through or there was nothing to do.
     */
    suspend fun refreshGame(path: String, force: Boolean = false): RaWebError? = withContext(Dispatchers.IO) {
        val s = state()
        if (!s.libraryEnabled) return@withContext null
        val id = cache.gameIdFor(path) ?: return@withContext null
        val cached = cache.details(id)
        if (!force && cached != null && now() - cached.fetchedAt in 0 until AchievementsSync.DETAIL_TTL_MS) return@withContext null
        mutex.withLock {
            noted(AchievementsSync.refreshGame(cache, clientFor(s), id, now) { account(state()) == account(s) && state().libraryEnabled })
        }
    }

    /** The game the ROM at [path] looks like when its file is not one RetroAchievements supports; null when off. */
    fun unsupported(path: String, romTitle: String): RaUnsupported? =
        if (state().libraryEnabled) cache.unsupportedFor(path, romTitle) else null

    private fun fresh(fetchedAt: Long?, force: Boolean): Boolean =
        !force && fetchedAt != null && now() - fetchedAt in 0 until AchievementsSync.EXTRA_TTL_MS

    /**
     * Fetches the supported versions of [gameId] (issue 1178) when the copy is missing, older than
     * [AchievementsSync.EXTRA_TTL_MS] or [force]d. Null when it went through, there was nothing to do or the feature is off.
     */
    suspend fun refreshVersions(gameId: Int, force: Boolean = false): RaWebError? = withContext(Dispatchers.IO) {
        val s = state()
        if (!s.libraryEnabled || fresh(cache.versions(gameId)?.fetchedAt, force)) return@withContext null
        mutex.withLock {
            noted(AchievementsSync.refreshVersions(cache, clientFor(s), gameId, now) { account(state()) == account(s) && state().libraryEnabled })
        }
    }

    /** Fetches the median times of the game at [path] (issue 1178), on the same terms as [refreshVersions]. */
    suspend fun refreshTimes(path: String, force: Boolean = false): RaWebError? = withContext(Dispatchers.IO) {
        val s = state()
        if (!s.libraryEnabled) return@withContext null
        val id = cache.gameIdFor(path) ?: return@withContext null
        if (fresh(cache.times(id)?.fetchedAt, force)) return@withContext null
        mutex.withLock {
            noted(AchievementsSync.refreshTimes(cache, clientFor(s), id, now) { account(state()) == account(s) && state().libraryEnabled })
        }
    }

    /** Whether game info may be asked of RetroAchievements (issue 1280): signed in, with a key. */
    val signedIn: Boolean get() = state().libraryEnabled

    /** The game RetroAchievements matched the ROM at [path] to by its hash, or null. */
    fun gameIdFor(path: String): Int? = cache.gameIdFor(path)

    /**
     * The summary of [gameId] for the game info lookup (issue 1280): the cached copy inside
     * [AchievementsSync.EXTRA_TTL_MS], else fetched and kept; the older copy when the fetch fails. Null when there is
     * none to give: signed out, or the fetch failed with nothing cached.
     */
    suspend fun facts(gameId: Int): RaGameFacts? = withContext(Dispatchers.IO) {
        val cached = cache.facts(gameId)
        if (fresh(cached?.fetchedAt, force = false)) return@withContext cached!!.facts
        val s = state()
        if (!s.libraryEnabled) return@withContext cached?.facts
        // Not under [mutex]: a library refresh holds it for minutes, and one game's facts do not touch progress.
        val fetched = try {
            RaWebApi(s.username, s.webApiKey, http).gameFacts(gameId).also { noted(null) }
        } catch (e: RaWebError) {
            noted(e)
            Log.i("OpenEmux", "game info of a game not fetched: ${e.message}")
            null
        } ?: return@withContext cached?.facts
        cache.setFacts(gameId, fetched, now())
        cache.save()
        fetched
    }

    /**
     * The account went away: its progress goes with it. Waits for a run in flight, so its answer cannot land after
     * the clearing; writes the file only when there was something to forget.
     */
    suspend fun signedOut() = mutex.withLock {
        client = null
        _keyRefused.value = false
        if (cache.clearProgress()) cache.save()
    }
}
