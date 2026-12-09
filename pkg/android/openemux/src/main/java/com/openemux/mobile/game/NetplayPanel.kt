package com.openemux.mobile.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.netplay.NetplayCode
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.OpenEmuxTheme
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
                .background(Oe.Sheet).navigationBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Tag(stringResource(R.string.netplay_waiting_tag).uppercase(), Oe.AccentSoft, Oe.AccentOnSoft)
            Text(stringResource(R.string.netplay_waiting_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.netplay_waiting_body), style = Type.Small)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp.themed)).background(Oe.Surface2).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Field(stringResource(R.string.netplay_address), address, spaced = false)
                Field(stringResource(R.string.netplay_code), NetplayCode.format(code), spaced = true)
            }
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
