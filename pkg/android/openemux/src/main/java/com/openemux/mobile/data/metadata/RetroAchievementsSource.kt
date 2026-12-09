package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.RaGameFacts

/**
 * RetroAchievements as a game info source (issue 1280, the desktop's `metadata_sources/retroachievements.py`).
 *
 * For a signed-in player, a game RetroAchievements knows gets its developer, publisher, genre and release date from
 * `API_GetGame`. The game is the one the library already matched by the file's hash: nothing is hashed here and
 * nothing is searched by name, so a game the library has not matched is simply not found. At most one request per
 * game a week: the answer is kept in the achievements cache, and a failed fetch falls back on an older copy.
 */
class RetroAchievementsSource(
    private val signedIn: () -> Boolean,
    private val gameIdFor: (String) -> Int?,
    /** The game's summary, cached or fetched; null when there is none (the fetch failed with nothing cached). */
    private val facts: suspend (Int) -> RaGameFacts?,
) : MetadataSource {
    override val id = SourceId.RETROACHIEVEMENTS
    override val fields = setOf("developer", "publisher", "genre", "release_date")

    override fun unavailable(): Unavailable? = if (signedIn()) null else Unavailable.SIGNED_OUT

    override suspend fun lookUp(game: GameQuery, ids: Map<String, String>, run: SourceRun): Answer {
        val gameId = game.file?.let { gameIdFor(it.path) } ?: return Answer(status = LookupStatus.NOT_FOUND)
        val summary = facts(gameId) ?: return Answer(status = LookupStatus.ERROR)
        val fields = factsFields(summary)
        if (fields.isEmpty()) return Answer(status = LookupStatus.NOT_FOUND)
        // The game id stays in the achievements cache, where the library keeps it: nothing to keep on the game.
        return Answer(fields, by = MatchBy.CHECKSUM, status = LookupStatus.FOUND)
    }

    companion object {
        private val DATE = Regex("""^(\d{4})-(\d{2})-(\d{2})""")

        /** `"1992-06-02 00:00:00"` as precise as RetroAchievements says it is: "1992-06-02", "1992-06" or "1992". */
        fun releaseDate(released: String, granularity: String): String {
            val (year, month, day) = DATE.find(released)?.destructured ?: return ""
            return when (granularity) {
                "year" -> year
                "month" -> "$year-$month"
                else -> "$year-$month-$day"
            }
        }

        fun factsFields(facts: RaGameFacts): Map<String, String> = mapOf(
            "developer" to facts.developer,
            "publisher" to facts.publisher,
            "genre" to facts.genre,
            "release_date" to releaseDate(facts.released, facts.granularity),
        ).filterValues { it.isNotEmpty() }
    }
}
