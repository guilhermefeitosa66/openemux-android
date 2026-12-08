package com.openemux.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.openemux.mobile.data.Captures
import com.openemux.mobile.data.SaveState
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings › Save States and Screenshots (issue 1146, the desktop's issue 1133): every game's states and every
 * screenshot, grouped by game, the newest first, with a switch between the two. A tile opens what can be done with it.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CapturesScreen(screenshots: Boolean, embedded: Boolean = false) {
    val item = if (screenshots) SettingsItem.Screenshots else SettingsItem.SaveStates
    if (!embedded) {
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, item.key)
    }
    val a = LocalActions.current
    val lib = a.app.library
    val context = LocalContext.current
    val roms by lib.roms.collectAsState()
    val libRevision by lib.revision.collectAsState()
    var showShots by rememberSaveable(screenshots) { mutableStateOf(screenshots) }
    var revision by remember { mutableIntStateOf(0) }
    val states by produceState(emptyList<Captures.GameStates>(), roms, libRevision, revision) {
        value = withContext(Dispatchers.IO) { Captures.states(roms) { lib.states(it) } }
    }
    val shots by produceState(emptyList<Captures.GameShots>(), roms, revision) {
        value = withContext(Dispatchers.IO) { Captures.screenshots(lib.paths.screenshots, roms) }
    }
    var stateSheet by remember { mutableStateOf<Pair<Captures.GameStates, SaveState>?>(null) }
    var shotSheet by remember { mutableStateOf<Captures.Shot?>(null) }
    var deleteState by remember { mutableStateOf<SaveState?>(null) }
    // The state being pinned as a starting point (issue 1261), with its game.
    var pinState by remember { mutableStateOf<Pair<com.openemux.mobile.data.Rom, SaveState>?>(null) }
    // The pin outlives its sheet (issue 1261): the copy runs in the screen's scope, not the sheet's.
    val pinScope = rememberCoroutineScope()
    var deleteShot by remember { mutableStateOf<Captures.Shot?>(null) }
    val hardcore = a.app.achievements.state.collectAsState().value.hardcoreActive

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
            if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
            FitText(stringResource(if (showShots) R.string.captures_screenshots else R.string.captures_states), Type.Display, Modifier.padding(top = 4.dp))
        }
        CaptureSwitch(showShots, { showShots = it }, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp))
        if (!showShots) {
            if (states.isEmpty()) Empty(stringResource(R.string.captures_no_states))
            states.forEach { game ->
                GameHeader(game.rom.title, game.rom.console.short)
                TileGrid(game.states.map { st -> Triple(st.thumbnail, stateTag(st.slot), formatAgo(st.modified)) }) { i -> stateSheet = game to game.states[i] }
            }
        } else {
            if (shots.isEmpty()) Empty(stringResource(R.string.captures_no_screenshots))
            shots.forEach { game ->
                GameHeader(game.rom?.title ?: stringResource(R.string.captures_other_games), game.rom?.console?.short)
                TileGrid(game.shots.map { s -> Triple(s.file, null, formatAgo(s.taken)) }) { i -> shotSheet = game.shots[i] }
            }
        }
        Spacer(Modifier.height(28.dp))
        Spacer(Modifier.height(hintBarInset))
    } }

    stateSheet?.let { (game, st) ->
        OeSheet({ stateSheet = null }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("${game.rom.title} · ${stateTag(st.slot)} · ${formatAgo(st.modified)}", style = Type.Small, modifier = Modifier.padding(bottom = 10.dp))
                Card {
                    ListRow(stringResource(R.string.captures_play_state), onClick = {
                        stateSheet = null
                        if (hardcore) Toast.makeText(context, R.string.detail_hardcore_no_load, Toast.LENGTH_SHORT).show()
                        else a.play(game.rom, st.isAuto, st.slot.takeIf { !st.isAuto })
                    })
                    ListRow(stringResource(R.string.captures_game_details), divider = true, onClick = { stateSheet = null; a.nav.navigate(Routes.rom(game.rom.key)) })
                    // A starting point (issue 1261): pinned under the game with a name.
                    ListRow(stringResource(R.string.starting_point_make), divider = true, onClick = { stateSheet = null; pinState = game.rom to st })
                    ListRow(stringResource(R.string.game_state_delete), divider = true, onClick = { stateSheet = null; deleteState = st })
                }
            }
        }
    }
    pinState?.let { (rom, st) -> PinStateSheet(rom, st, pinScope, { pinState = null }) }
    shotSheet?.let { shot ->
        OeSheet({ shotSheet = null }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("${shot.rom?.title ?: shot.file.name} · ${formatAgo(shot.taken)}", style = Type.Small, modifier = Modifier.padding(bottom = 10.dp))
                Card {
                    ListRow(stringResource(R.string.captures_share), onClick = { shotSheet = null; shareScreenshot(context, shot.file) })
                    shot.rom?.let { rom ->
                        ListRow(stringResource(R.string.captures_game_details), divider = true, onClick = { shotSheet = null; a.nav.navigate(Routes.rom(rom.key)) })
                    }
                    ListRow(stringResource(R.string.captures_delete_screenshot), divider = true, onClick = { shotSheet = null; deleteShot = shot })
                }
            }
        }
    }
    deleteState?.let { st -> DeleteStateDialog(st.slot, { deleteState = null }) { lib.deleteState(st); revision++ } }
    deleteShot?.let { shot ->
        OeConfirmDialog(
            { deleteShot = null }, stringResource(R.string.captures_delete_screenshot_title), stringResource(R.string.captures_delete_screenshot_body),
            stringResource(R.string.captures_delete_screenshot), { deleteShot = null; Captures.delete(shot); revision++ }, stringResource(R.string.detail_cancel),
        )
    }
}

