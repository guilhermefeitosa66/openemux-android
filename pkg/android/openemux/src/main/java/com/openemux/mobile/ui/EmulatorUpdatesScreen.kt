package com.openemux.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.Setup.UpdateCheck
import com.openemux.mobile.ui.share.sizeText
import com.retroarch.R
import kotlinx.coroutines.launch

/**
 * "Update emulators" (issue 1361): the shelf's pill after an app update found something newer, the settings row's
 * second line, and the sheet both open, which checks, lists what changed with its size, and updates on the tap.
 */
@Composable
fun EmulatorUpdatesPill(modifier: Modifier = Modifier) {
    val app = LocalActions.current.app
    val state by app.setup.updates.collectAsState()
    val prompt by app.setup.prompt.collectAsState()
    var sheet by remember { mutableStateOf(false) }
    val running = state as? UpdateCheck.Running
    val failed = (state as? UpdateCheck.Failed)?.takeIf { it.left.isNotEmpty() }
    val ready = (state as? UpdateCheck.Ready)?.takeIf { it.items.isNotEmpty() && prompt }
    AnimatedVisibility(running != null || failed != null || ready != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        UpdatesPillFace(
            when {
                running != null -> stringResource(R.string.settings_updates_pill_running, running.done + 1, running.total)
                failed != null -> stringResource(R.string.settings_updates_pill_failed)
                else -> stringResource(R.string.settings_updates_pill, ready?.items?.size ?: 0)
            },
            running?.let { (it.done.toFloat() / it.total.coerceAtLeast(1)) }, failed != null, modifier,
        ) { sheet = true }
    }
    if (sheet) EmulatorUpdatesSheet { sheet = false }
}

/** The pill's look, [SetupPill]'s: [progress] null when nothing runs. */
@Composable
fun UpdatesPillFace(text: String, progress: Float?, failed: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().heightIn(min = 44.dp).gamepadFocus(corner = 14.dp, background = if (failed) Oe.WarnBg else Oe.Surface).clip(RoundedCornerShape(14.dp))
            .border(1.dp, if (failed) Oe.Warn else Oe.Border, RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (progress != null) CircularProgressIndicator(Modifier.size(18.dp), color = Oe.AccentBright, trackColor = Oe.Raised, strokeWidth = 2.dp)
            else Icon(if (failed) Icons.Alert else Icons.Download, if (failed) Oe.Warn else Oe.AccentText, 18.dp)
            Text(text, style = Type.BodyMedium, modifier = Modifier.weight(1f), maxLines = 2)
            Icon(Icons.Chevron, Oe.Chevron, 18.dp)
        }
        if (progress != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(3.dp).background(Oe.AccentBright))
    }
}

/** The settings row's second line; [installed] false when no emulator is on the device yet. */
@Composable
fun emulatorUpdatesSummary(state: UpdateCheck, installed: Boolean): String = when {
    state is UpdateCheck.Running -> stringResource(R.string.settings_updates_running, state.done + 1, state.total)
    state is UpdateCheck.Failed -> state.message()
    !installed -> stringResource(R.string.settings_updates_none_installed)
    state is UpdateCheck.Checking -> stringResource(R.string.settings_updates_checking)
    state is UpdateCheck.Ready && state.items.isNotEmpty() -> pluralStringResource(R.plurals.settings_updates_found, state.items.size, state.items.size, sizeText(state.bytes))
    state is UpdateCheck.Ready && state.updated > 0 -> pluralStringResource(R.plurals.settings_updates_done, state.updated, state.updated)
    state is UpdateCheck.Ready -> stringResource(R.string.settings_updates_current)
    else -> stringResource(R.string.settings_updates_row_idle)
}

@Composable
private fun UpdateCheck.Failed.message(): String = stringResource(reason, name ?: stringResource(R.string.settings_updates_item_check), detail)

/** How an update is named in the list: the core, "<name> system files", or the step for the info files. */
@Composable
fun Setup.Update.label(): String = when (step) {
    Setup.Step.CORES -> name ?: stringResource(step.label)
    Setup.Step.SYSTEM -> stringResource(R.string.settings_updates_item_system, name ?: "")
    Setup.Step.INFO -> stringResource(step.label)
}

