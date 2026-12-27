package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.data.Console
import com.openemux.mobile.ui.Cartridge
import com.openemux.mobile.ui.CompactShelfCard
import com.openemux.mobile.ui.CoverArt
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.SelectionBar
import com.openemux.mobile.ui.ShelfCard
import com.openemux.mobile.ui.StateTile
import com.openemux.mobile.ui.pinnedLook
import com.openemux.mobile.ui.shelfCardSpec
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The lookbook's library pieces (issue 1246): shelf cards, the selection bar, cartridges, box art without a picture and state tiles. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class LibraryLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private val lib = "ui/LibraryScreens.kt"

    @Test
    fun shelfCards() = Lookbook(compose).apply {
        shot("shelf-card", "ShelfCard", lib) {
            Column {
                ConsoleCard(Console.SFC, "12 games")
                ConsoleCard(Console.GBA, "7 games")
                PinnedCard(all = true, "38 games")
            }
        }
        shot("shelf-card", "ShelfCard", lib, state = "pad", pad = true, focus = Console.SFC.displayName) {
            Column {
                ConsoleCard(Console.SFC, "12 games")
                ConsoleCard(Console.GBA, "7 games")
            }
        }
        shot("shelf-card", "ShelfCard", lib, frame = Frame.TABLET, padding = PaddingValues(32.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) { ConsoleCard(Console.SFC, "12 games", tablet = true) }
                Column(Modifier.weight(1f)) { ConsoleCard(Console.MD, "9 games", tablet = true) }
                Column(Modifier.weight(1f)) { PinnedCard(all = false, "4 games", tablet = true) }
            }
        }
        shot("compact-shelf-card", "CompactShelfCard", lib) { CompactPair() }
        shot("compact-shelf-card", "CompactShelfCard", lib, state = "pad", pad = true, focus = "All games") { CompactPair() }
    }.run()

    @Test
    fun selectionBar() = Lookbook(compose).apply {
        val none = PaddingValues(0.dp)
        shot("selection-bar", "SelectionBar", lib, padding = none) { SelectionBar(3, false, {}, {}, {}, {}, onColor = {}) }
        shot("selection-bar", "SelectionBar", lib, state = "all", padding = none) { SelectionBar(38, true, {}, {}, {}, {}, onColor = {}) }
        shot("selection-bar", "SelectionBar", lib, frame = Frame.LANDSCAPE, padding = none) { SelectionBar(3, false, {}, {}, {}, {}, onColor = {}) }
        shot("selection-bar", "SelectionBar", lib, frame = Frame.TABLET, padding = none) { SelectionBar(3, false, {}, {}, {}, {}, onColor = {}) }
    }.run()

    @Test
    fun artAndStates() = Lookbook(compose).apply {
        shot("cover-art", "CoverArt", "ui/Components.kt") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverArt(null, "Moss Kingdom", Modifier.width(100.dp), aspect = 0.7f)
                CoverArt(null, "Star Courier", Modifier.width(100.dp), aspect = 0.7f)
                CoverArt(null, "Tide Racer DX", Modifier.width(100.dp), aspect = 1f)
            }
        }
        // The shells: a named colour, then "Clear", see-through on the page and on a picture (issue 1281); the Pokémon Mini's cartridge; the PS2's and the Wii's game cases.
        shot("cartridge", "Cartridge", "ui/Components.kt") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.GB, null, "Moss Kingdom", "white", Modifier.width(96.dp))
                    Cartridge(Console.GB, null, "Moss Kingdom", "clear", Modifier.width(96.dp))
                    Cartridge(Console.N64, null, "Star Run", "clear", Modifier.width(150.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.GBA, null, "Tide Racer DX", "red", Modifier.width(150.dp))
                    Cartridge(Console.SFC, null, "Tide Racer DX", "clear", Modifier.width(150.dp))
                }
                // The Pokémon Mini's cartridge (issue 1512): neutral, a colour and Clear.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.POKEMINI, null, "Tide Racer DX", "default", Modifier.width(96.dp))
                    Cartridge(Console.POKEMINI, null, "Tide Racer DX", "blue", Modifier.width(96.dp))
                    Cartridge(Console.POKEMINI, null, "Tide Racer DX", "clear", Modifier.width(96.dp))
                }
                // The PS2's DVD case (issue 1414): the cover behind its sleeve, here the title on a blank one.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.PS2, null, "Star Courier", "default", Modifier.width(96.dp))
                    Cartridge(Console.PS2, null, "Star Courier", "blue", Modifier.width(96.dp))
                    Cartridge(Console.PS2, null, "Star Courier", "clear", Modifier.width(96.dp))
                }
                // The Wii's keep case (issue 1511): white, the cover behind its sleeve.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.WII, null, "Star Courier", "default", Modifier.width(96.dp))
                    Cartridge(Console.WII, null, "Star Courier", "red", Modifier.width(96.dp))
                    Cartridge(Console.WII, null, "Star Courier", "clear", Modifier.width(96.dp))
                }
            }
        }
        shot("cartridge", "Cartridge", "ui/Components.kt", state = "clear-wallpaper") {
            Box(Modifier.background(Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFFDB2777), Color(0xFFF59E0B)))).padding(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Cartridge(Console.GB, null, "Moss Kingdom", "clear", Modifier.width(96.dp))
                    Cartridge(Console.GBA, null, "Tide Racer DX", "clear", Modifier.width(150.dp))
                }
            }
        }
        // A fixed age, so the "ago" line reads the same on every run.
        val ago = System.currentTimeMillis() - 3 * 3600_000L
        shot("state-tile", "StateTile", "ui/StateTile.kt") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StateTile(-1, null, ago, Modifier.width(150.dp), onClick = {}, onOptions = {})
                StateTile(1, null, ago, Modifier.width(150.dp), onClick = {}, onOptions = {})
            }
        }
        shot("state-tile", "StateTile", "ui/StateTile.kt", state = "pad", pad = true, focus = "AUTO") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StateTile(-1, null, ago, Modifier.width(150.dp), onClick = {}, onOptions = {})
                StateTile(1, null, ago, Modifier.width(150.dp), onClick = {}, onOptions = {})
            }
        }
    }.run()
}

