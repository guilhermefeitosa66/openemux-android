package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.EmptyState
import com.openemux.mobile.ui.HintBar
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.PanePlaceholder
import com.openemux.mobile.ui.Type
import com.openemux.mobile.ui.toastPill
import com.retroarch.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lookbook's empty states, toast pill and hint bar (issue 1246). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class StatesLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyStates() = Lookbook(compose).apply {
        val src = "ui/Components.kt"
        val none = PaddingValues(0.dp)
        shot("empty-state", "EmptyState", src, padding = none) {
            EmptyState(stringResource(R.string.library_shelf_empty_title), stringResource(R.string.library_shelf_empty_body), stringResource(R.string.library_shelf_empty_action), {})
        }
        shot("empty-state", "EmptyState", src, state = "no-action", padding = none) {
            EmptyState(stringResource(R.string.library_recent_empty_title), stringResource(R.string.library_recent_empty_body), null, {})
        }
        for (frame in listOf(Frame.LANDSCAPE, Frame.TABLET)) {
            shot("empty-state", "EmptyState", src, frame = frame, fill = true, padding = none) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(stringResource(R.string.library_shelf_empty_title), stringResource(R.string.library_shelf_empty_body), stringResource(R.string.library_shelf_empty_action), {})
                }
            }
        }
        shot("pane-placeholder", "PanePlaceholder", "ui/ListDetailScaffold.kt", frame = Frame.TABLET, width = 440.dp, padding = none) {
            Box(Modifier.height(360.dp)) { PanePlaceholder(Icons.Cart, stringResource(R.string.library_pick_hint)) }
        }
    }.run()

    @Test
    fun toastAndHints() = Lookbook(compose).apply {
        shot("toast-pill", "Modifier.toastPill", "ui/ArtworkSync.kt", padding = PaddingValues(24.dp)) {
            // "Labels ready", as ArtworkDoneToast draws it.
            Row(Modifier.toastPill().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Check, Oe.AccentText, 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Oe.Text)) { append(stringResource(R.string.library_sync_labels_done)) }
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = Oe.Muted)) { append(" · " + stringResource(R.string.library_sync_labels_done_all, 24)) }
                    },
                    style = Type.Body.copy(fontSize = 14.sp),
                )
            }
        }
        val hints = listOf("A" to "Open", "B" to "Back", "X" to "Favorite", "Y" to "Options", "Start" to "Select")
        val none = PaddingValues(0.dp)
        shot("hint-bar", "HintBar", "ui/Gamepad.kt", pad = true, padding = none) { HintBar(hints) }
        shot("hint-bar", "HintBar", "ui/Gamepad.kt", frame = Frame.TABLET, pad = true, padding = none) { HintBar(hints) }
    }.run()
}
