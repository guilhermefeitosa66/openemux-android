package com.openemux.mobile.data

import org.json.JSONObject
import java.io.File

/**
 * Graphics settings changed in game (issue 1531), on their way to the library, the way [ShaderPicks] carries shaders:
 * the game runs in the `:game` process and the library's metadata lives in the main one, which saves it whole. One
 * small file per pick, written aside and renamed into place, so no lock is needed between the two processes; the main
 * process folds them in ([Library.absorbGraphicsPicks]).
 *
 * A pick's [Pick.target] is a game ([ROM] + its library key) or a whole console ([CONSOLE] + its id, *Apply to all*);
 * its values are core option keys to values, null clearing one back to what is under it.
 */
object GraphicsPicks {
    data class Pick(val target: String, val values: Map<String, String?>, val at: Long)

    const val ROM = "rom:"
    const val CONSOLE = "console:"

    private const val EXT = "pick"
    private const val STALE_TMP_MS = 60_000L

    fun rom(key: String) = ROM + key
    fun console(console: Console) = CONSOLE + console.id

    /** Saves [values] as the pick for [target]; false when it could not be written (the game goes on regardless). */
    fun record(dir: File, target: String, values: Map<String, String?>, at: Long = System.currentTimeMillis()): Boolean = runCatching {
        dir.mkdirs()
        val name = "$at-${System.nanoTime()}"
        val tmp = File(dir, "$name.tmp")
        val json = JSONObject()
        values.forEach { (k, v) -> json.put(k, v ?: JSONObject.NULL) }
        tmp.writeText(JSONObject().put("target", target).put("values", json).put("at", at).toString())
        if (!tmp.renameTo(File(dir, "$name.$EXT"))) {
            tmp.delete()
            error("rename failed")
        }
    }.isSuccess

    /**
     * Takes every complete pick out of [dir], oldest first, so applying them in order leaves the newest value of each
     * setting. A file that does not read as a pick is dropped too, and so is a .tmp abandoned by a killed write, so
     * nothing piles up; a write still in flight is left alone.
     */
    fun drain(dir: File, now: Long = System.currentTimeMillis()): List<Pick> {
        // A write is a few milliseconds: a .tmp this old was left by a game process killed mid-write.
        dir.listFiles { f -> f.isFile && f.extension == "tmp" && now - f.lastModified() > STALE_TMP_MS }.orEmpty().forEach { it.delete() }
        val files = dir.listFiles { f -> f.isFile && f.extension == EXT }.orEmpty()
        return files.mapNotNull { f ->
            val pick = runCatching {
                val json = JSONObject(f.readText())
                val values = json.getJSONObject("values")
                Pick(
                    json.getString("target").also { require(it.startsWith(ROM) || it.startsWith(CONSOLE)) },
                    values.keys().asSequence().associateWith { k -> if (values.isNull(k)) null else values.getString(k) },
                    json.getLong("at"),
                )
            }.getOrNull()
            f.delete()
            pick?.let { it to f.name }
        }.sortedWith(compareBy({ it.first.at }, { it.second })).map { it.first }
    }
}
