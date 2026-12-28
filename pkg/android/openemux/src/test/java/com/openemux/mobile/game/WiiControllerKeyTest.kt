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

    @Test fun theOtherKeysAreTheControlsOfTheOverlayButItsMenuKey() {
        assertEquals(listOf(WiiControllerKey.Key(0.8f, 0.7f, 0.06f, 0.03f)), WiiControllerKey.otherKeys(cfg, "portrait"))
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "landscape"))
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "nowhere"))
        // A key the button cannot read is no key to keep clear of.
        assertEquals(emptyList<WiiControllerKey.Key>(), WiiControllerKey.otherKeys(cfg, "broken"))
        // An image that takes no touch and a button's pressed look are no controls.
        val images = """
            overlay0_name = "p"
            overlay0_desc0 = "nul,0.5,0.5,rect,0.1,0.1"
            overlay0_desc1 = "a,0.2,0.2,rect,0.1,0.1"
            overlay0_desc1_lit_by = "press"
            overlay0_desc2 = "b,0.7,0.7,radial,0.1,0.1"
            overlay0_desc2_lit_by = "fast_forward"
        """.trimIndent()
        assertEquals(listOf(WiiControllerKey.Key(0.7f, 0.7f, 0.1f, 0.1f)), WiiControllerKey.otherKeys(images, "p"))
    }

    @Test fun thePictureIsTheOverlaysGameBox() {
        // GL's box: x 0.1, y 0.6 from the bottom, 0.8 wide and 0.3 tall: from 0.1 to 0.4 from the top.
        val cfg = "overlay0_name = \"p\"\noverlay0_viewport = \"0.1,0.6,0.8,0.3\"\noverlay1_name = \"q\"\noverlay1_viewport = \"0.1,x,0.8,0.3\"\noverlay2_name = \"r\"\noverlay2_viewport = \"0.1,0.6,0.8\""
        val box = WiiControllerKey.picture(cfg, "p")!!
        assertEquals(0.5f, box.x, 1e-5f)
        assertEquals(0.25f, box.y, 1e-5f)
        assertEquals(0.4f, box.halfW, 1e-5f)
        assertEquals(0.15f, box.halfH, 1e-5f)
        assertNull(WiiControllerKey.picture(cfg, "q"))
        assertNull(WiiControllerKey.picture(cfg, "r"))
        assertNull(WiiControllerKey.picture(cfg, "nowhere"))
        assertNull(WiiControllerKey.picture("overlay0_name = \"p\"", "p"))
    }

    @Test fun theMarkNamesTheOverlaysWithTheKeyDrawn() {
        assertEquals(setOf("portrait", "landscape"), WiiControllerKey.drawnOverlays("portrait\n landscape \n\n"))
        assertEquals(emptySet<String>(), WiiControllerKey.drawnOverlays(""))
        assertEquals(emptySet<String>(), WiiControllerKey.drawnOverlays(null))
    }

    private val menu = WiiControllerKey.Key(0.5f, 0.45f, 0.07f, 0.02f)

    private fun place(key: WiiControllerKey.Key?, others: List<WiiControllerKey.Key> = emptyList(), picture: WiiControllerKey.Key? = null,
                      w: Int = 1000, h: Int = 2000, min: Int = 60, drawn: Boolean = false) =
        WiiControllerKey.place(key, others, picture, w, h, min, gap = 10, drawn = drawn)

    @Test fun theButtonSitsUnderTheMenuKeyAtItsSize() {
        // 1000 x 2000: the key is 140 x 80, its top left at (430, 860); the button the same, a quarter of its height under it.
        val p = place(menu, WiiControllerKey.otherKeys(cfg, "portrait"))
        assertEquals(WiiControllerKey.Place(WiiControllerKey.Box(430, 960, 140, 80), WiiControllerKey.Box(0, 0, 140, 80), under = true), p)
        // A key that only meets the button's edge leaves it there.
        val touching = WiiControllerKey.Key(0.5f, 1050f / 2000f, 0.07f, 10f / 2000f)
        assertEquals(p, place(menu, listOf(touching)))
    }

    @Test fun aSmallKeyStillTakesATouchTargetsWorthOfTouches() {
        // A 60 x 30 key: drawn at its size, touched over 60 x 60 around it, inside the window.
        val p = place(WiiControllerKey.Key(0.5f, 0.1f, 0.03f, 0.0075f))
        assertEquals(WiiControllerKey.Box(470, 223 - 15, 60, 60), p.hit)
        assertEquals(WiiControllerKey.Box(0, 15, 60, 30), p.key)
        // At the window's bottom the target stays in it, the key still where it goes.
        val low = place(WiiControllerKey.Key(0.5f, 0.98f, 0.03f, 0.0075f), drawn = true)
        assertEquals(WiiControllerKey.Box(470, 1940, 60, 60), low.hit)
        assertEquals(WiiControllerKey.Box(0, 30, 60, 30), low.key)
    }

    @Test fun aKeyUnderTheMenuKeyPutsTheButtonBesideIt() {
        // A key of the player's skin right under the menu key: the button goes on the menu key's left, then its right.
        val under = listOf(WiiControllerKey.Key(0.5f, 0.5f, 0.05f, 0.02f))
        val left = place(menu, under)
        assertEquals(WiiControllerKey.Box(430 - 140 - 20, 860, 140, 80), left.hit)
        assertEquals(false, left.under)
        val edge = WiiControllerKey.Key(0.1f, 0.45f, 0.07f, 0.02f)
        assertEquals(WiiControllerKey.Box(30 + 140 + 20, 860, 140, 80), place(edge, listOf(WiiControllerKey.Key(0.1f, 0.5f, 0.05f, 0.02f))).hit)
    }

    @Test fun theGamesPictureUnderTheMenuKeyPutsTheButtonBesideIt() {
        val picture = WiiControllerKey.Key(0.5f, 0.6f, 0.5f, 0.1f)
        assertEquals(false, place(menu, picture = picture).under)
        assertEquals(true, place(menu, picture = WiiControllerKey.Key(0.5f, 0.2f, 0.5f, 0.1f)).under)
    }

    @Test fun aKeyTheSkinDrewIsWhereTheButtonGoesWhateverTheConfigSays() {
        // The package's build keeps its key clear of every control: a touch area grown over it does not move the button.
        val p = place(menu, listOf(WiiControllerKey.Key(0.5f, 0.5f, 0.05f, 0.02f)), WiiControllerKey.Key(0.5f, 0.6f, 0.5f, 0.1f), drawn = true)
        assertEquals(WiiControllerKey.Place(WiiControllerKey.Box(430, 960, 140, 80), WiiControllerKey.Box(0, 0, 140, 80), under = true), p)
    }

    @Test fun aMenuKeyAtTheBottomPutsTheButtonBesideIt() {
        // No room under it: beside it.
        val low = place(WiiControllerKey.Key(0.99f, 0.99f, 0.005f, 0.005f), w = 1000, h = 1000, min = 10)
        assertEquals(WiiControllerKey.Box(973, 985, 10, 10), low.hit)
    }

    @Test fun noMenuKeyPutsTheButtonInTheTopRightCorner() {
        assertEquals(WiiControllerKey.Place(WiiControllerKey.Box(1000 - 10 - 60, 10, 60, 60), WiiControllerKey.Box(0, 0, 60, 60), under = false), place(null))
        assertEquals(WiiControllerKey.Box(0, 10, 60, 60), place(null, w = 40).hit)
    }
}
