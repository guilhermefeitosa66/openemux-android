package com.openemux.mobile.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Controller button under the skin's menu key (issue 1519, moved by the maintainer's QA). */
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

    @Test fun theOtherKeysAreEveryKeyOfTheOverlayButItsMenuKey() {
        assertEquals(listOf(WiiControllerKey.Key(0.8f, 0.7f, 0.06f, 0.03f)), WiiControllerKey.otherKeys(cfg, "portrait"))
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "landscape"))
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "nowhere"))
        // A key the button cannot read is no key to keep clear of.
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "broken"))
    }

    @Test fun theButtonSitsUnderTheMenuKeyAtItsSize() {
        // 1000 x 2000: the key is 140 x 80, its top left at (430, 860); the button the same, a quarter of its height under it.
        val key = WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f)
        val place = WiiControllerKey.place(key, WiiControllerKey.otherKeys(cfg, "portrait"), 1000, 2000, min = 60, gap = 10)
        assertEquals(WiiControllerKey.Place(left = 430, top = 860 + 80 + 20, width = 140, height = 80), place)
        // A key that only meets the button's edge leaves it there.
        val touching = WiiControllerKey.Key(0.5f, 0.5f + 0.02f, 0.07f, 0.0f)
        assertEquals(place, WiiControllerKey.place(key, listOf(WiiControllerKey.Key(0.5f, (1040f + 10f) / 2000f, 0.07f, 10f / 2000f), touching), 1000, 2000, 60, 10))
    }

    @Test fun aKeyUnderTheMenuKeyPutsTheButtonBesideIt() {
        // A key of the player's skin right under the menu key: the button goes on the menu key's left, then its right.
        val key = WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f)
        val under = listOf(WiiControllerKey.Key(0.5f, 0.5f, 0.05f, 0.02f))
        assertEquals(WiiControllerKey.Place(left = 430 - 140 - 20, top = 860, width = 140, height = 80), WiiControllerKey.place(key, under, 1000, 2000, 60, 10))
        val edge = WiiControllerKey.Key(0.1f, 0.45f, 0.07f, 0.02f)
        val underEdge = listOf(WiiControllerKey.Key(0.1f, 0.5f, 0.05f, 0.02f))
        assertEquals(WiiControllerKey.Place(left = 30 + 140 + 20, top = 860, width = 140, height = 80), WiiControllerKey.place(edge, underEdge, 1000, 2000, 60, 10))
    }

    @Test fun aMenuKeyAtTheBottomPutsTheButtonBesideIt() {
        // No room under it: beside it.
        val low = WiiControllerKey.place(WiiControllerKey.Key(0.99f, 0.99f, 0.005f, 0.005f), emptyList(), 1000, 1000, min = 100, gap = 10)
        assertEquals(WiiControllerKey.Place(left = 973, top = 985, width = 10, height = 10), low)
    }

    @Test fun noMenuKeyPutsTheButtonInTheTopRightCorner() {
        assertEquals(WiiControllerKey.Place(left = 1000 - 10 - 60, top = 10, width = 60, height = 60), WiiControllerKey.place(null, emptyList(), 1000, 2000, min = 60, gap = 10))
        assertEquals(WiiControllerKey.Place(left = 0, top = 10, width = 60, height = 60), WiiControllerKey.place(null, emptyList(), 40, 2000, min = 60, gap = 10))
    }
}
