package com.openemux.mobile.data

import com.openemux.mobile.share.parseCoreInfo
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The longest version a core's label shows; a longer one (a git hash, a dated build) is cut with "…". */
private const val VERSION_MAX = 16

/**
 * How a core is named wherever it is listed or chosen (issue 1406): its name, one space and its version with a
 * lowercase "v", "melonDS v1.1". A version that already starts with a "v" or "V" is not prefixed again, one that
 * starts with neither a digit nor a "v" ("Git") is shown as given, and a missing one leaves the name alone.
 */
fun coreLabel(name: String, version: String): String {
    val given = version.trim()
    if (given.isEmpty() || given.equals("null", ignoreCase = true)) return name
    val shown = if (given[0].isDigit()) "v$given" else given
    val cut = if (shown.length > VERSION_MAX) shown.take(VERSION_MAX - 1) + "…" else shown
    return "$name $cut"
}

/**
 * Each core's `display_version`, from its libretro `.info` in [Paths.info], read once and kept until [invalidate]:
 * [Setup] calls it whenever a core or the info files change, so a label follows an update without a restart.
 */
class CoreVersions(private val paths: Paths, private val read: (File) -> String = File::readText) {
    private val versions = ConcurrentHashMap<String, String>()

    /** Moves on every [invalidate]: a read that began before one is not kept, so an update's version is never lost. */
    private var generation = 0L

    /** [core]'s version, "" when its `.info` is missing, unreadable or has none. */
    fun versionOf(core: CoreDef): String {
        versions[core.id]?.let { return it }
        val started = synchronized(this) { generation }
        val version = try {
            parseCoreInfo(read(File(paths.info, "${core.stem}.info"))).version
        } catch (_: IOException) {
            ""
        }
        synchronized(this) { if (started == generation) versions.putIfAbsent(core.id, version) }
        return version
    }

    /** [core]'s name with its version, as [coreLabel] writes it. */
    fun label(core: CoreDef): String = coreLabel(core.name, versionOf(core))

    fun invalidate() = synchronized(this) {
        generation++
        versions.clear()
    }
}
