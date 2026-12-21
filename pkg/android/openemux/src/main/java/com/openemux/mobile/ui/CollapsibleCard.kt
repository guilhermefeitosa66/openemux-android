package com.openemux.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.retroarch.R

/** How long a [CollapsibleCard] takes to open and to fold: the anchor card's open and close (foundations, Motion). */
const val SECTION_OPEN_MS = 220
const val SECTION_CLOSE_MS = 180

/** [open] with [id] added when it was not there, taken out when it was. */
fun toggledSection(open: Set<String>, id: String): Set<String> = if (id in open) open - id else open + id

/** The sections a screen opened for [id] starts with: that one alone, or none (everything folded). */
fun openAtStart(id: String?): Set<String> = setOfNotNull(id?.takeIf(String::isNotEmpty))

/**
 * A card that folds to its header (issue 1422), for long settings lists: a chevron that turns from right to down,
 * then [leading], the [title] over the [subtitle], and [trailing]. Tapping the header, or A on it, calls [onToggle];
 * TalkBack reads it as one button with its state ("Expanded" / "Collapsed"). When the card folds while the pad's
 * focus is inside it, the focus goes to the header rather than to nothing.
 */
@Composable
fun CollapsibleCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    minHeight: Dp = 60.dp,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val turn by animateFloatAsState(if (expanded) 90f else 0f, tween(if (expanded) SECTION_OPEN_MS else SECTION_CLOSE_MS), label = "chevron")
    val state = stringResource(if (expanded) R.string.settings_section_expanded else R.string.settings_section_collapsed)
    val header = remember { FocusRequester() }
    var bodyFocused by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (!expanded && bodyFocused) runCatching { header.requestFocus() }
    }
    Card(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight.dense)
                .focusRequester(header)
                .gamepadFocus(corner = 0.dp)
                .rowFocus(title)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .padding(horizontal = 14.dp, vertical = 6.dp.dense),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Chevron, Oe.Chevron, 16.dp, stroke = 2.2f, modifier = Modifier.rotate(turn))
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            trailing?.invoke(this)
        }
        AnimatedVisibility(
            expanded,
            Modifier.onFocusChanged { bodyFocused = it.hasFocus },
            enter = expandVertically(tween(SECTION_OPEN_MS)) + fadeIn(tween(SECTION_OPEN_MS)),
            exit = shrinkVertically(tween(SECTION_CLOSE_MS)) + fadeOut(tween(SECTION_CLOSE_MS)),
        ) {
            Column { content() }
        }
    }
}
