package com.openemux.mobile.data

import android.content.Context
import android.os.Environment
import android.util.Log
import com.openemux.mobile.data.metadata.LookupRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Every directory the frontend and the RetroArch engine share. [base] is the
 * app's external files folder, [internal] its private one; the plain
 * constructor lets the JVM tests build the same layout in a temp folder.
 */
class Paths(val base: File, val internal: File) {
    constructor(context: Context) : this(context.getExternalFilesDir(null) ?: context.filesDir, context.filesDir)

    /** Where every console's ROM folder goes; a console's own is made only when something is put in it (issue 1152). */
    val romsRoot = File(base, "roms")
    fun roms(console: Console) = File(romsRoot, console.id)
    fun states(console: Console) = File(base, "states/${console.id}")
    fun saves(console: Console) = File(base, "saves/${console.id}")
    val system = File(base, "system")
    val screenshots = File(base, "screenshots")
    val playtime = File(base, "playtime")
    /** Save states pinned as named ways into their games (issue 1261), one folder per console. */
    val startingPoints = File(base, "starting-points")
    val cores = File(internal, "cores")
    val info = File(internal, "info")
    val shaders = File(internal, "shaders")
    /** RetroArch's assets directory: the fonts and icons of its menu and notifications (EngineAssets). */
    val engineAssets = File(internal, "retroarch-assets")
    val launch = File(internal, "launch")
    val meta = File(internal, "meta.json")
    /** The free cartridge colours applied so far (issue 1146). */
    val cartColors = File(internal, "cart_colors.json")
    /** Every game's cheats (issue 1043). */
    val cheats = File(internal, "cheats.json")
    /** The game of libretro's cheat database picked by hand for each game (issue 1261). */
    val cheatPicks = File(internal, "cheat_picks.json")
    /** What each game's player changed inside RetroArch's own menu (issue 1567, [UserLayerStore]). */
    val userLayer = File(internal, "retroarch-user-layer.json")
    /** libretro's cheat database, downloaded when asked for and read in place (issue 1261). */
    val cheatDatabase = File(internal, "cheats.zip")
    /** Which memory card is each Dreamcast game's (issue 1260, [VmuCards]). */
    val vmuCards = File(internal, "vmu-cards.json")
    val index = File(internal, "library.index")
    /** What the last "Bring over what you had" changed, for its undo (issue 1179). */
    val carryOverUndo = File(internal, "carryover-undo.json")
    val carts = File(internal, "carts")
    val labels = File(internal, "labels")
    /** Shaders picked in game, waiting for the library to fold them in (ShaderPicks). */
    val shaderPicks = File(internal, "shader-picks")
    /** Skins picked in game, waiting for the library to fold them in (SkinPicks). */
    val skinPicks = File(internal, "skin-picks")
    /** Anchor mode turned on or off in game, waiting for the library to fold it in (AnchorPicks). */
    val anchorPicks = File(internal, "anchor-picks")
    /** Where the game drops the Wii controller picked in game (issue 1519, [WiiControllerPicks]). */
    val wiiControllerPicks = File(internal, "wii-controller-picks")
    /** Graphics settings changed in game (issue 1531), on their way to the library ([GraphicsPicks]). */
    val graphicsPicks = File(internal, "graphics-picks")

    fun labels(console: Console) = File(labels, console.id)

    /** Box art kept on the device (a game received through Share nearby), preferred over the mirror. */
    fun covers(console: Console) = File(internal, "covers/${console.id}")

    fun playtime(console: Console, stem: String) = File(playtime, "${console.id}_$stem.txt")

    /** The save an import replaced, kept for "Restore previous save" (issue 1005). */
    fun saveBackup(console: Console, stem: String) = File(internal, "save-backups/${console.id}/$stem")
}

data class Rom(
    val key: String,
    val console: Console,
    val file: File,
    val title: String,
) {
    val baseName: String get() = file.nameWithoutExtension
}

data class RomMeta(
    val favorite: Boolean = false,
    val color: String? = null,
    val core: String? = null,
    val shader: String? = null,
    val lastPlayed: Long = 0L,
    /** What the player knows about the game (issue 1028): [GameInfo] fields, the empty ones left out. */
    val info: Map<String, String> = emptyMap(),
    /**
     * Whether the game's [GameInfo.STATUS] came from a RetroAchievements award (issue 1177) rather than the player:
     * only such a status, or none, may be moved forward by a later award.
     */
    val statusAuto: Boolean = false,
    /** Whether the player cleared the status: an award no longer fills it in, only offers itself (issue 1177). */
    val statusCleared: Boolean = false,
    /** A patch entry's base ROM as the player picked it (issue 1175): a library key; null pairs it on its own. */
    val patchBase: String? = null,
    /**
     * The game's lookup record (issue 1280): each game info source's last outcome, the ids they found and which of
     * them each field came from. The app's own bookkeeping, never shared.
     */
    val lookup: LookupRecord = LookupRecord(),
    /**
     * The Wii controller the game plays with, picked in game (issue 1519): a [WiiController] device or Automatic; null
     * follows the console's Controller setting.
     */
    val wiiController: String? = null,
    /**
     * The game's own graphics settings (issue 1531): core option key to value, over the console's
     * ([ConsoleSettings.options]); empty follows the console. [GraphicsSettings.values] reads only the playing core's.
     */
    val options: Map<String, String> = emptyMap(),
) {
    /** The game's play status, or null for none. */
    val status: PlayStatus? get() = PlayStatus.parse(info[GameInfo.STATUS])
}

