package com.openemux.mobile.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SaveState
import com.openemux.mobile.data.StartingPoint
import com.openemux.mobile.data.StartingPoints
import com.retroarch.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The name a starting point made from the state in [slot] (negative: the auto state), saved at [modified], starts
 * with (issue 1261): "Slot 2, <date>" or "Automatic save, <date>", as on the desktop.
 */
fun startingPointDefaultName(context: Context, slot: Int, modified: Long): String {
    val stamp = DateFormat.getMediumDateFormat(context).format(modified) + " " + DateFormat.getTimeFormat(context).format(modified)
    return if (slot < 0) context.getString(R.string.starting_point_default_name_auto, stamp)
    else context.getString(R.string.starting_point_default_name, slot, stamp)
}

/**
 * A game's starting points on its detail screen (issue 1261): the list, the state being pinned, the point being
 * renamed or deleted, and the one waiting for "Play in Softcore". [Section] draws the row, [Dialogs] the sheets.
 */
@Stable
class StartingPointsUi(val rom: Rom, private val lib: Library, private val play: (StartingPoint, Boolean) -> Unit) {
    private val store = StartingPoints(lib.paths.startingPoints)
    var changes by mutableIntStateOf(0)
    var pinning by mutableStateOf<SaveState?>(null)
    var menu by mutableStateOf<StartingPoint?>(null)
    var renaming by mutableStateOf<StartingPoint?>(null)
    var deleting by mutableStateOf<StartingPoint?>(null)
    var softcore by mutableStateOf<StartingPoint?>(null)

    fun list(): List<StartingPoint> = store.list(rom.console.id, rom.key)

    /** Plays [point]; with hardcore on, asks first, since hardcore refuses states (the desktop's dialog). */
    fun open(point: StartingPoint, hardcore: Boolean) {
        if (hardcore) softcore = point else play(point, false)
    }

    fun rename(point: StartingPoint, name: String): Boolean = store.rename(point, name) != null

    fun delete(point: StartingPoint): Boolean = store.delete(point)
}

@Composable
fun rememberStartingPoints(rom: Rom): StartingPointsUi {
    val a = LocalActions.current
    return remember(rom.key) { StartingPointsUi(rom, a.app.library) { point, softcore -> a.playPoint(rom, point, softcore) } }
}

