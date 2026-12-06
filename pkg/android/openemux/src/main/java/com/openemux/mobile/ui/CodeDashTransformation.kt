package com.openemux.mobile.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.openemux.mobile.netplay.NetplayCode

/**
 * The code field shows `K7P-4QX` while its value stays `K7P4QX` (issue 1104): the dash is drawn after the third
 * character once there is a fourth, and the cursor steps over it.
 */
object CodeDashTransformation : VisualTransformation {
    private const val AT = NetplayCode.DASH_AT

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.length <= AT) return TransformedText(text, OffsetMapping.Identity)
        val shown = raw.substring(0, AT) + "-" + raw.substring(AT)
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = if (offset <= AT) offset else offset + 1
            override fun transformedToOriginal(offset: Int): Int = when {
                offset <= AT -> offset
                else -> (offset - 1).coerceAtMost(raw.length)
            }
        }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}
