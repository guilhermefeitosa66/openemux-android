package com.openemux.mobile.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

data class BiosDef(
    val console: Console,
    /** Any one of these files satisfies the entry (the desktop's any_of). */
    val files: List<String>,
    val required: Boolean,
    val md5: Set<String> = emptySet(),
    /**
     * A folder of the system directory where any file satisfies the entry, whatever its name ([files] is then empty):
     * pcsx2 lists every file in `pcsx2/bios` and boots the one that is a BIOS (issue 1414).
     */
    val folder: String? = null,
    /**
     * The names a [folder] entry is known by, shown so the player knows what to look for (issue 1414). Shown only:
     * presence and import still go by what the folder holds, under any name, and Share nearby does not carry them.
     */
    val shownNames: List<String> = emptyList(),
) {
    /** The names the screens show for this entry: its files, or the names a folder entry is known by. */
    val names: List<String> get() = if (folder != null) shownNames else files.map { it.substringAfterLast('/') }

    @Composable
    fun fileName(): String {
        val named = names.joinToString(stringResource(R.string.data_bios_or))
        return when {
            folder == null -> named
            named.isEmpty() -> stringResource(R.string.data_bios_any_in, "$folder/")
            else -> stringResource(R.string.data_bios_named_or_any_in, named, "$folder/")
        }
    }

    /** Whether [systemDir] satisfies the entry: one of its files, or any file in its folder (hidden ones aside). */
    fun presentIn(systemDir: File): Boolean = if (folder != null) {
        File(systemDir, folder).listFiles().orEmpty().any {
            it.isFile && !it.name.startsWith(".") && folderBiosLooksRight(console, it)
        }
    } else files.any { File(systemDir, it).isFile }
}

private fun bios(console: Console, required: Boolean, vararg files: String) = BiosDef(console, files.toList(), required)

/**
 * The desktop's bios_catalog.py. The import (BiosImport.kt) recognizes a file by
 * its name, or by its MD5 when the entry has one. kronos (Saturn) has no Android core,
 * so its entry is left out.
 */
val KNOWN_BIOS = listOf(
    bios(Console.A5200, true, "5200.rom"),
    bios(Console.A5200, false, "ATARIXL.ROM"),
    bios(Console.A5200, false, "ATARIBAS.ROM"),
    bios(Console.A5200, false, "ATARIOSA.ROM"),
    bios(Console.A5200, false, "ATARIOSB.ROM"),
    bios(Console.LYNX, true, "lynxboot.img"),
    bios(Console.FDS, true, "disksys.rom"),
    bios(Console.FDS, false, "gamegenie.nes"),
    BiosDef(Console.GBA, listOf("gba_bios.bin"), false, setOf("a860e8c0b6d573d191e4ec7db1b1e4f6")),
    bios(Console.GG, false, "bios.gg"),
    bios(Console.INTV, true, "exec.bin"),
    bios(Console.INTV, true, "grom.bin"),
    bios(Console.MCD, true, "bios_CD_U.bin", "bios_CD_E.bin", "bios_CD_J.bin"),
    bios(Console.MCD, false, "bios_MD.bin"),
    bios(Console.NDS, false, "bios7.bin"),
    bios(Console.NDS, false, "bios9.bin"),
    bios(Console.NDS, false, "firmware.bin"),
    bios(Console.NDS, false, "dsi_bios7.bin"),
    bios(Console.NDS, false, "dsi_bios9.bin"),
    bios(Console.NDS, false, "dsi_firmware.bin"),
    bios(Console.NDS, false, "dsi_nand.bin"),
    bios(Console.O2, true, "o2rom.bin"),
    bios(Console.O2, false, "c52.bin"),
    bios(Console.O2, false, "g7400.bin"),
    bios(Console.O2, false, "jopac.bin"),
    bios(Console.PCECD, true, "syscard3.pce", "syscard2.pce", "syscard1.pce", "gexpress.pce"),
    bios(
        Console.PS, true, "scph5500.bin", "scph5501.bin", "scph5502.bin", "PSXONPSP660.bin",
        "ps1_rom.bin", "scph101.bin", "scph7001.bin", "scph1001.bin",
    ),
    bios(Console.SATURN, true, "sega_101.bin", "mpr-17933.bin"),
    bios(Console.SATURN, false, "mpr-18811-mx.ic1"),
    bios(Console.SATURN, false, "mpr-19367-mx.ic1"),
    bios(Console.SMS, false, "bios.sms"),
    bios(Console.GC, false, "IPL.bin"),
    // Flycast boots most games with its own BIOS; it uses this one when it is there (issue 1146). Never supplied.
    bios(Console.DC, false, "dc/dc_boot.bin"),
    // PokeMini boots every game on the free BIOS it has built in, and uses the console's own when it is there
    // (issue 1512). Never supplied.
    bios(Console.POKEMINI, false, "bios.min"),
    // pcsx2 takes a BIOS under any name in its folder (issue 1414): the player's own, never linked or supplied. The
    // screens name the regional dumps it is usually kept as (libretro-database's System.dat), so the player knows
    // what to look for; any other file pcsx2 would boot counts the same.
    BiosDef(Console.PS2, emptyList(), true, folder = PS2_BIOS_FOLDER, shownNames = PS2_BIOS_NAMES),
)