/** The "Starting points" row over the save states: nothing while the game has none. */
@Composable
fun StartingPointsUi.Section(count: Int, hardcore: Boolean, modifier: Modifier = Modifier) {
    val lib = LocalActions.current.app.library
    val revision by lib.revision.collectAsState()
    val points by produceState(emptyList(), rom, revision, changes) { value = withContext(Dispatchers.IO) { list() } }
    if (points.isEmpty()) return
    Column(modifier) {
        Text(stringResource(R.string.starting_points_title), style = Type.Section)
        Text(stringResource(R.string.starting_points_description), style = Type.Small, modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            points.take(count).forEach { point ->
                PointTile(
                    point, Modifier.weight(1f), onClick = { open(point, hardcore) }, onOptions = { menu = point },
                    menu = {
                        PointOptionsMenu(
                            menu == point, { menu = null },
                            onPlay = { open(point, hardcore) }, onRename = { renaming = point }, onDelete = { deleting = point },
                        )
                    },
                )
            }
            repeat(count - points.size.coerceAtMost(count)) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** The sheets and dialogs of [StartingPointsUi]: making one, renaming, deleting, and playing in softcore. */
@Composable
fun StartingPointsUi.Dialogs() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    pinning?.let { st -> PinStateSheet(rom, st, scope, { pinning = null }) { changes++ } }
    renaming?.let { point ->
        PointNameSheet(
            stringResource(R.string.starting_point_rename_title), null, point.name, stringResource(R.string.starting_point_rename_save), { renaming = null },
        ) { name ->
            renaming = null
            scope.launch {
                withContext(Dispatchers.IO) { rename(point, name) }
                changes++
            }
        }
    }
    deleting?.let { point ->
        OeConfirmDialog(
            { deleting = null }, stringResource(R.string.starting_point_delete_title, point.name),
            stringResource(R.string.starting_point_delete_body), stringResource(R.string.starting_point_delete),
            {
                deleting = null
                scope.launch {
                    val gone = withContext(Dispatchers.IO) { delete(point) }
                    changes++
                    Toast.makeText(context, if (gone) R.string.starting_point_deleted else R.string.starting_point_delete_failed, Toast.LENGTH_SHORT).show()
                }
            },
            stringResource(R.string.starting_point_cancel),
        )
    }
    softcore?.let { point ->
        OeConfirmDialog(
            { softcore = null }, stringResource(R.string.starting_point_hardcore_title), stringResource(R.string.starting_point_hardcore_body),
            stringResource(R.string.starting_point_hardcore_play), { softcore = null; open(point, false) },
            stringResource(R.string.starting_point_cancel), confirmColor = Oe.AccentText,
        )
    }
}

/**
 * "Make a Starting Point" for [st], a state of [rom] (issue 1261): its name, then the copy, off the main thread, with a
 * toast saying how it went. [onDone] runs as the sheet closes, [onMade] once the copy is written. The copy runs in
 * [scope], the caller's: the sheet's own would be cancelled as it closes, taking the toast and the refresh with it.
 */
@Composable
fun PinStateSheet(rom: Rom, st: SaveState, scope: CoroutineScope, onDone: () -> Unit, onMade: () -> Unit = {}) {
    val context = LocalContext.current
    val lib = LocalActions.current.app.library
    val initial = remember(st) { startingPointDefaultName(context, st.slot, st.modified) }
    PointNameSheet(
        stringResource(R.string.starting_point_create_title), stringResource(R.string.starting_point_create_body),
        initial, stringResource(R.string.starting_point_create), onDone,
    ) { name ->
        onDone()
        scope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    StartingPoints(lib.paths.startingPoints).create(rom.console.id, rom.key, st.file, st.thumbnail, name, lib.effectiveCore(rom).id)
                }.getOrNull()
            }
            lib.touch()
            onMade()
            val text = if (made != null) context.getString(R.string.starting_point_created, made.name) else context.getString(R.string.starting_point_create_failed)
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
}

/** A starting point: its picture in a 3:2 tile with the three-dots button, its name under it (like [StateTile]). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PointTile(point: StartingPoint, modifier: Modifier, onClick: () -> Unit, onOptions: () -> Unit, menu: @Composable () -> Unit) {
    val label = stringResource(R.string.starting_point_options, point.name)
    val tileFocus = remember { FocusRequester() }
    val optionsFocus = remember { FocusRequester() }
    Column(
        Modifier.gamepadFocus(corner = 10.dp, mat = FocusMat).then(modifier)
            .focusRequester(tileFocus).focusProperties { right = optionsFocus }
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onOptions),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
            val shot = point.screenshot
            val bmp by produceState<ImageBitmap?>(null, shot) {
                value = shot?.let { withContext(Dispatchers.IO) { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }
            }
            bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            Box(Modifier.align(Alignment.TopEnd)) {
                Box(
                    Modifier.size(MinTouchTarget).gamepadFocus(corner = 24.dp).clip(CircleShape)
                        .focusRequester(optionsFocus).focusProperties { left = tileFocus }
                        .clickable(onClickLabel = label, role = Role.Button, onClick = onOptions).semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(ChipBackground), contentAlignment = Alignment.Center) {
                        Icon(Icons.Dots, Color.White, 18.dp)
                    }
                }
                menu()
            }
        }
        Text(point.name, style = Type.Caption.copy(color = Oe.Text, fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp, start = 2.dp))
    }
}

/** A starting point's options: Play, Rename…, Delete; a popup the pad drives, like [StateOptionsMenu]. */
@Composable
private fun PointOptionsMenu(open: Boolean, onDismiss: () -> Unit, onPlay: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val opener = LocalPadScope.current
    val menuScope = remember { PadScope() }
    CompositionLocalProvider(LocalPadScope provides menuScope) {
        DropdownMenu(open, onDismiss, Modifier.padPopup(menuScope, opener, onDismiss), containerColor = Oe.Surface2) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.starting_point_play), style = Type.Body) },
                leadingIcon = { Icon(Icons.Play, Oe.Text, 20.dp) },
                modifier = Modifier.gamepadFocus(corner = 0.dp),
                onClick = { onDismiss(); onPlay() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.starting_point_rename), style = Type.Body) },
                leadingIcon = { Icon(Icons.Pencil, Oe.Text, 20.dp) },
                modifier = Modifier.gamepadFocus(corner = 0.dp),
                onClick = { onDismiss(); onRename() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.starting_point_delete), style = Type.Body.copy(color = Oe.Danger)) },
                leadingIcon = { Icon(Icons.Trash, Oe.Danger, 20.dp) },
                modifier = Modifier.gamepadFocus(corner = 0.dp),
                onClick = { onDismiss(); onDelete() },
            )
        }
    }
}

/** A name to type for a starting point: making one ([body] says what it is) or renaming it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PointNameSheet(title: String, body: String?, initial: String, action: String, onClose: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val clean = StartingPoints.cleanName(name)
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = Type.Title.copy(fontSize = 22.sp))
            if (body != null) Text(body, style = Type.Small)
            OeTextField(
                stringResource(R.string.starting_point_name), name, { name = it.take(StartingPoints.MAX_NAME) }, Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (clean.isNotEmpty()) onSave(clean) }),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.starting_point_cancel), onClose, Modifier.weight(1f))
                PrimaryButton(action, { onSave(clean) }, Modifier.weight(1f), enabled = clean.isNotEmpty())
            }
        }
    }
}

/** Pins [state] (with [thumb]) from the pause sheet's process, under its default name; the point, or null. */
fun pinFromGame(pointsDir: File, consoleId: String, romKey: String, state: File, thumb: File?, name: String, core: String): StartingPoint? =
    runCatching { StartingPoints(pointsDir).create(consoleId, romKey, state, thumb, name, core) }.getOrNull()