data class ConsoleSettings(
    val core: String,
    val shader: String,
    val color: String = "default",
    /**
     * The bundled skin's [SkinVariant] id; a console saved before it existed plays in its own colors. While [custom]
     * names a skin of the player's, this is the bundled one the console goes back to (issue 782).
     */
    val skin: String = SkinVariant.CONSOLE.id,
    /** The player's skin in use ([SkinStore.ref]: their own or an imported package); null plays the bundled [skin]. */
    val custom: String? = null,
    /** Whether the touch pad's anchor mode is on for the console's games (issue 841). */
    val anchor: Boolean = false,
    /** Core options the console's settings set ([ConsoleOptions], issue 1146): option key to value. */
    val options: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("core", core)
        put("shader", shader)
        put("color", color)
        put("skin", skin)
        custom?.let { put("custom", it) }
        if (anchor) put("anchor", true)
        if (options.isNotEmpty()) put("options", JSONObject(options as Map<*, *>))
    }

    companion object {
        fun fromJson(c: JSONObject) = ConsoleSettings(
            c.getString("core"), c.getString("shader"), c.optString("color", "default"),
            // Kept as saved, even an id this build does not know (a newer build's), so a save here never drops it.
            c.optString("skin").ifEmpty { SkinVariant.CONSOLE.id },
            c.optString("custom").ifEmpty { null },
            c.optBoolean("anchor", false),
            c.optJSONObject("options")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty(),
        )
    }
}

/** Slot the pause sheet copies the auto state into: the engine loads slots only. */
const val SCRATCH_SLOT = 999

data class SaveState(val slot: Int, val file: File, val thumbnail: File?, val modified: Long) {
    val isAuto: Boolean get() = slot < 0
}

data class Meta(
    val roms: Map<String, RomMeta> = emptyMap(),
    val consoles: Map<String, ConsoleSettings> = emptyMap(),
    /** The user's console order, as on the desktop (issue #386): ids, the rest follow in Console order. */
    val consoleOrder: List<String> = emptyList(),
    /**
     * Whether each console's skin in use was saved (issue 782). Before, the first of the player's skins by name won;
     * the first pass with the storage ready saves that one as each console's [ConsoleSettings.custom].
     */
    val skinsMigrated: Boolean = false,
    /** Whether the consoles whose default shader became "none" (issue 1550) were moved off the old one. */
    val shaderDefaultsMigrated: Boolean = false,
)

/**
 * The default shader each console had before it became "none" (issue 1550): the LCD-era consoles start clean. A console
 * whose saved settings still name that shader moves to "none" once ([withShaderDefaultsMigrated]).
 */
internal val REPLACED_SHADER_DEFAULTS = mapOf("GC" to "geom", "N3DS" to "sharp", "PSP" to "sharp")

/**
 * The metadata with the old default shader of [REPLACED_SHADER_DEFAULTS] replaced by "none", once. A console's settings
 * are saved whole the first time anything about it changes, so a saved old default reads as untouched; any other
 * shader was the player's pick and stays, and so does every game's own shader.
 */
fun Meta.withShaderDefaultsMigrated(): Meta {
    if (shaderDefaultsMigrated) return this
    val moved = consoles.mapValues { (id, c) -> if (REPLACED_SHADER_DEFAULTS[id] == c.shader) c.copy(shader = "none") else c }
    return copy(consoles = moved, shaderDefaultsMigrated = true)
}

/** The metadata without the games [keys] names; console settings and order stay. */
fun Meta.withoutRoms(keys: Set<String>): Meta = copy(roms = roms - keys)

/** The metadata with [oldKey]'s game under [newKey] (issue 790); a stale entry under [newKey] goes. */
fun Meta.renamedRom(oldKey: String, newKey: String): Meta {
    val kept = roms[oldKey]
    val rest = roms - oldKey - newKey
    return copy(roms = if (kept != null) rest + (newKey to kept) else rest)
}

/** A cue sheet's FILE line: quoted or bare name. */
internal val CUE_FILE = Regex("""(?im)^\s*FILE\s+(?:"([^"]+)"|(\S+))""")

/**
 * Whether a file in [console]'s folder is a game: Arcade's BIOS sets sit next to the games but are not (issue 1146), and
 * neither is a file named as one of the console's BIOS files, such as the Pokémon Mini's `bios.min`, whose extension
 * is the games' (issue 1512).
 */
fun isGame(console: Console, name: String): Boolean =
    !(console == Console.ARCADE && ArcadeNames.isBios(name)) && name.lowercase() !in BIOS_FILE_NAMES[console].orEmpty()

/** Each console's BIOS file names, lowercase and without their folder. */
private val BIOS_FILE_NAMES: Map<Console, Set<String>> by lazy { Console.entries.associateWith { biosNamesFor(it).keys } }

/** Clean title from a No-Intro style file name: tags and extension go. */
fun titleFromFileName(name: String): String {
    val stem = name.substringBeforeLast('.')
    val cleaned = stem.replace(Regex("\\s*[(\\[][^)\\]]*[)\\]]"), "").trim()
    return cleaned.ifEmpty { stem }
}

private const val TAG = "OpenEmuxLibrary"

/**
 * [romsReady] says whether the ROM folders under [Paths.base] can be listed right
 * now; while they cannot, a scan would read as "every game is gone" (issue #608).
 */
