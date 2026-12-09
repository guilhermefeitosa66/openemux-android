package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.Console
import java.io.File

/**
 * Where Look Up gets a game's details from (issue 1280, the desktop's issue 1217 and `metadata_sources/`). [id] is
 * what the settings, the per-game record and the strings use.
 */
enum class SourceId(val id: String) {
    SCREENSCRAPER("screenscraper"),
    LIBRETRO("libretro"),
    RETROACHIEVEMENTS("retroachievements");

    companion object {
        fun of(id: String?): SourceId? = entries.firstOrNull { it.id == id }
    }
}

/** Why a source cannot run now (the desktop's `UNAVAILABLE_*`). */
enum class Unavailable { OFF, NO_ACCOUNT, NO_DATA, SIGNED_OUT }

/** How a source matched the game: by an id kept from before, by the file's checksum, or by its name. */
enum class MatchBy(val id: String) {
    ID("id"),
    CHECKSUM("checksum"),
    NAME("name");

    companion object {
        fun of(id: String?): MatchBy? = entries.firstOrNull { it.id == id }
    }
}

/** What one source answered for one game. */
enum class LookupStatus(val id: String) {
    FOUND("found"),
    NOT_FOUND("not_found"),
    /** The account was refused, or there is none to ask with. */
    REFUSED("refused"),
    /** The day's quota is used up. */
    QUOTA("quota"),
    ERROR("error");

    companion object {
        fun of(id: String?): LookupStatus? = entries.firstOrNull { it.id == id }
    }
}

/** The game being looked up. [file] is null for a ROM patch: its own checksum identifies nothing, so it goes by name. */
data class GameQuery(val console: Console, val name: String, val file: File?)

/**
 * One source's answer: the [fields] it has (GameInfo keys, never the title), the [ids] to keep on the game (an empty
 * id drops the one kept), how it matched and what it came to.
 */
data class Answer(
    val fields: Map<String, String> = emptyMap(),
    val ids: Map<String, String> = emptyMap(),
    val by: MatchBy? = null,
    val status: LookupStatus = LookupStatus.NOT_FOUND,
)

/** A lookup's state for one source across its games: ScreenScraper closes it when its quota runs out. */
class SourceRun {
    @Volatile var closed: Boolean = false
}

/** One place game info comes from. [lookUp] never throws: a failure is an [LookupStatus.ERROR] answer. */
interface MetadataSource {
    val id: SourceId

    /** The fields it can fill: a source whose fields are all filled already is not asked. */
    val fields: Set<String>

    /** Null when it can run now, else why not. */
    fun unavailable(): Unavailable?

    suspend fun lookUp(game: GameQuery, ids: Map<String, String>, run: SourceRun): Answer
}
