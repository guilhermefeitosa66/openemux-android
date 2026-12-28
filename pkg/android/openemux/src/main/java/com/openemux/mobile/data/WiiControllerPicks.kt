package com.openemux.mobile.data

import org.json.JSONObject
import java.io.File

/**
 * The Wii controller picked in game for one game (issue 1519), on its way to the library, the way [ShaderPicks] carries
 * shaders: the game runs in the `:game` process and the library's metadata lives in the main one, which saves it whole.
 * One small file per pick, written aside and renamed into place, so no lock is needed between the two processes; the
 * main process folds them into the game's [RomMeta.wiiController] ([Library.absorbWiiControllerPicks]).
 */
object WiiControllerPicks {
    data class Pick(val romKey: String, val choice: String, val at: Long)

    private const val EXT = "pick"
    private const val STALE_TMP_MS = 60_000L

    /** Saves the Controller [choice] (a device or Automatic) as the pick for [romKey]; false when it could not be written (the game goes on regardless). */
    fun record(dir: File, romKey: String, choice: String, at: Long = System.currentTimeMillis()): Boolean = runCatching {
        dir.mkdirs()
        val name = "$at-${System.nanoTime()}"
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(JSONObject().put("rom", romKey).put("choice", choice).put("at", at).toString())
        if (!tmp.renameTo(File(dir, "$name.$EXT"))) {
            tmp.delete()
            error("rename failed")
        }
    }.isSuccess

    /**
     * Takes every complete pick out of [dir], oldest first, so applying them in order leaves the newest one per ROM.
     * A file that does not read as a pick is dropped too, and so is a .tmp abandoned by a killed write, so nothing piles
     * up; a write still in flight is left alone.
     */
    fun drain(dir: File, now: Long = System.currentTimeMillis()): List<Pick> {
        // A write is a few milliseconds: a .tmp this old was left by a game process killed mid-write.
        dir.listFiles { f -> f.isFile && f.extension == "tmp" && now - f.lastModified() > STALE_TMP_MS }.orEmpty().forEach { it.delete() }
        val files = dir.listFiles { f -> f.isFile && f.extension == EXT }.orEmpty()
        return files.mapNotNull { f ->
            val pick = runCatching {
                val json = JSONObject(f.readText())
                Pick(json.getString("rom"), json.getString("choice"), json.getLong("at"))
            }.getOrNull()
            f.delete()
            pick?.let { it to f.name }
        }.sortedWith(compareBy({ it.first.at }, { it.second })).map { it.first }
    }
}
