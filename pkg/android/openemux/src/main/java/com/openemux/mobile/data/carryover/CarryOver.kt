package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.RomMeta

/** What the import would change in one game: only what differs from today, and only to fill or to add. */
data class GameChange(
    val key: String,
    /** True when the game becomes a favorite; a favorite is never taken away. */
    val favorite: Boolean = false,
    /** The later last-played date, when the other app's is later; null leaves it. */
    val lastPlayed: Long? = null,
    /** The larger play time in seconds, when the other app's is larger; null leaves it. */
    val playSeconds: Long? = null,
    /** Fields that are empty today and get a value, the rating among them. */
    val info: Map<String, String> = emptyMap(),
) {
    val isEmpty: Boolean get() = !favorite && lastPlayed == null && playSeconds == null && info.isEmpty()
}

/** An entry of the other app that matched no game of the library. */
data class Unmatched(val console: Console?, val name: String)

/** What the preview shows, and what "Bring over" writes. */
data class Preview(
    val sources: Set<Source>,
    /** Distinct games read from the folder. */
    val found: Int,
    /** Of those, the ones in the library. */
    val matched: Int,
    val changes: List<GameChange>,
    /** Fields the player has filled already, with a different value the import leaves alone. */
    val kept: Int,
    val unmatched: List<Unmatched>,
    val unreadable: Int,
    /** The folder was too big to read to the end. */
    val truncated: Boolean = false,
) {
    val playTime: Int get() = changes.count { it.playSeconds != null }
    val lastPlayed: Int get() = changes.count { it.lastPlayed != null }
    val favorites: Int get() = changes.count { it.favorite }
    val ratings: Int get() = changes.count { GameInfo.RATING in it.info }
    val details: Int get() = changes.count { c -> c.info.keys.any { it != GameInfo.RATING } }
}

object CarryOver {
    /**
     * The library's game [imported] is, or null. The console first when the other app says it; then the file's name,
     * then its stem, case aside. With no console, a name must point at one game in the whole library: two games
     * sharing it in two consoles are left alone rather than guessed.
     */
    fun match(imported: ImportedGame, roms: List<Rom>): Rom? {
        val candidates = imported.console?.let { c -> roms.filter { it.console == c } } ?: roms
        for (name in imported.names) {
            candidates.filter { it.file.name.equals(name, ignoreCase = true) }.singleOrNull()?.let { return it }
            val stem = name.substringBeforeLast('.')
            candidates.filter { it.baseName.equals(name, ignoreCase = true) || it.baseName.equals(stem, ignoreCase = true) }
                .singleOrNull()?.let { return it }
        }
        return null
    }

    /**
     * The preview of bringing [read] into the library's [roms], whose metadata [meta] and play time [playSeconds] give.
     * Entries for one game, from several files or both apps, become one change: a favorite anywhere, the latest date,
     * the largest time, the first value of each field.
     */
    fun preview(read: ReadResult, roms: List<Rom>, meta: (String) -> RomMeta, playSeconds: (Rom) -> Long): Preview {
        val matched = LinkedHashMap<String, Pair<Rom, MutableList<ImportedGame>>>()
        val unmatched = LinkedHashSet<Unmatched>()
        for (game in read.games) {
            val rom = match(game, roms)
            if (rom == null) unmatched += Unmatched(game.console, game.label) else matched.getOrPut(rom.key) { rom to mutableListOf() }.second += game
        }
        var kept = 0
        val changes = matched.values.map { (rom, games) ->
            val now = meta(rom.key)
            val incoming = games.fold(emptyMap<String, String>()) { acc, g -> GameInfo.fillEmpty(acc, g.info) }
            val filled = incoming.filterKeys { now.info[it].isNullOrEmpty() }
            kept += incoming.count { (k, v) -> !now.info[k].isNullOrEmpty() && now.info[k] != v }
            val last = games.maxOf { it.lastPlayed }
            val time = games.maxOf { it.playSeconds }
            GameChange(
                rom.key,
                favorite = games.any { it.favorite } && !now.favorite,
                lastPlayed = last.takeIf { it > now.lastPlayed },
                playSeconds = time.takeIf { it > 0 && it > playSeconds(rom) },
                info = filled,
            )
        }.filterNot { it.isEmpty }
        // One game read from a playlist and from its log is one entry, under the console the one that knows it gives.
        val unmatchedDistinct = unmatched.groupBy { it.name.lowercase() }.values.map { same -> same.firstOrNull { it.console != null } ?: same.first() }
        return Preview(read.sources, matched.size + unmatchedDistinct.size, matched.size, changes, kept, unmatchedDistinct, read.unreadable, read.truncated)
    }

    /** [meta] with [change] written in: favorite on, the dates and fields it fills. */
    fun applied(meta: RomMeta, change: GameChange): RomMeta = meta.copy(
        favorite = meta.favorite || change.favorite,
        lastPlayed = change.lastPlayed?.let { maxOf(it, meta.lastPlayed) } ?: meta.lastPlayed,
        info = GameInfo.fillEmpty(meta.info, change.info),
    )
}
