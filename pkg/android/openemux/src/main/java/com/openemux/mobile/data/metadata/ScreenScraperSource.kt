package com.openemux.mobile.data.metadata

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.RomIdentity
import com.openemux.mobile.data.ScreenScraper
import com.openemux.mobile.data.SsReply
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ScreenScraper as a game info source (issues 1146 and 1280; the desktop's `metadata_sources/screenscraper.py`).
 *
 * The lookup it always did, by checksum and then by name, with one step in front: a game whose ScreenScraper id is
 * kept is asked for by that id, no hash and one request. The id comes back with every match by id or checksum and is
 * kept on the game; a match by name keeps none, so a wrong guess is never asked for again by id. Same account and
 * pacing as the artwork: no new host.
 */
class ScreenScraperSource(
    private val ss: ScreenScraper,
    private val identify: (File, Set<String>) -> RomIdentity? = { file, extensions ->
        runCatching { RomIdentity.of(file, extensions) }.getOrNull()
    },
) : MetadataSource {
    override val id = SourceId.SCREENSCRAPER
    override val fields = setOf(
        "developer", "publisher", "players", "release_date", "genre", "series", "product_code", "region", "languages",
        "version", GameInfo.ROM_HACK,
    )

    override fun unavailable(): Unavailable? = if (ss.usable) null else Unavailable.NO_ACCOUNT

    override suspend fun lookUp(game: GameQuery, ids: Map<String, String>, run: SourceRun): Answer {
        val kept = ids[id.id].orEmpty()
        val fileName = game.file?.name ?: game.name
        // An arcade set is asked for by its file name alone: a checksum would only repeat the same question.
        val identity = game.file?.takeIf { game.console != Console.ARCADE }?.let { identify(it, game.console.extensions) }
        val attempts = buildList {
            if (kept.isNotEmpty()) add(MatchBy.ID)
            if (identity != null) add(MatchBy.CHECKSUM)
            add(MatchBy.NAME)
        }
        var last: SsReply = SsReply.NotFound
        for (by in attempts) {
            last = ss.game(
                game.console.screenScraperId, fileName,
                identity.takeIf { by == MatchBy.CHECKSUM }, kept.takeIf { by == MatchBy.ID },
            )
            val reply = last
            if (reply is SsReply.Ok) {
                var fields = parse(reply.game, ScreenScraper.regionPriority(fileName)) - GameInfo.TITLE
                // Asked by its id alone, ScreenScraper does not know which dump the player has: the ROM's own fields
                // would be those of whichever dump it lists first, so they are left for a match by checksum or name.
                if (by == MatchBy.ID && reply.game.optJSONObject("rom") == null) fields = fields - ROM_FIELDS
                val found = gameId(reply.game)
                // A kept id ScreenScraper no longer knows (merged or removed) is dropped: an empty id.
                val stale = if (kept.isNotEmpty() && by != MatchBy.ID) mapOf(id.id to "") else emptyMap()
                val keep = if (found.isNotEmpty() && by != MatchBy.NAME) mapOf(id.id to found) else stale
                return Answer(fields, keep, by, LookupStatus.FOUND)
            }
            if (reply != SsReply.NotFound) break
        }
        if (last == SsReply.Quota) run.closed = true
        return if (last == SsReply.NotFound) {
            Answer(ids = if (kept.isNotEmpty()) mapOf(id.id to "") else emptyMap(), status = LookupStatus.NOT_FOUND)
        } else Answer(status = failure(last))
    }

    companion object {
        /** The fields that belong to one dump, not to the game. */
        val ROM_FIELDS = setOf("product_code", "region", "languages", "version", GameInfo.ROM_HACK)

        /** How a reply that is neither a game nor "not found" shows: the account, the quota, or no answer. */
        fun failure(reply: SsReply): LookupStatus = when (reply) {
            SsReply.Quota -> LookupStatus.QUOTA
            SsReply.Refused, SsReply.NoCredentials -> LookupStatus.REFUSED
            else -> LookupStatus.ERROR
        }

        private val REGION_NAMES = mapOf(
            "wor" to "World", "us" to "USA", "eu" to "Europe", "jp" to "Japan", "fr" to "France", "de" to "Germany",
            "sp" to "Spain", "it" to "Italy", "uk" to "United Kingdom", "br" to "Brazil", "kr" to "Korea", "cn" to "China",
            "tw" to "Taiwan", "au" to "Australia", "ca" to "Canada", "nl" to "Netherlands", "se" to "Sweden", "asi" to "Asia",
        )
        private val VERSION_TAG = Regex("""\((Rev [0-9A-Z]+|v\d+(?:\.\d+)*[a-z]?)\)""", RegexOption.IGNORE_CASE)

        /** ScreenScraper's id of the game a `jeu` is about, or "" (the desktop's `parse_game_id`). */
        fun gameId(jeu: JSONObject): String = text(jeu.opt("id")).takeIf { v -> v.isNotEmpty() && v.all { it.isDigit() } }.orEmpty()

        /** The `text` of a `{"id", "text"}` node, or a plain value, trimmed. */
        private fun text(value: Any?): String = when (value) {
            is JSONObject -> text(value.opt("text"))
            is String -> value.trim()
            is Number -> value.toString()
            else -> ""
        }

        private fun objects(array: JSONArray?): List<JSONObject> =
            if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.optJSONObject(it) }

        /** The `text` of a `[{"region", "text"}]` list, in region preference. */
        private fun byRegion(entries: JSONArray?, regions: List<String>): String =
            objects(entries).filter { text(it).isNotEmpty() }
                .minByOrNull { e -> e.optString("region").trim().lowercase().let { if (it in regions) regions.indexOf(it) else regions.size } }
                ?.let { text(it) }.orEmpty()

        /** The English name of a genre or family node, else its first. */
        private fun englishName(node: JSONObject?): String {
            val names = objects(node?.optJSONArray("noms")).filter { text(it).isNotEmpty() }
            return (names.firstOrNull { it.optString("langue").lowercase() == "en" } ?: names.firstOrNull())?.let { text(it) }.orEmpty()
        }

        /** The node flagged `principale`, else the first. */
        private fun principal(nodes: JSONArray?): JSONObject? = objects(nodes).let { list -> list.firstOrNull { it.optString("principale") == "1" } ?: list.firstOrNull() }

        private fun strings(node: JSONObject?, key: String): List<String> {
            val values = node?.optJSONArray(key) ?: return emptyList()
            return (0 until values.length()).mapNotNull { values.opt(it) }.filter { it is String || it is Number }.map { it.toString().trim() }.filter { it.isNotEmpty() }
        }

        /** The metadata fields a jeuInfos `jeu` carries, by GameInfo keys (the desktop's `parse_game_metadata`). */
        fun parse(jeu: JSONObject, regions: List<String>): Map<String, String> {
            val rom = jeu.optJSONObject("rom") ?: objects(jeu.optJSONArray("roms")).firstOrNull() ?: JSONObject()
            val romRegions = rom.optJSONObject("regions")
            val regionNames = strings(romRegions, "regions_en").ifEmpty {
                strings(romRegions, "regions_shortname").map { REGION_NAMES[it.lowercase()] ?: it.uppercase() }
            }
            val fields = mapOf(
                GameInfo.TITLE to byRegion(jeu.optJSONArray("noms"), regions),
                "developer" to text(jeu.opt("developpeur")),
                "publisher" to text(jeu.opt("editeur")),
                "players" to text(jeu.opt("joueurs")),
                "release_date" to byRegion(jeu.optJSONArray("dates"), regions),
                "genre" to englishName(principal(jeu.optJSONArray("genres"))),
                "series" to englishName(principal(jeu.optJSONArray("familles"))),
                "product_code" to text(rom.opt("romserial")),
                "region" to regionNames.joinToString(", "),
                "languages" to strings(rom.optJSONObject("langues"), "langues_shortname").joinToString(", ") { it.lowercase().replaceFirstChar(Char::uppercase) },
                "version" to (VERSION_TAG.find(text(rom.opt("romfilename")))?.groupValues?.get(1) ?: ""),
                // ScreenScraper flags a hack's ROM: its version is the hack's, which goes to Hack version.
                GameInfo.ROM_HACK to if (rom.optString("hack") == "1") "1" else "",
            )
            return fields.filterValues { it.isNotEmpty() }
        }
    }
}
