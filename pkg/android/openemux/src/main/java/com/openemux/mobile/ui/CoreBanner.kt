package com.openemux.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.Setup.UpdateCheck
import com.openemux.mobile.data.forConsole
import com.openemux.mobile.ui.share.sizeText
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One button of a [CoreBannerFace]; the last one given is the primary. */
data class BannerAction(val label: String, val onClick: () -> Unit)

/**
 * The emulators' banner (issue 1393), in the look of the app's [UpdateBanner]: [title] and [line], a spinner and a
 * progress line along the bottom while [progress] is not null, the warning colours when [failed], and [actions]
 * at the end, the last one the primary. Stateless, so the lookbook draws each face.
 */
@Composable
fun CoreBannerFace(
    title: String,
    line: String?,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    failed: Boolean = false,
    actions: List<BannerAction> = emptyList(),
) {
    val corner = 16.dp.themed
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(corner))
            .background(if (failed) Oe.WarnBg else Oe.AccentTint)
            .border(1.dp, if (failed) Oe.Warn else Oe.AccentSoft, RoundedCornerShape(corner))
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    progress != null -> CircularProgressIndicator(Modifier.size(22.dp), color = Oe.AccentBright, trackColor = Oe.Raised, strokeWidth = 2.5.dp)
                    failed -> Icon(Icons.Alert, Oe.Warn, 24.dp)
                    else -> Icon(Icons.Download, Oe.AccentText, 24.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = if (failed) Type.Section.copy(color = Oe.WarnText) else Type.Section)
                    if (line != null) Text(line, style = Type.Small, modifier = Modifier.padding(top = 2.dp))
                }
            }
            if (actions.isNotEmpty()) Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEachIndexed { i, action ->
                    if (i == actions.lastIndex) PrimaryButton(action.label, action.onClick, height = 48.dp, sidePadding = 18.dp)
                    else SecondaryButton(action.label, action.onClick, Modifier.widthIn(min = 104.dp).padding(horizontal = 0.dp), height = 48.dp)
                }
            }
        }
        if (progress != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(Oe.AccentBright))
    }
}

/** What a banner shows: its face's words and buttons, or nothing. */
private data class BannerContent(val title: String, val line: String?, val progress: Float? = null, val failed: Boolean = false, val actions: List<BannerAction> = emptyList())

/**
 * The shelf's banner (issue 1393): the consoles with games and no emulator, with one button that downloads exactly
 * their cores; then the updates the check at start found, "Update all"; and any emulator download or update under
 * way, or stopped, wherever it was started.
 */
@Composable
fun ShelfCoreBanner(consoles: List<Console>, modifier: Modifier = Modifier) {
    val app = LocalActions.current.app
    val state by app.setup.state.collectAsState()
    val installed by app.setup.installed.collectAsState()
    // Read from the files off the main thread, again whenever a download or a launch changes what is there.
    val bare by produceState(emptyList<Console>(), consoles, state, installed) {
        value = withContext(Dispatchers.IO) { app.setup.consolesWithoutEmulator(consoles) }
    }
    val content = coreBannerContent(
        missing = bare.flatMap { app.setup.downloadableCores(it) }.distinctBy { it.id },
        download = { cores -> downloadContent(cores, shelfTitle = true, consoles = bare) },
        updatesOf = { it },
        updateTitle = R.string.core_banner_updates_title,
        updateAction = R.string.core_banner_update_all,
    )
    AnimatedBanner(content, modifier)
}

/**
 * A console page's banner (issue 1393): while the console cannot play, every core it lists to download; then its
 * cores' updates.
 */
@Composable
fun ConsoleCoreBanner(console: Console, modifier: Modifier = Modifier) {
    val app = LocalActions.current.app
    val state by app.setup.state.collectAsState()
    val installed by app.setup.installed.collectAsState()
    val missing by produceState(emptyList<CoreDef>(), console, state, installed) {
        value = withContext(Dispatchers.IO) { app.setup.coresToOffer(console) }
    }
    val content = coreBannerContent(
        missing = missing,
        download = { cores -> downloadContent(cores, shelfTitle = false, consoles = listOf(console)) },
        updatesOf = { it.forConsole(console) },
        updateTitle = R.string.core_banner_console_updates_title,
        updateAction = R.string.settings_updates_update,
    )
    AnimatedBanner(content, modifier)
}

/**
 * Shows [content], keeping the last one on screen while it leaves. Every button goes once pressed (the banner turns
 * to the progress, or away), so it first hands the pad's focus to what is below, as the app's update banner does.
 */
