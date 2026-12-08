package com.openemux.mobile.data.carryover

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.openemux.mobile.data.Library
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface CarryOverState {
    data object Idle : CarryOverState
    data object Reading : CarryOverState
    /** The folder had no playlist, runtime log or game list. */
    data class NothingFound(val unreadable: Int) : CarryOverState
    data class Ready(val preview: Preview) : CarryOverState
    data object Applying : CarryOverState
    data class Done(val games: Int) : CarryOverState
    data class Undone(val games: Int) : CarryOverState
    /** The folder could not be listed ([reading]), or the changes could not be saved or taken back. */
    data class Failed(val reading: Boolean) : CarryOverState
}

/** The Android side of "Bring over what you had" (issue 1179): the folder picked, one job at a time, off the main thread. */
class CarryOverManager(private val resolver: ContentResolver, private val library: Library) {
    private val _state = MutableStateFlow<CarryOverState>(CarryOverState.Idle)
    val state: StateFlow<CarryOverState> = _state.asStateFlow()

    private val _lastImport = MutableStateFlow<UndoRecord?>(null)
    /** The import "Undo" takes back; null when there is none. */
    val lastImport: StateFlow<UndoRecord?> = _lastImport.asStateFlow()

    /** The app's, not the screen's: leaving the screen does not stop an import halfway. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)

    /** Bumped by every import and undo: a [refresh] read before one of them must not bring its old record back. */
    private val generation = AtomicInteger()

    private fun exclusive(reading: Boolean, block: suspend () -> Unit) {
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try { block() } catch (e: Exception) {
                Log.w(TAG, "bring over failed", e)
                _state.value = CarryOverState.Failed(reading)
            } finally { busy.set(false) }
        }
    }

    /** Reads the undo record again: the screen opens. */
    fun refresh() = scope.launch {
        val seen = generation.get()
        val record = CarryOverStore.lastImport(library)
        if (generation.get() == seen && !busy.get()) _lastImport.value = record
    }

    fun dismiss() {
        if (!busy.get()) _state.value = CarryOverState.Idle
    }

    fun read(tree: Uri) = exclusive(reading = true) {
        _state.value = CarryOverState.Reading
        val listing = TreeFiles.list(resolver, tree)
        val read = CarryOverFiles.read(listing.files, listing.truncated)
        _state.value = if (read.sources.isEmpty()) CarryOverState.NothingFound(read.unreadable)
        else CarryOverState.Ready(CarryOver.preview(read, library.roms.value, library::romMeta, library::playtimeSeconds))
    }

    fun apply() {
        val preview = (_state.value as? CarryOverState.Ready)?.preview ?: return
        exclusive(reading = false) {
            _state.value = CarryOverState.Applying
            generation.incrementAndGet()
            val record = CarryOverStore.apply(library, preview)
            // An import that found nothing left to change keeps the previous one's undo.
            if (record.games.isNotEmpty()) _lastImport.value = record
            _state.value = CarryOverState.Done(record.games.size)
        }
    }

    fun undo() = exclusive(reading = false) {
        generation.incrementAndGet()
        val games = CarryOverStore.undo(library)
        _lastImport.value = null
        _state.value = CarryOverState.Undone(games)
    }

    private companion object {
        const val TAG = "OpenEmuxCarryOver"
    }
}

/** The picked folder's files this feature reads, with their paths inside it, through the Storage Access Framework. */
internal object TreeFiles {
    /** Enough for a RetroArch folder with a log per core and game; the walk stops there either way. */
    private const val MAX_ENTRIES = 20_000

    /** The files found, and whether the walk stopped before the end. */
    class Listing(val files: List<SourceFile>, val truncated: Boolean)

    fun list(resolver: ContentResolver, tree: Uri): Listing {
        val out = mutableListOf<SourceFile>()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val pending = ArrayDeque(listOf(rootId to ""))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        var visited = 0
        while (pending.isNotEmpty() && visited < MAX_ENTRIES) {
            val (parent, prefix) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            // The picked folder itself not answering is a failure; a subfolder that does not is only skipped.
            val cursor = resolver.query(children, columns, null, null, null)
                ?: if (parent == rootId) throw IllegalStateException("the folder cannot be listed") else continue
            cursor.use { c ->
                while (c.moveToNext()) {
                    visited++
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    val path = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (CarryOverFiles.walksInto(name)) pending += id to path
                    } else if (CarryOverFiles.wanted(name)) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        out += SourceFile(path, if (c.isNull(3)) -1 else c.getLong(3)) { resolver.openInputStream(uri) }
                    }
                }
            }
        }
        return Listing(out, pending.isNotEmpty())
    }
}
