package com.openemux.mobile.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.retroarch.R
import com.openemux.mobile.data.Rom
import com.openemux.mobile.findActivity
import com.openemux.mobile.data.Setup
import com.openemux.mobile.netplay.CheckError
import com.openemux.mobile.netplay.CheckException
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.InternetConsent
import com.openemux.mobile.netplay.InternetSessions
import com.openemux.mobile.netplay.Invite
import com.openemux.mobile.netplay.InviteException
import com.openemux.mobile.netplay.RelayClient
import com.openemux.mobile.netplay.JoinLink
import com.openemux.mobile.netplay.JoinOutcome
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.Netplay
import com.openemux.mobile.netplay.NetplayAddress
import com.openemux.mobile.netplay.NetplayAddressMemory
import com.openemux.mobile.netplay.NetplayClient
import com.openemux.mobile.netplay.NetplayCode
import com.openemux.mobile.netplay.NetplayConfig
import com.openemux.mobile.netplay.NetplayLaunch
import com.openemux.mobile.netplay.Offer
import com.openemux.mobile.netplay.OfferJudge
import com.openemux.mobile.netplay.RomHashes
import com.openemux.mobile.netplay.Verdict
import com.openemux.mobile.share.CoreIdentities
import com.openemux.mobile.share.DeviceInfo
import com.openemux.mobile.share.HashCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Why joining did not start a game: a title and a body, the body's arguments already filled in. */
data class JoinProblem(@StringRes val title: Int, @StringRes val body: Int, val args: List<String> = emptyList())

/** The message for a check that could not finish (issues 1076 and 1285); [address] is the host as typed. */
fun joinProblem(error: CheckError, address: String): JoinProblem = when (error) {
    CheckError.UNREACHABLE -> JoinProblem(R.string.netplay_err_unreachable_title, R.string.netplay_err_unreachable, listOf(address))
    CheckError.NOT_HOSTING -> JoinProblem(R.string.netplay_err_not_hosting_title, R.string.netplay_err_not_hosting, listOf(address))
    CheckError.WRONG_CODE -> JoinProblem(R.string.netplay_err_bad_code_title, R.string.netplay_err_bad_code)
    CheckError.HOST_FAILED -> JoinProblem(R.string.netplay_err_host_failed_title, R.string.netplay_err_host_failed)
    CheckError.PROTOCOL_ERROR -> JoinProblem(R.string.netplay_err_not_openemux_title, R.string.netplay_err_not_openemux)
    CheckError.RELAY_UNREACHABLE -> JoinProblem(R.string.netplay_err_relay_title, R.string.netplay_err_relay)
    CheckError.INVITE_USED -> JoinProblem(R.string.netplay_err_invite_used_title, R.string.netplay_err_invite_used)
    CheckError.INVITE_INVALID -> JoinProblem(R.string.netplay_err_invite_invalid_title, R.string.netplay_err_invite_invalid)
    CheckError.INVITE_VERSION -> JoinProblem(R.string.netplay_err_invite_version_title, R.string.netplay_err_invite_version)
}

/** The message for an invite that cannot be read (issue 1278). */
fun inviteProblem(e: InviteException): JoinProblem =
    joinProblem(if (e.reason == InviteException.Reason.VERSION) CheckError.INVITE_VERSION else CheckError.INVITE_INVALID, "")

/**
 * The message for a host whose game this phone cannot join (issues 1076 and 1285), from this side's [verdict] on the
 * host's [offer]; null when it can. [wanted] is the game the join started from.
 */
fun joinProblem(verdict: Verdict, offer: Offer, wanted: Rom?): JoinProblem? = when (verdict.status) {
    JoinStatus.READY -> null
    JoinStatus.MISSING_GAME -> JoinProblem(R.string.netplay_err_no_game_title, R.string.netplay_err_missing_game, listOf(offer.title, consoleName(offer.console)))
    JoinStatus.DIFFERENT_GAME -> JoinProblem(R.string.netplay_err_different_game_title, R.string.netplay_err_no_game, listOf(offer.title, consoleName(offer.console)))
    JoinStatus.OTHER_GAME -> JoinProblem(
        R.string.netplay_err_other_game_title, R.string.netplay_err_other_game,
        // Two dumps of one game share a title: "not Contra" would read as nonsense, the file's name says which one.
        listOf(
            offer.title, consoleName(offer.console),
            wanted?.let { if (it.title.equals(offer.title, ignoreCase = true)) it.file.name else it.title }.orEmpty(),
        ),
    )
    // No core of this phone plays together as the host's: an emulator this app never offers for it.
    JoinStatus.CORE_MISSING -> if (verdict.core == null) JoinProblem(R.string.netplay_err_not_allowed_title, R.string.netplay_err_not_allowed, listOf(offer.title))
        else JoinProblem(R.string.netplay_err_other_core_title, R.string.netplay_err_other_core, listOf(coreName(offer)))
    JoinStatus.CORE_VERSION -> JoinProblem(
        R.string.netplay_err_other_version_title, R.string.netplay_err_other_version,
        listOf(coreName(offer), offer.coreVersion, verdict.mine),
    )
}

