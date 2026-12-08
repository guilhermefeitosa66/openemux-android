package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.Card
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.ListRow
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.OeConfirmDialog
import com.openemux.mobile.ui.OeSheet
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.Type
import com.openemux.mobile.data.Console
import com.retroarch.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The lookbook's windows (issue 1246): the confirmation dialog and the bottom sheet. Each is a window of its own,
 * so these capture the whole (phone-sized) screen, the page behind included.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = PHONE_WINDOW)
class WindowsLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private class Window(val slug: String, val component: String, val content: @Composable () -> Unit)

    private val windows = listOf(
        Window("confirm-dialog", "OeConfirmDialog") {
            val res = LocalContext.current.resources
            OeConfirmDialog(
                {}, res.getQuantityString(R.plurals.library_remove_many_title, 3, 3), res.getQuantityString(R.plurals.library_remove_many_message, 3),
                stringResource(R.string.detail_remove), {}, stringResource(R.string.detail_cancel),
            )
        },
        Window("sheet", "OeSheet") {
            // The shelf's console sheet: the content convention (title, lead, a card of rows).
            OeSheet({}) {
                Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                    Text(Console.SFC.displayName, style = Type.Title.copy(fontSize = 22.sp))
                    Text(stringResource(R.string.library_shelf_order_tip), style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                    Card {
                        ListRow(stringResource(R.string.library_share_console), value = "12 games", leading = { Icon(Icons.Share, Oe.AccentText, 20.dp) }, onClick = {})
                        ListRow(stringResource(R.string.library_shelf_move_up), divider = true, onClick = {})
                        ListRow(stringResource(R.string.library_shelf_move_down), divider = true, onClick = {})
                    }
                }
            }
        },
    )

    @Test
    fun windows() {
        var current by mutableStateOf<Window?>(null)
        compose.setContent {
            OpenEmuxTheme {
                Box(Modifier.fillMaxSize().background(Oe.Bg))
                current?.let { w -> key(w) { w.content() } }
            }
        }
        try {
            for (w in windows) for (theme in Theme.entries) {
                compose.runOnIdle {
                    current = null
                    Oe.systemDark = theme == Theme.DARK
                }
                compose.waitForIdle()
                compose.runOnIdle { current = w }
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(1000)
                compose.waitForIdle()
                val file = w.slug + (if (theme == Theme.LIGHT) ".light" else "") + ".png"
                captureScreen(file)
                Manifest.add(file, w.slug, w.component, "default", theme.id, Frame.PHONE.id, "ui/PadWindows.kt")
            }
        } finally {
            compose.runOnIdle { current = null }
            reset()
        }
    }
}
