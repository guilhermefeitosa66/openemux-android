package com.openemux.mobile.share

import android.util.Log
import com.openemux.mobile.data.Paths
import com.openemux.mobile.netplay.fileSha256
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Which save two devices last agreed on, and what a received save means (issue 1222, the desktop's
 * `core/share/save_sync.py`).
 *
 * A battery save that arrives over Share nearby is never placed by its date: clocks differ, and a newer file can
 * hold less progress. It is compared by content with the save already here and with the version both devices last
 * agreed on, the one last sent to, or received from, that peer:
 *
 * - the same bytes: nothing to do;
 * - no save here: it is placed;
 * - the save here is the agreed one: this device has not played since, so the incoming save is placed (the old one
 *   goes into save history first);
 * - the incoming save is the agreed one: this device played since, and its save stays;
 * - anything else (both played, or the two never agreed) is a conflict the user decides.
 *
 * The keys are spelled as the desktop spells them, so a phone and a computer agree on what a save is called.
 */
object SaveSync {
    /** ROMs up to this size are known by their content; bigger ones (disc images) by name and size. */
    const val IDENTITY_HASH_LIMIT = 64L * 1024 * 1024

    enum class Case { IDENTICAL, NEW, RECEIVER_UNCHANGED, SENDER_UNCHANGED, CONFLICT }

    /** A hex SHA-256 as the wire spells it. */
    fun isSha(value: Any?): Boolean = isHex(value, 64)

    /**
     * How the sync record knows a ROM, whatever the file is called here: its content when it is small enough to hash
     * cheaply ([sha256] when the caller has it, else [hash] of the file), else its lowercase stem and size. Null when
     * the ROM cannot be read.
     */
    fun romIdentity(file: File, size: Long, sha256: String? = null, hash: (File) -> String? = ::hashOrNull): String? {
        if (size > IDENTITY_HASH_LIMIT) return "name:${file.name.substringBeforeLast('.').lowercase()}:$size"
        val sha = sha256 ?: hash(file) ?: return null
        return "sha256:$sha"
    }

    fun recordKey(console: String, identity: String, suffix: String) = "$console|$identity|$suffix"

    /** The most play time a peer may claim for one game: a century. Anything beyond is a broken or hostile value. */
    const val MAX_PLAY_SECONDS = 100L * 365 * 24 * 3600

    /** The sync record's key for a game's play time (issue 1417): its console and ROM. */
    fun playKey(console: String, identity: String) = "$console|$identity"

    /** Play time as the wire spells it: whole, non-negative seconds up to [MAX_PLAY_SECONDS]; null when it is not. */
    fun playSeconds(value: Any?): Long? = when (value) {
        is Int, is Long -> (value as Number).toLong().takeIf { it in 0..MAX_PLAY_SECONDS }
        else -> null
    }

    /**
     * The play time both devices keep after a transfer (issue 1417, the desktop's `merge_play_time`). When both sides
     * hold the same agreed value `B` from their last sync, the time each played since is added once:
     * `B + (sender - B) + (receiver - B)`, a side below `B` adding nothing. Without an agreed value both share (the
     * first sync, a peer from before this, a record lost on one side) the larger of the two: never counted twice.
     * Both sides call this with the same four numbers and get the same answer.
     */
    fun mergePlayTime(sender: Long, receiver: Long, senderBase: Long?, receiverBase: Long?): Long =
        if (senderBase != null && senderBase == receiverBase) {
            senderBase + maxOf(0L, sender - senderBase) + maxOf(0L, receiver - senderBase)
        } else {
            maxOf(sender, receiver)
        }

    /**
     * Sets the play time in [file] to [merged], plus whatever was played since [answered] was read (a session that
     * ended while the files travelled stays on top, and the next sync counts it). Returns the value written.
     */
    fun writePlayTime(file: File, merged: Long, answered: Long): Long {
        val current = runCatching { file.readText().trim().toLong() }.getOrDefault(0L)
        val total = merged + maxOf(0L, current - answered)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(total.toString())
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("cannot write $file")
        }
        return total
    }

    /**
     * Which [Case] a received save is. [local] is null with no save here; [incoming] null when the sender did not
     * say (it cannot be compared, so it is a conflict whenever a save is here).
     */
    fun classify(local: String?, incoming: String?, base: String?): Case = when {
        local == null -> Case.NEW
        incoming == null -> Case.CONFLICT
        local == incoming -> Case.IDENTICAL
        base != null && base == local -> Case.RECEIVER_UNCHANGED
        base != null && base == incoming -> Case.SENDER_UNCHANGED
        else -> Case.CONFLICT
    }

    fun hashOrNull(file: File): String? = try {
        fileSha256(file)
    } catch (_: IOException) {
        null
    }
}

