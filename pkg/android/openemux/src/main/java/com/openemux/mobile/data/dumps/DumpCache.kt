package com.openemux.mobile.data.dumps

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * How a game's files were read. [FILE]: one cartridge ([DumpEntry.hashes], the candidates [DumpHashing.of] gives);
 * [DISC]: a sheet's tracks ([DumpEntry.tracks], null for a missing one); [SET]: an `.m3u`'s discs
 * ([DumpEntry.discs]); [NONE]: nothing to compare.
 */
enum class DumpKind(val id: String) { FILE("file"), DISC("disc"), SET("set"), NONE("none") }

/**
 * What a game's files hash to, read once. [stamp] is the size and modification time of the file and of every file
 * its sheet names: a changed one means a new read. [filled] says the metadata got the identification's fields once,
 * so a field the player empties is not filled again.
 */
data class DumpEntry(
    val stamp: String,
    val kind: DumpKind,
    val system: String,
    val hashes: List<DumpHash> = emptyList(),
    val tracks: List<DumpHash?> = emptyList(),
    val discs: List<List<DumpHash?>> = emptyList(),
    val filled: Boolean = false,
)

/**
 * Each file's checksums, by absolute path (issue 1279, the desktop's `IdentityCache`): `identity/checksums.json`.
 * Only checksums are kept, not the answer, so a newer list matches every game again without reading a file.
 * Thread-safe; written through a temporary file, only when something changed.
 */
open class DumpCache(private val file: File, private val log: (String) -> Unit = {}) {
    private var entries: MutableMap<String, DumpEntry>? = null
    private var dirty = false

    @Synchronized
    private fun all(): MutableMap<String, DumpEntry> = entries ?: load().also { entries = it }

    private fun load(): MutableMap<String, DumpEntry> {
        val out = mutableMapOf<String, DumpEntry>()
        if (!file.isFile) return out
        try {
            val root = JSONObject(file.readText())
            for (path in root.keys()) decode(root.optJSONObject(path))?.let { out[path] = it }
        } catch (e: Exception) {
            log("dump cache unreadable, starting over: $e")
        }
        return out
    }

    @Synchronized fun get(path: String): DumpEntry? = all()[path]

    @Synchronized open fun put(path: String, entry: DumpEntry) {
        all()[path] = entry
        dirty = true
    }

    @Synchronized fun markFilled(path: String) {
        val entry = all()[path] ?: return
        if (!entry.filled) put(path, entry.copy(filled = true))
    }

    @Synchronized fun repath(old: String, new: String) {
        val entry = all().remove(old) ?: return
        all()[new] = entry
        dirty = true
    }

    @Synchronized fun forget(path: String) {
        if (all().remove(path) != null) dirty = true
    }

    private val writing = Any()

    /**
     * Writes the cache when it changed. The text is made under the lock, the file written outside it: a screen
     * reading an entry meanwhile never waits for the disk.
     */
    fun save() {
        synchronized(writing) { write() }
    }

    private fun write() {
        val text = synchronized(this) {
            if (!dirty) return
            dirty = false
            JSONObject().apply { all().forEach { (path, entry) -> put(path, encode(entry)) } }.toString()
        }
        val tmp = File(file.path + ".tmp")
        try {
            file.parentFile?.mkdirs()
            tmp.writeText(text)
            if (!tmp.renameTo(file)) throw java.io.IOException("cannot move ${tmp.name}")
        } catch (e: Exception) {
            log("dump cache not saved: $e")
            tmp.delete()
            synchronized(this) { dirty = true }
        }
    }

    companion object {
        private fun hashJson(hash: DumpHash?): Any =
            if (hash == null) JSONObject.NULL else JSONArray().put(hash.size).put(hash.crc32).put(hash.sha1 ?: JSONObject.NULL)

        private fun hashOf(value: Any?): DumpHash? {
            val array = value as? JSONArray ?: return null
            val size = (array.opt(0) as? Number)?.toLong() ?: return null
            val crc = array.opt(1) as? String ?: return null
            return DumpHash(size, crc, array.opt(2) as? String)
        }

        private fun hashList(value: Any?): List<DumpHash?>? {
            val array = value as? JSONArray ?: return null
            return (0 until array.length()).map { hashOf(array.opt(it)) }
        }

        internal fun encode(entry: DumpEntry): JSONObject = JSONObject().apply {
            put("stamp", entry.stamp)
            put("kind", entry.kind.id)
            put("system", entry.system)
            if (entry.filled) put("filled", true)
            when (entry.kind) {
                DumpKind.FILE -> put("hashes", JSONArray().apply { entry.hashes.forEach { put(hashJson(it)) } })
                DumpKind.DISC -> put("tracks", JSONArray().apply { entry.tracks.forEach { put(hashJson(it)) } })
                DumpKind.SET -> put("discs", JSONArray().apply {
                    entry.discs.forEach { disc -> put(JSONArray().apply { disc.forEach { put(hashJson(it)) } }) }
                })
                DumpKind.NONE -> Unit
            }
        }

        /** Null for anything that is not an entry this version wrote. */
        internal fun decode(obj: JSONObject?): DumpEntry? {
            if (obj == null) return null
            val stamp = obj.opt("stamp") as? String ?: return null
            val kind = DumpKind.entries.firstOrNull { it.id == obj.opt("kind") } ?: return null
            val system = obj.optString("system")
            val filled = obj.optBoolean("filled")
            return when (kind) {
                DumpKind.FILE -> DumpEntry(stamp, kind, system, hashes = hashList(obj.opt("hashes"))?.filterNotNull() ?: return null, filled = filled)
                DumpKind.DISC -> DumpEntry(stamp, kind, system, tracks = hashList(obj.opt("tracks")) ?: return null, filled = filled)
                DumpKind.SET -> {
                    val discs = obj.optJSONArray("discs") ?: return null
                    DumpEntry(stamp, kind, system, discs = (0 until discs.length()).map { hashList(discs.opt(it)) ?: return null }, filled = filled)
                }
                DumpKind.NONE -> DumpEntry(stamp, kind, system, filled = filled)
            }
        }
    }
}
