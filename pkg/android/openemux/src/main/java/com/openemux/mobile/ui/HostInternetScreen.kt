package com.openemux.mobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openemux.mobile.findActivity
import com.openemux.mobile.game.joinerMessage
import com.openemux.mobile.netplay.HostRelayState
import com.openemux.mobile.netplay.InternetConsent
import com.openemux.mobile.netplay.InternetSessions
import com.openemux.mobile.netplay.JoinLink
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.netplay.NetplayLaunch
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A relay region's name as people know it (issue 1278); the id itself for one this app does not name. */
@StringRes
fun regionName(region: String): Int? = when (region) {
    "nyc" -> R.string.netplay_region_nyc
    "madrid" -> R.string.netplay_region_madrid
    "saopaulo" -> R.string.netplay_region_saopaulo
    "singapore" -> R.string.netplay_region_singapore
    else -> null
}

@Composable
fun regionLabel(region: String): String = regionName(region)?.let { stringResource(it) } ?: region

/**
 * The warning before the first game over the internet on this device (issue 1278), the desktop's words: who runs the
 * relay, that nothing is encrypted, that it is a free service, and to play only with people one trusts.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun InternetWarningSheet(onAccept: () -> Unit, onCancel: () -> Unit) {
    OeSheet(onCancel) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.netplay_warning_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.netplay_warning_body), style = Type.Small)
            PrimaryButton(stringResource(R.string.netplay_warning_accept), onAccept, Modifier.fillMaxWidth().padding(top = 4.dp))
            SecondaryButton(stringResource(R.string.netplay_cancel), onCancel, Modifier.fillMaxWidth().gamepadFocus(corner = 26.dp))
        }
    }
}

/**
 * Route `host-internet/{key}` (issue 1278): hosting [romKey] over the internet. The app opens a session on the fastest
 * of libretro's relays and shows the invite to send by message; the check runs here, in the app, and the game starts
 * only once the other player is ready, as on the desktop. Leaving before that, or Cancel, ends the session.
 */
@Composable
fun HostInternetScreen(romKey: String) {
    val a = LocalActions.current
    val context = LocalContext.current
    val roms by a.app.library.roms.collectAsState()
    val loaded by a.app.library.loaded.collectAsState()
    val wanted = roms.firstOrNull { it.key == romKey }
    if (wanted == null && !loaded) return
    if (wanted == null) {
        LaunchedEffect(Unit) { a.nav.popBackStack() }
        return
    }
    GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
    var consented by remember { mutableStateOf(InternetConsent.accepted(context)) }
    var problem by remember { mutableStateOf<String?>(null) }
    val state by InternetSessions.host.collectAsState()
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val resumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    fun open() {
        problem = null
        scope.launch {
            // The offer hashes the game the first time: off the main thread.
            withContext(Dispatchers.IO) { runCatching { a.app.launcher.offerFor(wanted) } }
                .onSuccess { InternetSessions.host(context, it, wanted.key) }
                .onFailure { problem = it.message ?: it.javaClass.simpleName }
        }
    }

    // A screen built again (the activity recreated) keeps the session it had: a new one would change the invite.
    LaunchedEffect(consented) { if (consented && InternetSessions.needsSession(wanted.key)) open() }
    LaunchedEffect(resumed) { InternetSessions.hostScreenResumed = resumed }
    DisposableEffect(Unit) {
        onDispose {
            InternetSessions.hostScreenResumed = false
            val changing = runCatching { context.findActivity().isChangingConfigurations }.getOrDefault(false)
            if (!changing && InternetSessions.hostLeavesWithScreen) InternetSessions.cancelHost(context)
        }
    }
    // The other player is ready: the game starts once this screen is in front (it may be back from a messaging app).
    val starting = (state as? HostRelayState.Waiting)?.starting
    LaunchedEffect(starting, resumed) {
        if (starting != null && resumed && InternetSessions.hostLeavesWithScreen) {
            InternetSessions.launched()
            // Back from the game is the game's page, not this one.
            a.nav.popBackStack()
            a.together(wanted, NetplayLaunch.Host(InternetSessions.hostCode, "", internet = true, peer = starting))
        }
    }

    if (!consented) InternetWarningSheet(onAccept = { InternetConsent.accept(context); consented = true }, onCancel = { a.nav.popBackStack() })

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BackLink(wanted.title) { a.nav.popBackStack() }
                Tag(stringResource(R.string.netplay_waiting_tag).uppercase(), Oe.AccentSoft, Oe.AccentOnSoft)
                Text(stringResource(R.string.netplay_internet_title), style = Type.Title)
                HostInternetBody(
                    state = state,
                    problem = problem,
                    game = wanted.title,
                    core = a.app.library.effectiveCore(wanted).name,
                    onCopy = {
                        (state as? HostRelayState.Waiting)?.let { waiting ->
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.netplay_invite), waiting.invite))
                            Toast.makeText(context, R.string.netplay_copied, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onShare = {
                        (state as? HostRelayState.Waiting)?.let { waiting ->
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, waiting.invite)
                            context.startActivity(Intent.createChooser(send, context.getString(R.string.netplay_share_title)))
                        }
                    },
                    onRetry = ::open,
                    onCancel = { a.nav.popBackStack() },
                )
            }
            Spacer(Modifier.height(28.dp + hintBarInset))
        }
    }
}

