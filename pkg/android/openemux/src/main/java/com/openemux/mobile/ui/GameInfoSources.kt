package com.openemux.mobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.metadata.LookupStatus
import com.openemux.mobile.data.metadata.MatchBy
import com.openemux.mobile.data.metadata.SourceId
import com.openemux.mobile.data.metadata.SourceOutcome
import com.openemux.mobile.data.metadata.SourceSetting
import com.openemux.mobile.data.metadata.Unavailable
import com.retroarch.R

/** A source's name, as Settings and the Info tab show it. */
@StringRes
internal fun sourceName(source: SourceId): Int = when (source) {
    SourceId.SCREENSCRAPER -> R.string.metadata_source_screenscraper
    SourceId.LIBRETRO -> R.string.metadata_source_libretro
    SourceId.RETROACHIEVEMENTS -> R.string.metadata_source_retroachievements
}

/** What a source can give, under its name in Settings › Game info. */
@StringRes
internal fun sourceSubtitle(source: SourceId): Int = when (source) {
    SourceId.SCREENSCRAPER -> R.string.game_info_screenscraper_subtitle
    SourceId.LIBRETRO -> R.string.game_info_libretro_subtitle
    SourceId.RETROACHIEVEMENTS -> R.string.game_info_retroachievements_subtitle
}

/** "from the offline database": under a field a source filled. */
@StringRes
internal fun fromSource(source: SourceId): Int = when (source) {
    SourceId.SCREENSCRAPER -> R.string.metadata_from_screenscraper
    SourceId.LIBRETRO -> R.string.metadata_from_libretro
    SourceId.RETROACHIEVEMENTS -> R.string.metadata_from_retroachievements
}

/** One source's line under the Title card after a lookup: "ScreenScraper: found." */
@StringRes
internal fun outcomeLine(outcome: SourceOutcome): Int = when (outcome.status) {
    LookupStatus.FOUND -> when (outcome.by) {
        MatchBy.NAME -> R.string.details_lookup_source_by_name
        MatchBy.ID -> R.string.details_lookup_source_by_id
        else -> R.string.details_lookup_source_found
    }
    LookupStatus.NOT_FOUND -> R.string.details_lookup_source_not_found
    LookupStatus.REFUSED -> R.string.details_lookup_source_refused
    LookupStatus.QUOTA -> R.string.details_lookup_source_quota
    LookupStatus.ERROR -> R.string.details_lookup_source_error
}

/** Why Look Up cannot run, as the Info tab says it. */
@StringRes
internal fun unavailableMessage(reason: Unavailable): Int = when (reason) {
    Unavailable.OFF -> R.string.details_lookup_off
    Unavailable.NO_ACCOUNT -> R.string.details_lookup_no_account
    Unavailable.NO_DATA -> R.string.details_lookup_no_data
    Unavailable.SIGNED_OUT -> R.string.details_lookup_signed_out
}

/** Where Settings opens to fix [reason]: the sources' switches, or the accounts. */
internal fun unavailablePlace(reason: Unavailable): String = when (reason) {
    Unavailable.OFF, Unavailable.NO_DATA -> Routes.GAME_INFO
    Unavailable.NO_ACCOUNT, Unavailable.SIGNED_OUT -> Routes.ACCOUNTS
}

/**
 * Settings › Game info (issue 1280, the desktop's Settings › Library › Game info): the order Look Up asks the sources
 * in, and which of them it may ask. The Artwork providers screen's pattern: one card, up/down and a switch per row.
 */
@Composable
fun GameInfoSourcesScreen(embedded: Boolean = false) {
    if (!embedded) {
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, SettingsItem.GameInfo.key)
    }
    val a = LocalActions.current
    val store = a.app.gameInfoSources
    val settings by store.settings.collectAsState()

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
                if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
                FitText(stringResource(R.string.game_info_title), Type.Display, Modifier.padding(top = 4.dp))
                Text(stringResource(R.string.game_info_lead), style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp))
            }
            SectionHeader(stringResource(R.string.game_info_sources))
            Card(Modifier.padding(horizontal = 20.dp)) {
                settings.order.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
                    SourceRow(
                        s, first = i == 0, last = i == settings.order.lastIndex,
                        onMove = { step -> store.update { it.move(s.source, step) } },
                        onEnabled = { on -> store.update { it.setEnabled(s.source, on) } },
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
            Spacer(Modifier.height(hintBarInset))
        }
    }
}

@Composable
private fun SourceRow(setting: SourceSetting, first: Boolean, last: Boolean, onMove: (Int) -> Unit, onEnabled: (Boolean) -> Unit) {
    val name = stringResource(sourceName(setting.source))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            MoveButton(Icons.ChevronUp, stringResource(R.string.providers_move_up, name), enabled = !first) { onMove(-1) }
            MoveButton(Icons.ChevronDown, stringResource(R.string.providers_move_down, name), enabled = !last) { onMove(1) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = Type.Body)
            Text(stringResource(sourceSubtitle(setting.source)), style = Type.Small)
        }
        OrderSwitch(setting.enabled, name, onEnabled)
    }
}
