package com.openemux.mobile.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openemux.mobile.share.qrBitmap

/**
 * [text] as a QR code [size] square, black on a white rounded backing in either theme, so a camera reads it on a dark
 * screen too: Share nearby's address (Connect by Address) and a host's join link (issue 1355). [label] is what a
 * screen reader says.
 */
@Composable
fun QrCode(text: String, size: Dp, label: String, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val qr = remember(text, px) { qrBitmap(text, px) }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(12.dp)) {
        Image(qr, label, Modifier.size(size), filterQuality = FilterQuality.None)
    }
}
