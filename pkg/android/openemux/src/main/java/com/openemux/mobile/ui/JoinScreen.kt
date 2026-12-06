package com.openemux.mobile.ui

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
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Setup
import com.openemux.mobile.netplay.ChannelError
import com.openemux.mobile.netplay.ChannelException
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.HostInfo
import com.openemux.mobile.netplay.NetplayAddress
import com.openemux.mobile.netplay.NetplayAddressMemory
import com.openemux.mobile.netplay.NetplayClient
import com.openemux.mobile.netplay.NetplayCode
import com.openemux.mobile.netplay.NetplayLaunch
import com.openemux.mobile.netplay.PreflightCheck
import com.openemux.mobile.netplay.PreflightResult
import com.openemux.mobile.netplay.RomHashes
import com.openemux.mobile.share.CoreIdentities
import com.openemux.mobile.share.HashCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Why joining did not start a game: a title and a body, the body's arguments already filled in. */
data class JoinProblem(@StringRes val title: Int, @StringRes val body: Int, val args: List<String> = emptyList())

/** The message for a first contact that failed (issue 1076); [address] is the host as typed. */
fun joinProblem(error: ChannelError, address: String): JoinProblem = when (error) {
    ChannelError.UNREACHABLE -> JoinProblem(R.string.netplay_err_unreachable_title, R.string.netplay_err_unreachable, listOf(address))
    ChannelError.NOT_HOSTING -> JoinProblem(R.string.netplay_err_not_hosting_title, R.string.netplay_err_not_hosting, listOf(address))
    ChannelError.BAD_CODE -> JoinProblem(R.string.netplay_err_bad_code_title, R.string.netplay_err_bad_code)
    ChannelError.BUSY -> JoinProblem(R.string.netplay_err_busy_title, R.string.netplay_err_busy)
    ChannelError.NOT_OPENEMUX -> JoinProblem(R.string.netplay_err_not_openemux_title, R.string.netplay_err_not_openemux)
}

/** The message for a host whose game this phone cannot join (issue 1076); null when it can. */
fun joinProblem(result: PreflightResult): JoinProblem? = when (result) {
    is PreflightResult.Ready -> null
    is PreflightResult.NotAllowed -> JoinProblem(R.string.netplay_err_not_allowed_title, R.string.netplay_err_not_allowed, listOf(result.info.title))
    is PreflightResult.OtherGame -> JoinProblem(
        R.string.netplay_err_other_game_title, R.string.netplay_err_other_game,
        // Two dumps of one game share a title: "not Contra" would read as nonsense, the file's name says which one.
        listOf(
            result.info.title, consoleName(result.info.console),
            if (result.wanted.title.equals(result.info.title, ignoreCase = true)) result.wanted.file.name else result.wanted.title,
        ),
    )
    is PreflightResult.NoGame -> JoinProblem(
        R.string.netplay_err_no_game_title, R.string.netplay_err_no_game,
        listOf(result.info.title, consoleName(result.info.console)),
    )
    is PreflightResult.OtherCore -> JoinProblem(R.string.netplay_err_other_core_title, R.string.netplay_err_other_core, listOf(result.info.corename))
    is PreflightResult.OtherVersion -> JoinProblem(
        R.string.netplay_err_other_version_title, R.string.netplay_err_other_version,
        listOf(result.info.corename, result.info.version, result.mine),
    )
}

/** A console's name from its id as the host sends it; the id itself for one this app does not know. */
private fun consoleName(id: String): String = Console.entries.firstOrNull { it.id == id }?.displayName ?: id

/** The title of the dialog a game together ends with (issue 1076). */
@StringRes
fun netplayEndTitle(reason: EndReason): Int = when (reason) {
    EndReason.LEFT -> R.string.netplay_end_left
    EndReason.BACKGROUND -> R.string.netplay_end_background
    EndReason.LOST -> R.string.netplay_end_lost
    EndReason.CONNECT_FAILED -> R.string.netplay_end_connect_failed
    EndReason.SELF_BACKGROUND -> R.string.netplay_end_self_background
    EndReason.HOST_FAILED -> R.string.netplay_end_host_failed
    EndReason.WRONG_CODE -> R.string.netplay_err_bad_code_title
}