/** The sheet over the app: it checks on opening unless it has just done so, and the buttons drive the app's update. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun EmulatorUpdatesSheet(onClose: () -> Unit) {
    val app = LocalActions.current.app
    val state by app.setup.updates.collectAsState()
    val scope = rememberCoroutineScope()
    val check = { scope.launch { app.setup.checkUpdates() }; Unit }
    LaunchedEffect(Unit) { if (app.setup.checkIsStale()) app.setup.checkUpdates() }
    OeSheet(onClose) {
        SheetBarIcons()
        EmulatorUpdatesBody(
            state,
            onUpdate = { app.startEmulatorUpdate(it) },
            onCancel = { app.cancelEmulatorUpdate() },
            onRetry = { failed -> if (failed.left.isNotEmpty()) app.startEmulatorUpdate(failed.left) else check() },
            onLater = { app.setup.dismissPrompt(); onClose() },
        )
    }
}

/** What the sheet shows for [state]; stateless, so the lookbook draws each state. */
@Composable
fun EmulatorUpdatesBody(
    state: UpdateCheck,
    onUpdate: (List<Setup.Update>) -> Unit,
    onCancel: () -> Unit,
    onRetry: (UpdateCheck.Failed) -> Unit,
    onLater: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
        Text(stringResource(R.string.settings_updates_row), style = Type.Display.copy(fontSize = 28.sp, lineHeight = 32.sp))
        when (state) {
            UpdateCheck.Idle, UpdateCheck.Checking -> Row(
                Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Oe.AccentBright, trackColor = Oe.Raised, strokeWidth = 2.dp)
                Text(stringResource(R.string.settings_updates_checking), style = Type.Body)
            }
            is UpdateCheck.Ready -> if (state.items.isEmpty()) UpToDate(state) else Found(state, onUpdate, onLater)
            is UpdateCheck.Running -> Progress(state, onCancel)
            is UpdateCheck.Failed -> Failure(state, onRetry)
        }
        Text(stringResource(R.string.settings_setup_source), style = Type.Caption.copy(color = Oe.Faint), modifier = Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun UpToDate(state: UpdateCheck.Ready) {
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Oe.OkBg).padding(14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Check, Oe.Ok, 22.dp, stroke = 2.6f)
        Column {
            if (state.updated > 0) Text(pluralStringResource(R.plurals.settings_updates_done, state.updated, state.updated), style = Type.BodyMedium.copy(color = Oe.OkText))
            Text(stringResource(R.string.settings_updates_current), style = if (state.updated > 0) Type.Small else Type.BodyMedium.copy(color = Oe.OkText))
        }
    }
    Unchecked(state.unchecked)
}

@Composable
private fun Unchecked(count: Int) {
    if (count > 0) Text(pluralStringResource(R.plurals.settings_updates_unchecked, count, count), style = Type.Caption, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun Found(state: UpdateCheck.Ready, onUpdate: (List<Setup.Update>) -> Unit, onLater: () -> Unit) {
    Text(stringResource(R.string.settings_updates_lead), style = Type.Small.copy(fontSize = 15.sp, lineHeight = 21.sp), modifier = Modifier.padding(top = 10.dp))
    Card(Modifier.padding(top = 18.dp)) {
        state.items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.label(), style = Type.Body, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.bytes > 0) Text(sizeText(item.bytes), style = Type.Caption, modifier = Modifier.padding(start = 12.dp))
            }
        }
    }
    Unchecked(state.unchecked)
    if (state.bytes > 0) Text(stringResource(R.string.settings_updates_total, sizeText(state.bytes)), style = Type.Caption, modifier = Modifier.padding(top = 10.dp))
    Row(
        Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Oe.Surface).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Info, Oe.AccentText, 18.dp)
        Text(stringResource(R.string.settings_updates_states_note), style = Type.Small)
    }
    PrimaryButton(
        stringResource(R.string.settings_updates_update), { onUpdate(state.items) },
        Modifier.fillMaxWidth().padding(top = 20.dp).gamepadFocus(corner = 26.dp).restorableFocus("update", remember { mutableStateOf<String?>(null) }, initial = true),
        icon = Icons.Download,
    )
    SecondaryButton(stringResource(R.string.settings_updates_not_now), onLater, Modifier.fillMaxWidth().padding(top = 10.dp).gamepadFocus(corner = 26.dp))
}

@Composable
private fun Progress(state: UpdateCheck.Running, onCancel: () -> Unit) {
    val fraction by animateFloatAsState(state.done.toFloat() / state.total.coerceAtLeast(1), label = "updates")
    Row(Modifier.padding(top = 24.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.settings_setup_percent, (fraction * 100).toInt()), style = Type.Section, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.settings_count_of, state.done + 1, state.total), style = Type.Caption)
    }
    Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(Oe.Raised)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(Oe.AccentBright))
    }
    Text(
        stringResource(R.string.settings_updates_downloading, state.item.label()) + if (state.bytes > 0) " · ${sizeText(state.bytes)}" else "",
        style = Type.Caption, modifier = Modifier.padding(top = 8.dp),
    )
    Text(stringResource(R.string.settings_setup_background_note), style = Type.Caption.copy(color = Oe.Faint), modifier = Modifier.padding(top = 2.dp))
    SecondaryButton(
        stringResource(R.string.settings_updates_cancel), onCancel,
        Modifier.fillMaxWidth().padding(top = 24.dp).gamepadFocus(corner = 26.dp).restorableFocus("cancel", remember { mutableStateOf<String?>(null) }, initial = true),
    )
}

@Composable
private fun Failure(state: UpdateCheck.Failed, onRetry: (UpdateCheck.Failed) -> Unit) {
    Row(
        Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Oe.WarnBg).padding(14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Alert, Oe.Warn, 22.dp)
        Column {
            Text(state.message(), style = Type.BodyMedium.copy(color = Oe.WarnText))
            if (state.left.isNotEmpty()) Text(stringResource(R.string.settings_updates_kept_note), style = Type.Small, modifier = Modifier.padding(top = 4.dp))
        }
    }
    PrimaryButton(
        stringResource(R.string.settings_updates_retry), { onRetry(state) },
        Modifier.fillMaxWidth().padding(top = 24.dp).gamepadFocus(corner = 26.dp).restorableFocus("retry", remember { mutableStateOf<String?>(null) }, initial = true),
    )
}
