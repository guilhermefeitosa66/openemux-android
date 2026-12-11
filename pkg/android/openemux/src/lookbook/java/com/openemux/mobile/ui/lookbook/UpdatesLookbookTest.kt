package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.Setup.UpdateCheck
import com.openemux.mobile.ui.EmulatorUpdatesBody
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.UpdatesPillFace
import com.retroarch.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Update emulators" (issue 1361): the shelf pill and the sheet in each of its states. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class UpdatesLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private fun update(step: Setup.Step, name: String?, bytes: Long) =
        Setup.Update(step, name, bytes, Setup.Item(step, name, "", { true }) {})

    private val items = listOf(
        update(Setup.Step.CORES, "PPSSPP", 8_388_608),
        update(Setup.Step.SYSTEM, "PPSSPP", 9_961_472),
        update(Setup.Step.INFO, null, 324_347),
    )

    @Test
    fun emulatorUpdates() = Lookbook(compose).apply {
        val src = "ui/EmulatorUpdatesScreen.kt"
        shot("emulator-updates-pill", "EmulatorUpdatesPill", src) {
            UpdatesPillFace(stringResource(R.string.settings_updates_pill, 3), null, false) {}
        }
        shot("emulator-updates-pill", "EmulatorUpdatesPill", src, state = "running") {
            UpdatesPillFace(stringResource(R.string.settings_updates_pill_running, 2, 3), 1 / 3f, false) {}
        }
        val states = listOf(
            "found" to UpdateCheck.Ready(items),
            "running" to UpdateCheck.Running(1, 3, items[1], 3_250_000),
            "failed" to UpdateCheck.Failed(R.string.data_setup_no_internet, "PPSSPP", "", items.drop(1)),
            "current" to UpdateCheck.Ready(emptyList(), updated = 3),
        )
        for ((state, value) in states) {
            shot("emulator-updates", "EmulatorUpdatesSheet", src, state = state, padding = PaddingValues(0.dp)) {
                Box(Modifier.background(Oe.Sheet)) { EmulatorUpdatesBody(value, {}, {}, {}, {}) }
            }
        }
    }.run()
}