private val DISC_SHEETS = setOf("cue", "chd", "pbp", "iso", "cso", "rvz", "gcm", "ciso", "gdi")

private val ARCHIVES = setOf("zip", "7z")

/** Patches up to this size are read whole at import to find their console (issue 1175); a larger one is asked about. */
private const val MAX_PATCH_READ = 32L * 1024 * 1024

/**
 * Whether a zip holding files of these [extensions] holds another console's game: a file only that console takes, or
 * a single file a console takes ("sonic.zip" with only "sonic.bin" is a dump; an arcade set is many ROM chips).
 */
fun holdsConsoleGame(extensions: List<String>): Boolean =
    extensions.any { it !in RomIntake.GENERIC && it !in ARCHIVES && Console.forExtension(it).any { c -> c != Console.ARCADE } } ||
        extensions.singleOrNull()?.let { it !in ARCHIVES && Console.forExtension(it).any { c -> c != Console.ARCADE } } == true

/** Whether [name] is an arcade ROM set: a `.zip` the list knows by name, or any `.7z` (only Arcade takes those). */
fun isArcadeArchive(name: String): Boolean = when (RomIntake.extensionOf(name)) {
    "7z" -> true
    "zip" -> ArcadeNames.isKnown(name)
    else -> false
}

data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val names: List<String> = emptyList(),
    /** Games left alone because a file of that name was already in the console's folder. */
    val duplicates: Int = 0,
    /** The consoles that received a game or already had it, in the order met: the library opens on the first. */
    val consoles: List<Console> = emptyList(),
    /** The library keys of the games placed or already there, tracks left out: one opens its details (issue 1146). */
    val games: List<String> = emptyList(),
)

/** One entry the user picked: a document with a display name. */
private data class Picked(val uri: Uri, val name: String, val size: Long)

class Importer(private val context: Context, private val library: Library) {
    private val resolver get() = context.contentResolver

    /** One copy at a time: Settings › Import and "Open with"/"Share" may overlap, and share the `.part` names. */
    private val copying = Mutex()

    /**
     * Extensions in this batch that more than one console takes, with the
     * candidates, most likely first. The UI asks once per extension, like the
     * desktop's import (rom_importer.py).
     */
    suspend fun ambiguities(uris: List<Uri>): Map<String, List<Console>> = withContext(Dispatchers.IO) {
        ambiguitiesOf(uris.mapNotNull { describe(it) })
    }

    suspend fun ambiguitiesInTree(tree: Uri): Map<String, List<Console>> = withContext(Dispatchers.IO) {
        ambiguitiesOf(walkTree(tree))
    }

