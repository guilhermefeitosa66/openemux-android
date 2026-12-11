package com.openemux.mobile.ui

import com.openemux.mobile.netplay.JoinLink
import com.openemux.mobile.netplay.JoinLinkException
import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** The join page's QR scanner (issue 1355): what a scanned link fills, and what a refusal or a wrong code says. */
class JoinScanTest {
    @Test
    fun `a link on the same network fills the address and the code`() {
        assertEquals("192.168.1.20" to "K7P4QX", fillFromLink(JoinLink.Target.Direct("192.168.1.20", "K7P4QX")))
    }

    @Test
    fun `a link over the internet fills the invite and empties the code`() {
        val invite = "1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC"
        assertEquals(invite to "", fillFromLink(JoinLink.Target.Internet(invite)))
    }

    @Test
    fun `a refused camera says whether Android asks again`() {
        assertEquals(CameraDenied.ASK_AGAIN, cameraDenied(canAskAgain = true))
        assertEquals(CameraDenied.SETTINGS, cameraDenied(canAskAgain = false))
    }

    @Test
    fun `a wrong code says whether it is newer`() {
        assertEquals(R.string.netplay_scan_newer, scanMessage(JoinLinkException.Reason.VERSION))
        assertEquals(R.string.netplay_scan_not_openemux, scanMessage(JoinLinkException.Reason.INVALID))
    }
}
