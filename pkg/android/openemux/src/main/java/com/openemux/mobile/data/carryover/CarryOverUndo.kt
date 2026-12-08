package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Library
import com.openemux.mobile.data.RomMeta
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What an import changed in one game, before and after, so "Undo" can put back only that (issue 1179). */
data class UndoGame(
    val key: String,
    /** Whether the import made the game a favorite. */
    val favorite: Boolean = false,
    /** Last played before and after the import; null when it did not change it. */
    val lastPlayed: Pair<Long, Long>? = null,
    /** Play time in seconds before and after; null when it did not change it. */
    val playSeconds: Pair<Long, Long>? = null,
    /** The fields the import filled, with the value it wrote; each was empty before. */
    val info: Map<String, String> = emptyMap(),
)

/** The last import, kept until it is undone or another import replaces it. */
data class UndoRecord(val at: Long, val games: List<UndoGame>) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at)
        put("games", JSONArray().apply {
            games.forEach { g ->
                put(JSONObject().apply {
                    put("key", g.key)
                    if (g.favorite) put("fav", true)
                    g.lastPlayed?.let { put("lastPlayed", JSONArray(listOf(it.first, it.second))) }
                    g.playSeconds?.let { put("playtime", JSONArray(listOf(it.first, it.second))) }
                    if (g.info.isNotEmpty()) put("info", JSONObject(g.info))
                })
            }
        })
    }

    companion object {
        /** The record in [json]; null when it is not one. Never throws. */
        fun fromJson(json: String): UndoRecord? = runCatching {
            val o = JSONObject(json)
            val games = o.getJSONArray("games")
            UndoRecord(o.getLong("at"), (0 until games.length()).map { i ->
                val g = games.getJSONObject(i)
                fun pair(name: String) = g.optJSONArray(name)?.let { it.getLong(0) to it.getLong(1) }
                val info = g.optJSONObject("info")
                UndoGame(
                    g.getString("key"), g.optBoolean("fav"), pair("lastPlayed"), pair("playtime"),
                    info?.keys()?.asSequence()?.associateWith { info.getString(it) }.orEmpty(),
                )
            })
        }.getOrNull()
    }
}

/** Writes an import into the library and takes it back out. */
object CarryOverStore {
    /** The last import's record; null when there is none to undo. */
    fun lastImport(library: Library): UndoRecord? =
        library.paths.carryOverUndo.takeIf { it.isFile }?.let { f -> runCatching { f.readText() }.getOrNull()?.let(UndoRecord::fromJson) }

    /**
     * Writes [preview]'s changes, every game in one metadata save, the play times beside, and keeps what they replaced
     * for [undo]. Returns the record; a game no longer in the library is skipped.
     */
    fun apply(library: Library, preview: Preview, now: Long = System.currentTimeMillis()): UndoRecord {
        val roms = library.roms.value.associateBy { it.key }
        // The preview may be a while old: each change is checked again against the game as it is now, so a game played,
        // favored or filled in meanwhile keeps what it has, and the undo records only what this write does.
        val changes = preview.changes.filter { it.key in roms }.map { c ->
            val meta = library.romMeta(c.key)
            val played = library.playtimeSeconds(roms.getValue(c.key))
            GameChange(
                c.key,
                favorite = c.favorite && !meta.favorite,
                lastPlayed = c.lastPlayed?.takeIf { it > meta.lastPlayed },
                playSeconds = c.playSeconds?.takeIf { it > played },
                info = c.info.filterKeys { meta.info[it].isNullOrEmpty() },
            )
        }.filterNot { it.isEmpty }
        // Nothing left to write: the last import keeps its undo.
        if (changes.isEmpty()) return UndoRecord(now, emptyList())
        val games = changes.map { c ->
            val meta = library.romMeta(c.key)
            UndoGame(
                c.key,
                favorite = c.favorite,
                lastPlayed = c.lastPlayed?.let { meta.lastPlayed to it },
                playSeconds = c.playSeconds?.let { library.playtimeSeconds(roms.getValue(c.key)) to it },
                info = c.info,
            )
        }
        val record = UndoRecord(now, games)
        // Kept first: an import cut short halfway can still be taken back.
        write(library.paths.carryOverUndo, record.toJson().toString())
        library.updateRoms(changes.associate { c -> c.key to { m: RomMeta -> CarryOver.applied(m, c) } })
        games.forEach { g -> g.playSeconds?.let { (_, after) -> writePlaytime(library.playtimeFile(roms.getValue(g.key)), after) } }
        library.touch()
        return record
    }

    /**
     * Puts back what the last import changed, field by field, where the field still holds what the import wrote: a
     * value the player changed since stays. Returns how many games it touched; the record is gone after.
     */
    fun undo(library: Library): Int {
        val record = lastImport(library) ?: return 0
        val roms = library.roms.value.associateBy { it.key }
        val games = record.games.filter { it.key in roms }
        library.updateRoms(games.associate { g ->
            g.key to { m: RomMeta ->
                m.copy(
                    favorite = m.favorite && !g.favorite,
                    lastPlayed = g.lastPlayed?.takeIf { it.second == m.lastPlayed }?.first ?: m.lastPlayed,
                    info = m.info.filterNot { (k, v) -> g.info[k] == v },
                )
            }
        })
        games.forEach { g ->
            val rom = roms.getValue(g.key)
            g.playSeconds?.takeIf { it.second == library.playtimeSeconds(rom) }?.let { (before, _) ->
                val file = library.playtimeFile(rom)
                if (before > 0) writePlaytime(file, before) else file.delete()
            }
        }
        library.paths.carryOverUndo.delete()
        library.touch()
        return games.size
    }

    private fun writePlaytime(file: File, seconds: Long) = write(file, seconds.toString())

    /** Through a temporary file and a rename, so a crash never leaves half a file. */
    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}