/** What the host's internet screen shows for [state] (issue 1278): connecting, the invite, or why there is none. */
@Composable
fun HostInternetBody(
    state: HostRelayState,
    problem: String?,
    game: String,
    core: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            problem != null -> ProblemCard(stringResource(R.string.netplay_err_failed_title), problem, onRetry)
            state is HostRelayState.Failed -> ProblemCard(stringResource(R.string.netplay_err_relay_title), stringResource(R.string.netplay_err_relay), onRetry)
            state is HostRelayState.Waiting -> {
                Text(stringResource(R.string.netplay_internet_body), style = Type.Small)
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface2).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.netplay_invite), style = Type.Caption)
                    Text(
                        // Lines break only between the invite's groups, never inside one (shown only: Copy takes the invite as is).
                        state.invite.replace("-", "-\u200B"),
                        style = Type.Title.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton(stringResource(R.string.netplay_copy), onCopy, Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.netplay_share), onShare, Modifier.weight(1f).gamepadFocus(corner = 26.dp))
                }
                // The invite as a join link (issue 1355): another phone fills its join page by scanning it.
                remember(state.invite) { JoinLink.host(internet = true, address = null, code = "", invite = state.invite) }?.let { link ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QrCode(link, 168.dp, stringResource(R.string.netplay_qr_label))
                        Text(stringResource(R.string.netplay_qr_hint), style = Type.Small.copy(color = Oe.Muted))
                    }
                }
                Text(stringResource(R.string.netplay_relay_footnote, regionLabel(state.region)), style = Type.Small.copy(color = Oe.Muted))
                Text(listOf(game, core).joinToString(" · "), style = Type.Small)
                val starting = state.starting
                val report = if (starting != null) JoinerReport.Status(JoinStatus.READY, starting) else state.joiner
                report?.let { joiner ->
                    val (message, args) = joinerMessage(joiner, core)
                    val nick = args.firstOrNull()?.ifEmpty { null } ?: stringResource(R.string.netplay_other_player)
                    val ready = (joiner as? JoinerReport.Status)?.status == JoinStatus.READY
                    Text(
                        stringResource(message, *(listOf(nick) + args.drop(1)).toTypedArray()),
                        style = Type.Small.copy(color = if (ready) Oe.OkText else Oe.Danger),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                Text(stringResource(R.string.netplay_connecting), style = Type.Small)
            }
        }
        SecondaryButton(stringResource(R.string.netplay_cancel), onCancel, Modifier.fillMaxWidth().gamepadFocus(corner = 26.dp))
    }
}

@Composable
private fun ProblemCard(title: String, body: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.DangerBg).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = Type.Section.copy(color = Oe.Danger))
        Text(body, style = Type.Small.copy(color = Oe.Text))
    }
    PrimaryButton(stringResource(R.string.netplay_try_again), onRetry, Modifier.fillMaxWidth())
}