    /** The name the sender gives [uri], or its last path segment when it gives none. */
    suspend fun displayName(uri: Uri): String = withContext(Dispatchers.IO) {
        runCatching { describe(uri)?.name }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    }

    suspend fun importRoms(uris: List<Uri>, choices: Map<String, Console> = emptyMap()): ImportResult = withContext(Dispatchers.IO) {
        copying.withLock { try { importPicked(uris.mapNotNull { describe(it) }, choices) } finally { zipCache.clear() } }
    }

    suspend fun importRomTree(tree: Uri, choices: Map<String, Console> = emptyMap()): ImportResult = withContext(Dispatchers.IO) {
        copying.withLock { try { importPicked(walkTree(tree), choices) } finally { zipCache.clear() } }
    }

    private fun ambiguitiesOf(files: List<Picked>): Map<String, List<Console>> {
        zipCache.clear()
        val followers = cueTracks(files)
        val games = files.filter { it.name !in followers }
        // A patch whose console nothing tells (issue 1175): the player says which, once per extension.
        val batch = games.filter { !isPatchName(it.name) }
        val patches = games.filter { isPatchName(it.name) && patchConsoleOf(it, batch, emptyMap()) == null }
            .associate { RomIntake.extensionOf(it.name) to Console.entries.filter { c -> c != Console.ARCADE } }
        // A GameCube or Wii disc whose header says which (issue 1511) is not asked about.
        return games.filter { !isPatchName(it.name) && headerConsole(it) == null }
            .mapNotNull { key(it)?.let { ext -> ext to Console.forExtension(ext) } }
            .filter { it.second.size > 1 }
            .toMap() + patches
    }

