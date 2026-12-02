package com.openemux.mobile.data

import com.retroarch.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * A core chosen for a console or a game (a "target"), when it may have to be downloaded first (issue 1030): a
 * PokeDaisy core is installed before the choice is saved, so a failed download leaves the previous choice in place.
 * Only the latest pick of a target is ever applied: a download that ends after the player picked something else
 * changes nothing. Runs in [scope] (the main thread in the app), which outlives the sheet the pick came from.
 */
class CorePicks(
    private val scope: CoroutineScope,
    private val installed: (CoreDef) -> Boolean,
    private val install: suspend (CoreDef, onProgress: (Long, Long) -> Unit) -> Unit,
) {
    /** A download running for a target: [core]'s id, the bytes so far and the total (0 while unknown). */
    data class Progress(val core: String, val bytes: Long, val total: Long)

    sealed interface Result {
        data class Installed(val core: CoreDef) : Result
        data class Failed(val core: CoreDef, val error: Setup.SetupException) : Result
        /** Installed, but the target was given another core meanwhile: nothing applied. */
        data class Superseded(val core: CoreDef) : Result
    }

    private val _progress = MutableStateFlow<Map<String, Progress>>(emptyMap())

    /** The downloads running, by target. */
    val progress: StateFlow<Map<String, Progress>> = _progress.asStateFlow()

    /** The latest pick of each target; progress arrives from the download's thread, so this is read there too. */
    private val latest = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Picks [core] for [target]: [apply] saves the choice, at once when nothing has to be downloaded, else once
     * [core] is installed; [done] hears how a download ended. Returns the download's job, or null when none ran.
     */
    fun pick(target: String, core: CoreDef, apply: () -> Unit, done: (Result) -> Unit = {}): Job? {
        val generation = latest.merge(target, 1, Int::plus)!!
        if (core.source == CoreSource.BUILDBOT || installed(core)) {
            _progress.update { it - target }
            apply()
            return null
        }
        _progress.update { it + (target to Progress(core.id, 0, 0)) }
        return scope.launch {
            val current = { latest[target] == generation }
            try {
                install(core) { bytes, total -> if (current()) _progress.update { it + (target to Progress(core.id, bytes, total)) } }
                if (current()) {
                    apply()
                    done(Result.Installed(core))
                } else {
                    done(Result.Superseded(core))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A download the player has moved on from says nothing, failed or not.
                if (!current()) {
                    done(Result.Superseded(core))
                } else {
                    done(Result.Failed(core, e as? Setup.SetupException ?: downloadFailure(e as? IOException ?: IOException(e.message ?: e.javaClass.simpleName, e), core.name, R.string.data_setup_http_cores)))
                }
            } finally {
                if (current()) _progress.update { it - target }
            }
        }
    }

    /** A choice that downloads nothing (a game back to its console's core): applied now, ending any pending pick. */
    fun choose(target: String, apply: () -> Unit) {
        latest.merge(target, 1, Int::plus)
        _progress.update { it - target }
        apply()
    }

    companion object {
        fun console(console: Console) = "console:${console.id}"
        fun rom(key: String) = "rom:$key"
    }
}
