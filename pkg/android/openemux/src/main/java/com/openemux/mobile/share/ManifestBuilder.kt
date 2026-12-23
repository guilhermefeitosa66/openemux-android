package com.openemux.mobile.share

import android.util.Log
import com.openemux.mobile.data.CartColors
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Covers
import com.openemux.mobile.data.VmuCards
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SHADERS
import com.openemux.mobile.data.biosFilesIn
import com.openemux.mobile.data.isPatch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A game left out of a manifest, and why ([SkipReason]). */
data class Excluded(val romKey: String, val reason: String)

/** Where a battery save item comes from (issue 1260): its game's console and main ROM file, and its suffix there. */
data class SaveSource(val console: String, val rom: File, val suffix: String)

/**
 * The manifest to offer, the file behind each item id, and the games left out. [mains] names the main ROM file each
 * game was built from (a saves-only game has no ROM item to say so) and [saves] where each battery save comes from,
 * for the sync record (issue 1260). [roms] is the library's game behind each game id, whose play time a transfer
 * merges (issue 1417).
 */
class BuiltManifest(
    val json: JSONObject,
    val sources: Map<String, File>,
    val excluded: List<Excluded>,
    val mains: Map<String, File> = emptyMap(),
    val saves: Map<String, SaveSource> = emptyMap(),
    val roms: Map<String, Rom> = emptyMap(),
)

/**
 * The sending side: a selection of games becomes the manifest of spec §10 —
 * each game's ROM unit, its battery saves, its states tagged with the core
 * that made them, its local cover and label, and its own settings; the first
 * game of each console also carries that console's catalog BIOS from the
 * system folder (#678), once. Hashing
 * reads every file up to [hashLimit] that [hashes] does not remember, so this
 * runs off the main thread; [cancelled] is checked between files and between
 * chunks.
 */
