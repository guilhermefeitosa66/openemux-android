package com.openemux.mobile.data.metadata

import org.json.JSONObject

/** What one source came to in a game's last lookup, and when (epoch ms). */
data class SourceOutcome(val status: LookupStatus, val by: MatchBy? = null, val at: Long = 0L)

/** The source a field's value came from, and that value: the field is the source's only while it still holds it. */
data class FieldSource(val source: SourceId, val value: String)

/**
 * A game's lookup record (issue 1280; the desktop's `_lookup`, `_ids` and `_sources`): each source's last outcome,
 * the ids the sources found (ScreenScraper's game id, so Look Up Again goes straight to it), and which source each
 * field's value came from. The app's own bookkeeping, kept next to the game's info in meta.json; never shared.
 *
 * A field counts as the player's when it is not in [fields] or no longer holds the value recorded there: editing a
 * field by hand makes it theirs without anything else to update.
 */
data class LookupRecord(
    val outcomes: Map<SourceId, SourceOutcome> = emptyMap(),
    val ids: Map<SourceId, String> = emptyMap(),
    val fields: Map<String, FieldSource> = emptyMap(),
) {
    val isEmpty: Boolean get() = outcomes.isEmpty() && ids.isEmpty() && fields.isEmpty()

    /** The kept ids by source id, for the sources. */
    val idsById: Map<String, String> get() = ids.mapKeys { it.key.id }

    /** `{field: source}` of the fields of [info] that still hold what their source gave. */
    fun given(info: Map<String, String>): Map<String, SourceId> =
        fields.filter { (field, from) -> info[field] == from.value }.mapValues { it.value.source }

    /**
     * This record after a lookup: its [outcomes] replace the ones of the same sources, its [found] ids are kept, and
     * an empty id drops the one kept (the source says it is stale).
     */
    fun withLookup(outcomes: Map<SourceId, SourceOutcome>, found: Map<String, String>): LookupRecord {
        val next = ids.toMutableMap()
        found.forEach { (key, value) ->
            val source = SourceId.of(key) ?: return@forEach
            // An id no source gives (too long) is not kept, as [fromJson] would not read it back.
            if (value.isEmpty()) next.remove(source) else if (value.length <= MAX_ID) next[source] = value
        }
        // Only this lookup's outcomes: a source it did not ask (off, or nothing left for it) shows no old line.
        return copy(outcomes = outcomes, ids = next)
    }

    /** This record with [sources] recorded for the fields they gave, and the fields [info] no longer holds dropped. */
    fun withFields(sources: Map<String, FieldSource>, info: Map<String, String>): LookupRecord =
        copy(fields = (fields + sources).filter { (field, from) -> info[field] == from.value })

    fun toJson(): JSONObject = JSONObject().apply {
        if (outcomes.isNotEmpty()) put("sources", JSONObject().apply {
            outcomes.forEach { (source, o) ->
                put(source.id, JSONObject().put("status", o.status.id).put("at", o.at).apply { o.by?.let { put("by", it.id) } })
            }
        })
        if (ids.isNotEmpty()) put("ids", JSONObject().apply { ids.forEach { (source, id) -> put(source.id, id) } })
        if (fields.isNotEmpty()) put("fields", JSONObject().apply {
            fields.forEach { (field, from) -> put(field, JSONObject().put("source", from.source.id).put("value", from.value)) }
        })
    }

    companion object {
        /** A kept id longer than this is not one any source gives. */
        const val MAX_ID = 40

        /** Reads what [toJson] wrote; anything unknown or malformed is dropped. Never throws. */
        fun fromJson(obj: JSONObject?): LookupRecord {
            if (obj == null) return LookupRecord()
            val outcomes = HashMap<SourceId, SourceOutcome>()
            obj.optJSONObject("sources")?.let { o ->
                o.keys().forEach { key ->
                    val source = SourceId.of(key) ?: return@forEach
                    val e = o.optJSONObject(key) ?: return@forEach
                    val status = LookupStatus.of(e.optString("status")) ?: return@forEach
                    outcomes[source] = SourceOutcome(status, MatchBy.of(e.optString("by")), e.optLong("at"))
                }
            }
            val ids = HashMap<SourceId, String>()
            obj.optJSONObject("ids")?.let { o ->
                o.keys().forEach { key ->
                    val source = SourceId.of(key) ?: return@forEach
                    val id = (o.opt(key) as? String)?.trim().orEmpty()
                    if (id.isNotEmpty() && id.length <= MAX_ID) ids[source] = id
                }
            }
            val fields = HashMap<String, FieldSource>()
            obj.optJSONObject("fields")?.let { o ->
                o.keys().forEach { field ->
                    val e = o.optJSONObject(field) ?: return@forEach
                    val source = SourceId.of(e.optString("source")) ?: return@forEach
                    val value = e.opt("value") as? String ?: return@forEach
                    if (value.isNotEmpty()) fields[field] = FieldSource(source, value)
                }
            }
            return LookupRecord(outcomes, ids, fields)
        }
    }
}