/** Its body. */
@StringRes
fun netplayEndBody(reason: EndReason): Int = when (reason) {
    EndReason.LOST -> R.string.netplay_end_lost_body
    EndReason.CONNECT_FAILED -> R.string.netplay_end_connect_failed_body
    EndReason.SELF_BACKGROUND -> R.string.netplay_end_self_background_body
    EndReason.HOST_FAILED -> R.string.netplay_end_host_failed_body
    EndReason.WRONG_CODE -> R.string.netplay_err_bad_code
    EndReason.LEFT, EndReason.BACKGROUND -> R.string.netplay_end_body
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
    var found by remember { mutableStateOf<HostInfo?>(null) }
    var problem by remember { mutableStateOf<JoinProblem?>(null) }
    var addressError by remember { mutableStateOf(false) }
    var codeError by remember { mutableStateOf(false) }
    val focus = rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun join() {
        if (checking) return
        val host = NetplayAddress.parse(address)
        val typed = NetplayCode.normalize(code)
        addressError = host == null
        codeError = typed == null
        if (host == null || typed == null) return
        // The address as sent: the field can still be edited while the host answers.
        val asked = address
        checking = true
        found = null
        problem = null
        scope.launch {
            val paths = a.app.library.paths
            val setup = a.app.setup
            try {
                val info = withContext(Dispatchers.IO) { NetplayClient.preflight(host, typed) }
                // A host answered: next time this address comes filled in, whatever the check says now (issue 1104).
                NetplayAddressMemory.save(context, asked)
                found = info
                val identities = CoreIdentities(paths)
                val result = withContext(Dispatchers.IO) {
                    PreflightCheck(
                        roms = { a.app.library.roms.value },
                        sha256 = RomHashes(HashCache.of(paths))::sha256,
                        installed = setup::coreInstalled,
                        ensureCore = { core -> setup.ensureCore(core) { _, _ -> } },
                        identity = identities::identityOf,
                    ).check(info, wanted)
                }
                val why = joinProblem(result)
                if (why != null) {
                    problem = why
                } else if (result is PreflightResult.Ready) {
                    // Back from the game is the library, not this form.
                    a.nav.popBackStack()
                    a.together(result.rom, NetplayLaunch.Join(typed, NetplayAddress(host.host, info.port), result.core, info))
                }
            } catch (e: ChannelException) {
                problem = joinProblem(e.error, host.host)
            } catch (e: Setup.SetupException) {
                problem = JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(context.getString(e.reason, e.item, e.detail)))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A core download or a file read that failed some other way: said, never a crash.
                problem = JoinProblem(R.string.netplay_err_failed_title, R.string.netplay_err_failed, listOf(e.message ?: e.javaClass.simpleName))
            } finally {
                checking = false
            }
        }
    }

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BackLink(wanted.title) { a.nav.popBackStack() }
                Text(stringResource(R.string.netplay_join_title), style = Type.Title)
                Text(stringResource(R.string.netplay_join_body), style = Type.Small)
                OeTextField(
                    stringResource(R.string.netplay_address), address, { address = it; addressError = false; problem = null },
                    Modifier.fillMaxWidth().restorableFocus("address", focus, initial = remembered.isEmpty()),
                    isError = addressError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    onClear = { address = ""; addressError = false; problem = null },
                    clearLabel = stringResource(R.string.netplay_clear_address),
                )
                if (addressError) ErrorLine(stringResource(R.string.netplay_bad_address))
                OeTextField(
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
                if (codeError) ErrorLine(stringResource(R.string.netplay_bad_code_format))
                Box(contentAlignment = Alignment.Center) {
                    PrimaryButton(if (checking) "" else stringResource(R.string.netplay_join), ::join, Modifier.fillMaxWidth(), enabled = address.isNotBlank() && code.isNotBlank())
                    if (checking) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                }
                val info = found
                if (info != null && problem == null) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(info.title, style = Type.Section)
                        Text("${Console.entries.firstOrNull { it.id == info.console }?.displayName ?: info.console} · ${info.corename} ${info.version}", style = Type.Small)
                        Text(stringResource(if (checking) R.string.netplay_checking else R.string.netplay_same_game), style = Type.Small.copy(color = if (checking) Oe.Muted else Oe.OkText))
                        if (!checking) Text(stringResource(R.string.netplay_starting), style = Type.Small)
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

@Composable
private fun ErrorLine(text: String) {
    Text(text, style = Type.Small.copy(color = Oe.Danger), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
}
