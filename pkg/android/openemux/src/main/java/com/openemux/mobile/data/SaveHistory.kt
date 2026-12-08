package com.openemux.mobile.data

import com.openemux.mobile.share.Units
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Why a copy of a game's battery save was kept (issue 1175). */
enum class SaveCopyReason(val id: String) {
    AFTER_PLAY("after-play"),
    BEFORE_PLAY("before-play"),
    BEFORE_RESTORE("before-restore"),
    BEFORE_IMPORT("before-import"),
    BEFORE_RECEIVE("before-receive"),
    BEFORE_BACKUP("before-backup"),
    BEFORE_PREVIOUS("before-previous");

    companion object {
        fun of(id: String?): SaveCopyReason? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One kept copy of a game's battery save: its files ([files], name to SHA-256), when and why it was kept, and how
 * long the session that wrote it was ([sessionSeconds], after a session only).
 */
data class SaveCopy(
    val dir: File,
    val time: Long,
    val reason: SaveCopyReason,
    val sessionSeconds: Long?,
    val files: Map<String, String>,
    val size: Long,
)

/**
 * A history of each game's battery save (issue 1175, the Android side of the desktop's issue 1168): a copy is kept
 * after a session that changed it, before a launch when it changed outside the app, and before anything the app does
 * overwrites it (an import, a save received over Share nearby, a backup restore, a restore from here). The newest
 * [limit] copies of a game are kept, in the app's private storage (`save-history/<console>/<save stem>/<time>/`), so a
 * backup restore never takes them away.
 *
 * A copy is only kept when the save differs from the newest copy: a session that changed nothing adds none.
 */
class SaveHistory(
    private val paths: Paths,
    val limit: Int = LIMIT,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun dir(console: Console, stem: String) = File(paths.internal, "$FOLDER/${console.id}/$stem")

    /** The battery save files of the game whose save stem is [stem], as [GameFiles.saves] finds them. */
    fun saves(console: Console, stem: String): List<File> = batterySaves(paths.saves(console), stem, console)

    /** The kept copies, newest first. */
    fun copies(console: Console, stem: String): List<SaveCopy> =
        dir(console, stem).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.mapNotNull(::read).orEmpty()
            .sortedWith(compareByDescending<SaveCopy> { it.time }.thenByDescending { it.dir.name })

    /**
     * Keeps a copy of the game's save, unless there is none or the newest copy already holds it. Returns the copy
     * kept, null when none was.
     */
    fun snapshot(console: Console, stem: String, reason: SaveCopyReason, sessionSeconds: Long? = null): SaveCopy? =
        synchronized(LOCK) { keep(console, stem, reason, sessionSeconds, null) }

    /** [snapshot], never pruning [protect]: the copy a restore is about to read. */
    private fun keep(console: Console, stem: String, reason: SaveCopyReason, sessionSeconds: Long?, protect: File?): SaveCopy? {
        val files = saves(console, stem)
        if (files.isEmpty()) return null
        val hashes = files.associate { it.name to sha256(it) }
        if (copies(console, stem).firstOrNull()?.files == hashes) return null
        val home = dir(console, stem).apply { mkdirs() }
        val time = now()
        val name = uniqueName(home, STAMP.get()!!.format(Date(time)))
        val part = File(home, ".$name.part").apply { deleteRecursively(); mkdirs() }
        try {
            files.forEach { it.copyTo(File(part, it.name), overwrite = true) }
            File(part, ENTRY).writeText(
                JSONObject().apply {
                    put("time", time)
                    put("reason", reason.id)
                    sessionSeconds?.let { put("session", it) }
                    put("files", JSONArray().apply { hashes.forEach { (n, h) -> put(JSONObject().put("name", n).put("sha256", h)) } })
                }.toString()
            )
            val target = File(home, name)
            if (!part.renameTo(target)) throw java.io.IOException("cannot keep $target")
        } finally {
            part.deleteRecursively()
        }
        prune(console, stem, protect)
        return copies(console, stem).firstOrNull { it.dir.name == name }
    }

    /**
     * Puts [copy] back as the game's save: the current save is kept first, as a copy of its own, so this can be undone.
     * The current save's files the copy does not have go (they are in the copy just kept).
     */
    fun restore(console: Console, stem: String, copy: SaveCopy): Unit = synchronized(LOCK) {
        // The copy being put back is never the one the pruning takes, even as the oldest of a full history.
        keep(console, stem, SaveCopyReason.BEFORE_RESTORE, null, copy.dir)
        val saves = paths.saves(console).apply { mkdirs() }
        for (name in copy.files.keys) {
            val tmp = File(saves, ".$name.restore")
            File(copy.dir, name).copyTo(tmp, overwrite = true)
            val target = File(saves, name)
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw java.io.IOException("cannot restore $target")
            }
        }
        saves(console, stem).filter { it.name !in copy.files }.forEach { it.delete() }
    }

    /** The game's history now belongs to [newStem]: a rename (RomRenamer). */
    fun renamed(console: Console, oldStem: String, newStem: String): Unit = synchronized(LOCK) { renamedLocked(console, oldStem, newStem) }

    private fun renamedLocked(console: Console, oldStem: String, newStem: String) {
        val from = dir(console, oldStem)
        if (!from.isDirectory || oldStem == newStem) return
        val to = dir(console, newStem)
        if (to.exists()) to.deleteRecursively()
        if (!from.renameTo(to)) {
            from.copyRecursively(to, overwrite = true)
            from.deleteRecursively()
        }
        // Each copy's files carry the old stem: rename them too, and the names in its entry.
        to.listFiles()?.filter { it.isDirectory }?.forEach { copyDir ->
            val copy = read(copyDir) ?: return@forEach
            val names = copy.files.keys.associateWith { n -> if (n.startsWith("$oldStem.")) newStem + n.substring(oldStem.length) else n }
            names.forEach { (old, new) -> if (old != new) File(copyDir, old).renameTo(File(copyDir, new)) }
            val json = JSONObject(File(copyDir, ENTRY).readText())
            json.put("files", JSONArray().apply { copy.files.forEach { (n, h) -> put(JSONObject().put("name", names.getValue(n)).put("sha256", h)) } })
            File(copyDir, ENTRY).writeText(json.toString())
        }
    }

    /** Copies of every game in [roms], before something replaces all saves at once (a backup restore). */
    fun snapshotAll(roms: List<Rom>, reason: SaveCopyReason) {
        roms.forEach { rom -> runCatching { snapshot(rom.console, rom.baseName, reason) } }
    }

    private fun prune(console: Console, stem: String, protect: File?) {
        val all = copies(console, stem)
        val extra = all.size - limit
        if (extra <= 0) return
        all.asReversed().filter { it.dir != protect }.take(extra).forEach { it.dir.deleteRecursively() }
    }

    private fun read(dir: File): SaveCopy? = runCatching {
        val json = JSONObject(File(dir, ENTRY).readText())
        val list = json.getJSONArray("files")
        val files = (0 until list.length()).associate { list.getJSONObject(it).let { f -> f.getString("name") to f.getString("sha256") } }
        SaveCopy(
            dir, json.getLong("time"), SaveCopyReason.of(json.optString("reason")) ?: SaveCopyReason.AFTER_PLAY,
            if (json.has("session")) json.getLong("session") else null, files,
            files.keys.sumOf { File(dir, it).length() },
        )
    }.getOrNull()

    private fun uniqueName(home: File, stamp: String): String {
        var name = stamp
        var n = 1
        while (File(home, name).exists()) name = "$stamp-${n++}"
        return name
    }

    companion object {
        /** Copies kept per game. */
        const val LIMIT = 10
        const val FOLDER = "save-history"

        /**
         * Every instance shares it: each caller makes its own SaveHistory (the launcher, the shelf, Game files, a
         * receive), and two snapshots of one game at once would both pass the "newest copy" check.
         */
        private val LOCK = Any()
        private const val ENTRY = "entry.json"

        private val STAMP = ThreadLocal.withInitial {
            SimpleDateFormat("yyyyMMdd'T'HHmmss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** The battery saves in [dir] of the game whose save stem is [stem]: `<stem>.<suffix>` only, so "Foo.Bros.srm" stays another game's. */
fun batterySaves(dir: File, stem: String, console: Console): List<File> =
    dir.listFiles().orEmpty().filter { file ->
        val name = file.name
        val rest = if (name.startsWith(stem)) name.substring(stem.length) else null
        file.isFile && rest != null && rest.startsWith('.') && rest.count { it == '.' } == 1 &&
            Units.isBatterySave(name, stem, console)
    }.sortedBy { it.name }
