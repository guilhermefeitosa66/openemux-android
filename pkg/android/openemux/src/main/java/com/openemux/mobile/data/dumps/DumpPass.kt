package com.openemux.mobile.data.dumps

import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SyncProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.CancellationException

/**
 * The library's side of dump identification (issue 1279, the desktop's `ui/library_identity.py`): the background
 * pass after a scan that reads new and changed files and fills the empty Release fields of the verified games, one
 * game's answer for Game details, and following renames and deletions.
 *
 * Nothing here opens the list on the main thread: the pass loads it and matches every game on a worker, and the
 * screens read only the answers it left ([status]). Without a list every answer is "Not checked" and nothing shows.
 */
class DumpPass(
    val identifier: Identifier,
    /** A game's metadata fields. */
    private val infoOf: (key: String) -> Map<String, String>,
    /** Writes several games' metadata at once: key → a change of its fields. */
    private val writeInfo: (Map<String, (Map<String, String>) -> Map<String, String>>) -> Unit,
    private val log: (String) -> Unit = {},
) {
    private val _progress = MutableStateFlow(SyncProgress())
    val progress: StateFlow<SyncProgress> = _progress.asStateFlow()

    /** Moves whenever answers were matched: the screens that show one read it again. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    @Volatile private var cancelled = false

    /** The Cancel of the sync sheet: this run stops; the next scan goes on where it stopped. */
    fun cancel() {
        cancelled = true
    }

    /** Whether a dump list was loaded. False until the first pass loaded it; asking never opens the list. */
    fun available(): Boolean = !identifier.list.loadedVersion().isNullOrEmpty()

    /**
     * A game's answer from what a pass matched, [Identification.Status.PENDING] when nothing was yet, or null for a
     * game not identified here (arcade). Reads nothing.
     */
    fun status(rom: Rom): Identification? {
        if (!Identifier.appliesTo(rom.console.id)) return null
        return identifier.knownAnswer(rom.file, rom.console.id) ?: Identification(Identification.Status.PENDING)
    }

    /** The verified dump's name for [rom], from what was already matched, or null. Reads nothing. */
    fun verifiedName(rom: Rom): String? =
        status(rom)?.takeIf { it.status == Identification.Status.VERIFIED }?.name?.ifEmpty { null }

    /**
     * Reads one game now (Game details, when the pass has not reached it). While the pass runs it answers what is
     * known and reads nothing: two full reads of a disc at once would only slow both down; the pass gets there.
     */
    suspend fun check(rom: Rom): Identification? = withContext(Dispatchers.IO) {
        if (_progress.value.running) return@withContext status(rom)
        val before = status(rom)
        val context = currentCoroutineContext()
        val answer = try {
            identifier.identify(rom.file, rom.console.id, rom.console.extensions) { context.isActive }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("dump check failed: ${rom.file.name}: $e")
            Identification(Identification.Status.NOT_CHECKED)
        }
        identifier.cache.save()
        if (status(rom) != before) _revision.value++
        answer
    }

    /**
     * Reads the games no entry describes yet and matches every game. Loads the list first (extracting it on the
     * first start); without one nothing else happens and no progress shows. Cancelling the coroutine or [cancel]
     * stops it; what was read is kept.
     */
    suspend fun refresh(roms: List<Rom>) = withContext(Dispatchers.IO) {
        cancelled = false
        if (identifier.list.version().isEmpty()) return@withContext
        val games = roms.filter { Identifier.appliesTo(it.console.id) }
        if (games.isEmpty()) return@withContext
        val context = currentCoroutineContext()
        val active = { context.isActive && !cancelled }
        val fills = mutableMapOf<String, Map<String, String>>()
        var changed = false
        var unsaved = 0
        var done = 0
        // Only a pass that reads something shows: matching what was read before takes no time.
        val reading = games.any { identifier.needsReading(it.file, it.console.id) }
        if (reading) _progress.value = SyncProgress(running = true, total = games.size)
        log("dump pass start: games=${games.size} reading=$reading")
        try {
            for (rom in games) {
                if (!active()) break
                if (reading) _progress.value = _progress.value.copy(current = rom.title)
                val before = identifier.knownAnswer(rom.file, rom.console.id)
                try {
                    if (identifier.needsReading(rom.file, rom.console.id)) {
                        identifier.entry(rom.file, rom.console.id, rom.console.extensions, active = active)
                        if (++unsaved >= SAVE_EVERY) {
                            identifier.cache.save()
                            unsaved = 0
                        }
                    }
                    // Matched here, on the worker, for every game: the screens only read these answers.
                    val answer = identifier.identify(rom.file, rom.console.id, rom.console.extensions, read = false)
                    if (answer != before) changed = true
                    if (answer != null && !identifier.isFilled(rom.file)) {
                        val fields = answer.metadataFields()
                        if (fields.isNotEmpty()) fills[rom.key] = fields
                    }
                } catch (e: CancellationException) {
                    if (!context.isActive) throw e
                    break
                } catch (e: Exception) {
                    log("dump pass skipped ${rom.file.name}: $e")
                }
                done++
                if (reading) _progress.value = _progress.value.copy(done = done)
            }
        } finally {
            identifier.cache.save()
            val filled = fillMetadata(games.filter { it.key in fills }, fills)
            log("dump pass end: read=$done filled=$filled cancelled=${cancelled || !context.isActive}")
            // Only a pass that changed an answer makes the screens and the covers look again.
            if (changed || filled > 0) _revision.value++
            if (reading) _progress.value = SyncProgress(total = games.size, done = done, finishedAt = System.currentTimeMillis())
        }
        context.ensureActive()
    }

    /**
     * Puts region, languages and revision in the fields that are empty: never over a value the player typed, and
     * once per game, so a field the player empties afterwards stays empty. Returns how many games got a field.
     */
    internal fun fillMetadata(roms: List<Rom>, fills: Map<String, Map<String, String>>): Int {
        val changes = mutableMapOf<String, (Map<String, String>) -> Map<String, String>>()
        for (rom in roms) {
            val fields = fills[rom.key] ?: continue
            val current = infoOf(rom.key)
            if (fields.keys.any { current[it].isNullOrEmpty() }) changes[rom.key] = { info -> GameInfo.fillEmpty(info, fields) }
        }
        if (changes.isNotEmpty()) writeInfo(changes)
        roms.forEach { identifier.markFilled(it.file) }
        identifier.cache.save()
        return changes.size
    }

    companion object {
        /** How many files the pass reads between two saves of the cache. */
        const val SAVE_EVERY = 50
    }
}
