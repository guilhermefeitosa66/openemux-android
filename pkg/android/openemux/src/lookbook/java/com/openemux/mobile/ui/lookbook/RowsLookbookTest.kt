package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.coreLabel
import com.openemux.mobile.ui.Card
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.ListRow
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.RadioCard
import com.openemux.mobile.ui.SectionHeader
import com.openemux.mobile.ui.SettingTile
import com.openemux.mobile.ui.SwitchRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lookbook's grouped rows (issue 1246): Card, ListRow, SwitchRow, SettingTile, RadioCard and SectionHeader. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class RowsLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private val src = "ui/Components.kt"

    @Test
    fun listRows() = Lookbook(compose).apply {
        // A settings group: a header over a card of rows, as the Settings list draws it.
        shot("card", "Card", src, padding = PaddingValues(bottom = 16.dp)) { SettingsGroup() }
        for (frame in listOf(Frame.LANDSCAPE, Frame.TABLET)) {
            shot("card", "Card", src, frame = frame, padding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 16.dp)) { SettingsGroup() }
        }
        shot("list-row", "ListRow", src) {
            Card {
                ListRow("Language", value = "English", onClick = {})
                ListRow("ROM folder", subtitle = "Android/data/com.openemux.mobile/files/roms", divider = true, minHeight = 60.dp, onClick = {})
                ListRow("Controllers", divider = true, onClick = {}, leading = { Icon(Icons.Sliders, Oe.AccentText, 20.dp) })
            }
        }
        shot("list-row", "ListRow", src, state = "selected") {
            Card {
                ListRow("Theme", value = "Dark", onClick = {}, selected = true)
                ListRow("Language", value = "English", divider = true, onClick = {})
            }
        }
        shot("list-row", "ListRow", src, state = "disabled") {
            Card {
                ListRow("Send a skin", subtitle = "Computers take games and saves only", minHeight = 60.dp, onClick = {}, enabled = false)
                ListRow("Send games", value = "3", divider = true, onClick = {})
            }
        }
        shot("list-row", "ListRow", src, state = "pad", pad = true, focus = "Language") {
            Card {
                ListRow("Theme", value = "Dark", onClick = {})
                ListRow("Language", value = "English", divider = true, onClick = {})
            }
        }
        for (frame in listOf(Frame.LANDSCAPE, Frame.TABLET)) {
            shot("list-row", "ListRow", src, state = "selected", frame = frame, padding = PaddingValues(24.dp)) {
                Card {
                    ListRow("Theme", value = "Dark", onClick = {}, selected = true)
                    ListRow("Language", value = "English", divider = true, onClick = {})
                    ListRow("Controllers", divider = true, onClick = {})
                }
            }
        }
    }.run()

    @Test
    fun switchesAndTiles() = Lookbook(compose).apply {
        shot("switch-row", "SwitchRow", src) {
            Card {
                SwitchRow("Check for updates", "Once a day, from GitHub", checked = true, onChange = {})
                SwitchRow("Background picture", null, checked = false, onChange = {}, divider = true)
            }
        }
        shot("switch-row", "SwitchRow", src, state = "disabled") {
            Card { SwitchRow("Hardcore mode", "Sign in to RetroAchievements first", checked = false, onChange = {}, enabled = false) }
        }
        shot("switch-row", "SwitchRow", src, state = "pad", pad = true, focus = "Check for updates") {
            Card {
                SwitchRow("Check for updates", "Once a day, from GitHub", checked = true, onChange = {})
                SwitchRow("Background picture", null, checked = false, onChange = {}, divider = true)
            }
        }

        shot("setting-tile", "SettingTile", src) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingTile("Core", "Snes9x", {}, Modifier.weight(1f))
                SettingTile("Shader", "CRT", {}, Modifier.weight(1f))
                SettingTile("Played", "3 h 20 min", null, Modifier.weight(1f))
            }
        }
        shot("setting-tile", "SettingTile", src, state = "pad", pad = true, focus = "Core") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingTile("Core", "Snes9x", {}, Modifier.weight(1f))
                SettingTile("Shader", "CRT", {}, Modifier.weight(1f))
            }
        }

        shot("radio-card", "RadioCard", src) { Radios() }
        shot("radio-card", "RadioCard", src, state = "pad", pad = true, focus = "Light") { Radios() }

        // A console's "Default core" list (issue 1406): each core named with its version, the narrowest phone.
        shot("core-picker", "RadioCard", "ui/SettingsScreens.kt", width = 320.dp) { CorePicker() }

        shot("section-header", "SectionHeader", "ui/SettingsScreens.kt", padding = PaddingValues(bottom = 16.dp)) {
            Column {
                SectionHeader("Appearance")
                SectionHeader("Consoles", trailing = "12 installed")
            }
        }
    }.run()
}

@androidx.compose.runtime.Composable
private fun SettingsGroup() = Column {
    SectionHeader("Appearance")
    Card {
        ListRow("Theme", value = "Dark", onClick = {})
        ListRow("Language", value = "English", divider = true, onClick = {})
    }
}

@androidx.compose.runtime.Composable
private fun Radios() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    RadioCard(true, "System", "Follows the phone's light or dark mode", {}, badge = "Default")
    RadioCard(false, "Light", "Always light", {})
    RadioCard(false, "Dark", "Always dark", {})
}

/**
 * The Game Boy Advance's cores as its "Default core" list shows them, with versions as `.info` files give them:
 * numeric, none (no `.info` yet), already with a "v", and a long git build cut short.
 */
@androidx.compose.runtime.Composable
private fun CorePicker() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val versions = listOf("0.10.5", "", "v1.6.2.2")
    Console.GBA.cores.forEachIndexed { i, core ->
        RadioCard(
            i == 0, coreLabel(core.name, versions[i]), stringResource(core.description), {},
            badge = if (core.recommended) "Recommended" else null,
        )
    }
    RadioCard(false, coreLabel("mGBA", "0.11-dev-a1b2c3d4e5f6"), "A nightly build: its version is cut short", {})
}
