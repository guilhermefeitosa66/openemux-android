package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.data.WiiController
import com.openemux.mobile.data.WiiGames
import com.openemux.mobile.game.WiiControllerButton
import com.openemux.mobile.game.WiiControllerPage
import com.openemux.mobile.game.WiiControllers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Wii game's controller (issue 1519): the pause sheet's Controller page, on Automatic, with a controller the game
 * refuses, and wide; and the button over the game. A made-up game id and table: no game's facts are needed to draw it.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class WiiLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private val games = WiiGames.parse("ZZZ sideways nunchuk\n")

    private fun page(choice: String, wide: Boolean = false) = @androidx.compose.runtime.Composable {
        val state = androidx.compose.runtime.remember { mutableStateOf(choice) }
        WiiControllerPage(WiiControllers(state, "ZZZE01", games) {}, wide) {}
    }

    @Test
    fun controllerPage() = Lookbook(compose).apply {
        val src = "game/WiiControllerPage.kt"
        shot("wii-controller", "WiiControllerPage", src, content = page(WiiController.AUTO))
        shot("wii-controller", "WiiControllerPage", src, state = "refused", content = page(WiiController.CLASSIC))
        shot("wii-controller", "WiiControllerPage", src, frame = Frame.LANDSCAPE, content = page(WiiController.NUNCHUK, wide = true))
    }.run()

    @Test
    fun controllerButton() = Lookbook(compose).apply {
        shot("wii-controller-button", "WiiControllerButton", "game/WiiControllerPage.kt", width = 120.dp) {
            // The menu key's size on a phone held sideways; on the bundled skins it only takes the touches, over their own key.
            Box(Modifier.size(width = 60.dp, height = 34.dp)) { WiiControllerButton(drawn = false) {} }
        }
    }.run()
}
