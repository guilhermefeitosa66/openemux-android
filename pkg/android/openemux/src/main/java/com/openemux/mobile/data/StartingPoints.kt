package com.openemux.mobile.data

import com.openemux.mobile.share.Units
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * A save state pinned under its game with a name (issue 1261, the desktop's issue 1215): a copy of the state, so
 * overwriting or deleting the slot it came from never changes it. [rom] is the game's library key.
 */
data class StartingPoint(
    val id: String,
    val dir: File,
    val name: String,
    val rom: String,
    val created: Long,
    val core: String,
) {
    val state: File get() = File(dir, StartingPoints.STATE)

    /** The state's picture, when it had one. */
    val screenshot: File? get() = File(dir, StartingPoints.SCREENSHOT).takeIf { it.isFile }
}

/**
 * The starting points under [root] (`<external>/starting-points`): one folder per console, one per point in it, with
 * `meta.json`, `state` and an optional `screenshot.png`, as on the desktop. Kept apart from the states folder, which
 * lists anything named like a state. No Context, so the pause sheet's process and the JVM tests use it as is.
 */
class StartingPoints(val root: File) {

    private fun consoleDir(consoleId: String) = File(root, consoleId)

    /** Pins a copy of [state] (and its [thumb]) for the game [romKey] under [name]; throws IOException when it can't. */
    fun create(
        consoleId: String, romKey: String, state: File, thumb: File?, name: String, core: String,
        now: Long = System.currentTimeMillis(), id: String = UUID.randomUUID().toString().replace("-", ""),
    ): StartingPoint {
        if (!state.isFile) throw IOException("${state.name} is not there")
        val dir = File(consoleDir(consoleId), id)
        if (!dir.mkdirs()) throw IOException("could not make ${dir.name}")
        try {
            state.copyTo(File(dir, STATE), overwrite = true)
            if (thumb != null && thumb.isFile) runCatching { thumb.copyTo(File(dir, SCREENSHOT), overwrite = true) }
            val point = StartingPoint(id, dir, cleanName(name).ifEmpty { id }, romKey, now, core)
            write(point)
            return point
        } catch (e: IOException) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** The game's starting points, oldest first; a folder whose meta can't be read, or with no state, is left out. */
    fun list(consoleId: String, romKey: String): List<StartingPoint> =
        all(consoleId).filter { it.rom == romKey }.sortedWith(compareBy({ it.created }, { it.id }))

    private fun all(consoleId: String): List<StartingPoint> =
        consoleDir(consoleId).listFiles().orEmpty().filter { it.isDirectory }.mapNotNull(::read)

    /** [point] under [name]; null when the name is empty or the meta can't be written. */
    fun rename(point: StartingPoint, name: String): StartingPoint? {
        val clean = cleanName(name)
        if (clean.isEmpty()) return null
        val renamed = point.copy(name = clean)
        return runCatching { write(renamed) }.map { renamed }.getOrNull()
    }

    /** Removes [point]; whether it is gone. The state it was made from is not touched. */
    fun delete(point: StartingPoint): Boolean = point.dir.deleteRecursively() || !point.dir.exists()

    /** The points of [oldKey] belong to [newKey] now (a renamed game); how many moved. */
    fun repath(oldKey: String, newKey: String): Int {
        if (oldKey == newKey) return 0
        var moved = 0
        for (point in all(consoleOf(oldKey))) {
            if (point.rom != oldKey) continue
            if (runCatching { write(point.copy(rom = newKey)) }.isSuccess) moved++
        }
        return moved
    }

    /** Removes the points of the games [keys] names (deleted games). */
    fun forget(keys: Set<String>) {
        for (console in keys.map(::consoleOf).toSet()) {
            all(console).filter { it.rom in keys }.forEach { delete(it) }
        }
    }

    private fun write(point: StartingPoint) {
        val json = JSONObject()
            .put("version", 1)
            .put("name", point.name)
            .put("rom", point.rom)
            .put("created", point.created)
            .put("core", point.core)
        val target = File(point.dir, META)
        val tmp = File(point.dir, "$META.tmp")
        tmp.writeText(json.toString(2))
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("could not write ${target.path}")
        }
    }

    private fun read(dir: File): StartingPoint? {
        if (!File(dir, STATE).isFile) return null
        val json = runCatching { JSONObject(File(dir, META).readText()) }.getOrNull() ?: return null
        val rom = json.optString("rom")
        if (rom.isEmpty()) return null
        return StartingPoint(dir.name, dir, json.optString("name").ifEmpty { dir.name }, rom, json.optLong("created"), json.optString("core"))
    }

    companion object {
        const val STATE = "state"
        const val SCREENSHOT = "screenshot.png"
        const val META = "meta.json"
        const val MAX_NAME = 80

        /** A name as kept: whitespace runs as one space, trimmed, at most [MAX_NAME] characters. */
        fun cleanName(raw: String): String = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(MAX_NAME).trim()

        /** The console part of a library key ("SFC/Game.sfc" → "SFC"). */
        fun consoleOf(key: String): String = key.substringBefore('/')
    }
}

/**
 * Where a starting point plays (issue 1261): a sandbox holding copies of the game's battery saves and the pinned state,
 * which the engine is pointed at instead of the real folders, so nothing a session does reaches the game's own saves
 * or its auto state. Nothing is ever copied back. [dir] is wiped by the next launch.
 */
class PointSandbox(val dir: File) {
    val states = File(dir, "states")
    private val baseline = File(dir, BASELINE)

    /**
     * Fills the sandbox for [point] of the game whose save stem is [stem]: [saves] (the game's battery saves) copied in,
     * the point's state staged as slot 0, and the copies' checksums kept to compare after the session.
     */
    fun prepare(point: StartingPoint, stem: String, saves: List<File>) {
        dir.deleteRecursively()
        if (!states.mkdirs()) throw IOException("could not make ${states.path}")
        for (save in saves) save.copyTo(File(dir, save.name), overwrite = true)
        // Slot 0 is the file with no number, as RetroArch names it (Units.stateFileName).
        point.state.copyTo(File(states, Units.stateFileName(stem, 0)), overwrite = true)
        baseline.writeText(JSONObject(hashes()).toString())
    }

    /** The config keys that point the engine at the sandbox, with no auto state written or read, and slot 0 current. */
    fun configKeys(): Map<String, String> = mapOf(
        "savefile_directory" to dir.absolutePath,
        "savestate_directory" to states.absolutePath,
        "savestate_auto_save" to "false",
        "savestate_auto_load" to "false",
        "state_slot" to "0",
    )

    /** Whether the session saved in game: a battery save the sandbox holds now differs from (or is missing in) the baseline. */
    fun changed(): Boolean {
        val before = runCatching { JSONObject(baseline.readText()) }.getOrNull() ?: return false
        val now = hashes()
        val keys = before.keys().asSequence().toSet()
        return now.keys != keys || now.any { (name, hash) -> before.optString(name) != hash }
    }

    private fun hashes(): Map<String, String> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name != BASELINE }.associate { it.name to SaveHistory.sha256(it) }

    private companion object {
        const val BASELINE = "baseline.json"
    }
}