@Composable
private fun CaptureSwitch(shots: Boolean, onPick: (Boolean) -> Unit, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp.themed)).background(Oe.Surface).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(false to R.string.captures_states, true to R.string.captures_screenshots).forEach { (value, label) ->
            val on = value == shots
            Box(
                Modifier.weight(1f).height(40.dp).gamepadFocus(corner = 10.dp.themed, background = if (on) Oe.Accent else Color.Transparent)
                    .clip(RoundedCornerShape(10.dp.themed)).clickable(role = Role.Tab) { onPick(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label), style = Type.Button.copy(fontSize = 14.sp, color = if (on) Oe.OnAccent else Oe.Muted))
            }
        }
    }
}

@Composable
private fun GameHeader(title: String, console: String?) {
    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, style = Type.Section, modifier = Modifier.weight(1f), maxLines = 1)
        console?.let { Text(it, style = Type.Small, maxLines = 1) }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, style = Type.Small, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp))
}

/** Three pictures a row: each with its tag (a state's slot) and when it was made. */
@Composable
private fun TileGrid(tiles: List<Triple<File?, String?, String>>, onClick: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.withIndex().chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (i, tile) -> CaptureTile(tile.first, tile.second, tile.third, Modifier.weight(1f)) { onClick(i) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun CaptureTile(picture: File?, tag: String?, ago: String, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.gamepadFocus(corner = 10.dp, mat = FocusMat).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(10.dp)).background(Color.Black)) {
            val bmp by produceState<ImageBitmap?>(null, picture, picture?.lastModified()) {
                value = picture?.let { withContext(Dispatchers.IO) { decodeThumb(it) } }
            }
            bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            tag?.let {
                Box(Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(ChipBackground).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(it, style = Type.Tag.copy(color = Color.White, fontSize = 10.sp))
                }
            }
        }
        Text(ago, style = Type.Caption, modifier = Modifier.padding(top = 5.dp, start = 2.dp))
    }
}

/** A picture small enough for a tile: a screenshot can be the device's full size. */
private fun decodeThumb(file: File): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 320) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

/** The share sheet for a screenshot: a copy in the cache, the only folder of screenshots the file provider hands out. */
private fun shareScreenshot(context: Context, file: File) {
    runCatching {
        val dir = File(context.cacheDir, "capture-share").apply { deleteRecursively(); mkdirs() }
        val copy = file.copyTo(File(dir, file.name), overwrite = true)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.themes", copy)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.captures_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, R.string.captures_share_failed, Toast.LENGTH_SHORT).show() }
}