class ManifestBuilder(
    private val library: ShareLibrary,
    private val cores: CoreIdentities = CoreIdentities(library.paths),
    private val hashLimit: Long = HASH_LIMIT,
    private val onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    private val cancelled: () -> Boolean = { false },
    private val hashes: HashCache = HashCache.of(library.paths),
) {
    private class GameFile(
        val kind: String,
        val file: File,
        val role: String? = null,
        val state: JSONObject? = null,
        val name: String = file.name,
    )

    fun build(roms: List<Rom>): BuiltManifest {
        val games = JSONArray()
        val sources = linkedMapOf<String, File>()
        val mains = linkedMapOf<String, File>()
        val saves = linkedMapOf<String, SaveSource>()
        val built = linkedMapOf<String, Rom>()
        /** Played right now: its play time is still being counted, so none travels (issue 1417). */
        val playing = library.playing().map { it.absoluteFile }.toSet()
        val excluded = mutableListOf<Excluded>()
        val toHash = mutableListOf<JSONObject>()
        var count = 0
        var totalSize = 0L
        /** Consoles whose BIOS a game already carries: they travel once. */
        val carried = mutableSetOf<String>()
        for (rom in roms) {
            if (rom.isPatch) {
                excluded += Excluded(rom.key, SkipReason.PATCH_GAME)
                continue
            }
            val unit = Units.collectUnit(rom.file)
            if (unit == null) {
                excluded += Excluded(rom.key, SkipReason.UNIT_INCOMPLETE)
                continue
            }
            val files = gameFiles(rom, unit).toMutableList()
            if (!files.all { Units.isReceivableName(it.file.name) }) {
                excluded += Excluded(rom.key, SkipReason.INVALID_ITEM)
                continue
            }
            if (count + files.size > ShareProtocol.MAX_ITEMS) {
                excluded += Excluded(rom.key, SkipReason.TOO_MANY_ITEMS)
                continue
            }
            if (rom.console.id !in carried) {
                // The BIOS never cost the game its place: when they do not fit, the next game of the console takes them.
                val bios = biosFiles(rom)
                if (count + files.size + bios.size <= ShareProtocol.MAX_ITEMS) {
                    files += bios
                    carried += rom.console.id
                }
            }
            count += files.size
            val gameId = "g${games.length() + 1}"
            val items = JSONArray()
            mains[gameId] = unit.main
            built[gameId] = rom
            val stem = unit.main.nameWithoutExtension
            files.forEachIndexed { index, file ->
                val size = file.file.length()
                val item = JSONObject().put("id", "${gameId}i${index + 1}").put("kind", file.kind)
                    .put("name", file.name).put("size", size).put("mtime", file.file.lastModified() / 1000)
                if (file.role != null && unit.multi) item.put("part", JSONObject().put("unit", gameId).put("role", file.role))
                file.state?.let { item.put("state", it) }
                items.put(item)
                sources[item.getString("id")] = file.file
                totalSize += size
                if (file.kind == Item.BATTERY_SAVE) {
                    // A Dreamcast card named after the disc is keyed by its whole name, as the receiver keys it.
                    val suffix = if (file.name.startsWith("$stem.")) file.name.substring(stem.length) else file.name
                    saves[item.getString("id")] = SaveSource(rom.console.id, unit.main, suffix)
                }
                // A save or a state is always compared by content (issue 1260): it carries its hash whatever its size.
                if (size <= hashLimit || file.kind == Item.BATTERY_SAVE || file.kind == Item.STATE) toHash += item
            }
            val game = JSONObject().put("id", gameId).put("console", rom.console.id).put("title", rom.title).put("items", items)
            metadata(rom, rom.file.absoluteFile !in playing)?.let { game.put("metadata", it) }
            games.put(game)
        }
        hash(toHash, sources)
        val json = JSONObject().put("games", games).put("total_size", totalSize).put("file_count", count)
        return BuiltManifest(json, sources, excluded, mains, saves, built)
    }

    private fun gameFiles(rom: Rom, unit: Units.UnitFiles): List<GameFile> {
        val files = unit.parts.map { (file, role) -> GameFile(Item.ROM, file, role = role) }.toMutableList()
        val stem = unit.main.nameWithoutExtension
        val paths = library.paths
        val cards = if (rom.console == Console.DC) VmuCards(paths).cards(stem) else emptyList()
        // A Dreamcast game's own memory card goes with it (issue 1260), under the name Flycast gave it.
        (paths.saves(rom.console).listFiles().orEmpty().filter { it.isFile && Units.isBatterySave(it.name, stem, rom.console) } + cards)
            .distinctBy { it.name }.sortedBy { it.name }.forEach { files += GameFile(Item.BATTERY_SAVE, it) }
        val identity = cores.identityOf(library.effectiveCore(rom))
        library.states(rom).sortedBy { if (it.isAuto) Int.MAX_VALUE else it.slot }.forEach { state ->
            val slot: Any = if (state.isAuto) Units.AUTO_SLOT_WIRE else state.slot
            files += GameFile(
                Item.STATE, state.file,
                state = JSONObject().put("core", identity.corename).put("core_version", identity.version).put("slot", slot),
            )
        }
        Covers.localCover(paths, rom.console, stem)?.let { files += GameFile(Item.COVER, it) }
        File(paths.labels(rom.console), "$stem.png").takeIf { it.isFile }?.let { files += GameFile(Item.LABEL, it) }
        return files
    }

    /** The console's catalog BIOS in the system folder, under the catalog's spelling (the one a core opens). */
    private fun biosFiles(rom: Rom): List<GameFile> =
        biosFilesIn(library.paths.system, rom.console).map { (name, file) -> GameFile(Item.BIOS, file, name = name) }

    /**
     * Only what this game sets for itself: the console's defaults belong to the receiver. Its play time always, 0
     * included (issue 1417), unless the game is running here ([withPlaytime] false).
     */
    private fun metadata(rom: Rom, withPlaytime: Boolean): JSONObject? {
        val meta = library.romMeta(rom.key)
        val json = JSONObject()
        // What the player knows about the game (issue 1028), as the desktop sends it: only the fields with a value.
        if (GameInfo.cleanFields(meta.info).isNotEmpty()) json.put("info", GameInfo.toJson(meta.info))
        if (meta.favorite) json.put("favorite", true)
        // A named shell or a free colour (issue 1146): the desktop takes both.
        CartColors.shareable(meta.color)?.let { json.put("cartridge_color", it) }
        meta.core?.let { id -> rom.console.cores.firstOrNull { it.id == id } }
            ?.let { cores.identityOf(it).corename }?.takeIf { it.isNotEmpty() }?.let { json.put("core", it) }
        meta.shader?.takeIf { shader -> SHADERS.any { it.id == shader } }?.let { json.put("shader", it) }
        if (withPlaytime) json.put("playtime_seconds", library.playtimeSeconds(rom).coerceIn(0L, SaveSync.MAX_PLAY_SECONDS))
        return json.takeIf { it.length() > 0 }
    }

    private fun hash(items: List<JSONObject>, sources: Map<String, File>) {
        val total = items.sumOf { it.getLong("size") }
        var done = 0L
        val buffer = ByteArray(HASH_CHUNK)
        for (item in items) {
            checkCancelled()
            val source = sources.getValue(item.getString("id"))
            // As the file is now, before it is read: a file that changes while it is read is not remembered.
            val size = item.getLong("size")
            val mtime = source.lastModified()
            val remembered = hashes.lookup(source.path, size, mtime)
            if (remembered != null) {
                item.put("sha256", remembered)
                done += size
                onProgress(done, total)
                continue
            }
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                source.inputStream().use { input ->
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "share manifest: ${item.getString("name")} could not be read", e)
                throw ShareError(ErrorCode.SOURCE_CHANGED, "${item.getString("name")} could not be read")
            }
            val sha256 = digest.digest().toHex()
            item.put("sha256", sha256)
            if (source.length() == size && source.lastModified() == mtime) hashes.put(source.path, size, mtime, sha256)
        }
        hashes.save()
        Log.i(TAG, "share manifest: ${hashes.misses} files hashed, ${hashes.hits} remembered")
    }

    private fun checkCancelled() {
        if (cancelled()) throw ShareError(ErrorCode.CANCELLED, "cancelled while hashing")
    }

    companion object {
        /** Items up to this size carry a sha256; bigger ones rely on TLS and an exact length. */
        const val HASH_LIMIT = 64L * 1024 * 1024
        const val HASH_CHUNK = 1024 * 1024
    }
}
