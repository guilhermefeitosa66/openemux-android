package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.BackLink
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.PrimaryButton
import com.openemux.mobile.ui.RoundIconButton
import com.openemux.mobile.ui.SecondaryButton
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lookbook's buttons (issue 1246): primary, secondary, round icon and back link, in each of their states. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class ButtonsLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun buttons() = Lookbook(compose).apply {
        val src = "ui/Components.kt"
        shot("primary-button", "PrimaryButton", src) { PrimaryButton("Play", {}, Modifier.fillMaxWidth(), icon = Icons.Play) }
        shot("primary-button", "PrimaryButton", src, state = "disabled") { PrimaryButton("Join", {}, Modifier.fillMaxWidth(), enabled = false) }
        shot("primary-button", "PrimaryButton", src, state = "pad", pad = true, focus = "Play") {
            PrimaryButton("Play", {}, Modifier.fillMaxWidth(), icon = Icons.Play)
        }

        shot("secondary-button", "SecondaryButton", src) { SecondaryButton("Restart", {}, Modifier.fillMaxWidth(), icon = Icons.Reset) }
        shot("secondary-button", "SecondaryButton", src, state = "busy") { SecondaryButton("Downloading", {}, Modifier.fillMaxWidth(), icon = Icons.Download, busy = true) }
        shot("secondary-button", "SecondaryButton", src, state = "disabled") { SecondaryButton("Restart", {}, Modifier.fillMaxWidth(), icon = Icons.Reset, enabled = false) }
        shot("secondary-button", "SecondaryButton", src, state = "compact") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton("See all", {}, compact = true)
                SecondaryButton("Choose", {}, icon = Icons.Download, compact = true)
            }
        }
        shot("secondary-button", "SecondaryButton", src, state = "pad", pad = true, focus = "Restart") {
            SecondaryButton("Restart", {}, Modifier.fillMaxWidth(), icon = Icons.Reset)
        }

        shot("round-icon-button", "RoundIconButton", src) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundIconButton(Icons.Search, "Search", {})
                RoundIconButton(Icons.Star, "Favorite", {}, tint = Oe.Star, filled = true)
                RoundIconButton(Icons.Share, "Share", {}, tint = Oe.AccentOnSoft, background = Oe.AccentSoft)
                RoundIconButton(Icons.Trash, "Remove", {}, tint = Oe.Danger, background = Oe.DangerBg)
            }
        }
        shot("round-icon-button", "RoundIconButton", src, state = "pad", pad = true, focus = FIRST) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundIconButton(Icons.Search, "Search", {})
                RoundIconButton(Icons.Star, "Favorite", {}, tint = Oe.Star, filled = true)
            }
        }

        shot("back-link", "BackLink", src) { BackLink("Shelf", {}) }
    }.run()
}
