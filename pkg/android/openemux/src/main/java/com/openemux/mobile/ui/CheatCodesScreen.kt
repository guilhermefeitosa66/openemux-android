package com.openemux.mobile.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.CheatDatabase
import com.openemux.mobile.data.Cheat
import com.openemux.mobile.data.Cheats
import com.openemux.mobile.data.DbEntry
import com.openemux.mobile.data.DbFile
import com.openemux.mobile.data.Rom
import com.retroarch.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Where the database comes from: the screen's source line links to it (CC BY-SA 4.0 asks for the source). */
private const val SOURCE_URL = "https://github.com/libretro/libretro-database"

/**
 * The one download of libretro's cheat database at a time (issue 1261): it goes on when the screen is left, and the
 * screen shows it again when it comes back. A failure with a copy already kept leaves that copy in use and says why
 * in a toast; with none, the screen shows it.
 */
internal object CheatDbDownload {
    sealed interface State {
        data class Running(val done: Long, val total: Long) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()
    /** Bumped each time a new copy is in place, so what was read from the old one is read again. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(context: Context, db: CheatDatabase) {
        // A cancelled download may still be blocked in a read: it does not count as running, but the new one waits for
        // it to finish (and remove its partial file) before writing its own.
        val previous = job
        if (previous != null && previous.isActive && !previous.isCancelled) return
        val app = context.applicationContext
        _state.value = State.Running(0, 0)
        lateinit var mine: Job
        // Only the latest download speaks: one cancelled before it never overwrites its state.
        fun current() = synchronized(this) { job === mine }
        mine = scope.launch(start = CoroutineStart.LAZY) {
            previous?.cancelAndJoin()
            try {
                db.download { done, total -> if (current()) _state.value = State.Running(done, total) }
                if (current()) {
                    _state.value = null
                    _revision.value++
                }
            } catch (e: CancellationException) {
                if (current()) _state.value = null
                throw e
            } catch (e: IOException) {
                if (!current()) return@launch
                val message = e.message ?: e.javaClass.simpleName
                if (db.available()) {
                    _state.value = null
                    toast(app, app.getString(R.string.cheats_codes_failed_body, message))
                } else {
                    _state.value = State.Failed(message)
                }
            }
        }
        job = mine
        mine.start()
    }

    @Synchronized
    fun cancel() {
        // Kept, cancelled, so the next start waits for it.
        job?.cancel()
        _state.value = null
    }

    /** Forgets a failure shown, back to the question. */
    fun dismiss() {
        if (_state.value is State.Failed) _state.value = null
    }
}

private fun toast(context: Context, message: String) {
    CoroutineScope(Dispatchers.Main).launch { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
}

/** What the database has for a game, as the screen shows it. */
private sealed interface Found {
    data object Loading : Found
    /** The database has no folder for the game's console. */
    data object NoConsole : Found
    /** No file is named like the game. */
    data object None : Found
    data class Game(val game: String, val files: List<DbFile>) : Found
}

/** One file's codes, as the screen shows them. */
private sealed interface Codes {
    data object Loading : Codes
    data class Failed(val message: String) : Codes
    data class Read(val entries: List<DbEntry>) : Codes
}

/**
 * Codes for a game from libretro's cheat database (issue 1261; the desktop's issue 1214), from the Cheats screen: the
 * offer to download the database (never without the player's tap, its size stated), then the codes of the game's
 * files, by cheat device, with a search; a picked code becomes an ordinary cheat, switched on. When the file name
 * finds nothing, or the wrong game, "Search all games" picks it by title, and the pick is remembered.
 */
@Composable
fun CheatCodesScreen(key: String) {
    val a = LocalActions.current
    val roms by a.app.library.roms.collectAsState()
    val rom = roms.firstOrNull { it.key == key }
    val db = a.app.cheatDatabase
    val download by CheatDbDownload.state.collectAsState()
    val revision by CheatDbDownload.revision.collectAsState()
    val cheevos by a.app.achievements.state.collectAsState()
    var picking by rememberSaveable { mutableStateOf(false) }
    // The pick made on this screen; read from the store the first time.
    var pick by remember(key) { mutableStateOf(a.app.library.cheatPicks.get(key)) }
    GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
    if (rom == null) {
        Box(Modifier.fillMaxSize().background(Oe.Bg))
        return
    }
    BackHandler(enabled = picking) { picking = false }
    if (picking) {
        GamePicker(rom, db, revision, onBack = { picking = false }) { game ->
            a.app.library.cheatPicks.set(key, game)
            pick = game
            picking = false
        }
        return
    }
    val context = LocalContext.current
    var available by remember(revision) { mutableStateOf(db.available()) }
    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().background(Oe.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
                BackLink(stringResource(R.string.cheats_title)) { a.nav.popBackStack() }
                FitText(stringResource(R.string.cheats_codes_title), Type.Display, Modifier.padding(top = 4.dp))
                Text(rom.title, style = Type.Small, modifier = Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (cheevos.hardcoreActive) HardcoreBanner(Modifier.padding(top = 12.dp))
            }
            when (val state = download) {
                is CheatDbDownload.State.Running -> DownloadProgress(state) { CheatDbDownload.cancel(); available = db.available() }
                is CheatDbDownload.State.Failed -> if (!available) {
                    Message(
                        stringResource(R.string.cheats_codes_failed_title),
                        stringResource(R.string.cheats_codes_failed_body, state.message),
                        stringResource(R.string.cheats_codes_retry), Icons.Refresh,
                    ) { CheatDbDownload.start(context, db) }
                } else GameCodes(rom, db, pick, revision) { picking = true }
                null -> if (!available) {
                    Message(
                        stringResource(R.string.cheats_codes_download_title),
                        stringResource(R.string.cheats_codes_download_body, CheatDatabase.APPROX_SIZE_MB),
                        stringResource(R.string.cheats_codes_download), Icons.Download,
                    ) { CheatDbDownload.start(context, db) }
                } else GameCodes(rom, db, pick, revision) { picking = true }
            }
            SourceLine()
            Spacer(Modifier.height(28.dp))
            Spacer(Modifier.height(hintBarInset))
        }
    }
}

/** A card with a title, a line and one button: the offer to download, and a failed download. */
@Composable
private fun Message(title: String, body: String, action: String, icon: String, onAction: () -> Unit) {
    Card(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = Type.Section, modifier = Modifier.semantics { heading() })
            Text(body, style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp))
            PrimaryButton(action, onAction, Modifier.fillMaxWidth(), icon = icon)
        }
    }
}

