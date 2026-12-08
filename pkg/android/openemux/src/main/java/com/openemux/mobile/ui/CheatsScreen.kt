package com.openemux.mobile.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.Cheat
import com.openemux.mobile.data.Cheats
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import com.retroarch.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Reads and writes of `.cht` files: off the main thread, and not cut short by leaving the screen. */
private val cheatFiles = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * A game's cheats (issue 1043), from the Cheats row of its detail: the list with a switch per cheat, add, edit,
 * reorder and delete, and `.cht` import and export. Every change is saved at once; RetroArch gets the enabled
 * cheats the next time the game starts (GameLauncher), unless RetroAchievements hardcore is on.
 */
@Composable
fun CheatsScreen(key: String) {
    val a = LocalActions.current
    val roms by a.app.library.roms.collectAsState()
    val rom = roms.firstOrNull { it.key == key }
    val store = a.app.library.cheats
    val entries by store.entries.collectAsState()
    val cheevos by a.app.achievements.state.collectAsState()
    // Which cheat the sheet edits: -1 adds one, null shows no sheet.
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    if (rom == null) {
        GamepadButtons(hints = listOf("B" to stringResource(R.string.settings_hint_back)))
        // Removed from the library while the screen was open (or a stale route).
        Box(Modifier.fillMaxSize().background(Oe.Bg))
        return
    }
    val cheats = entries[key].orEmpty()
    val context = LocalContext.current
    GamepadButtons(
        hints = listOf(
            "A" to stringResource(R.string.settings_hint_choose),
            "X" to stringResource(R.string.cheats_add),
            "Y" to stringResource(R.string.cheats_find_hint),
            "B" to stringResource(R.string.settings_hint_back),
        ),
        x = { if (cheats.size < Cheats.MAX_CHEATS_PER_GAME) editing = -1 },
        y = { a.nav.navigate(Routes.cheatCodes(key)) },
        enabled = editing == null,
    )

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val app = context.applicationContext
        // A game renamed or removed while the file was read gets nothing: its key is gone.
        if (uri != null) cheatFiles.launch { importCheats(app, key, uri, { a.app.library.roms.value.any { it.key == key } }, store::edit) }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val app = context.applicationContext
        if (uri != null) cheatFiles.launch { exportCheats(app, store.get(key), uri) }
    }
    val importFile = { open.launch(arrayOf("*/*")) }
    val exportFile = { create.launch("${rom.baseName}.cht") }

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().background(Oe.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
                BackLink(rom.title) { a.nav.popBackStack() }
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FitText(stringResource(R.string.cheats_title), Type.Display, Modifier.weight(1f))
                    // libretro's cheat database (issue 1261).
                    RoundIconButton(Icons.Search, stringResource(R.string.cheats_find), { a.nav.navigate(Routes.cheatCodes(key)) }, background = Oe.Surface)
                    Spacer(Modifier.width(8.dp))
                    FileMenuButton(hasCheats = cheats.isNotEmpty(), onImport = importFile, onExport = exportFile)
                }
                if (cheevos.hardcoreActive) HardcoreBanner(Modifier.padding(top = 12.dp))
                Text(
                    stringResource(R.string.cheats_lead), style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            if (cheats.isEmpty()) {
                EmptyCheats(onImport = importFile, onAdd = { editing = -1 }, onFind = { a.nav.navigate(Routes.cheatCodes(key)) })
            } else {
                Card(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp)) {
                    cheats.forEachIndexed { i, cheat ->
                        if (i > 0) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
                        CheatRow(
                            cheat, first = i == 0, last = i == cheats.lastIndex,
                            // Each change applies to the list as it is now, never to the one this row was drawn from.
                            onToggle = { on -> store.edit(key) { list -> Cheats.replaced(list, i, cheat, cheat.copy(enabled = on)) } },
                            onEdit = { editing = i },
                            onMove = { step -> store.edit(key) { list -> if (list.getOrNull(i) == cheat) Cheats.moved(list, i, step) else list } },
                            onDelete = { store.edit(key) { list -> if (list.getOrNull(i) == cheat) list.filterIndexed { j, _ -> j != i } else list } },
                        )
                    }
                }
                Text(
                    stringResource(R.string.cheats_footer, cheats.count { it.enabled }, cheats.size),
                    style = Type.Caption, modifier = Modifier.padding(start = 24.dp, top = 10.dp),
                )
                PrimaryButton(
                    stringResource(R.string.cheats_add), { editing = -1 },
                    Modifier.padding(horizontal = 20.dp).padding(top = 18.dp).fillMaxWidth(), icon = Icons.Plus,
                    enabled = cheats.size < Cheats.MAX_CHEATS_PER_GAME,
                )
            }
            Spacer(Modifier.height(28.dp))
            Spacer(Modifier.height(hintBarInset))
        }
    }

    editing?.let { index ->
        val cheat = cheats.getOrNull(index)
        CheatSheet(
            cheat, rom.console, number = if (cheat == null) cheats.size + 1 else index + 1,
            onClose = { editing = null },
        ) { saved ->
            editing = null
            store.edit(key) { list -> if (cheat == null) Cheats.appended(list, listOf(saved)).first else Cheats.replaced(list, index, cheat, saved) }
        }
    }
}