@Composable
private fun AnimatedBanner(content: BannerContent?, modifier: Modifier) {
    val focus = LocalFocusManager.current
    var last by remember { mutableStateOf(content) }
    if (content != null) last = content
    AnimatedVisibility(content != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val shown = last ?: return@AnimatedVisibility
        val actions = shown.actions.map { action ->
            BannerAction(action.label) {
                if (InputMode.gamepad) focus.moveFocus(FocusDirection.Down)
                action.onClick()
            }
        }
        CoreBannerFace(shown.title, shown.line, modifier, shown.progress, shown.failed, actions)
    }
}

/**
 * The one face the shelf or a console page shows, most pressing first: a download running or stopped, the cores
 * still [missing], an update running or stopped, then the updates found ([updatesOf] narrows them to the page's).
 */
@Composable
private fun coreBannerContent(
    missing: List<CoreDef>,
    download: @Composable (List<CoreDef>) -> BannerContent,
    updatesOf: (List<Setup.Update>) -> List<Setup.Update>,
    updateTitle: Int,
    updateAction: Int,
): BannerContent? {
    val app = LocalActions.current.app
    val state by app.setup.state.collectAsState()
    val updates by app.setup.updates.collectAsState()
    val prompt by app.setup.prompt.collectAsState()
    (state as? Setup.State.Running)?.let { running ->
        return BannerContent(
            stringResource(R.string.settings_setup_pill_running, running.done, running.total),
            stringResource(R.string.settings_setup_downloading, running.itemName()),
            progress = running.done.toFloat() / running.total.coerceAtLeast(1),
        )
    }
    (state as? Setup.State.Failed)?.let { failed ->
        return BannerContent(
            failed.message(), stringResource(R.string.settings_setup_resume_note), failed = true,
            actions = listOf(BannerAction(stringResource(R.string.settings_setup_retry)) { app.retrySetup() }),
        )
    }
    if (missing.isNotEmpty()) return download(missing)
    (updates as? UpdateCheck.Running)?.let { running ->
        return BannerContent(
            stringResource(R.string.settings_updates_pill_running, running.done + 1, running.total),
            stringResource(R.string.settings_updates_downloading, running.item.label()),
            progress = running.done.toFloat() / running.total.coerceAtLeast(1),
            actions = listOf(BannerAction(stringResource(R.string.settings_updates_cancel)) { app.cancelEmulatorUpdate() }),
        )
    }
    (updates as? UpdateCheck.Failed)?.let { failed ->
        val left = updatesOf(failed.left)
        if (left.isNotEmpty()) return BannerContent(
            stringResource(failed.reason, failed.name ?: stringResource(R.string.settings_updates_item_check), failed.detail),
            stringResource(R.string.settings_updates_kept_note), failed = true,
            actions = listOf(BannerAction(stringResource(R.string.settings_updates_retry)) { app.startEmulatorUpdate(left) }),
        )
    }
    val found = (updates as? UpdateCheck.Ready)?.items?.let(updatesOf).orEmpty()
    if (prompt && found.isNotEmpty()) {
        val bytes = found.sumOf { it.bytes.coerceAtLeast(0) }
        return BannerContent(
            stringResource(updateTitle),
            if (bytes > 0) pluralStringResource(R.plurals.core_banner_updates_size, found.size, found.size, sizeText(bytes))
            else pluralStringResource(R.plurals.core_banner_updates_count, found.size, found.size),
            actions = listOf(
                BannerAction(stringResource(R.string.settings_updates_not_now)) { app.setup.dismissPrompt() },
                BannerAction(stringResource(updateAction)) { app.startEmulatorUpdate(found) },
            ),
        )
    }
    return null
}

/** The download face: the shelf names the consoles, a console page counts its emulators. */
@Composable
private fun downloadContent(cores: List<CoreDef>, shelfTitle: Boolean, consoles: List<Console>): BannerContent {
    val app = LocalActions.current.app
    val action = BannerAction(stringResource(R.string.core_banner_download)) { app.startCoreDownload(cores) }
    return if (shelfTitle) BannerContent(
        stringResource(R.string.core_banner_shelf_title),
        pluralStringResource(R.plurals.core_banner_shelf_body, consoles.size, consoles.firstOrNull()?.displayName ?: "", consoles.size),
        actions = listOf(action),
    ) else BannerContent(
        stringResource(R.string.core_banner_console_title),
        pluralStringResource(R.plurals.core_banner_console_body, cores.size, cores.size),
        actions = listOf(action),
    )
}
