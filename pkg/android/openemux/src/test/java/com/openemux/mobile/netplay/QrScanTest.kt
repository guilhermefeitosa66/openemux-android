package com.openemux.mobile.netplay

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/** Reading the host's QR code out of a camera frame (issue 1355), on frames drawn here. */
class QrScanTest {
    private val link = "openemux://play?v=1&address=192.168.1.20&code=K7P4QX"

    /** [text] as a QR code drawn into a [width] × [height] luminance plane with [stride] bytes a row, dark on light. */
    private fun frame(text: String, width: Int = 320, height: Int = 240, stride: Int = width + 16, inverted: Boolean = false): ByteArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 200, 200, mapOf(EncodeHintType.MARGIN to 4))
        val dark: Byte = if (inverted) 230.toByte() else 20
        val light: Byte = if (inverted) 20 else 230.toByte()
        val luma = ByteArray(stride * height) { light }
        val left = (width - matrix.width) / 2
        val top = (height - matrix.height) / 2
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) luma[(top + y) * stride + left + x] = dark
        }
        return luma
    }

    @Test
    fun `a QR code in the frame is read`() {
        assertEquals(link, QrScan.decode(frame(link), 336, 320, 240))
    }

    @Test
    fun `a light code on a dark screen is read too`() {
        assertEquals(link, QrScan.decode(frame(link, inverted = true), 336, 320, 240))
    }

    @Test
    fun `a frame with no code gives nothing`() {
        val noise = ByteArray(320 * 240).also { Random(7).nextBytes(it) }
        assertNull(QrScan.decode(noise, 320, 320, 240))
        assertNull(QrScan.decode(ByteArray(320 * 240) { 100 }, 320, 320, 240))
    }

    @Test
    fun `another kind of barcode gives nothing`() {
        val matrix = MultiFormatWriter().encode("OPENEMUX", BarcodeFormat.CODE_128, 300, 100)
        val luma = ByteArray(320 * 240) { 230.toByte() }
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix[x, y]) luma[(70 + y) * 320 + 10 + x] = 20
        assertNull(QrScan.decode(luma, 320, 320, 240))
    }

    @Test
    fun `a frame that does not fit its size gives nothing`() {
        assertNull(QrScan.decode(ByteArray(10), 320, 320, 240))
        assertNull(QrScan.decode(ByteArray(320 * 240), 300, 320, 240))
        assertNull(QrScan.decode(ByteArray(0), 0, 0, 0))
        assertNull(QrScan.decode(ByteArray(10), 10, 10, 0))
    }

    @Test
    fun `the judge fills with a link and says a wrong code once`() {
        val judge = ScanJudge()
        assertEquals(ScanOutcome.Wrong(JoinLinkException.Reason.INVALID), judge.onText("https://example.org"))
        assertNull(judge.onText("https://example.org"))
        assertEquals(ScanOutcome.Wrong(JoinLinkException.Reason.VERSION), judge.onText("openemux://play?v=2&address=1.2.3.4&code=K7P4QX"))
        assertEquals(ScanOutcome.Wrong(JoinLinkException.Reason.INVALID), judge.onText("https://example.org"))
        assertEquals(ScanOutcome.Fill(JoinLink.Target.Direct("192.168.1.20", "K7P4QX")), judge.onText(link))
        // After a good one, the wrong one is news again.
        assertEquals(ScanOutcome.Wrong(JoinLinkException.Reason.INVALID), judge.onText("https://example.org"))
        assertEquals(ScanOutcome.Fill(JoinLink.Target.Direct("192.168.1.20", "K7P4QX")), judge.onText(link))
        assertEquals(ScanOutcome.Fill(JoinLink.Target.Direct("192.168.1.20", "K7P4QX")), judge.onText(link))
    }

    @Test
    fun `a link whose address this phone cannot join is said, not filled, once`() {
        val judge = ScanJudge()
        val v6 = "openemux://play?v=1&address=fe80%3A%3A1&code=K7P4QX"
        assertEquals(ScanOutcome.Unusable, judge.onText(v6))
        assertNull(judge.onText(v6))
        assertEquals(ScanOutcome.Unusable, judge.onText("openemux://play?v=1&address=living_room&code=K7P4QX"))
        // An invite carries no address to check.
        assertEquals(
            ScanOutcome.Fill(JoinLink.Target.Internet("1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC")),
            judge.onText("openemux://play?v=1&invite=1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC"),
        )
    }
}
