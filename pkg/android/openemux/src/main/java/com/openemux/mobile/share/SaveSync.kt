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
 * The agreed hash of each save, per peer: `files/share/sync.json`, never sent, except as the one `base_sha256` per
 * item a sender offers. A record that cannot be read is empty: the worst that does is ask the user about a save the
 * two devices had agreed on. Every instance shares one lock (the sending and the receiving threads each make one).
 */
class SyncStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private fun load(): MutableMap<String, JSONObject> {
        if (!file.isFile) return mutableMapOf()
        return try {
            val saves = JSONObject(file.readText()).getJSONObject("saves")
            saves.keys().asSequence().mapNotNull { key -> saves.optJSONObject(key)?.let { key to it } }.toMap().toMutableMap()
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            Log.w(TAG, "share sync record unreadable, starting empty", e)
            mutableMapOf()
        }
    }

    /** The hash last agreed with [peerId] for the save [key], or null. */
    fun base(peerId: String?, key: String?): String? {
        if (peerId.isNullOrEmpty() || key == null) return null
        val entry = synchronized(LOCK) { load()[key]?.optJSONObject(peerId) } ?: return null
        return (entry.opt("sha256") as? String)?.takeIf { SaveSync.isSha(it) }
    }

    /** Remembers `{key: sha256}` as agreed with [peerId]. A write that fails is logged: the next transfer asks again. */
    fun record(peerId: String?, agreed: Map<String, String>) {
        if (peerId.isNullOrEmpty() || agreed.isEmpty()) return
        val now = clock() / 1000
        synchronized(LOCK) {
            val saves = load()
            for ((key, sha) in agreed) {
                saves.getOrPut(key) { JSONObject() }.put(peerId, JSONObject().put("sha256", sha).put("time", now))
            }
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, ".${file.name}.tmp")
                tmp.writeText(JSONObject().put("version", VERSION).put("saves", JSONObject(saves as Map<*, *>)).toString())
                if (!tmp.renameTo(file)) throw IOException("cannot write $file")
            } catch (e: IOException) {
                Log.w(TAG, "share sync record not written", e)
            }
        }
    }

    companion object {
        const val VERSION = 1
        private val LOCK = Any()

        fun of(paths: Paths) = SyncStore(File(paths.internal, "share/sync.json"))
    }
}
