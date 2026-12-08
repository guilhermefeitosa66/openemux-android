package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.ConsoleBadge
import com.openemux.mobile.ui.FlagChips
import com.openemux.mobile.ui.LibraryFlag
import com.openemux.mobile.ui.OeTextField
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.SearchField
import com.openemux.mobile.ui.Tag
import com.openemux.mobile.ui.ViewMode
import com.openemux.mobile.ui.ViewToggle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lookbook's inputs and chips (issue 1246): OeTextField, the library's SearchField, Tag, ConsoleBadge, FlagChips, ViewToggle. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class FieldsLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun fields() = Lookbook(compose).apply {
        val src = "ui/Components.kt"
        shot("text-field", "OeTextField", src) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OeTextField("Address", "", {}, Modifier.fillMaxWidth())
                OeTextField("Device name", "Living room tablet", {}, Modifier.fillMaxWidth(), onClear = {}, clearLabel = "Clear")
            }
        }
        shot("text-field", "OeTextField", src, state = "focused", focus = "192.168.0.12") {
            OeTextField("Address", "192.168.0.12", {}, Modifier.fillMaxWidth(), onClear = {}, clearLabel = "Clear")
        }
        shot("text-field", "OeTextField", src, state = "error") {
            OeTextField("Code", "48-213", {}, Modifier.fillMaxWidth(), isError = true)
        }
        shot("text-field", "OeTextField", src, state = "password") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OeTextField("Password", "not-a-real-password", {}, Modifier.fillMaxWidth(), password = true, onReveal = {}, revealLabel = "Show")
                OeTextField("Password", "not-a-real-password", {}, Modifier.fillMaxWidth(), password = true, revealed = true, onReveal = {}, revealLabel = "Hide")
            }
        }
        shot("text-field", "OeTextField", src, state = "read-only") {
            OeTextField("ROM folder", "Android/data/com.openemux.mobile/files/roms", {}, Modifier.fillMaxWidth(), readOnly = true)
        }

        val lib = "ui/LibraryScreens.kt"
        shot("search-field", "SearchField", lib, padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 6.dp)) {
            SearchField("", autoFocus = false) {}
        }
        shot("search-field", "SearchField", lib, state = "filled", padding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 6.dp)) {
            SearchField("moss", autoFocus = false) {}
        }
    }.run()

    @Test
    fun chips() = Lookbook(compose).apply {
        shot("tag", "Tag", "ui/Components.kt") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag("DEFAULT", Oe.Surface2, Oe.Muted)
                Tag("NEW", Oe.AccentSoft, Oe.AccentOnSoft)
                Tag("READY", Oe.OkBg, Oe.OkText)
                Tag("MISSING", Oe.WarnBg, Oe.WarnText)
                Tag("FAILED", Oe.DangerBg, Oe.Danger)
            }
        }
        shot("console-badge", "ConsoleBadge", "ui/AppNav.kt") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConsoleBadge("SFC")
                ConsoleBadge("GBA")
                ConsoleBadge("MD")
            }
        }

        val lib = "ui/LibraryScreens.kt"
        val counts = mapOf(LibraryFlag.Favorite to 4, LibraryFlag.Saved to 7, LibraryFlag.MissingArt to 2, LibraryFlag.Unplayed to 11, LibraryFlag.Playing to 1)
        shot("flag-chips", "FlagChips", lib, padding = PaddingValues(vertical = 8.dp, horizontal = 16.dp)) {
            FlagChips(emptySet(), counts, Modifier.fillMaxWidth(), {}, {})
        }
        shot("flag-chips", "FlagChips", lib, state = "on", padding = PaddingValues(vertical = 8.dp, horizontal = 16.dp)) {
            FlagChips(setOf(LibraryFlag.Favorite, LibraryFlag.Saved), counts, Modifier.fillMaxWidth(), {}, {})
        }
        shot("flag-chips", "FlagChips", lib, state = "on", frame = Frame.TABLET, padding = PaddingValues(vertical = 8.dp, horizontal = 12.dp)) {
            FlagChips(setOf(LibraryFlag.Favorite, LibraryFlag.Saved), counts, Modifier.fillMaxWidth(), {}, {})
        }
        shot("flag-chips", "FlagChips", lib, state = "pad", pad = true, focus = FIRST, padding = PaddingValues(vertical = 8.dp, horizontal = 16.dp)) {
            FlagChips(setOf(LibraryFlag.Saved), counts, Modifier.fillMaxWidth(), {}, {})
        }

        for (mode in ViewMode.entries) {
            val state = when (mode) { ViewMode.Carts -> "default"; ViewMode.Covers -> "covers"; ViewMode.Table -> "list" }
            shot("view-toggle", "ViewToggle", lib, state = state) { ViewToggle(mode) {} }
        }
        shot("view-toggle", "ViewToggle", lib, state = "pad", pad = true, focus = FIRST) { ViewToggle(ViewMode.Covers) {} }
    }.run()
}
