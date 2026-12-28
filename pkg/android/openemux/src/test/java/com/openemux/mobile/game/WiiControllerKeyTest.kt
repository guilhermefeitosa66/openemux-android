package com.openemux.mobile.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Controller button beside the skin's menu key (issue 1519). */
class WiiControllerKeyTest {
    private val cfg = """
        overlay0_name = "portrait"
        overlay0_desc0 = "a,0.80000,0.70000,radial,0.06000,0.03000"
        overlay0_desc1 = "menu_toggle,0.50000,0.45000,rect,0.07000,0.02000"
        overlay1_name = "landscape"
        overlay1_desc0 = "menu_toggle,0.06000,0.15000,rect,0.03000,0.04000"
        overlay2_name = "portrait-gamepad"
        overlay2_desc0 = "a,0.5,0.5,rect,0.1,0.1"
        overlay3_name = "broken"
        overlay3_desc0 = "menu_toggle,x,0.5,rect,0.1,0.1"
    """.trimIndent()

    @Test fun theMenuKeyIsReadFromTheOverlayShown() {
        assertEquals(WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f), WiiControllerKey.menuKey(cfg, "portrait"))
        assertEquals(WiiControllerKey.Key(0.06f, 0.15f, 0.03f, 0.04f), WiiControllerKey.menuKey(cfg, "landscape"))
        // No overlay named: the skin's first.
        assertEquals(WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f), WiiControllerKey.menuKey(cfg, null))
        // An overlay with no menu key, one the skin has not, one the button cannot read.
        assertNull(WiiControllerKey.menuKey(cfg, "portrait-gamepad"))
        assertNull(WiiControllerKey.menuKey(cfg, "nowhere"))
        assertNull(WiiControllerKey.menuKey(cfg, "broken"))
        assertNull(WiiControllerKey.menuKey("overlay0_name = \"p\"\noverlay0_desc0 = \"menu_toggle,0.5,0.5,rect\"", "p"))
        assertNull(WiiControllerKey.menuKey("", null))
    }

    @Test fun theButtonSitsLeftOfTheMenuKeyAtItsHeight() {
        // 1000 x 2000: the key is 140 x 80 at (500, 900); the button is 80 square (its height), left of it by the gap.
        val place = WiiControllerKey.place(WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f), 1000, 2000, min = 60, gap = 10)
        assertEquals(WiiControllerKey.Place(left = 500 - 70 - 10 - 80, top = 900 - 40, size = 80), place)
    }

    @Test fun aMenuKeyAtTheLeftEdgeGetsTheButtonOnItsRightAndATinyKeyATouchTarget() {
        // 2000 x 1000 landscape: the key is 120 x 80 at (120, 150); no room on its left.
        val place = WiiControllerKey.place(WiiControllerKey.Key(0.06f, 0.15f, 0.03f, 0.04f), 2000, 1000, min = 100, gap = 10)
        assertEquals(WiiControllerKey.Place(left = 120 + 60 + 10, top = 150 - 50, size = 100), place)
        // Kept inside the window.
        val low = WiiControllerKey.place(WiiControllerKey.Key(0.99f, 0.99f, 0.005f, 0.005f), 1000, 1000, min = 100, gap = 10)
        assertEquals(WiiControllerKey.Place(left = 875, top = 900, size = 100), low)
    }

    @Test fun noMenuKeyPutsTheButtonInTheTopRightCorner() {
        assertEquals(WiiControllerKey.Place(left = 1000 - 10 - 60, top = 10, size = 60), WiiControllerKey.place(null, 1000, 2000, min = 60, gap = 10))
        assertEquals(WiiControllerKey.Place(left = 0, top = 10, size = 60), WiiControllerKey.place(null, 40, 2000, min = 60, gap = 10))
    }
}
