package com.openemux.mobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.PlayStatus
import com.retroarch.R

/** A play status's name, as the menus and the badge's description say it (issue 1177). */
@StringRes
internal fun playStatusLabel(status: PlayStatus): Int = when (status) {
    PlayStatus.WANT_TO_PLAY -> R.string.status_want_to_play
    PlayStatus.PLAYING -> R.string.status_playing
    PlayStatus.BEATEN -> R.string.status_beaten
    PlayStatus.COMPLETED -> R.string.status_completed
    PlayStatus.MASTERED -> R.string.status_mastered
    PlayStatus.DROPPED -> R.string.status_dropped
}

/**
 * The mark a status draws on a game, or null for none: the backlog draws nothing, so a library nobody sorted looks
 * as it did before statuses (the desktop's rule, issue 1171).
 */
internal fun playStatusIcon(status: PlayStatus?): String? = when (status) {
    PlayStatus.PLAYING -> Icons.Play
    PlayStatus.BEATEN -> Icons.Check
    PlayStatus.COMPLETED, PlayStatus.MASTERED -> Icons.Trophy
    PlayStatus.DROPPED -> Icons.Close
    PlayStatus.WANT_TO_PLAY, null -> null
}

/** Playing's triangle and Mastered's trophy are drawn solid: Mastered is never told from Completed by colour alone. */
internal fun filledMark(status: PlayStatus?): Boolean = status == PlayStatus.PLAYING || status == PlayStatus.MASTERED

@Composable
private fun playStatusTint(status: PlayStatus): Color = when (status) {
    PlayStatus.MASTERED -> Oe.Star
    PlayStatus.DROPPED -> Oe.Muted
    else -> Oe.Text
}

/** A status's mark on a cover: the favorite star's disc, with the status's icon. Nothing for none or the backlog. */
@Composable
fun StatusBadge(status: PlayStatus?, modifier: Modifier = Modifier) {
    val icon = playStatusIcon(status) ?: return
    val name = stringResource(playStatusLabel(status!!))
    Box(
        modifier.size(24.dp).clip(CircleShape).background(Oe.Bg.copy(alpha = 0.85f)).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, playStatusTint(status), 13.dp, stroke = 2.4f, filled = filledMark(status))
    }
}

/** The status's mark in a list row, beside the favorite star. */
@Composable
fun StatusMark(status: PlayStatus?, modifier: Modifier = Modifier) {
    val icon = playStatusIcon(status) ?: return
    val name = stringResource(playStatusLabel(status!!))
    Box(modifier.semantics { contentDescription = name }) {
        Icon(icon, playStatusTint(status), 16.dp, stroke = 2.2f, filled = filledMark(status))
    }
}

/**
 * The statuses to pick from, one row each with the current one checked, and "No status" last when there is one to
 * clear ([clearable]). [onPick] gets the status, or null to clear it.
 */
@Composable
fun StatusChoices(current: PlayStatus?, onPick: (PlayStatus?) -> Unit, clearable: Boolean = current != null) {
    Card {
        // The checked row again changes nothing: it would turn an automatic status into the player's own.
        PlayStatus.MENU.forEachIndexed { i, status -> StatusChoiceRow(stringResource(playStatusLabel(status)), status, status == current, i > 0) { if (status != current) onPick(status) } }
        if (clearable) StatusChoiceRow(stringResource(R.string.status_none), null, false, true) { onPick(null) }
    }
}

@Composable
private fun StatusChoiceRow(label: String, status: PlayStatus?, on: Boolean, divider: Boolean, onClick: () -> Unit) {
    if (divider) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp).gamepadFocus(corner = 0.dp)
            .let { if (on) it.background(Oe.AccentTint) else it }
            .semantics { selected = on }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            playStatusIcon(status)?.let { Icon(it, if (status != null) playStatusTint(status) else Oe.Muted, 18.dp, filled = filledMark(status)) }
        }
        Text(label, style = if (on) Type.Body.copy(fontWeight = FontWeight.SemiBold) else Type.Body, modifier = Modifier.weight(1f))
        if (on) Icon(Icons.Check, Oe.AccentText, 18.dp, stroke = 2.5f)
    }
}

/**
 * The status sheet for one game or a selection ([title] says which): picking a status sets it on every one of them
 * and closes the sheet. [current] is the status they share, or null; [clearable] when any of them has one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusSheet(title: String, current: PlayStatus?, clearable: Boolean, onPick: (PlayStatus?) -> Unit, onDismiss: () -> Unit) {
    OeSheet(onDismiss) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text(stringResource(R.string.metadata_field_status), style = Type.Title.copy(fontSize = 22.sp))
            Text(title, style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            StatusChoices(current, { onPick(it); onDismiss() }, clearable)
            Spacer(Modifier.size(4.dp))
        }
    }
}

/** The status every one of [statuses] has, or null when they differ or have none. */
internal fun sharedStatus(statuses: List<PlayStatus?>): PlayStatus? = statuses.distinct().singleOrNull()