@Composable
private fun DownloadProgress(state: CheatDbDownload.State.Running, onCancel: () -> Unit) {
    Card(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.cheats_codes_downloading), style = Type.Body)
            if (state.total > 0) {
                LinearProgressIndicator({ (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = Oe.AccentBright, trackColor = Oe.Divider)
                Text(stringResource(R.string.cheats_codes_progress, state.done / MB, state.total / MB), style = Type.Caption)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Oe.AccentBright, trackColor = Oe.Divider)
            }
            SecondaryButton(stringResource(R.string.detail_cancel), onCancel, Modifier.fillMaxWidth())
        }
    }
}

private const val MB = 1024L * 1024L

/** The empty answers: a line, and the search by title when it helps. */
@Composable
private fun Empty(title: String?, body: String, onSearch: (() -> Unit)?) {
    Column(
        Modifier.readingWidth().padding(horizontal = 32.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title != null) Text(title, style = Type.Title.copy(fontSize = 20.sp), textAlign = TextAlign.Center)
        Text(body, style = Type.Small, textAlign = TextAlign.Center)
        if (onSearch != null) {
            Spacer(Modifier.height(6.dp))
            SecondaryButton(stringResource(R.string.cheats_codes_search_games), onSearch, Modifier.fillMaxWidth(), icon = Icons.Search)
        }
    }
}

/** The game the database has for [rom] (its pick, else the best match) and its codes. */
@Composable
private fun GameCodes(rom: Rom, db: CheatDatabase, pick: String?, revision: Int, onSearchGames: () -> Unit) {
    val found by androidx.compose.runtime.produceState<Found>(Found.Loading, rom.key, pick, revision) {
        value = withContext(Dispatchers.IO) {
            if (!db.hasConsole(rom.console)) return@withContext Found.NoConsole
            val games = db.games(rom.console)
            val game = pick?.takeIf { it in games } ?: db.match(rom.console, rom.file.name, rom.title).firstOrNull()
            val files = game?.let { db.files(rom.console, it) }.orEmpty()
            if (game == null || files.isEmpty()) Found.None else Found.Game(game, files)
        }
    }
    when (val f = found) {
        Found.Loading -> Loading()
        Found.NoConsole -> Empty(null, stringResource(R.string.cheats_codes_no_console, rom.console.displayName), null)
        Found.None -> Empty(stringResource(R.string.cheats_codes_none_title), stringResource(R.string.cheats_codes_none_body), onSearchGames)
        is Found.Game -> FileCodes(rom, db, f, revision, onSearchGames)
    }
}

