package com.openemux.mobile.game

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retroarch.R
import com.openemux.mobile.netplay.JoinLink
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.netplay.NetplayCode
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.QrCode
import com.openemux.mobile.ui.SecondaryButton
import com.openemux.mobile.ui.Tag
import com.openemux.mobile.ui.Type
import com.openemux.mobile.ui.themed

/** What the host's panel says of [report] (issue 1285): a message and its arguments, [core] the host's emulator. */
fun joinerMessage(report: JoinerReport, core: String): Pair<Int, List<String>> = when (report) {
    JoinerReport.OtherVersion -> R.string.netplay_joiner_protocol to emptyList()
    is JoinerReport.Status -> when (report.status) {
        JoinStatus.READY -> R.string.netplay_joiner_ready
        JoinStatus.MISSING_GAME -> R.string.netplay_joiner_missing_game
        JoinStatus.DIFFERENT_GAME -> R.string.netplay_joiner_different_game
        JoinStatus.OTHER_GAME -> R.string.netplay_joiner_other_game
        JoinStatus.CORE_MISSING -> R.string.netplay_joiner_core_missing
        JoinStatus.CORE_VERSION -> R.string.netplay_joiner_core_version
    } to listOf(report.nick, core)
}

/**
 * The host's panel over its game while nobody has joined yet (issue 1076): what the other player types, the game and
 * emulator it must match, what the last one to try was told (issue 1285), and Cancel, which ends the game. It goes
 * once player 2 is in.
 */
@Composable
fun NetplayWaitingPanel(address: String, code: String, game: String, joiner: JoinerReport?, core: String, onCancel: () -> Unit) {
    OpenEmuxTheme {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp.themed, topEnd = 24.dp.themed))
                .background(Oe.Sheet)
                // A short landscape window: Cancel stays reachable, whatever lines the panel gains.
                .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Tag(stringResource(R.string.netplay_waiting_tag).uppercase(), Oe.AccentSoft, Oe.AccentOnSoft)
            Text(stringResource(R.string.netplay_waiting_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.netplay_waiting_body), style = Type.Small)
            HostValues(address, code)
            Text(game, style = Type.Small)
            joiner?.let { report ->
                val (message, args) = joinerMessage(report, core)
                val nick = args.firstOrNull()?.ifEmpty { null } ?: stringResource(R.string.netplay_other_player)
                val ready = (report as? JoinerReport.Status)?.status == JoinStatus.READY
                Text(
                    stringResource(message, *(listOf(nick) + args.drop(1)).toTypedArray()),
                    style = Type.Small.copy(color = if (ready) Oe.OkText else Oe.Danger),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            SecondaryButton(stringResource(R.string.netplay_cancel), onCancel, Modifier.fillMaxWidth())
        }
    }
}

/**
 * The address and the code in their box, with the join link's QR code (issue 1355): beside them where the panel is
 * wide (landscape, tablets), under them on a narrow phone, so the panel over a landscape game grows no taller.
 */
@Composable
fun HostValues(address: String, code: String) {
    val link = remember(address, code) { JoinLink.host(internet = false, address = address, code = code) }
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface2).padding(16.dp)) {
        val fields = @Composable {
            Field(stringResource(R.string.netplay_address), address, spaced = false)
            Field(stringResource(R.string.netplay_code), NetplayCode.format(code), spaced = true)
        }
        val beside = maxWidth >= QR_BESIDE_MIN_WIDTH
        // Beside the values, about as tall as they are, so a landscape panel grows no taller than before.
        val qr = @Composable { link?.let { QrCode(it, if (beside) HOST_QR_BESIDE_SIZE else HOST_QR_SIZE, stringResource(R.string.netplay_qr_label)) } }
        if (beside) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { fields() }
                qr()
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                fields()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { qr() }
            }
        }
    }
}

/** The host panel's QR code: big enough for a phone held at arm's length, small enough to sit beside the code. */
private val HOST_QR_SIZE = 136.dp

/** Beside the address and the code: the box keeps its height in landscape. */
private val HOST_QR_BESIDE_SIZE = 112.dp

/** Under this width the address at 26 sp and the QR code do not fit side by side. */
private val QR_BESIDE_MIN_WIDTH = 400.dp

@Composable
private fun Field(label: String, value: String, spaced: Boolean) {
    Column {
        Text(label, style = Type.Caption)
        Text(
            value,
            style = Type.Title.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = if (spaced) 2.sp else 0.sp),
        )
    }
}
