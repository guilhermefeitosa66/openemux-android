package com.openemux.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.carryover.CarryOverState
import com.openemux.mobile.data.carryover.Preview
import com.retroarch.R
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** How many entries "Not in your library" lists; the rest are counted. */
private const val UNMATCHED_SHOWN = 200

/**
 * Settings → Bring over what you had (issue 1179): one folder from RetroArch or ES-DE, a preview of what it would
 * fill, then the import and its undo. [embedded] in the settings pane.
 */
@Composable
fun CarryOverScreen(embedded: Boolean = false) {
    if (!embedded) {
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, SettingsItem.CarryOver.key)
    }
    val a = LocalActions.current
    val manager = a.app.carryOver
    val state by manager.state.collectAsState()
    val last by manager.lastImport.collectAsState()
    var showUnmatched by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // A result left from an earlier visit is not news any more; a preview still waiting is kept.
        if (state !is CarryOverState.Ready) manager.dismiss()
        manager.refresh()
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            showUnmatched = false
            manager.read(uri)
        }
    }
    val busy = state is CarryOverState.Reading || state is CarryOverState.Applying

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
            if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
            FitText(stringResource(R.string.carryover_title), Type.Display, Modifier.padding(top = 4.dp))
            Text(
                stringResource(R.string.carryover_intro),
                style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp),
            )
        }

        when (val s = state) {
            CarryOverState.Reading, CarryOverState.Applying -> Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp).fillMaxWidth().height(54.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                Text("  " + stringResource(if (s is CarryOverState.Reading) R.string.carryover_reading else R.string.carryover_applying), style = Type.Body)
            }
            is CarryOverState.Ready -> PreviewSection(s.preview, showUnmatched, { showUnmatched = !showUnmatched }, manager::apply, manager::dismiss)
            else -> {
                when (s) {
                    is CarryOverState.NothingFound -> Notice(stringResource(R.string.carryover_nothing), NoticeKind.WARN)
                    is CarryOverState.Failed -> Notice(stringResource(if (s.reading) R.string.carryover_failed else R.string.carryover_failed_save), NoticeKind.DANGER)
                    is CarryOverState.Done -> Notice(countString(R.plurals.carryover_done, s.games, s.games), NoticeKind.OK)
                    is CarryOverState.Undone -> Notice(stringResource(R.string.carryover_undone), NoticeKind.OK)
                    else -> Unit
                }
                PrimaryButton(
                    stringResource(if (s is CarryOverState.Idle) R.string.carryover_choose else R.string.carryover_choose_other),
                    { folder.launch(null) }, Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).fillMaxWidth(),
                    icon = Icons.Folder, height = 54.dp,
                )
                Note(stringResource(R.string.carryover_hint_esde))
                Note(stringResource(R.string.carryover_hint_retroarch))
                Note(stringResource(R.string.carryover_hint_android_data))
            }
        }

        last?.takeIf { !busy && state !is CarryOverState.Ready }?.let { record ->
            SectionHeader(stringResource(R.string.carryover_section_undo))
            Card(Modifier.padding(horizontal = 20.dp)) {
                val day = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault()).format(Date(record.at))
                ListRow(
                    stringResource(R.string.carryover_undo_last), subtitle = countString(R.plurals.carryover_undo_desc, record.games.size, day, record.games.size),
                    minHeight = 60.dp, onClick = { manager.undo() },
                )
            }
            Note(stringResource(R.string.carryover_undo_note))
        }
        Spacer(Modifier.height(28.dp))
        Spacer(Modifier.height(hintBarInset))
    } }
}

/** What the folder would fill, the games it does not know, and the two buttons. */
@Composable
private fun PreviewSection(p: Preview, showUnmatched: Boolean, toggleUnmatched: () -> Unit, apply: () -> Unit, cancel: () -> Unit) {
    val sources = p.sources.joinToString(" + ") { it.label }
    Text(
        countString(R.plurals.carryover_found, p.found, sources, p.matched, p.found),
        style = Type.Body, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp),
    )
    if (p.truncated) Notice(stringResource(R.string.carryover_truncated), NoticeKind.WARN)
    if (p.unreadable > 0) Notice(countString(R.plurals.carryover_unreadable, p.unreadable, p.unreadable), NoticeKind.WARN)
    when {
        p.matched == 0 -> Notice(stringResource(R.string.carryover_no_match), NoticeKind.WARN)
        p.changes.isEmpty() -> Notice(stringResource(R.string.carryover_nothing_new), NoticeKind.OK)
        else -> {
            SectionHeader(stringResource(R.string.carryover_section_preview))
            Card(Modifier.padding(horizontal = 20.dp)) {
                val rows = listOf(
                    R.string.carryover_play_time to p.playTime,
                    R.string.carryover_last_played to p.lastPlayed,
                    R.string.carryover_favorites to p.favorites,
                    R.string.carryover_ratings to p.ratings,
                    R.string.carryover_details to p.details,
                ).filter { it.second > 0 }
                rows.forEachIndexed { i, (label, n) ->
                    ListRow(stringResource(label), value = countString(R.plurals.carryover_games, n, n), divider = i > 0)
                }
                if (p.kept > 0) ListRow(
                    stringResource(R.string.carryover_kept_title), subtitle = countString(R.plurals.carryover_kept, p.kept, p.kept),
                    divider = rows.isNotEmpty(), subtitleLines = 2,
                )
            }
        }
    }
    if (p.unmatched.isNotEmpty()) {
        Card(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
            ListRow(stringResource(R.string.carryover_unmatched_title), value = "${p.unmatched.size}", onClick = toggleUnmatched)
            if (showUnmatched) {
                p.unmatched.take(UNMATCHED_SHOWN).forEach { u ->
                    ListRow(u.name, subtitle = u.console?.fullName, divider = true)
                }
                if (p.unmatched.size > UNMATCHED_SHOWN) {
                    val more = p.unmatched.size - UNMATCHED_SHOWN
                    ListRow(countString(R.plurals.carryover_more, more, more), divider = true)
                }
            }
        }
    }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p.changes.isNotEmpty()) PrimaryButton(stringResource(R.string.carryover_apply), apply, Modifier.fillMaxWidth(), icon = Icons.Download, height = 54.dp)
        SecondaryButton(stringResource(R.string.carryover_cancel), cancel, Modifier.fillMaxWidth(), height = 54.dp)
    }
}
