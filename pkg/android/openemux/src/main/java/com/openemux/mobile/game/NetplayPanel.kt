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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.R
import com.openemux.mobile.netplay.NetplayCode
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.SecondaryButton
import com.openemux.mobile.ui.Tag
import com.openemux.mobile.ui.Type
import com.openemux.mobile.ui.themed

/**
 * The host's panel over its game while nobody has joined yet (issue 1076): what the other player types, the game and
 * emulator it must match, and Cancel, which ends the game. It goes once player 2 is in.
 */
@Composable
fun NetplayWaitingPanel(address: String, code: String, game: String, onCancel: () -> Unit) {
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