/** The host's emulator by its `.info` name, else by its file's stem. */
private fun coreName(offer: Offer): String = offer.coreName.ifEmpty { Netplay.coreStem(offer.coreFile) }

/** A console's name from its id (or alias) as the host sends it; the id itself for one this app does not know. */
private fun consoleName(id: String): String = Netplay.console(id)?.displayName ?: id

/** The title of the dialog a game together ends with (issue 1076). */
@StringRes
fun netplayEndTitle(reason: EndReason): Int = when (reason) {
    EndReason.LEFT -> R.string.netplay_end_left
    EndReason.LOST -> R.string.netplay_end_lost
    EndReason.CONNECT_FAILED -> R.string.netplay_end_connect_failed
    EndReason.SELF_BACKGROUND -> R.string.netplay_end_self_background
    EndReason.HOST_FAILED -> R.string.netplay_end_host_failed
    EndReason.INTRUDER -> R.string.netplay_end_intruder
}

/** Its body. */
@StringRes
fun netplayEndBody(reason: EndReason): Int = when (reason) {
    EndReason.LOST -> R.string.netplay_end_lost_body
    EndReason.CONNECT_FAILED -> R.string.netplay_end_connect_failed_body
    EndReason.SELF_BACKGROUND -> R.string.netplay_end_self_background_body
    EndReason.HOST_FAILED -> R.string.netplay_end_host_failed_body
    EndReason.INTRUDER -> R.string.netplay_end_intruder_body
    EndReason.LEFT -> R.string.netplay_end_body
}

/**
 * Route `join/{key}` (issue 1076, opened from a game's Play together since issue 1104): the address and the code the
 * host shows, then the host's game checked against the game [romKey] names, and that game started connected to the
 * host, or why not. The address of the last host that answered comes filled in.
 */