@Composable
private fun Loading() {
    LinearProgressIndicator(Modifier.padding(horizontal = 20.dp).padding(top = 24.dp).fillMaxWidth(), color = Oe.AccentBright, trackColor = Oe.Divider)
}

/** The game's files, the codes of the one picked, and the search over them. */
@Composable
private fun FileCodes(rom: Rom, db: CheatDatabase, found: Found.Game, revision: Int, onSearchGames: () -> Unit) {
    val a = LocalActions.current
    val context = LocalContext.current
    val store = a.app.library.cheats
    val entries by store.entries.collectAsState()
    val mine = entries[rom.key].orEmpty()
    var selected by remember(found) { mutableIntStateOf(0) }
    val file = found.files.getOrElse(selected) { found.files.first() }
    var query by rememberSaveable(found.game) { mutableStateOf("") }
    val codes by androidx.compose.runtime.produceState<Codes>(Codes.Loading, file, revision) {
        value = withContext(Dispatchers.IO) {
            try {
                Codes.Read(db.read(rom.console, file.stem))
            } catch (e: IOException) {
                Codes.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
    val rawCodes = stringResource(R.string.cheats_codes_raw)
    val full = stringResource(R.string.cheats_codes_full, Cheats.MAX_CHEATS_PER_GAME)
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FilePicker(found, selected, rawCodes) { selected = it }
        val formats = Cheats.codeFormats(rom.console)
        if (formats.isNotEmpty()) Text(stringResource(R.string.cheats_formats, rom.console.displayName, formats.joinToString(", ")), style = Type.Small)
        OeTextField(
            stringResource(R.string.cheats_codes_search), query, { query = it }, Modifier.fillMaxWidth(),
            onClear = { query = "" }, clearLabel = stringResource(R.string.cheats_codes_search_clear),
        )
    }
    when (val c = codes) {
        Codes.Loading -> Loading()
        is Codes.Failed -> Empty(null, stringResource(R.string.cheats_codes_read_failed, c.message), null)
        is Codes.Read -> {
            val shown = CheatCodesView.visible(c.entries, query)
            if (shown.isEmpty()) {
                Empty(null, stringResource(R.string.cheats_codes_no_results), null)
            } else {
                Card(Modifier.padding(horizontal = 20.dp).padding(top = 14.dp)) {
                    shown.forEachIndexed { i, entry ->
                        if (i > 0) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
                        if (entry.heading) Heading(entry.name)
                        else CodeRow(entry, added = CheatCodesView.added(mine, entry)) {
                            var left = 0
                            store.edit(rom.key) { list -> CheatCodesView.add(list, entry).also { left = it.second }.first }
                            if (left > 0) toast(context, full)
                        }
                    }
                }
            }
        }
    }
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryButton(stringResource(R.string.cheats_codes_search_games), onSearchGames, Modifier.fillMaxWidth(), icon = Icons.Search)
        if (db.stale()) CheckForNewCodes(db)
    }
}

/** "From": which file's codes are shown, by cheat device. Shown only when the game has more than one file. */
@Composable
private fun FilePicker(found: Found.Game, selected: Int, rawCodes: String, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.cheats_codes_file)
    fun name(f: DbFile) = f.device ?: rawCodes
    val current = found.files.getOrElse(selected) { found.files.first() }
    Column {
        Text(label, style = Type.Caption.copy(color = Oe.Muted), modifier = Modifier.padding(bottom = 6.dp))
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).gamepadFocus(corner = 14.dp, background = Oe.Surface).clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = found.files.size > 1, onClickLabel = label, role = Role.Button) { open = true }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name(current), style = Type.Body)
                    Text(found.game, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (found.files.size > 1) Icon(Icons.ChevronDown, Oe.Muted, 18.dp)
            }
            PadMenu(open, { open = false }) {
                found.files.forEachIndexed { i, f ->
                    MenuItem(name(f), if (i == selected) Icons.Check else null) { open = false; onPick(i) }
                }
            }
        }
    }
}