    /**
     * The console of a picked patch (issue 1175): the one of the ROM it was made for, among the games on the device
     * or, by title, the files of the batch ([batch], placed as [choices] says); null when nothing tells.
     */
    private fun patchConsoleOf(patch: Picked, batch: List<Picked>, choices: Map<String, Console>): Console? {
        val bytes = if (patch.size in 1..MAX_PATCH_READ) runCatching { resolver.openInputStream(patch.uri)?.use { it.readBytes() } }.getOrNull() else null
        val source = bytes?.let { Patcher.source(patch.name, it) }
        val onDevice = Console.entries.filter { it != Console.ARCADE }.flatMap { c ->
            library.paths.roms(c).listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in c.extensions }
                .map { Rom("${c.id}/${it.name}", c, it, it.name) }
        }
        patchConsole(patch.name, source, onDevice, ::fileCrc32)?.let { return it }
        val title = RomNaming.baseTitle(patch.name.substringBeforeLast('.')).lowercase()
        return batch.firstOrNull { RomNaming.baseTitle(it.name.substringBeforeLast('.')).lowercase() == title }
            // A Wii or GameCube disc of the batch goes where its header says, so its patch follows it there.
            ?.let { rom -> headerConsole(rom) ?: key(rom)?.let { consoleFor(it, choices) } }?.takeIf { it != Console.ARCADE }
    }

    /** The extension that decides a file's console; for a zip, its main entry's. An arcade set decides nothing here. */
    private fun key(picked: Picked): String? {
        val ext = picked.name.substringAfterLast('.', "").lowercase()
        if (isArcadeSet(picked)) return null
        if (ext != "zip") return ext.takeIf { Console.forExtension(it).isNotEmpty() }
        val exts = zipExtensions(picked).filter { it !in ARCHIVES && Console.forExtension(it).isNotEmpty() }
        // A disc's sheet names the console better than its tracks do.
        return exts.firstOrNull { it in DISC_SHEETS } ?: exts.firstOrNull { it != "bin" } ?: exts.firstOrNull()
    }

    /** The extensions of a zip's files, lower-case; empty when it cannot be read. */
    private fun zipExtensions(picked: Picked): List<String> = zipCache.getOrPut(picked.uri) { readZipExtensions(picked) }

    /** Zip listings of the batch being read: [key] and [isArcadeSet] ask for the same zip more than once. Cleared per batch. */
    private val zipCache = java.util.concurrent.ConcurrentHashMap<Uri, List<String>>()

    private fun readZipExtensions(picked: Picked): List<String> = runCatching {
        resolver.openInputStream(picked.uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                generateSequence { zip.nextEntry }.filter { !it.isDirectory }.map { RomIntake.extensionOf(it.name) }.toList()
            }
        }
    }.getOrNull().orEmpty()

    /**
     * An arcade game to place as it is (issue 1146): a 7z, or a zip named after a set the list knows that holds no
     * other console's game ("tetris.zip" with a `.gb` inside is a Game Boy game, extracted as before).
     */
    private fun isArcadeSet(picked: Picked): Boolean =
        isArcadeArchive(picked.name) && (RomIntake.extensionOf(picked.name) == "7z" || !holdsConsoleGame(zipExtensions(picked)))

    /**
     * The console a disc's header names (issue 1511, [DiscHeader]) for a file the GameCube or the Wii could take along
     * with another console; null for any other file, and for a header that tells nothing.
     */
    private fun headerConsole(picked: Picked): Console? = DiscHeader.decides(picked.name) { resolver.openInputStream(picked.uri) }

    private fun consoleFor(ext: String, choices: Map<String, Console>): Console? {
        val candidates = Console.forExtension(ext)
        return if (candidates.size > 1) choices[ext] ?: candidates.first() else candidates.firstOrNull()
    }

    /** Track files named by a .cue or a .gdi (issue 1146) in the batch: they go wherever their sheet goes. */
    private fun cueTracks(files: List<Picked>): Map<String, String> {
        val tracks = mutableMapOf<String, String>()
        for (cue in files.filter { RomIntake.isSheet(it.name) }) {
            val text = resolver.openInputStream(cue.uri)?.use { it.readBytes().decodeToString() } ?: continue
            RomIntake.sheetTracks(cue.name, text).forEach { tracks[it] = cue.name }
        }
        return tracks
    }

    private val _biosRevision = MutableStateFlow(0)

    /** Bumped after every BIOS import: whatever shows BIOS state keys on it, so it reads the disk again. */
    val biosRevision: StateFlow<Int> = _biosRevision.asStateFlow()

    /** Imports the picked [uris] as [console]'s BIOS files; see [importBiosFiles]. */
    suspend fun importBios(console: Console, uris: List<Uri>): BiosImportReport = withContext(Dispatchers.IO) {
        val unreadable = mutableListOf<BiosImportReport.Rejected>()
        val sources = uris.mapNotNull { uri ->
            val picked = runCatching { describe(uri) }.getOrNull()
            if (picked == null) unreadable += BiosImportReport.Rejected(uri.lastPathSegment ?: "?", BiosImportReport.Reason.IO)
            picked?.let { BiosSource(it.name, it.size, { resolver.openInputStream(it.uri) }) }
        }
        try {
            val report = importBiosFiles(console, sources, library.paths.system)
            report.copy(rejected = report.rejected + unreadable)
        } finally {
            _biosRevision.value++
        }
    }

    fun biosPresent(def: BiosDef): Boolean =
        if (def.folder != null) def.presentIn(library.paths.system) else def.files.any { File(library.paths.system, it).exists() }

    private fun importPicked(files: List<Picked>, choices: Map<String, Console>): ImportResult {
        var imported = 0
        var skipped = 0
        var duplicates = 0
        val consoles = LinkedHashSet<Console>()
        val games = LinkedHashSet<String>()
        val followers = cueTracks(files)
        val cueConsole = mutableMapOf<String, Console?>()
        val batch = files.filter { !isPatchName(it.name) }
        // Sheets first, so their tracks know where to go; patches last, so the ROMs they go with are in place (issue 1175).
        for (picked in files.sortedBy { if (RomIntake.isSheet(it.name)) 0 else if (isPatchName(it.name)) 2 else 1 }) {
            val ext = RomIntake.extensionOf(picked.name)
            var console: Console? = null
            // One unreadable file is that file's failure, not the whole batch's.
            val placed = runCatching {
                if (isPatchName(picked.name)) {
                    // Beside the ROM it was made for; with none known, in the console the player named.
                    console = patchConsoleOf(picked, batch, choices) ?: choices[ext]
                    console?.let { c -> resolver.openInputStream(picked.uri)?.use { RomIntake.place(library.paths.roms(c), picked.name, it) } }
                } else if (isArcadeSet(picked)) {
                    // An arcade game is the zip itself, under its own name (issue 1146): never opened or renamed. A
                    // different file of that name already there is left alone, as every duplicate is.
                    console = Console.ARCADE
                    resolver.openInputStream(picked.uri)?.use { RomIntake.place(library.paths.roms(Console.ARCADE), picked.name, it) }
                } else if (ext == "zip") {
                    console = key(picked)?.let { consoleFor(it, choices) }
                    console?.let { c -> resolver.openInputStream(picked.uri)?.use { extractZip(it, c, games) } }
                } else {
                    console = followers[picked.name]?.let { cueConsole[it] } ?: headerConsole(picked) ?: consoleFor(ext, choices)
                    if (RomIntake.isSheet(picked.name)) cueConsole[picked.name] = console
                    // A BIOS file among the games (the Pokémon Mini's bios.min, issue 1512) is not a game: skipped here,
                    // the BIOS screen imports it.
                    console?.takeIf { isGame(it, picked.name) }
                        ?.let { c -> resolver.openInputStream(picked.uri)?.use { RomIntake.place(library.paths.roms(c), picked.name, it) } }
                }
            }.getOrNull()
            if (placed != null) console?.let { consoles += it }
            if (placed != null && ext != "zip" && picked.name !in followers) console?.let { games += "${it.id}/${picked.name}" }
            if (placed != null && ext == "zip" && console == Console.ARCADE) games += "${Console.ARCADE.id}/${picked.name}"
            // A disc's track files are part of the game, not games of their own.
            when {
                placed == null -> skipped++
                picked.name in followers -> Unit
                placed == RomIntake.Placed.COPIED -> imported++
                else -> duplicates++
            }
        }
        return ImportResult(imported, skipped, duplicates = duplicates, consoles = consoles.toList(), games = games.toList())
    }

    /** COPIED when any entry was new, DUPLICATE when every one was already there, null when none fits [console]. */
    private fun extractZip(input: InputStream, console: Console, games: MutableSet<String>): RomIntake.Placed? {
        var result: RomIntake.Placed? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/')
                val ext = RomIntake.extensionOf(name)
                // Disc tracks travel with their sheet even where .bin (or a .gdi's .raw) is not a game of its own.
                // A patch in the zip goes with the zip's game (issue 1175).
                if (!takesFile(console, name) && !RomIntake.isTrackOf(ext, console.extensions)) continue
                // Nor a BIOS file packed with the games (issue 1512).
                if (!isGame(console, name)) continue
                val placed = RomIntake.place(library.paths.roms(console), name, zip)
                if (takesFile(console, name)) games += "${console.id}/$name"
                if (result != RomIntake.Placed.COPIED) result = placed
            }
        }
        return result
    }

    private fun describe(uri: Uri): Picked? {
        // A file:// path (rare: other apps may not send them since Android 7) has no provider to ask.
        if (uri.scheme == "file") return uri.path?.let(::File)?.takeIf { it.isFile }?.let { Picked(uri, it.name, it.length()) }
        return resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) Picked(uri, c.getString(0) ?: return null, if (c.isNull(1)) -1 else c.getLong(1)) else null }
    }

    private fun walkTree(tree: Uri): List<Picked> {
        val out = mutableListOf<Picked>()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val pending = ArrayDeque(listOf(rootId))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        var visited = 0
        while (pending.isNotEmpty() && visited < 5000) {
            val parent = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            resolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    visited++
                    val id = c.getString(0)
                    val name = c.getString(1) ?: continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) pending += id
                    else out += Picked(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3))
                }
            }
        }
        return out
    }
}
