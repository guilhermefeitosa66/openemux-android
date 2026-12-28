package com.openemux.mobile.game

import com.openemux.mobile.game.PauseTile.AUDIO
import com.openemux.mobile.game.PauseTile.CHANGE_SKIN
import com.openemux.mobile.game.PauseTile.CONTROLLER
import com.openemux.mobile.game.PauseTile.EDIT_SKIN
import com.openemux.mobile.game.PauseTile.FAST_FORWARD
import com.openemux.mobile.game.PauseTile.QUIT
import com.openemux.mobile.game.PauseTile.RETROARCH_MENU
import com.openemux.mobile.game.PauseTile.SCREENS
import com.openemux.mobile.game.PauseTile.SCREENSHOT
import com.openemux.mobile.game.PauseTile.SHADER
import com.openemux.mobile.game.PauseTile.SLOW_MOTION
import com.openemux.mobile.game.PauseTile.TOUCH_CONTROLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PauseTilesTest {
    @Test fun theRowsComeAfterTheTilesThatWereAlreadyThere() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, AUDIO, CHANGE_SKIN, EDIT_SKIN, RETROARCH_MENU, QUIT),
            pauseTiles(nds = false, skin = true, tabletop = false),
        )
    }

    @Test fun anNdsGameHasItsScreensTileBeforeAudio() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, SCREENS, AUDIO, CHANGE_SKIN, EDIT_SKIN, RETROARCH_MENU, QUIT),
            pauseTiles(nds = true, skin = true, tabletop = false),
        )
    }

    @Test fun noSkinMeansNoSkinTiles() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, AUDIO, RETROARCH_MENU, QUIT),
            pauseTiles(nds = false, skin = false, tabletop = false),
        )
    }

    @Test fun aHalfOpenFoldNeverOffersTheSkinTiles() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, SCREENS, AUDIO, RETROARCH_MENU, QUIT),
            pauseTiles(nds = true, skin = true, tabletop = true),
        )
    }

    @Test fun aSkinWithAGamepadLayoutAddsTouchControlsBeforeTheRetroArchMenu() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, AUDIO, CHANGE_SKIN, EDIT_SKIN, TOUCH_CONTROLS, RETROARCH_MENU, QUIT),
            pauseTiles(nds = false, skin = true, tabletop = false, touch = true),
        )
        // On a half-open fold too: its row has the key.
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, AUDIO, TOUCH_CONTROLS, RETROARCH_MENU, QUIT),
            pauseTiles(nds = false, skin = true, tabletop = true, touch = true),
        )
    }

    @Test fun aWiiGameHasItsControllerAfterAudioButNotInAGameTogether() {
        assertEquals(
            listOf(FAST_FORWARD, SLOW_MOTION, SCREENSHOT, SHADER, AUDIO, CONTROLLER, CHANGE_SKIN, EDIT_SKIN, RETROARCH_MENU, QUIT),
            pauseTiles(nds = false, skin = true, tabletop = false, wii = true),
        )
        assertEquals(false, CONTROLLER in pauseTiles(nds = false, skin = true, tabletop = false, netplay = true, wii = true))
    }

    @Test fun onlyTheTogglesCanLightUp() {
        assertEquals(listOf(FAST_FORWARD, SLOW_MOTION, AUDIO, TOUCH_CONTROLS), PauseTile.entries.filter { it.toggle })
    }

    @Test fun saveStatesHasNoTileSinceSeeAllOpensTheList() {
        // Issue 867: "See all" under the slot slider opens the same list.
        assertEquals(emptyList<String>(), PauseTile.entries.map { it.name }.filter { "STATE" in it })
    }

    @Test fun nineTilesWrapFourFourOneUprightAndFiveFourElsewhere() {
        val tiles = pauseTiles(nds = false, skin = true, tabletop = false)
        assertEquals(listOf(4, 4, 1), tiles.chunked(tileColumns(PauseLayout.PHONE)).map { it.size })
        assertEquals(listOf(5, 4), tiles.chunked(tileColumns(PauseLayout.LANDSCAPE)).map { it.size })
    }

    @Test fun quitClosesTheGridInEveryFormAndNeverLightsUp() {
        // Issue 875: Quit left the sheet's foot for the grid's last place, whatever else the grid holds.
        for (nds in listOf(false, true)) for (skin in listOf(false, true)) for (tabletop in listOf(false, true)) for (touch in listOf(false, true)) {
            val tiles = pauseTiles(nds, skin, tabletop, touch)
            assertEquals(QUIT, tiles.last())
            assertEquals(1, tiles.count { it == QUIT })
        }
        assertEquals(false, QUIT.toggle)
    }

    @Test fun aConsoleWithGraphicsSettingsHasItsTileAfterShaderOutOfAGameTogether() {
        val tiles = pauseTiles(nds = false, skin = false, tabletop = false, graphics = true)
        assertEquals(tiles.indexOf(PauseTile.SHADER) + 1, tiles.indexOf(PauseTile.GRAPHICS))
        assertFalse(PauseTile.GRAPHICS.toggle)
        assertFalse(PauseTile.GRAPHICS in pauseTiles(nds = false, skin = false, tabletop = false, netplay = true, graphics = true))
        assertFalse(PauseTile.GRAPHICS in pauseTiles(nds = false, skin = false, tabletop = false))
    }
}
