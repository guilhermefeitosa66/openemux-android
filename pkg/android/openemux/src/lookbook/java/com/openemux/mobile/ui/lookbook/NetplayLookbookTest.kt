package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.netplay.HostRelayState
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.ui.HostInternetBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Hosting a game over the internet (issue 1278): the host's screen while it connects, with the invite, and without a relay. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class NetplayLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private val invite = "1-MADRID-K7M-Q2P-0082-0C20-A1G7-104G-M2RC"

    @Test
    fun hostOverTheInternet() = Lookbook(compose).apply {
        val src = "ui/HostInternetScreen.kt"
        fun body(state: HostRelayState) = @androidx.compose.runtime.Composable {
            HostInternetBody(state, null, "Sky Runner", "Nestopia", {}, {}, {}, {})
        }
        shot("netplay-internet", "HostInternetBody", src, content = body(HostRelayState.Waiting(invite, "madrid")))
        shot(
            "netplay-internet", "HostInternetBody", src, state = "ready",
            content = body(HostRelayState.Waiting(invite, "madrid", starting = "Kitchen phone")),
        )
        shot(
            "netplay-internet", "HostInternetBody", src, state = "refused",
            content = body(HostRelayState.Waiting(invite, "madrid", joiner = JoinerReport.Status(JoinStatus.DIFFERENT_GAME, "Kitchen phone"))),
        )
        shot("netplay-internet", "HostInternetBody", src, state = "connecting") { Box(Modifier.height(120.dp)) { body(HostRelayState.Connecting)() } }
        shot("netplay-internet", "HostInternetBody", src, state = "failed", content = body(HostRelayState.Failed))
    }.run()
}