/** The Cheats row's value on a game's detail. */
@Composable
fun cheatsSummary(rom: Rom, hardcore: Boolean): String {
    val entries by LocalActions.current.app.library.cheats.entries.collectAsState()
    val cheats = entries[rom.key].orEmpty()
    val enabled = cheats.count { it.enabled }
    return when (Cheats.summary(cheats.size, enabled, hardcore)) {
        Cheats.Summary.NONE -> stringResource(R.string.cheats_none)
        Cheats.Summary.NONE_ENABLED -> pluralStringResource(R.plurals.cheats_summary_off, cheats.size, cheats.size)
        Cheats.Summary.ENABLED -> pluralStringResource(R.plurals.cheats_summary_enabled, enabled, enabled)
        Cheats.Summary.OFF_IN_HARDCORE -> stringResource(R.string.cheats_hardcore_off)
    }
}

@Composable
internal fun HardcoreBanner(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Oe.WarnBg)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Warn, Oe.WarnText, 18.dp)
        Text(stringResource(R.string.cheats_hardcore), style = Type.Body.copy(fontSize = 14.sp, lineHeight = 20.sp, color = Oe.WarnText))
    }
}

@Composable
private fun EmptyCheats(onImport: () -> Unit, onAdd: () -> Unit, onFind: () -> Unit) {
    Column(
        Modifier.readingWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Oe.Surface), contentAlignment = Alignment.Center) {
            Icon(Icons.List, Oe.AccentText, 30.dp)
        }
        Text(stringResource(R.string.cheats_none), style = Type.Title.copy(fontSize = 20.sp), textAlign = TextAlign.Center)
        Text(stringResource(R.string.cheats_empty_body), style = Type.Small, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(stringResource(R.string.cheats_import_short), onImport, Modifier.weight(1f), icon = Icons.Upload)
            PrimaryButton(stringResource(R.string.cheats_add), onAdd, Modifier.weight(1f), icon = Icons.Plus)
        }
        // Codes from libretro's cheat database (issue 1261).
        SecondaryButton(stringResource(R.string.cheats_find), onFind, Modifier.fillMaxWidth(), icon = Icons.Search)
    }
}

/** The import / export button beside the title, with its menu. */
@Composable
private fun FileMenuButton(hasCheats: Boolean, onImport: () -> Unit, onExport: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.cheats_menu)
    Box {
        Box(
            Modifier.size(48.dp).gamepadFocus(corner = 24.dp).clip(CircleShape).background(Oe.Surface)
                .clickable(onClickLabel = label, role = Role.Button) { open = true }
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Download, Oe.Text, 20.dp) }
        PadMenu(open, { open = false }) {
            MenuItem(stringResource(R.string.cheats_import), Icons.Upload) { open = false; onImport() }
            MenuItem(stringResource(R.string.cheats_export), Icons.Download, enabled = hasCheats) { open = false; onExport() }
        }
    }
}

@Composable
private fun CheatRow(
    cheat: Cheat,
    first: Boolean,
    last: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val more = stringResource(R.string.cheats_more, cheat.name)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).gamepadFocus(corner = 12.dp).clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = stringResource(R.string.cheats_edit), role = Role.Button, onClick = onEdit)
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(cheat.name, style = Type.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                cheat.codes.joinToString(" + "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = Type.Small.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            )
        }
        Box(
            Modifier.gamepadFocus(corner = 18.dp).clip(RoundedCornerShape(18.dp))
                .toggleable(cheat.enabled, role = Role.Switch, onValueChange = onToggle)
                .semantics { contentDescription = cheat.name }
                .padding(4.dp),
        ) {
            Switch(
                cheat.enabled, onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Oe.OnAccent, checkedTrackColor = Oe.Accent, checkedBorderColor = Oe.Accent,
                    uncheckedThumbColor = Oe.Chevron, uncheckedTrackColor = Oe.Raised, uncheckedBorderColor = Oe.Chevron,
                ),
            )
        }
        Box {
            Box(
                Modifier.size(padSize(44.dp, 48.dp)).gamepadFocus(corner = 22.dp).clip(CircleShape)
                    .clickable(onClickLabel = more, role = Role.Button) { menu = true }
                    .semantics { contentDescription = more },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Dots, Oe.Muted, 20.dp) }
            PadMenu(menu, { menu = false }) {
                MenuItem(stringResource(R.string.cheats_edit), null) { menu = false; onEdit() }
                MenuItem(stringResource(R.string.cheats_move_up), Icons.ChevronUp, enabled = !first) { menu = false; onMove(-1) }
                MenuItem(stringResource(R.string.cheats_move_down), Icons.ChevronDown, enabled = !last) { menu = false; onMove(1) }
                MenuItem(stringResource(R.string.cheats_delete), Icons.Trash, danger = true) { menu = false; onDelete() }
            }
        }
    }
}

