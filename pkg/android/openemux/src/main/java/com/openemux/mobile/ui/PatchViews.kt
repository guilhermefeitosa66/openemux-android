package com.openemux.mobile.ui

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retroarch.R
import com.openemux.mobile.data.PatchFormat
import com.openemux.mobile.data.Patcher
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SaveCopy
import com.openemux.mobile.data.SaveCopyReason
import com.openemux.mobile.data.isPatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The games a patch can be played on (issue 1175): its console's games, patches left out, [current] marked. A pick
 * calls [onPick].
 */
@Composable
fun PatchBaseList(patch: Rom, current: Rom?, onPick: (Rom) -> Unit) {
    val roms by LocalActions.current.app.library.roms.collectAsState()
    val candidates = remember(roms, patch) { roms.filter { it.console == patch.console && !it.isPatch } }
    if (candidates.isEmpty()) {
        Text(stringResource(R.string.patch_base_none, patch.console.displayName), style = Type.Small)
        return
    }
    Card {
        candidates.forEachIndexed { i, rom ->
            ListRow(
                rom.title, subtitle = rom.file.name, divider = i > 0, minHeight = 60.dp,
                selected = rom.key == current?.key, onClick = { onPick(rom) },
            )
        }
    }
}

/** What Game details knows of a patch: its format, the ROM it plays, and what the ROM must be when none is found. */
private class PatchInfo(val format: PatchFormat, val base: Rom?, val expected: String?)

/**
 * The "Patch" card of a patch entry's details (issue 1175): the format, the base ROM with a way to change it, or
 * "Base ROM missing" (with the CRC32 a BPS/UPS patch expects) and a way to pick it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatchCard(rom: Rom, modifier: Modifier = Modifier) {
    val library = LocalActions.current.app.library
    val revision by library.revision.collectAsState()
    val meta by library.meta.collectAsState()
    val info by produceState<PatchInfo?>(null, rom, revision, meta.roms[rom.key]?.patchBase) {
        value = withContext(Dispatchers.IO) {
            PatchInfo(PatchFormat.of(rom.file.name)!!, library.patchBase(rom), Patcher.source(rom.file)?.crcText)
        }
    }
    var picking by remember { mutableStateOf(false) }
    val shown = info ?: return
    Column(modifier) {
        Text(stringResource(R.string.patch_section).uppercase(), style = Type.SectionCaps, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        Card {
            ListRow(stringResource(R.string.patch_format, shown.format.extension.uppercase()))
            val base = shown.base
            if (base != null) {
                ListRow(
                    stringResource(R.string.patch_base), value = base.title, subtitle = base.file.name, divider = true, minHeight = 60.dp,
                    onClick = { picking = true },
                )
            } else {
                ListRow(
                    stringResource(R.string.patch_base_missing),
                    subtitle = shown.expected?.let { stringResource(R.string.patch_base_expects, it) },
                    divider = true, minHeight = 60.dp,
                )
            }
            ListRow(
                stringResource(if (base != null) R.string.patch_base_change else R.string.patch_base_choose),
                divider = true, onClick = { picking = true },
            )
        }
    }
    if (picking) {
        OeSheet({ picking = false }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.patch_base_choose_title), style = Type.Title.copy(fontSize = 22.sp))
                PatchBaseList(rom, shown.base) { base ->
                    library.setPatchBase(rom, base)
                    picking = false
                }
            }
        }
    }
}

/** "After playing 1 h 12 min", "Before playing"...: why a copy was kept. */
fun saveCopyReason(context: Context, copy: SaveCopy): String = when (copy.reason) {
    SaveCopyReason.AFTER_PLAY -> copy.sessionSeconds?.let { context.getString(R.string.save_history_after_play, sessionLength(context, it)) }
        ?: context.getString(R.string.save_history_after_play_plain)
    SaveCopyReason.BEFORE_PLAY -> context.getString(R.string.save_history_before_play)
    SaveCopyReason.BEFORE_RESTORE -> context.getString(R.string.save_history_before_restore)
    SaveCopyReason.BEFORE_IMPORT -> context.getString(R.string.save_history_before_import)
    SaveCopyReason.BEFORE_RECEIVE -> copy.label?.let { context.getString(R.string.save_history_before_receive_from, it) }
        ?: context.getString(R.string.save_history_before_receive)
    SaveCopyReason.BEFORE_BACKUP -> context.getString(R.string.save_history_before_backup)
    SaveCopyReason.BEFORE_PREVIOUS -> context.getString(R.string.save_history_before_previous)
    SaveCopyReason.RECEIVED_UNUSED -> copy.label?.let { context.getString(R.string.save_history_received_unused, it) }
        ?: context.getString(R.string.save_history_received_unused_plain)
}

/** "1 h 12 min", "12 min", "under a minute". */
fun sessionLength(context: Context, seconds: Long): String {
    val minutes = seconds / 60
    return when {
        minutes < 1 -> context.getString(R.string.save_history_under_minute)
        minutes < 60 -> context.getString(R.string.save_history_minutes, minutes)
        else -> context.getString(R.string.save_history_hours, minutes / 60, minutes % 60)
    }
}

/** The save history's list (issue 1175): newest first, each copy's date, why it was kept and its size. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveHistorySheet(copies: List<SaveCopy>, onPick: (SaveCopy) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.save_history), style = Type.Title.copy(fontSize = 22.sp))
            if (copies.isEmpty()) {
                Text(stringResource(R.string.save_history_empty), style = Type.Small)
            } else {
                Text(stringResource(R.string.save_history_hint), style = Type.Small)
                Card(Modifier.fillMaxWidth()) {
                    copies.forEachIndexed { i, copy ->
                        ListRow(
                            DateUtils.formatDateTime(context, copy.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
                            subtitle = saveCopyReason(context, copy) + " · " + Formatter.formatShortFileSize(context, copy.size),
                            divider = i > 0, minHeight = 60.dp, onClick = { onPick(copy) },
                        )
                    }
                }
            }
        }
    }
}

/** Half see-through while [rom] is a patch whose base ROM is not found (issue 1175). */
@Composable
fun Modifier.missingBaseDim(rom: Rom): Modifier {
    if (!rom.isPatch) return this
    val missing by LocalActions.current.app.library.missingBases.collectAsState()
    return if (rom.key in missing) alpha(MISSING_BASE_ALPHA) else this
}

private const val MISSING_BASE_ALPHA = 0.5f
