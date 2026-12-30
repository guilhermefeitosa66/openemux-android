package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.RetroArchChanges
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Game details' "Changed in RetroArch" badge and Discard changes (issue 1567), by touch and with the pad. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class RetroArchChangesLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun retroArchChanges() = Lookbook(compose).apply {
        val src = "ui/DetailScreen.kt"
        shot("retroarch-changes", "RetroArchChanges", src) { RetroArchChanges({}) }
        shot("retroarch-changes", "RetroArchChanges", src, state = "pad", pad = true, focus = "Discard changes") { RetroArchChanges({}) }
    }.run()
}