/** A popup menu the pad drives on its own, like a state's options (StateOptionsMenu). */
@Composable
internal fun PadMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val opener = LocalPadScope.current
    // Not keyed on [open]: a new scope while the menu animates out would land focus in the closing popup.
    val menuScope = remember { PadScope() }
    CompositionLocalProvider(LocalPadScope provides menuScope) {
        DropdownMenu(open, onDismiss, Modifier.padPopup(menuScope, opener, onDismiss), containerColor = Oe.Surface2) { content() }
    }
}

@Composable
internal fun MenuItem(text: String, icon: String?, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) Oe.Danger else Oe.Text
    DropdownMenuItem(
        text = { Text(text, style = Type.Body.copy(color = color)) },
        leadingIcon = icon?.let { { Icon(it, if (danger) Oe.Danger else Oe.Muted, 20.dp) } },
        modifier = (if (enabled) Modifier.gamepadFocus(corner = 0.dp) else Modifier).alpha(if (enabled) 1f else 0.4f),
        enabled = enabled,
        onClick = onClick,
    )
}

/** Add ([cheat] null) or edit a cheat: its name, its codes one per line, and the formats the console's cores take. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CheatSheet(cheat: Cheat?, console: Console, number: Int, onClose: () -> Unit, onSave: (Cheat) -> Unit) {
    var name by rememberSaveable { mutableStateOf(cheat?.name.orEmpty()) }
    var codes by rememberSaveable { mutableStateOf(cheat?.codes?.joinToString("\n").orEmpty()) }
    val defaultName = stringResource(R.string.cheats_default_name, number)
    val ready = Cheats.splitCodes(codes).isNotEmpty()
    val formats = Cheats.codeFormats(console)
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (cheat == null) R.string.cheats_add_title else R.string.cheats_edit_title), style = Type.Section)
            OeTextField(stringResource(R.string.cheats_name), name, { name = it }, Modifier.fillMaxWidth())
            OeTextField(stringResource(R.string.cheats_codes), codes, { codes = it }, Modifier.fillMaxWidth(), minLines = 4)
            Text(
                if (formats.isEmpty()) stringResource(R.string.cheats_formats_unknown)
                else stringResource(R.string.cheats_formats, console.displayName, formats.joinToString(", ")),
                style = Type.Small,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.detail_cancel), onClose, Modifier.weight(1f))
                PrimaryButton(
                    stringResource(R.string.cheats_save),
                    {
                        val made = Cheats.make(name, codes, cheat?.enabled ?: true)
                        onSave(if (made.name.isEmpty()) made.copy(name = defaultName) else made)
                    },
                    Modifier.weight(1f), enabled = ready,
                )
            }
        }
    }
}

// ----- .cht files ---------------------------------------------------------------------------------------------------
private fun toast(context: Context, message: String) {
    cheatFiles.launch(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
}

/** Appends the cheats of the file at [uri] to the game's, and says how many came in. */
private fun importCheats(
    context: Context, key: String, uri: Uri, exists: () -> Boolean, edit: (String, (List<Cheat>) -> List<Cheat>) -> Unit,
) {
    val parsed = try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { Cheats.readCapped(it) }
        Cheats.parseCht(Cheats.decode(bytes ?: error("no stream"))) { context.getString(R.string.cheats_default_name, it) }
    } catch (_: Exception) {
        toast(context, context.getString(R.string.cheats_import_failed))
        return
    }
    if (parsed.cheats.isEmpty()) {
        toast(context, context.getString(R.string.cheats_import_none))
        return
    }
    if (!exists()) return
    var left = 0
    edit(key) { list -> Cheats.appended(list, parsed.cheats).also { left = it.second }.first }
    val added = parsed.cheats.size - left
    val res = context.resources
    val parts = mutableListOf(res.getQuantityString(R.plurals.cheats_import_done, added, added))
    if (parsed.skipped > 0) parts += res.getQuantityString(R.plurals.cheats_import_skipped, parsed.skipped, parsed.skipped)
    val dropped = left + parsed.truncated
    if (dropped > 0) parts += context.getString(R.string.cheats_import_full, dropped, Cheats.MAX_CHEATS_PER_GAME)
    toast(context, parts.joinToString(" · "))
}

/** Writes the game's cheats, switches included, to [uri]. */
private fun exportCheats(context: Context, cheats: List<Cheat>, uri: Uri) {
    val ok = try {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Cheats.formatCht(cheats).toByteArray()) } != null
    } catch (_: Exception) {
        false
    }
    toast(context, context.getString(if (ok) R.string.cheats_export_done else R.string.cheats_export_failed))
}
