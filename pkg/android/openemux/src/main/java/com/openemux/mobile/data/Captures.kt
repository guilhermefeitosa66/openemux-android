package com.openemux.mobile.data

import java.io.File

/**
 * What the Save States and Screenshots pages list (issue 1146, the desktop's issue 1133): every game's states, and the
 * screenshots the engine took, each with the game it belongs to. Read from the disk, nothing kept.
 */
object Captures {
    /** One game's states, newest first. */
    data class GameStates(val rom: Rom, val states: List<SaveState>)

    /** A screenshot and its game; null when no game of the library has that name any more. */
    data class Shot(val file: File, val rom: Rom?, val taken: Long)

    /** One game's screenshots ([rom] null: the ones whose game is gone), newest first. */
    data class GameShots(val rom: Rom?, val shots: List<Shot>)

    /** Every game with a state, the one saved last first; [statesOf] lists a game's states. */
    fun states(roms: List<Rom>, statesOf: (Rom) -> List<SaveState>): List<GameStates> =
        roms.mapNotNull { rom -> statesOf(rom).takeIf { it.isNotEmpty() }?.let { GameStates(rom, it.sortedByDescending { s -> s.modified }) } }
            .sortedByDescending { it.states.first().modified }

    /**
     * The engine names a screenshot after the game's file, `<stem>-<yymmdd>-<hhmmss>.png`
     * (`auto_screenshot_filename`): the stem, or null for a name not of that shape.
     */
    fun stemOf(name: String): String? = SHOT_NAME.matchEntire(name)?.groupValues?.get(1)

    private val SHOT_NAME = Regex("""(.+)-\d{6}-\d{6}\.png""", RegexOption.IGNORE_CASE)

    /** The screenshots in [dir], grouped by game, the group with the newest first; the unmatched ones last. */
    fun screenshots(dir: File, roms: List<Rom>): List<GameShots> {
        val byStem = roms.groupBy { it.baseName }
        val shots = dir.listFiles().orEmpty()
            .filter { it.isFile && it.extension.equals("png", ignoreCase = true) }
            .map { f -> Shot(f, stemOf(f.name)?.let { byStem[it]?.first() }, f.lastModified()) }
        val (known, unknown) = shots.partition { it.rom != null }
        val groups = known.groupBy { it.rom!!.key }.values
            .map { list -> GameShots(list.first().rom, list.sortedByDescending { it.taken }) }
            .sortedByDescending { it.shots.first().taken }
        return groups + listOfNotNull(unknown.takeIf { it.isNotEmpty() }?.let { GameShots(null, it.sortedByDescending { s -> s.taken }) })
    }

    /** Removes a screenshot; whether it is gone. */
    fun delete(shot: Shot): Boolean = !shot.file.exists() || shot.file.delete()
}