/**
 * The agreed hash of each save and the agreed play time of each game (issue 1417), per peer: `files/share/sync.json`,
 * never sent, except as the one `base_sha256` per item and `playtime_base_seconds` per game a sender offers. Two
 * sections, `saves` and `play_time`, as the desktop's record has them; writing one keeps the other. A record that
 * cannot be read is empty: the worst that does is ask the user about a save the two devices had agreed on, and merge
 * play time by its larger value. Every instance shares one lock (the sending and the receiving threads each make one).
 */
class SyncStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private fun load(): Map<String, MutableMap<String, JSONObject>> {
        val sections = SECTIONS.associateWith { mutableMapOf<String, JSONObject>() }
        if (!file.isFile) return sections
        try {
            val json = JSONObject(file.readText())
            for ((name, entries) in sections) {
                val section = json.optJSONObject(name) ?: continue
                section.keys().forEach { key -> section.optJSONObject(key)?.let { entries[key] = it } }
            }
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            Log.w(TAG, "share sync record unreadable, starting empty", e)
            sections.values.forEach { it.clear() }
        }
        return sections
    }

    private fun entry(section: String, peerId: String?, key: String?): JSONObject? {
        if (peerId.isNullOrEmpty() || key == null) return null
        return synchronized(LOCK) { load().getValue(section)[key]?.optJSONObject(peerId) }
    }

    /** The hash last agreed with [peerId] for the save [key], or null. */
    fun base(peerId: String?, key: String?): String? =
        (entry(SAVES, peerId, key)?.opt("sha256") as? String)?.takeIf { SaveSync.isSha(it) }

    /** The play time last agreed with [peerId] for the game [key] (issue 1417), or null. */
    fun playBase(peerId: String?, key: String?): Long? = entry(PLAY_TIME, peerId, key)?.let { SaveSync.playSeconds(it.opt("seconds")) }

    /** Remembers `{key: sha256}` as agreed with [peerId]. A write that fails is logged: the next transfer asks again. */
    fun record(peerId: String?, agreed: Map<String, String>) =
        write(SAVES, peerId, agreed.mapValues { (_, sha) -> JSONObject().put("sha256", sha) })

    /**
     * Remembers `{key: seconds}` as the play time agreed with [peerId] (issue 1417). A write that fails is logged: the
     * next transfer of those games merges by the larger value, which never counts time twice.
     */
    fun recordPlayTime(peerId: String?, agreed: Map<String, Long>) =
        write(PLAY_TIME, peerId, agreed.mapValues { (_, seconds) -> JSONObject().put("seconds", seconds) })

    private fun write(section: String, peerId: String?, entries: Map<String, JSONObject>) {
        if (peerId.isNullOrEmpty() || entries.isEmpty()) return
        val now = clock() / 1000
        synchronized(LOCK) {
            val sections = load()
            for ((key, entry) in entries) sections.getValue(section).getOrPut(key) { JSONObject() }.put(peerId, entry.put("time", now))
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, ".${file.name}.tmp")
                val json = JSONObject().put("version", VERSION)
                for ((name, values) in sections) json.put(name, JSONObject(values as Map<*, *>))
                tmp.writeText(json.toString())
                if (!tmp.renameTo(file)) throw IOException("cannot write $file")
            } catch (e: IOException) {
                Log.w(TAG, "share sync record not written", e)
            }
        }
    }

    companion object {
        const val VERSION = 1
        const val SAVES = "saves"
        const val PLAY_TIME = "play_time"
        private val SECTIONS = listOf(SAVES, PLAY_TIME)
        private val LOCK = Any()

        fun of(paths: Paths) = SyncStore(File(paths.internal, "share/sync.json"))
    }
}