@Composable
private fun Heading(name: String) {
    Text(
        name.uppercase(), style = Type.SectionCaps,
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun CodeRow(entry: DbEntry, added: Boolean, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.name, style = Type.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (entry.fits) entry.codes.replace(Cheats.CODE_SEPARATOR, " + ") else stringResource(R.string.cheats_codes_too_long),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = if (entry.fits) Type.Small.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp) else Type.Small,
            )
        }
        if (entry.fits) {
            val label = stringResource(if (added) R.string.cheats_codes_added else R.string.cheats_codes_add, entry.name)
            Box(
                Modifier.size(padSize(44.dp, 48.dp)).gamepadFocus(corner = 22.dp).clip(CircleShape)
                    .background(if (added) Oe.OkBg else Oe.Surface2)
                    .clickable(enabled = !added, onClickLabel = label, role = Role.Button, onClick = onAdd)
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) { Icon(if (added) Icons.Check else Icons.Plus, if (added) Oe.Ok else Oe.Text, 20.dp) }
        }
    }
}

/** Past 30 days, one HEAD request: a newer database is downloaded, else "up to date". */
@Composable
private fun CheckForNewCodes(db: CheatDatabase) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val upToDate = stringResource(R.string.cheats_codes_up_to_date)
    SecondaryButton(
        stringResource(R.string.cheats_codes_check),
        {
            busy = true
            scope.launch {
                try {
                    if (db.newerAvailable()) CheatDbDownload.start(context, db) else toast(context, upToDate)
                } catch (e: IOException) {
                    toast(context, context.getString(R.string.cheats_codes_check_failed, e.message ?: e.javaClass.simpleName))
                } finally {
                    busy = false
                }
            }
        },
        Modifier.fillMaxWidth(), icon = Icons.Refresh, busy = busy,
    )
}

/** The source and its licence, linked: CC BY-SA 4.0 asks for both. */
@Composable
private fun SourceLine() {
    val uri = LocalUriHandler.current
    Text(
        stringResource(R.string.cheats_codes_source), style = Type.Caption,
        modifier = Modifier.padding(horizontal = 20.dp).padding(top = 18.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button) { runCatching { uri.openUri(SOURCE_URL) } }.padding(vertical = 6.dp),
    )
}

/** "Find the game": every game of the console in the database, by a search on its title. */
@Composable
private fun GamePicker(rom: Rom, db: CheatDatabase, revision: Int, onBack: () -> Unit, onPick: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf(rom.title) }
    val results by androidx.compose.runtime.produceState<List<String>?>(null, query, revision) {
        // A short pause while typing: the search reads every game of the console.
        delay(150)
        value = withContext(Dispatchers.IO) { db.search(rom.console, query) }
    }
    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().background(Oe.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BackLink(stringResource(R.string.cheats_codes_title), onBack)
                FitText(stringResource(R.string.cheats_games_title), Type.Display)
                OeTextField(
                    stringResource(R.string.cheats_games_search), query, { query = it }, Modifier.fillMaxWidth(),
                    onClear = { query = "" }, clearLabel = stringResource(R.string.cheats_codes_search_clear),
                )
            }
            when (val list = results) {
                null -> Loading()
                else -> if (list.isEmpty()) Empty(null, stringResource(R.string.cheats_games_none), null)
                else Card(Modifier.padding(horizontal = 20.dp).padding(top = 14.dp)) {
                    list.forEachIndexed { i, game ->
                        if (i > 0) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
                        Text(
                            game, style = Type.Body,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).gamepadFocus(corner = 12.dp).clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { onPick(game) }.padding(horizontal = 14.dp, vertical = 14.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Spacer(Modifier.height(hintBarInset))
        }
    }
}

/** The screen's rules with no Compose in them, so the JVM tests reach them. */
internal object CheatCodesView {
    /** The entries a search shows: all of them with no words; else the codes whose name holds every word, no headings. */
    fun visible(entries: List<DbEntry>, query: String): List<DbEntry> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return entries
        return entries.filter { e -> !e.heading && words.all { it in e.name.lowercase() } }
    }

    /** Whether the player's [cheats] already have [entry]'s codes. */
    fun added(cheats: List<Cheat>, entry: DbEntry): Boolean = Cheats.splitCodes(entry.codes).let { codes -> cheats.any { it.codes == codes } }

    /** [list] with [entry] after it, switched on, unless it is there already; and how many did not fit (0 or 1). */
    fun add(list: List<Cheat>, entry: DbEntry): Pair<List<Cheat>, Int> {
        if (!entry.fits || added(list, entry)) return list to 0
        return Cheats.appended(list, listOf(Cheats.make(entry.name, entry.codes, enabled = true)))
    }
}
