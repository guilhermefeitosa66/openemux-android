package com.openemux.mobile.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Filling a game's info from ScreenScraper (issue 1146, the desktop's issues 1023 and 1024): the Info tab's Look Up.
 * By the ROM's checksum first, by its name when ScreenScraper does not know that dump; what comes back fills only the
 * fields the player left empty, and never the title. It runs only while ScreenScraper is on as an artwork provider,
 * with the same account and pacing as the artwork: no new host.
 */
class MetadataLookup(
    private val ss: ScreenScraper,
    private val providers: () -> ProviderSettings,
    private val identify: (Rom) -> RomIdentity? = { rom -> runCatching { RomIdentity.of(rom.file, rom.console.extensions) }.getOrNull() },
) {
    /** Why a lookup cannot run, or what it found. */
    sealed interface Result {
        /** The fields ScreenScraper knows for the game (never the title), the version routed for a hack. */
        data class Found(val fields: Map<String, String>) : Result
        data object NotFound : Result
        /** ScreenScraper is off as a provider (Settings › Artwork providers). */
        data object Off : Result
        /** No account this build can ask with (Settings › Accounts). */
        data object NoAccount : Result
        data object Quota : Result
        data object Refused : Result
        data class Unreachable(val network: Boolean) : Result
    }

    fun enabled(): Boolean = providers().order.any { it.provider == ArtProvider.SCREENSCRAPER && it.enabled }

    suspend fun lookUp(rom: Rom, info: Map<String, String>): Result {
        if (!enabled()) return Result.Off
        if (!ss.usable) return Result.NoAccount
        val identity = identify(rom)
        val attempts = if (identity != null) listOf(identity, null) else listOf(null)
        var last: SsReply = SsReply.NotFound
        for (id in attempts) {
            last = ss.game(rom.console.screenScraperId, rom.file.name, id)
            if (last is SsReply.Ok) {
                var fields = parse(last.game, ScreenScraper.regionPriority(rom.file.name)) - GameInfo.TITLE
                if (RomNaming.hasHackTag(rom.baseName)) fields = fields + (GameInfo.ROM_HACK to "1")
                return Result.Found(GameInfo.cleanFields(GameInfo.routeHackVersion(fields, GameInfo.isRomHack(info))))
            }
            if (last != SsReply.NotFound) break
        }
        return when (val r = last) {
            SsReply.Quota -> Result.Quota
            SsReply.Refused -> Result.Refused
            SsReply.NoCredentials -> Result.NoAccount
            is SsReply.Unreachable -> Result.Unreachable(r.network)
            else -> Result.NotFound
        }
    }

    companion object {
        private val REGION_NAMES = mapOf(
            "wor" to "World", "us" to "USA", "eu" to "Europe", "jp" to "Japan", "fr" to "France", "de" to "Germany",
            "sp" to "Spain", "it" to "Italy", "uk" to "United Kingdom", "br" to "Brazil", "kr" to "Korea", "cn" to "China",
            "tw" to "Taiwan", "au" to "Australia", "ca" to "Canada", "nl" to "Netherlands", "se" to "Sweden", "asi" to "Asia",
        )
        private val VERSION_TAG = Regex("""\((Rev [0-9A-Z]+|v\d+(?:\.\d+)*[a-z]?)\)""", RegexOption.IGNORE_CASE)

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