@Composable
fun JoinScreen(romKey: String) {
    val a = LocalActions.current
    val context = LocalContext.current
    val roms by a.app.library.roms.collectAsState()
    val loaded by a.app.library.loaded.collectAsState()
    val wanted = roms.firstOrNull { it.key == romKey }
    // Restored before the library is known (a recreated activity): wait for it rather than leave.
    if (wanted == null && !loaded) return
    if (wanted == null) {
        // The game went away (deleted, renamed) while this screen was in the back stack: nothing to join from.
        LaunchedEffect(Unit) { a.nav.popBackStack() }
        return
    }
    GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
    val remembered = remember { NetplayAddressMemory.read(context) }
    var address by rememberSaveable { mutableStateOf(remembered) }
    var code by rememberSaveable { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Offer?>(null) }
    // This side said `ready`: the host's game is on its way.
    var ready by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<JoinProblem?>(null) }
    var addressError by remember { mutableStateOf(false) }
    var codeError by remember { mutableStateOf(false) }
    val focus = rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Over the internet (issue 1278): the field holds an invite, which carries the code too.
    val invite = Invite.looksLikeInvite(address)
    val inviteRegion = if (invite) runCatching { Invite.read(address).region }.getOrNull() else null
    var warning by remember { mutableStateOf(false) }
    // The QR scanner (issue 1355): open, and what the page says after the camera was refused.
    val camera = remember { hasCamera(context) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var cameraDenied by remember { mutableStateOf<CameraDenied?>(null) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            cameraDenied = null
            scanning = true
        } else {
            val activity = runCatching { context.findActivity() }.getOrNull()
            cameraDenied = cameraDenied(activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) ?: true)
        }
    }

    fun judgeWith(): OfferJudge {
        val paths = a.app.library.paths
        val setup = a.app.setup
        return OfferJudge(
            roms = { a.app.library.roms.value },
            sha256 = RomHashes(HashCache.of(paths))::sha256,
            installed = setup::coreInstalled,
            ensureCore = { core -> setup.ensureCore(core) { _, _ -> } },
            identity = CoreIdentities(paths)::identityOf,
        )
    }

    /** The joiner's own refusal of the host's offer, in words (issues 1076 and 1285). */
    fun refused(outcome: JoinOutcome.Refused<Verdict>): JoinProblem? = when (val e = outcome.verdict.failure) {
        // The core could not come down: the download's own reason, not "another emulator".
        is Setup.SetupException -> JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(context.getString(e.reason, e.item, e.detail)))
        null -> joinProblem(outcome.verdict, outcome.offer, wanted)
        else -> JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(e.message ?: e.javaClass.simpleName))
    }

    /** Joining with the invite in the field: the check through the relay, then the game through a loopback bridge. */
    fun joinInvite() {
        val parts = try {
            Invite.read(address)
        } catch (e: InviteException) {
            problem = inviteProblem(e)
            return
        }
        if (!InternetConsent.accepted(context)) {
            warning = true
            return
        }
        checking = true
        found = null
        ready = false
        problem = null
        scope.launch {
            val judge = judgeWith()
            val nick = NetplayConfig.nickname(DeviceInfo.read(context).name)
            try {
                val (outcome, relay) = RelayClient.join(parts, nick, { offer ->
                    withContext(Dispatchers.Main) { found = offer }
                    val verdict = judge.judge(offer, wanted)
                    withContext(Dispatchers.Main) { ready = verdict.status == JoinStatus.READY }
                    verdict.status to verdict
                })
                when (outcome) {
                    is JoinOutcome.Refused -> problem = refused(outcome)
                    is JoinOutcome.Go -> {
                        // The game's own link goes into the session through a port of this phone (the desktop's LocalBridge).
                        val port = withContext(Dispatchers.IO) { InternetSessions.joinBridge(context, relay, parts.sessionId) }
                        a.nav.popBackStack()
                        a.together(
                            outcome.verdict.rom!!,
                            NetplayLaunch.Join(parts.code, NetplayAddress(NetplayAddress.LOOPBACK, port), outcome.verdict.core!!, outcome.offer),
                        )
                    }
                }
            } catch (e: CheckException) {
                problem = joinProblem(e.error, "")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(e.message ?: e.javaClass.simpleName))
            } finally {
                checking = false
            }
        }
    }

    fun join() {
        if (checking) return
        if (invite) return joinInvite()
        val host = NetplayAddress.parse(address)
        val typed = NetplayCode.normalize(code)
        addressError = host == null
        codeError = typed == null
        if (host == null || typed == null) return
        // The address as sent: the field can still be edited while the host answers.
        val asked = address
        checking = true
        found = null
        ready = false
        problem = null
        scope.launch {
            val judge = judgeWith()
            val nick = NetplayConfig.nickname(DeviceInfo.read(context).name)
            try {
                // One connection from the code to the host's go (issue 1285): the host's game may only start now.
                val outcome = NetplayClient.join(host, typed, nick) { offer ->
                    withContext(Dispatchers.Main) {
                        // A host took the code: next time this address comes filled in, whatever the check says (issue 1104).
                        NetplayAddressMemory.save(context, asked)
                        found = offer
                    }
                    val verdict = judge.judge(offer, wanted)
                    withContext(Dispatchers.Main) { ready = verdict.status == JoinStatus.READY }
                    verdict.status to verdict
                }
                when (outcome) {
                    is JoinOutcome.Refused -> problem = refused(outcome)
                    is JoinOutcome.Go -> {
                        // Back from the game is the library, not this form.
                        a.nav.popBackStack()
                        a.together(
                            outcome.verdict.rom!!,
                            NetplayLaunch.Join(typed, NetplayAddress(host.host, outcome.port), outcome.verdict.core!!, outcome.offer),
                        )
                    }
                }
            } catch (e: CheckException) {
                problem = joinProblem(e.error, host.host)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A file read that failed some other way: said, never a crash.
                problem = JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(e.message ?: e.javaClass.simpleName))
            } finally {
                checking = false
            }
        }
    }

    /** A scanned join link in the fields: the address and the code, or the invite; the player still presses Join. */
    fun fill(target: JoinLink.Target) {
        scanning = false
        val filled = fillFromLink(target)
        address = filled.first
        code = filled.second
        addressError = false
        codeError = false
        problem = null
        found = null
    }

    fun scan() {
        if (checking) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            cameraDenied = null
            scanning = true
        } else {
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    if (scanning) {
        // Restored after the process went (a one-time permission revoked meanwhile): scan only with the camera allowed.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            ScanDialog(onFound = ::fill, onCancel = { scanning = false })
        } else {
            LaunchedEffect(Unit) { scanning = false }
        }
    }

    if (warning) InternetWarningSheet(
        onAccept = { InternetConsent.accept(context); warning = false; joinInvite() },
        onCancel = { warning = false },
    )

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BackLink(wanted.title) { a.nav.popBackStack() }
                Text(stringResource(R.string.netplay_join_title), style = Type.Title)
                Text(stringResource(R.string.netplay_join_body), style = Type.Small)
                OeTextField(
                    stringResource(R.string.netplay_address_or_invite), address, { address = it; addressError = false; problem = null },
                    Modifier.fillMaxWidth().restorableFocus("address", focus, initial = remembered.isEmpty()),
                    isError = addressError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = if (invite) ImeAction.Go else ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onGo = { join() }),
                    onClear = { address = ""; addressError = false; problem = null },
                    clearLabel = stringResource(R.string.netplay_clear_address),
                )
                if (addressError) ErrorLine(stringResource(R.string.netplay_bad_address))
                if (camera) SecondaryButton(stringResource(R.string.netplay_scan), ::scan, Modifier.fillMaxWidth(), icon = Icons.Qr, enabled = !checking)
                cameraDenied?.let { denied ->
                    CameraDeniedCard(denied) {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                if (inviteRegion != null) Text(stringResource(R.string.netplay_via_relay, regionLabel(inviteRegion)), style = Type.Small.copy(color = Oe.Muted))
                if (!invite) OeTextField(
                    stringResource(R.string.netplay_code), code, { code = NetplayCode.mask(it); codeError = false; problem = null },
                    Modifier.fillMaxWidth().restorableFocus("code", focus, initial = remembered.isNotEmpty()),
                    isError = codeError,
                    // No suggestions: a keyboard's autocorrect would fight the field dropping what is not the code's.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { join() }),
                    visualTransformation = CodeDashTransformation,
                )
                if (codeError && !invite) ErrorLine(stringResource(R.string.netplay_bad_code_format))
                Box(contentAlignment = Alignment.Center) {
                    PrimaryButton(if (checking) "" else stringResource(R.string.netplay_join), ::join, Modifier.fillMaxWidth(), enabled = address.isNotBlank() && (invite || code.isNotBlank()))
                    if (checking) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                }
                val info = found
                if (info != null && problem == null) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(info.title, style = Type.Section)
                        Text("${consoleName(info.console)} · ${coreName(info)} ${info.coreVersion}", style = Type.Small)
                        Text(stringResource(if (ready) R.string.netplay_same_game else R.string.netplay_checking), style = Type.Small.copy(color = if (ready) Oe.OkText else Oe.Muted))
                        if (ready) Text(stringResource(R.string.netplay_starting), style = Type.Small)
                    }
                }
                problem?.let { p ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.DangerBg).padding(16.dp)
                            .semantics { liveRegion = LiveRegionMode.Assertive },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(stringResource(p.title), style = Type.Section.copy(color = Oe.Danger))
                        Text(stringResource(p.body, *p.args.toTypedArray()), style = Type.Small.copy(color = Oe.Text))
                    }
                }
            }
            Spacer(Modifier.height(28.dp + hintBarInset))
        }
    }
}

