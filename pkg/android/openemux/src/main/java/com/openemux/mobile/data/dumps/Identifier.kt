package com.openemux.mobile.data.dumps

import java.io.File

/**
 * Which known dump a game's file is (issue 1279). Every field but [status] is "" unless the file is
 * [Status.VERIFIED]; [source] is "no-intro" or "redump".
 */
data class Identification(
    val status: Status,
    val name: String = "",
    val region: String = "",
    val languages: String = "",
    val revision: String = "",
    val source: String = "",
) {
    enum class Status {
        /** The file's checksums are those of a dump the list knows. */
        VERIFIED,
        /** Read, and in no list: a hack, a translation, a modified, trimmed or bad dump, or a game the lists lack. */
        UNKNOWN,
        /** Not compared: no list, a compressed image, or a file that cannot be read. */
        NOT_CHECKED,
        /** Not read yet. */
        PENDING,
    }

    /**
     * The metadata a verified dump gives, by GameInfo keys: region, languages and the revision as the version. Only
     * what the dump's name says; nothing for any other answer.
     */
    fun metadataFields(): Map<String, String> {
        if (status != Status.VERIFIED) return emptyMap()
        return mapOf("region" to region, "languages" to languages, "version" to revision).filterValues { it.isNotEmpty() }
    }
}

/**
 * Reads a game's files once and says which known dump they are: the desktop's `core/identity.py` `Identifier`
 * (issues 1211 and 1272), with the same rules.
 *
 * A cartridge is matched by its data without a header, a zipped one by the ROM inside. A disc is matched track by
 * track: every track its `.cue` or `.gdi` names has to be one track of the same Redump entry, and no track of that
 * entry missing. An `.m3u` is verified when each of its discs is. Compressed images hold other bytes than the dump
 * Redump hashed, so they are not checked and never decompressed. Arcade sets are not identified at all.
 */
class Identifier(val list: DumpList, val cache: DumpCache) {
    private class Known(val stamp: String, val version: String, val answer: Identification)

    /** Answers already matched, by path: the main thread only reads these. */
    private val answers = java.util.concurrent.ConcurrentHashMap<String, Known>()

    fun available(): Boolean = list.available()

    /**
     * The cache entry of [file], read now when it is missing or stale. Without [read], or when reading would take
     * more than [readLimit] bytes, a missing entry stays missing (null). The cache is not saved: the caller saves.
     */
    fun entry(file: File, system: String, extensions: Set<String>, read: Boolean = true, readLimit: Long? = null, active: () -> Boolean = { true }): DumpEntry? {
        val stamp = stamp(file) ?: return null
        val cached = cache.get(file.path)
        if (cached != null && cached.stamp == stamp) return cached
        if (!read || (readLimit != null && readSize(file) > readLimit)) return null
        val entry = read(file, system, extensions, stamp, active).let { if (cached?.filled == true) it.copy(filled = true) else it }
        cache.put(file.path, entry)
        return entry
    }

    /** Whether [file] has no up-to-date entry yet: what the background pass reads. */
    fun needsReading(file: File, system: String): Boolean {
        if (!appliesTo(system) || isCompressed(file)) return false
        val stamp = stamp(file) ?: return false
        return cache.get(file.path)?.stamp != stamp
    }

    /** The [Identification] of the game at [file], reading it when needed; null for a console not identified here. */
    fun identify(file: File, system: String, extensions: Set<String>, read: Boolean = true, readLimit: Long? = null, active: () -> Boolean = { true }): Identification? {
        if (!appliesTo(system)) return null
        val version = list.version()
        if (version.isEmpty() || isCompressed(file) || !file.isFile) return Identification(Identification.Status.NOT_CHECKED)
        val entry = entry(file, system, extensions, read, readLimit, active) ?: return Identification(Identification.Status.PENDING)
        return matched(file.path, entry, version)
    }

    /**
     * The answer a pass already matched for [file], or null. Reads no file and no list, so the main thread may ask:
     * null while the list is not loaded, for a console not identified here, and for a game not matched since it or
     * the list changed. [Identification.Status.NOT_CHECKED] without a list and for a compressed image.
     */
    fun knownAnswer(file: File, system: String): Identification? {
        val version = list.loadedVersion() ?: return null
        if (!appliesTo(system)) return null
        if (version.isEmpty() || isCompressed(file)) return Identification(Identification.Status.NOT_CHECKED)
        val entry = cache.get(file.path) ?: return null
        return answers[file.path]?.takeIf { it.stamp == entry.stamp && it.version == version }?.answer
    }

    private fun matched(path: String, entry: DumpEntry, version: String): Identification {
        answers[path]?.takeIf { it.stamp == entry.stamp && it.version == version }?.let { return it.answer }
        val answer = match(entry)
        answers[path] = Known(entry.stamp, version, answer)
        return answer
    }

    fun isFilled(file: File): Boolean = cache.get(file.path)?.filled == true

    fun markFilled(file: File) = cache.markFilled(file.path)

    /** A rename keeps the file's size and time, so its answer still holds. */
    fun repath(old: File, new: File) {
        answers.remove(old.path)?.let { answers[new.path] = it }
        cache.repath(old.path, new.path)
    }

    fun forget(file: File) {
        answers.remove(file.path)
        cache.forget(file.path)
    }

