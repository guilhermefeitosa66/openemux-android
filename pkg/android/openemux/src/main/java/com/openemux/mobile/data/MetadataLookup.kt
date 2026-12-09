package com.openemux.mobile.data

import com.openemux.mobile.data.metadata.Answer
import com.openemux.mobile.data.metadata.FieldSource
import com.openemux.mobile.data.metadata.GameQuery
import com.openemux.mobile.data.metadata.LookupStatus
import com.openemux.mobile.data.metadata.MetadataSource
import com.openemux.mobile.data.metadata.SourceId
import com.openemux.mobile.data.metadata.SourceOutcome
import com.openemux.mobile.data.metadata.SourceRun
import com.openemux.mobile.data.metadata.SourceSettings
import com.openemux.mobile.data.metadata.Unavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Filling a game's info from its sources: the Info tab's Look Up (issues 1146 and 1280; the desktop's
 * `metadata_lookup.py`, issues 1024 and 1217).
 *
 * The sources are asked in the order of Settings › Game info, and the first one with a value fills each field:
 * ScreenScraper, then the offline database, then RetroAchievements, by default. A source is not asked when every
 * field it could give is filled already by one above. What comes back never includes the title; whether it may
 * replace a field the player typed is the Info tab's question, not this one's.
 */
class MetadataLookup(
    private val sources: List<MetadataSource>,
    private val settings: () -> SourceSettings,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** What one lookup found: the [fields], the source of each, each source's outcome and the ids to keep. */
    data class Lookup(
        val fields: Map<String, String> = emptyMap(),
        val sources: Map<String, SourceId> = emptyMap(),
        val outcomes: Map<SourceId, SourceOutcome> = emptyMap(),
        val ids: Map<String, String> = emptyMap(),
    ) {
        /** [sources] with their values, for the game's record. */
        val fieldSources: Map<String, FieldSource>
            get() = sources.mapNotNull { (f, s) -> fields[f]?.let { f to FieldSource(s, it) } }.toMap()
    }

    private fun source(id: SourceId) = sources.firstOrNull { it.id == id }

    /** The sources a lookup asks now, in order: on, and able to run. */
    fun usable(): List<MetadataSource> = settings().enabled.mapNotNull(::source).filter { it.unavailable() == null }

    /**
     * Null when a lookup can run; else why not (the desktop's `unavailable_reason`): every source off; ScreenScraper
     * without an account or RetroAchievements signed out among the ones on; else the offline database missing.
     */
    fun unavailable(): Unavailable? {
        val enabled = settings().enabled.mapNotNull(::source)
        if (enabled.isEmpty()) return Unavailable.OFF
        val reasons = enabled.map { it.unavailable() }
        if (null in reasons) return null
        return listOf(Unavailable.NO_ACCOUNT, Unavailable.SIGNED_OUT).firstOrNull { it in reasons } ?: Unavailable.NO_DATA
    }

    /**
     * Asks every usable source about [rom] without writing anything. [info] is what the game holds (for a hack, the
     * version found is the hack's), [ids] the source ids its record keeps.
     */
    suspend fun lookUp(rom: Rom, info: Map<String, String>, ids: Map<String, String> = emptyMap()): Lookup = withContext(Dispatchers.IO) {
        // A ROM patch is a hack, looked up by name: its own file's checksum identifies nothing (issue 1175).
        val patch = rom.isPatch
        val game = GameQuery(rom.console, rom.baseName, if (patch) null else rom.file)
        val fields = LinkedHashMap<String, String>()
        val bySource = HashMap<String, SourceId>()
        val outcomes = LinkedHashMap<SourceId, SourceOutcome>()
        val found = HashMap<String, String>()
        for (source in usable()) {
            // Everything it could give, a source above already gave: asking would only spend a request.
            if (source.fields.all { it in fields }) continue
            val answer = try {
                source.lookUp(game, ids, SourceRun())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A source never takes the lookup down: what it would have said is "no answer".
                Answer(status = LookupStatus.ERROR)
            }
            outcomes[source.id] = SourceOutcome(answer.status, answer.by, now())
            found += answer.ids
            answer.fields.forEach { (field, value) ->
                if (field != GameInfo.TITLE && value.isNotEmpty() && field !in fields) {
                    fields[field] = value
                    bySource[field] = source.id
                }
            }
        }
        if (outcomes[SourceId.SCREENSCRAPER]?.by != null && (patch || RomNaming.hasHackTag(rom.baseName))) {
            fields[GameInfo.ROM_HACK] = "1"
            bySource[GameInfo.ROM_HACK] = SourceId.SCREENSCRAPER
        }
        val routed = GameInfo.cleanFields(GameInfo.routeHackVersion(fields, patch || GameInfo.isRomHack(info)))
        if ("version" in bySource && "version" !in routed && "hack_version" !in bySource) bySource["hack_version"] = bySource.getValue("version")
        Lookup(routed, bySource.filterKeys { it in routed }, outcomes, found)
    }
}