/** A console's card as the shelf builds it: the console's own colours, or a pastel of them in light. */
@Composable
private fun ConsoleCard(console: Console, count: String, tablet: Boolean = false) {
    val (back, ink) = console.shelf(Oe.dark)
    ShelfCard(
        console, false, console.short, console.displayName, count, SolidColor(back), ink, shelfCardSpec(tablet),
        if (tablet) 148.dp else 104.dp, 6.dp, if (tablet) 24.dp else 22.dp, Modifier, {},
    )
}

/** All (blue) or Favorites (violet), with the gradients `pinnedLook` gives them (issue 655). */
@Composable
private fun PinnedCard(all: Boolean, count: String, tablet: Boolean = false) {
    val (back, ink) = pinned(all)
    ShelfCard(
        null, all, if (all) "ALL" else "FAV", if (all) "All games" else "Favorites", count, back, ink, shelfCardSpec(tablet),
        if (tablet) 148.dp else 104.dp, 6.dp, if (tablet) 24.dp else 22.dp, Modifier, {},
    )
}

@Composable
private fun CompactPair() {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(true, false).forEach { all ->
            val (back, ink) = pinned(all)
            CompactShelfCard(
                if (all) Icons.Grid else Icons.Star, if (all) ink else Oe.Star,
                if (all) "ALL" else "FAV", if (all) "All games" else "Favorites", if (all) "38 games" else "4 games", back, ink,
                104.dp, Modifier.weight(1f).fillMaxHeight(), Modifier, {},
            )
        }
    }
}

/** The pinned shelves' colours, as `pinnedLook` in LibraryScreens.kt draws them. */
@Composable
private fun pinned(all: Boolean): Pair<Brush, Color> = pinnedLook(if (all) "ALL" else "FAV", Oe.dark)
