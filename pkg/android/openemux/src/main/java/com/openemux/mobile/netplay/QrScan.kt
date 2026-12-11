package com.openemux.mobile.netplay

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reading a QR code out of a camera frame (issue 1355), with zxing's core alone: no Google Play services, no ML Kit.
 * The frame is its luminance plane (the Y of a YUV image, one byte a pixel, [rowStride] bytes a row).
 */
object QrScan {
    private val HINTS = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    /** The text of the QR code in the frame, or null when none can be read; also a light code on a dark screen. */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width || luma.size < rowStride * (height - 1) + width) return null
        val source = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
        return read(source) ?: read(source.invert())
    }

    private fun read(source: LuminanceSource): String? = try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), HINTS).text
    } catch (_: ReaderException) {
        null
    }
}

/** What the scanner does with a code it read (issue 1355). */
sealed interface ScanOutcome {
    /** A join link: fill the join page with [target] and close the scanner. */
    data class Fill(val target: JoinLink.Target) : ScanOutcome

    /** Not one to join with: say why and keep scanning. */
    data class Wrong(val reason: JoinLinkException.Reason) : ScanOutcome

    /**
     * A join link whose address this phone cannot connect to (an IPv6 literal, a name with `_`, which the join page's
     * address field does not take): said, never filled, so Join does not answer "bad address" to a code just read.
     */
    data object Unusable : ScanOutcome
}

/**
 * Turns the scanner's reads into outcomes: a camera reads the same code many times a second, so a wrong one is said
 * once, until another code is read.
 */
class ScanJudge {
    private var lastWrong: String? = null

    /** The outcome of reading [text], or null for the wrong code just reported again. */
    fun onText(text: String): ScanOutcome? {
        val outcome = try {
            val target = JoinLink.read(text)
            if (target is JoinLink.Target.Direct && NetplayAddress.parse(target.address) == null) ScanOutcome.Unusable
            else ScanOutcome.Fill(target)
        } catch (e: JoinLinkException) {
            ScanOutcome.Wrong(e.reason)
        }
        if (outcome is ScanOutcome.Fill) {
            lastWrong = null
            return outcome
        }
        if (text == lastWrong) return null
        lastWrong = text
        return outcome
    }
}