    // ----- matching ---------------------------------------------------------

    fun match(entry: DumpEntry): Identification = when (entry.kind) {
        DumpKind.FILE -> matchFile(entry.system, entry.hashes)
        DumpKind.DISC -> matchDisc(entry.system, entry.tracks)
        DumpKind.SET -> {
            val each = entry.discs.map { matchDisc(entry.system, it) }
            if (each.isNotEmpty() && each.all { it.status == Identification.Status.VERIFIED }) each[0] else unknown()
        }
        DumpKind.NONE -> Identification(Identification.Status.NOT_CHECKED)
    }

    private fun matchFile(system: String, hashes: List<DumpHash>): Identification {
        for (hash in hashes) {
            for ((id, listed) in list.dumpsWithFile(system, hash.size, hash.crc32, 1)) {
                if (sha1Agrees(hash.sha1, listed)) return list.describe(id)
            }
        }
        return unknown()
    }

    /** The dump whose tracks are exactly these, each once. */
    private fun matchDisc(system: String, tracks: List<DumpHash?>): Identification {
        if (tracks.isEmpty() || tracks.any { it == null }) return unknown()
        val first = tracks[0]!!
        for ((id, listed) in list.dumpsWithFile(system, first.size, first.crc32, tracks.size)) {
            if (!sha1Agrees(first.sha1, listed)) continue
            if (sameTracks(tracks.filterNotNull(), list.filesOf(id))) return list.describe(id)
        }
        return unknown()
    }

    private fun sameTracks(tracks: List<DumpHash>, listed: List<DumpHash>): Boolean {
        val left = listed.toMutableList()
        for (t in tracks) {
            val at = left.indexOfFirst { it.size == t.size && it.crc32.equals(t.crc32, ignoreCase = true) && sha1Agrees(t.sha1, it.sha1) }
            if (at < 0) return false
            left.removeAt(at)
        }
        return left.isEmpty()
    }

    private fun unknown() = Identification(Identification.Status.UNKNOWN)

    private fun sha1Agrees(mine: String?, listed: String?): Boolean =
        mine.isNullOrEmpty() || listed.isNullOrEmpty() || mine.equals(listed, ignoreCase = true)

    companion object {
        /** Images whose bytes are not the dump's: compared with nothing, never read. */
        val COMPRESSED_EXTENSIONS = setOf("chd", "rvz", "ciso", "cso", "pbp", "cdi", "gcz", "wbfs", "7z", "rar")

        /** How many sheets deep an `.m3u` may point (an `.m3u` of `.cue`). */
        private const val SHEET_DEPTH = 2

        fun isCompressed(file: File): Boolean = file.extension.lowercase() in COMPRESSED_EXTENSIONS

        /** Whether games of [system] are identified here at all: not arcade sets. */
        fun appliesTo(system: String?): Boolean = !system.isNullOrEmpty() && system != "ARCADE"

        /** What changes when a game's files do, or null when the file is gone. */
        internal fun stamp(file: File, depth: Int = SHEET_DEPTH): String? {
            if (!file.isFile) return null
            val parts = mutableListOf("${file.lastModified()}:${file.length()}")
            if (depth > 0 && DiscSheets.isSheet(file)) {
                for (listed in DiscSheets.listed(file)) parts += listed?.let { stamp(it, depth - 1) } ?: "-"
            }
            return parts.joinToString("|")
        }

        /** How many bytes identifying the game at [file] reads. */
        internal fun readSize(file: File, depth: Int = SHEET_DEPTH): Long {
            if (!file.isFile) return 0
            if (depth > 0 && DiscSheets.isSheet(file)) return DiscSheets.listed(file).filterNotNull().sumOf { readSize(it, depth - 1) }
            return file.length()
        }

        private fun trackHash(track: File, active: () -> Boolean): DumpHash? = DumpHashing.of(track, null, emptySet(), active).firstOrNull()

        private fun discTracks(sheet: File, active: () -> Boolean): List<DumpHash?> =
            DiscSheets.listed(sheet).map { track -> track?.let { trackHash(it, active) } }

        /** The cache entry of the game at [file]: what its files hash to. */
        internal fun read(file: File, system: String, extensions: Set<String>, stamp: String, active: () -> Boolean): DumpEntry {
            val ext = file.extension.lowercase()
            if (ext == "m3u") {
                val discs = mutableListOf<List<DumpHash?>>()
                for (disc in DiscSheets.listed(file)) {
                    val discExt = disc?.extension?.lowercase()
                    discs += when (discExt) {
                        in DiscSheets.TRACK_SHEETS -> discTracks(disc!!, active)
                        "iso", "bin" -> listOf(trackHash(disc!!, active))
                        else -> return DumpEntry(stamp, DumpKind.NONE, system)
                    }
                }
                return DumpEntry(stamp, DumpKind.SET, system, discs = discs)
            }
            if (ext in DiscSheets.TRACK_SHEETS) return DumpEntry(stamp, DumpKind.DISC, system, tracks = discTracks(file, active))
            val hashes = DumpHashing.of(file, system, extensions, active)
            if (hashes.isEmpty()) return DumpEntry(stamp, DumpKind.NONE, system)
            return DumpEntry(stamp, DumpKind.FILE, system, hashes = hashes)
        }
    }
}