class Library(
    val paths: Paths,
    private val romsReady: (File) -> Boolean,
    private val storageRetryMs: Long = STORAGE_RETRY_MS,
    /** How long metadata changes are coalesced before meta.json is written (issue 920); 0 writes on the caller's thread. */
    private val metaDebounceMs: Long = META_DEBOUNCE_MS,
) {
    // Shared storage that is not mounted yet (right after a boot) or the internal fallback holds none of the user's ROMs.
    constructor(context: Context) : this(Paths(context), { base ->
        base != context.filesDir && Environment.getExternalStorageState(base) == Environment.MEDIA_MOUNTED
    })

    private val _roms = MutableStateFlow<List<Rom>>(emptyList())
    val roms: StateFlow<List<Rom>> = _roms.asStateFlow()

    /** False until the ROM list is known: restored from the index or scanned once. */
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** The keys the index on disk holds, so an unchanged scan does not rewrite it. */
    private var indexed: List<String>? = null

    private val _meta = MutableStateFlow(Meta(shaderDefaultsMigrated = true))
    val meta: StateFlow<Meta> = _meta.asStateFlow()

    /** Bumped when files change under the frontend (states, playtime). */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** The track files each cue sheet names, by path, with the length and time it was read at: a resume re-reads only changed sheets. */
    private class CueTracks(val length: Long, val modified: Long, val tracks: List<String>)
    private val cueTracks = HashMap<String, CueTracks>()

    /** meta.json is written here, one write at a time, after [metaDebounceMs] of quiet. */
    private val metaWriter = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "meta-writer").apply { isDaemon = true } }
    private var metaPending: ScheduledFuture<*>? = null
    private val metaFile = Any()

    /** Every game's cheats (issue 1043), kept apart from meta.json; renames and deletes carry them along. */
    val cheats = CheatStore(paths.cheats, { Log.w(TAG, it) }) { metaWriter.execute(it) }
    /** Which game of libretro's cheat database each game was matched to by hand (issue 1261); follows renames and deletes. */
    val cheatPicks = CheatPicks(paths.cheatPicks, { Log.w(TAG, it) }) { metaWriter.execute(it) }
    /** What each game's player changed inside RetroArch's menu (issue 1567); follows renames and deletes. */
    val userLayer = UserLayerStore(paths.userLayer, { Log.w(TAG, it) }) { metaWriter.execute(it) }

    init {
        _meta.value = loadMeta()
        loadIndex()
    }

    /**
     * Lists the ROM folders and publishes what is there. While the shared storage is not
     * ready it waits a little, then gives up and leaves the library as it was restored:
     * the next scan (the next resume) decides, so an unmounted folder never empties the
     * shelf nor the index the next cold start opens on.
     */
    suspend fun scan() = withContext(Dispatchers.IO) {
        // Internal storage: ready even while the ROM folders are not.
        absorbShaderPicks()
        if (!awaitRoms()) {
            Log.w(TAG, "ROM storage not ready, scan skipped: ${paths.base}")
            return@withContext
        }
        // A meta.json that cannot be written must not stop the scan: the next start migrates again.
        runCatching { migrateSkins() }.onFailure { Log.w(TAG, "skin choices not saved", it) }
        runCatching { absorbSkinPicks() }.onFailure { Log.w(TAG, "skins picked in game not saved", it) }
        runCatching { absorbAnchorPicks() }.onFailure { Log.w(TAG, "anchor mode set in game not saved", it) }
        runCatching { absorbWiiControllerPicks() }.onFailure { Log.w(TAG, "Wii controllers picked in game not saved", it) }
        runCatching { absorbGraphicsPicks() }.onFailure { Log.w(TAG, "graphics settings changed in game not saved", it) }
        var listed = true
        try {
            listed = scanRoms()
        } finally {
            if (listed) _loaded.value = true
        }
        if (!listed) Log.w(TAG, "a ROM folder could not be listed, scan discarded: ${paths.base}")
    }

    private suspend fun awaitRoms(): Boolean {
        repeat(STORAGE_TRIES - 1) {
            if (romsReady(paths.base)) return true
            delay(storageRetryMs)
        }
        return romsReady(paths.base)
    }

    /**
     * False, with nothing published, when a folder cannot be listed: a null listing is an
     * I/O error (storage going away mid-scan, a folder not reachable yet), not an empty folder.
     *
     * A console's folder is never created here (issue 1152): whatever puts a file in it does. Which ones exist comes
     * from one listing of `roms/`, never from a console folder being absent, which is also what unmounted storage
     * looks like.
     */
    private fun scanRoms(): Boolean {
        val present = consoleFolders() ?: return false
        val found = Console.entries.flatMap { console ->
            // Shared storage ignores letter case: a "gba" folder is the GBA one, as it was when the scan made the folder.
            val dir = present[console.id.lowercase()] ?: return@flatMap emptyList()
            val files = (dir.listFiles() ?: return false).filter { it.isFile }
            // A disc's track files belong to its .cue, as in the desktop scanner.
            val tracks = files.filter { it.extension.equals("cue", ignoreCase = true) }.flatMap(::cueTracksOf).toSet()
            files
                .filter { takesFile(console, it.name) && it.name !in tracks && isGame(console, it.name) }
                .map { Rom("${console.id}/${it.name}", console, it, romTitle(console, it.name)) }
        }
        _roms.value = titled(found)
        saveIndex(_roms.value)
        refreshMissingBases()
        _revision.value++
        return true
    }

    /**
     * What `roms/` holds, by lower-cased name; empty on a fresh install, with no `roms/` in a storage that is there.
     * Null when it cannot be told: `roms/` not listable, the storage itself missing, or a backup restore between
     * setting the device's `roms/` aside and moving its own in (BackupRoots.swapIn).
     */
    private fun consoleFolders(): Map<String, File>? {
        val root = paths.romsRoot
        return when {
            root.isDirectory -> root.listFiles()?.associateBy { it.name.lowercase() }
            !root.exists() && paths.base.isDirectory && !File(root.path + ".old").exists() -> emptyMap()
            else -> null
        }
    }

    /** The files [cue] names, read once per version of the sheet: a resume scan reads no unchanged sheet again. */
    private fun cueTracksOf(cue: File): List<String> {
        val length = cue.length()
        val modified = cue.lastModified()
        synchronized(cueTracks) {
            cueTracks[cue.path]?.takeIf { it.length == length && it.modified == modified }?.let { return it.tracks }
        }
        val tracks = CUE_FILE.findAll(cue.readText()).map { it.groupValues[1].ifEmpty { it.groupValues[2] }.trim() }.toList()
        synchronized(cueTracks) { cueTracks[cue.path] = CueTracks(length, modified, tracks) }
        return tracks
    }

    fun touch() {
        _revision.value++
    }

    fun romMeta(key: String): RomMeta = _meta.value.roms[key] ?: RomMeta()

    fun consoleSettings(console: Console): ConsoleSettings = _meta.value.settingsFor(console)

    /** The bundled skin every game of [console] plays with: the one picked in its settings (issue 718). */
    fun skinVariant(console: Console): SkinVariant = SkinVariant.byId(consoleSettings(console).skin)

    /** The player's skins, per console (issue 782). */
    val skins = SkinStore(paths.base)

    /**
     * The player's skin [console] plays with ([SkinStore.ref]), null for the bundled one. Until the skins are migrated,
     * the one the first-by-name rule picked, without saving it.
     */
    fun customSkin(console: Console): String? =
        if (_meta.value.skinsMigrated) consoleSettings(console).custom else skins.legacyPick(console)?.let(SkinStore::refOf)

    /**
     * Saves, once, the skin each console played with before the choice was saved (the first of the player's skins by
     * name), so an update keeps it. Run with the storage ready, and before any pick, which would else be overwritten.
     */
    @Synchronized
    fun migrateSkins() {
        if (_meta.value.skinsMigrated) return
        // Storage that cannot be listed (not mounted, no access yet) reads as "no skins": migrating then would drop the
        // skin each console played with for good. The next pass with it readable migrates.
        if (paths.base.listFiles() == null) return
        _meta.update { m ->
            val picks = Console.entries.mapNotNull { c ->
                skins.legacyPick(c)?.let { c.id to m.settingsFor(c).copy(custom = SkinStore.refOf(it)) }
            }
            m.copy(consoles = m.consoles + picks, skinsMigrated = true)
        }
        saveMeta()
    }

    /** Plays [console] with the bundled [variant] id; the player's skin in use, if any, stays in the list for later. */
    fun useBundledSkin(console: Console, variant: String) {
        migrateSkins()
        updateConsole(console) { it.copy(skin = variant, custom = null) }
    }

    /** Plays [console] with the player's skin [ref]; the bundled one picked stays as the one to go back to. */
    fun useCustomSkin(console: Console, ref: String) {
        migrateSkins()
        updateConsole(console) { it.copy(custom = ref) }
    }

    /** After the skin [ref] was deleted: a console that played with it goes back to its bundled skin. */
    fun forgetCustomSkin(console: Console, ref: String) {
        migrateSkins()
        if (consoleSettings(console).custom == ref) updateConsole(console) { it.copy(custom = null) }
    }

    private fun Meta.settingsFor(console: Console): ConsoleSettings =
        consoles[console.id] ?: ConsoleSettings(core = console.cores[0].id, shader = console.defaultShader)

    fun effectiveCore(rom: Rom): CoreDef =
        rom.console.core(romMeta(rom.key).core ?: consoleSettings(rom.console).core)

    fun effectiveShader(rom: Rom): ShaderDef =
        shaderById(romMeta(rom.key).shader ?: consoleSettings(rom.console).shader)

    fun effectiveColor(rom: Rom): String =
        romMeta(rom.key).color ?: consoleSettings(rom.console).color

    // Share nearby writes settings from its connection threads while the UI
    // writes from the main one: every read-modify-write of the meta is serialised.
    @Synchronized
    fun updateRom(key: String, change: (RomMeta) -> RomMeta) {
        val before = _meta.value.roms[key]?.info?.get(GameInfo.TITLE)
        _meta.update { it.copy(roms = it.roms + (key to change(it.roms[key] ?: RomMeta()))) }
        // A display title given or cleared (issue 1146): the library shows and sorts by it.
        if (_meta.value.roms[key]?.info?.get(GameInfo.TITLE) != before) _roms.update { titled(it) }
        saveMeta()
    }

    /**
     * The player sets [status] (null clears it) on every game of [keys] (issue 1177): theirs, never moved or filled
     * in again by an award.
     */
    @Synchronized
    fun setStatus(keys: Collection<String>, status: PlayStatus?) {
        if (keys.isEmpty()) return
        _meta.update { m ->
            m.copy(roms = m.roms + keys.associateWith { key ->
                val r = m.roms[key] ?: RomMeta()
                r.copy(info = GameInfo.cleanFields(r.info + (GameInfo.STATUS to status?.id.orEmpty())), statusAuto = false, statusCleared = status == null)
            })
        }
        saveMeta()
    }

    /**
     * Fills in the status of [roms] from their RetroAchievements awards ([awardFor] gives a game's `HighestAwardKind`,
     * null for none), by [PlayStatus.suggest]: an empty or automatic status only, and only forward. Writes once.
     */
    @Synchronized
    fun suggestStatuses(roms: List<Rom>, awardFor: (Rom) -> String?) {
        val changes = roms.mapNotNull { rom ->
            val r = _meta.value.roms[rom.key] ?: RomMeta()
            PlayStatus.suggest(r.status, r.statusAuto, awardFor(rom), r.statusCleared)?.let { next ->
                rom.key to r.copy(info = GameInfo.cleanFields(r.info + (GameInfo.STATUS to next.id)), statusAuto = true)
            }
        }.toMap()
        if (changes.isEmpty()) return
        _meta.update { it.copy(roms = it.roms + changes) }
        saveMeta()
    }

    /**
     * Several games changed at once, one metadata save for all (issue 1179: an import touches hundreds). A game the
     * map names that has no metadata yet starts from the defaults, as in [updateRom].
     */
    @Synchronized
    fun updateRoms(changes: Map<String, (RomMeta) -> RomMeta>) {
        if (changes.isEmpty()) return
        _meta.update { m -> m.copy(roms = m.roms + changes.map { (key, change) -> key to change(m.roms[key] ?: RomMeta()) }) }
        _roms.update { titled(it) }
        saveMeta()
    }

    /**
     * [list] with each game's display title (issue 1146, the desktop's issue 1082): the one the player gave it, else
     * the name of its file. The file is never renamed for it. In the library's order.
     */
    private fun titled(list: List<Rom>): List<Rom> {
        val roms = _meta.value.roms
        return list.map { rom ->
            val title = roms[rom.key]?.info?.get(GameInfo.TITLE) ?: romTitle(rom.console, rom.file.name)
            if (title == rom.title) rom else rom.copy(title = title)
        }.sortedWith(ROM_ORDER)
    }

    /**
     * Folds the shaders picked in game into each ROM's override, oldest first: the newest pick wins, and a pick of the
     * console's own shader clears the override so the game follows the console again. Picks naming a console or a
     * shader this build does not know are dropped. Runs on every resume of the library and before every launch, so a
     * pick is always in before the detail screen can change the same setting.
     */
    // Synchronized: a resume scan and a launch can drain at once, and two drains applied out of order would let an older pick win.
    @Synchronized
    fun absorbShaderPicks() {
        val picks = ShaderPicks.drain(paths.shaderPicks)
        if (picks.isEmpty()) return
        // One update and one save for the whole batch.
        _meta.update { meta ->
            picks.fold(meta) { m, pick ->
                val console = Console.byId(pick.romKey.substringBefore('/', "")) ?: return@fold m
                if (SHADERS.none { it.id == pick.shader }) return@fold m
                val shader = pick.shader.takeIf { it != m.settingsFor(console).shader }
                m.copy(roms = m.roms + (pick.romKey to (m.roms[pick.romKey] ?: RomMeta()).copy(shader = shader)))
            }
        }
        saveMeta()
    }

    /**
     * Folds the skins picked in game into each console's choice, oldest first, so the newest one wins. Waits for the
     * migration: until it has run, [customSkin] answers from the folder and a pick saved now would not count, so the
     * picks stay in their folder for the next pass. Picks naming a console, a bundled skin or a ref this build cannot
     * read are dropped. Runs on every scan of the library and before every launch.
     */
    @Synchronized
    fun absorbSkinPicks() {
        migrateSkins()
        if (!_meta.value.skinsMigrated) return
        val picks = SkinPicks.drain(paths.skinPicks)
        if (picks.isEmpty()) return
        _meta.update { meta -> picks.fold(meta) { m, pick -> m.withSkinPick(pick) } }
        saveMeta()
    }

    private fun Meta.withSkinPick(pick: SkinPicks.Pick): Meta {
        val console = Console.byId(pick.console) ?: return this
        val now = settingsFor(console)
        val settings = when {
            pick.custom != null -> if (SkinStore.parse(pick.custom) != null) now.copy(custom = pick.custom) else return this
            SkinVariant.entries.any { it.id == pick.skin } -> now.copy(skin = pick.skin!!, custom = null)
            else -> return this
        }
        return copy(consoles = consoles + (console.id to settings))
    }

    /**
     * Folds anchor mode turned on or off in game (AnchorPicks) into the consoles' settings, the newest per console
     * last; picks naming a console this build does not know are dropped. Runs on every scan of the library and before
     * every launch.
     */
    @Synchronized
    fun absorbWiiControllerPicks() {
        val picks = WiiControllerPicks.drain(paths.wiiControllerPicks)
        if (picks.isEmpty()) return
        // One update and one save for the whole batch, the newest pick per game last.
        _meta.update { meta ->
            picks.fold(meta) { m, pick ->
                if (Console.byId(pick.romKey.substringBefore('/', "")) != Console.WII) return@fold m
                if (pick.choice != WiiController.AUTO && pick.choice !in WiiController.DEVICES) return@fold m
                m.copy(roms = m.roms + (pick.romKey to (m.roms[pick.romKey] ?: RomMeta()).copy(wiiController = pick.choice)))
            }
        }
        saveMeta()
    }

    /**
     * Folds the graphics settings changed in game ([GraphicsPicks], issue 1531) into the games' and the consoles' values,
     * oldest first, so the newest wins; a null value clears the setting back to what is under it. Picks naming a console
     * this build does not know are dropped. Runs on every scan of the library and before every launch.
     */
    @Synchronized
    fun absorbGraphicsPicks() {
        val picks = GraphicsPicks.drain(paths.graphicsPicks)
        if (picks.isEmpty()) return
        _meta.update { meta -> picks.fold(meta) { m, pick -> m.withGraphicsPick(pick) } }
        saveMeta()
    }

    private fun Meta.withGraphicsPick(pick: GraphicsPicks.Pick): Meta {
        fun Map<String, String>.with(): Map<String, String> = pick.values.entries.fold(this) { acc, (k, v) -> if (v == null) acc - k else acc + (k to v) }
        val console = Console.byId(pick.target.substringAfter(':').substringBefore('/')) ?: return this
        return if (pick.target.startsWith(GraphicsPicks.CONSOLE)) {
            val now = settingsFor(console)
            // Applied to all of the console's games: the games' own values of the same settings give way.
            val keys = pick.values.keys
            copy(
                consoles = consoles + (console.id to now.copy(options = now.options.with())),
                roms = roms.mapValues { (k, r) -> if (k.startsWith("${console.id}/") && r.options.keys.any { it in keys }) r.copy(options = r.options - keys) else r },
            )
        } else {
            val key = pick.target.removePrefix(GraphicsPicks.ROM)
            val now = roms[key] ?: RomMeta()
            copy(roms = roms + (key to now.copy(options = now.options.with())))
        }
    }

    /** The graphics values [rom] plays [core] with (issue 1531): the console's, with the game's own over them. */
    fun graphicsValues(rom: Rom, core: String = effectiveCore(rom).id): Map<String, String> =
        GraphicsSettings.values(core, consoleSettings(rom.console).options, _meta.value.roms[rom.key]?.options.orEmpty())

    /** The game's own graphics values (issue 1531), the console's left out. */
    fun romOptions(rom: Rom): Map<String, String> = _meta.value.roms[rom.key]?.options.orEmpty()

    /** The Wii controller [rom] plays with by its own choice (issue 1519), null when it follows the console. */
    fun wiiController(rom: Rom): String? = _meta.value.roms[rom.key]?.wiiController

    @Synchronized
    fun absorbAnchorPicks() {
        val picks = AnchorPicks.drain(paths.anchorPicks)
        if (picks.isEmpty()) return
        _meta.update { meta ->
            picks.fold(meta) { m, pick ->
                val console = Console.byId(pick.console) ?: return@fold m
                m.copy(consoles = m.consoles + (console.id to m.settingsFor(console).copy(anchor = pick.on)))
            }
        }
        saveMeta()
    }

    /** Whether anchor mode starts on in [console]'s games (issue 841). */
    fun anchor(console: Console): Boolean = consoleSettings(console).anchor

    @Synchronized
    fun updateConsole(console: Console, change: (ConsoleSettings) -> ConsoleSettings) {
        _meta.update { it.copy(consoles = it.consoles + (console.id to change(it.settingsFor(console)))) }
        saveMeta()
    }

    /**
     * Every console in the user's order: the ids the stored order names first,
     * then the others in Console order. One order feeds the shelf, the chips
     * and L1/R1; Settings always lists the consoles in Console order (issue 1421).
     * Unknown or repeated ids are dropped.
     */
    fun orderedConsoles(order: List<String> = _meta.value.consoleOrder): List<Console> {
        val named = order.mapNotNull { Console.byId(it) }.distinct()
        return named + Console.entries.filter { it !in named }
    }

    /** Moves [console] one place among [present] (the consoles on screen); false if it cannot go further. */
    fun moveConsole(console: Console, present: List<Console>, step: Int): Boolean {
        val shown = orderedConsoles().filter { it in present }
        val target = shown.getOrNull(shown.indexOf(console) + step) ?: return false
        val all = orderedConsoles().toMutableList()
        val i = all.indexOf(console)
        val j = all.indexOf(target)
        all[i] = target
        all[j] = console
        setConsoleOrder(all)
        return true
    }

    @Synchronized
    fun setConsoleOrder(order: List<Console>) {
        _meta.update { it.copy(consoleOrder = order.map { o -> o.id }) }
        saveMeta()
    }

    @Synchronized
    fun resetConsoleOrder() {
        _meta.update { it.copy(consoleOrder = emptyList()) }
        saveMeta()
    }

    /** ROMs whose core does not follow the console default. */
    fun romsWithOwnCore(console: Console): List<Rom> =
        _roms.value.filter { it.console == console && romMeta(it.key).core != null }

    fun states(rom: Rom): List<SaveState> {
        val dir = paths.states(rom.console)
        val prefix = "${rom.baseName}.state"
        return dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".png") }
            .mapNotNull { file ->
                val suffix = file.name.removePrefix(prefix)
                val slot = when {
                    suffix.isEmpty() -> 0
                    suffix == ".auto" -> -1
                    suffix.all { it.isDigit() } && suffix.toInt() != SCRATCH_SLOT -> suffix.toInt()
                    else -> return@mapNotNull null
                }
                val thumb = File(file.path + ".png").takeIf { it.exists() }
                SaveState(slot, file, thumb, file.lastModified())
            }
            .sortedByDescending { it.modified }
    }

    fun autoState(rom: Rom): SaveState? = states(rom).firstOrNull { it.isAuto }

    /** Removes [st] and its picture; whether it is gone. The lists are read again. */
    fun deleteState(st: SaveState): Boolean = SaveSlots.delete(st.file).also { _revision.value++ }

    fun playtimeFile(rom: Rom) = paths.playtime(rom.console, rom.baseName)

    fun playtimeSeconds(rom: Rom): Long =
        runCatching { playtimeFile(rom).readText().trim().toLong() }.getOrDefault(0L)

    /**
     * Told when a game's file is renamed (`new`) or deleted (null): the dump check's checksums follow it
     * (issue 1279), so a renamed file is not read again.
     */
    @Volatile var fileMoved: (old: File, new: File?) -> Unit = { _, _ -> }

    @Synchronized
    fun delete(rom: Rom) {
        deleteAll(listOf(rom))
    }

    /**
     * Deletes the games' files and their metadata, saving it once. A game
     * whose file could not be deleted keeps its place and its metadata.
     * Returns how many were removed.
     */
    fun deleteAll(roms: Collection<Rom>): Int {
        val gone = roms.filter { it.file.delete() || !it.file.exists() }.map { it.key }.toSet()
        if (gone.isEmpty()) return 0
        // Before the list changes: the dump pass restarts on it (issue 1279).
        roms.filter { it.key in gone }.forEach { rom -> runCatching { fileMoved(rom.file, null) } }
        // Runs off the main thread: update atomically so a favorite toggled or a scan finished meanwhile is kept.
        _roms.update { list -> list.filterNot { it.key in gone } }
        saveIndex(_roms.value)
        _meta.update { it.withoutRoms(gone) }
        writeMeta()
        cheats.forget(gone)
        // Its starting points go with it (issue 1261).
        runCatching { StartingPoints(paths.startingPoints).forget(gone) }
        cheatPicks.forget(gone)
        userLayer.forget(gone)
        // A patch whose base ROM just went dims at once, not at the next scan (issue 1175).
        refreshMissingBases()
        return gone.size
    }

    /**
     * [old] is now [new] (issue 790): the file was renamed and its metadata goes with it. The list
     * keeps its order, and the index and the metadata are written once each.
     */
    @Synchronized
    fun renamed(old: Rom, new: Rom) {
        // The patches that play [old] go on playing it under its new name (issue 1175), however they found it.
        val followers = if (old.isPatch) emptyList() else _roms.value.filter { it.isPatch && it.console == old.console && patchBase(it)?.key == old.key }
        // The dump check's checksums first (issue 1279): the list change below restarts its pass, which must find
        // them under the new name, not read the file again and fill fields the player emptied.
        runCatching { fileMoved(old.file, new.file) }
        // Both in memory before either write, so a write that throws leaves them consistent and the rename can be undone.
        _meta.update { m ->
            followers.fold(m.renamedRom(old.key, new.key)) { acc, patch ->
                acc.copy(roms = acc.roms + (patch.key to (acc.roms[patch.key] ?: RomMeta()).copy(patchBase = new.key)))
            }
        }
        _roms.update { list -> titled(list.filterNot { it.key == old.key || it.key == new.key } + new) }
        _revision.value++
        saveIndex(_roms.value)
        writeMeta()
        cheats.renamed(old.key, new.key)
        // Its starting points follow it (issue 1261).
        runCatching { StartingPoints(paths.startingPoints).repath(old.key, new.key) }
        cheatPicks.renamed(old.key, new.key)
        userLayer.renamed(old.key, new.key)
        // A renamed patch keeps its dimming under its new key (issue 1175).
        refreshMissingBases()
    }

    /** ROM checksums by path, with the length and time they were read at, for pairing BPS/UPS patches (issue 1175). */
    private class Crc(val length: Long, val modified: Long, val crc: Long?)
    private val crcs = HashMap<String, Crc>()

    private fun crcOf(file: File): Long? {
        val length = file.length()
        val modified = file.lastModified()
        synchronized(crcs) { crcs[file.path]?.takeIf { it.length == length && it.modified == modified }?.let { return it.crc } }
        val crc = fileCrc32(file)
        synchronized(crcs) { crcs[file.path] = Crc(length, modified, crc) }
        return crc
    }

    /** The ROM patch entry [rom] plays (issue 1175), null when none is found; reads files, so off the main thread. */
    fun patchBase(rom: Rom): Rom? {
        if (!rom.isPatch) return null
        return pairPatchBase(rom, _roms.value, romMeta(rom.key).patchBase, Patcher.source(rom.file), ::crcOf)
    }

    /** The ROM patch entry [rom] plays from now on, picked by the player. */
    fun setPatchBase(rom: Rom, base: Rom) {
        updateRom(rom.key) { it.copy(patchBase = base.key) }
        _missingBases.update { it - rom.key }
        _revision.value++
    }

    private val _missingBases = MutableStateFlow<Set<String>>(emptySet())

    /** The patch entries whose base ROM is not found (issue 1175), by key: the shelf dims them. */
    val missingBases: StateFlow<Set<String>> = _missingBases.asStateFlow()

    private fun refreshMissingBases() {
        _missingBases.value = _roms.value.filter { it.isPatch && patchBase(it) == null }.mapTo(HashSet()) { it.key }
    }

    private fun loadIndex() {
        val file = paths.index
        if (!file.exists()) return
        val text = runCatching { file.readText() }.getOrNull() ?: return
        val roms = runCatching { decodeLibraryIndex(text, paths::roms) }.getOrNull() ?: return
        // An index whose every key was dropped (a console or extension this build no longer
        // knows) proves nothing about the files: let the scan decide, not the empty state.
        if (roms.isEmpty() && text.lines().drop(1).any { it.isNotBlank() }) return
        indexed = roms.map { it.key }
        _roms.value = titled(roms)
        _loaded.value = true
    }

    /**
     * A failed write only costs the fast start next time. Synchronized: a resume scan, an
     * import's scan and [delete] can overlap, and they share the tmp file and [indexed].
     */
    @Synchronized
    private fun saveIndex(roms: List<Rom>) {
        val keys = roms.map { it.key }
        if (keys == indexed) return
        runCatching {
            paths.index.parentFile?.mkdirs()
            val tmp = File(paths.index.path + ".tmp")
            tmp.writeText(encodeLibraryIndex(roms))
            if (!tmp.renameTo(paths.index)) error("rename failed")
            indexed = keys
        }.onFailure { Log.w(TAG, "library index not written", it) }
    }

    companion object {
        /** About ten seconds of waiting for the shared storage after a boot. */
        internal const val STORAGE_TRIES = 20
        private const val STORAGE_RETRY_MS = 500L
        /** Ten favorite toggles in a row, or a drag that drops on every slot, write meta.json once. */
        const val META_DEBOUNCE_MS = 250L
    }

    private fun loadMeta(): Meta {
        val file = paths.meta
        if (!file.exists()) return Meta(shaderDefaultsMigrated = true)
        return runCatching {
            val json = JSONObject(file.readText())
            val roms = json.optJSONObject("roms")?.let { obj ->
                obj.keys().asSequence().associateWith { k ->
                    val r = obj.getJSONObject(k)
                    RomMeta(
                        favorite = r.optBoolean("fav"),
                        color = r.optString("color").ifEmpty { null },
                        core = r.optString("core").ifEmpty { null },
                        shader = r.optString("shader").ifEmpty { null },
                        lastPlayed = r.optLong("lastPlayed"),
                        info = GameInfo.fromJson(r.optJSONObject("info")),
                        statusAuto = r.optBoolean("statusAuto"),
                        statusCleared = r.optBoolean("statusCleared"),
                        patchBase = r.optString("patchBase").ifEmpty { null },
                        lookup = LookupRecord.fromJson(r.optJSONObject("lookup")),
                        wiiController = r.optString("wiiController").ifEmpty { null },
                        options = r.optJSONObject("options")?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } }.orEmpty(),
                    )
                }
            }.orEmpty()
            val consoles = json.optJSONObject("consoles")?.let { obj ->
                obj.keys().asSequence().associateWith { k ->
                    ConsoleSettings.fromJson(obj.getJSONObject(k))
                }
            }.orEmpty()
            val order = json.optJSONArray("consoleOrder")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
            Meta(
                roms, consoles, order.filter { Console.byId(it) != null }.distinct(), json.optBoolean("skinsMigrated"),
                json.optBoolean("shaderDefaultsMigrated"),
            ).withShaderDefaultsMigrated()
        }.getOrDefault(Meta(shaderDefaultsMigrated = true))
    }

    /**
     * Persists the metadata soon, off the caller's thread: changes made within [metaDebounceMs] of each other are
     * written once (issue 920). [flushMeta] writes what is pending at once; a process killed before then loses at
     * most the last [metaDebounceMs] of changes.
     */
    @Synchronized
    private fun saveMeta() {
        if (metaDebounceMs <= 0) {
            writeMeta()
            return
        }
        metaPending?.cancel(false)
        metaPending = metaWriter.schedule(::writeMeta, metaDebounceMs, TimeUnit.MILLISECONDS)
    }

    /**
     * Writes a pending change now: before a backup, when the activity stops, and whenever a test reads the file. On
     * the caller's thread when [wait], else on the writer's (the main thread asks that way).
     */
    fun flushMeta(wait: Boolean = true) {
        // The cheats' writes queue on the same thread: waiting for an empty task waits for them too.
        if (wait && !Thread.currentThread().name.equals("meta-writer")) runCatching { metaWriter.submit {}.get() }
        val pending = synchronized(this) { metaPending.also { metaPending = null } } ?: return
        // Not cancelled: already running, so waiting for it is the flush.
        if (!pending.cancel(false)) {
            if (wait) runCatching { pending.get() }
            return
        }
        if (wait) writeMeta() else metaWriter.execute(::writeMeta)
    }

    // The bulk delete writes from an IO thread while the writer thread and a flush may be writing too, all through one .tmp file.
    private fun writeMeta() = synchronized(metaFile) {
        val m = _meta.value
        val json = JSONObject()
        json.put("roms", JSONObject().apply {
            m.roms.forEach { (k, r) ->
                put(k, JSONObject().apply {
                    put("fav", r.favorite)
                    r.color?.let { put("color", it) }
                    r.core?.let { put("core", it) }
                    r.shader?.let { put("shader", it) }
                    put("lastPlayed", r.lastPlayed)
                    if (r.info.isNotEmpty()) put("info", GameInfo.toJson(r.info))
                    if (r.statusAuto) put("statusAuto", true)
                    if (r.statusCleared) put("statusCleared", true)
                    r.patchBase?.let { put("patchBase", it) }
                    if (!r.lookup.isEmpty) put("lookup", r.lookup.toJson())
                    r.wiiController?.let { put("wiiController", it) }
                    if (r.options.isNotEmpty()) put("options", JSONObject(r.options as Map<*, *>))
                })
            }
        })
        json.put("consoles", JSONObject().apply {
            m.consoles.forEach { (k, c) -> put(k, c.toJson()) }
        })
        if (m.consoleOrder.isNotEmpty()) json.put("consoleOrder", org.json.JSONArray(m.consoleOrder))
        if (m.skinsMigrated) json.put("skinsMigrated", true)
        if (m.shaderDefaultsMigrated) json.put("shaderDefaultsMigrated", true)
        paths.meta.parentFile?.mkdirs()
        val tmp = File(paths.meta.path + ".tmp")
        tmp.writeText(json.toString())
        tmp.renameTo(paths.meta)
    }
}