/** Why the scanner did not open: the camera was refused, and Android will ask again ([ASK_AGAIN]) or not ([SETTINGS]). */
enum class CameraDenied { ASK_AGAIN, SETTINGS }

/** After a refusal: [CameraDenied.ASK_AGAIN] when Android would show its question again, else only Settings can. */
fun cameraDenied(canAskAgain: Boolean): CameraDenied = if (canAskAgain) CameraDenied.ASK_AGAIN else CameraDenied.SETTINGS

/** What a scanned [target] puts in the join page: the address field's text and the code field's. */
fun fillFromLink(target: JoinLink.Target): Pair<String, String> = when (target) {
    is JoinLink.Target.Direct -> target.address to NetplayCode.mask(target.code)
    is JoinLink.Target.Internet -> target.invite to ""
}

/**
 * The camera was refused (issue 1355): why the app wanted it, that typing still works, and, when Android will not ask
 * again, the way to the app's settings ([onSettings]).
 */
@Composable
fun CameraDeniedCard(denied: CameraDenied, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.netplay_scan_denied_title), style = Type.Section)
        Text(stringResource(R.string.netplay_scan_denied), style = Type.Small)
        if (denied == CameraDenied.SETTINGS) {
            SecondaryButton(stringResource(R.string.netplay_scan_settings), onSettings, Modifier.padding(top = 6.dp), compact = true)
        }
    }
}

@Composable
private fun ErrorLine(text: String) {
    Text(text, style = Type.Small.copy(color = Oe.Danger), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
}
