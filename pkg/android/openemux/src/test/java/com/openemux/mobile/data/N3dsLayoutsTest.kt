package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The 3DS's screen layouts on Azahar (issue 1391), and what the DS's and the 3DS's share. */
class N3dsLayoutsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun layout(orientation: String, id: String) = N3dsLayouts.of(orientation).first { it.id == id }

    @Test fun eachTwoScreenConsoleHasItsLayoutsAndNoOtherHasAny() {
        assertSame(NdsLayouts, ScreenLayouts.of(Console.NDS))
        assertSame(N3dsLayouts, ScreenLayouts.of(Console.N3DS))
        assertNull(ScreenLayouts.of(Console.GBA))
        assertNull(ScreenLayouts.of(null))
        assertEquals(setOf(Console.NDS, Console.N3DS), Console.entries.filter { it.twoScreens }.toSet())
    }

    @Test fun onlyTheCoreThatSwitchesTheScreensGetsTheLayouts() {
        assertSame(N3dsLayouts, ScreenLayouts.switched(Console.N3DS, "/data/cores/azahar_libretro.so"))
        assertSame(NdsLayouts, ScreenLayouts.switched(Console.NDS, "desmume_libretro_android.so"))
        assertNull(ScreenLayouts.switched(Console.NDS, "melonds_libretro_android.so"))
        assertNull(ScreenLayouts.switched(Console.N3DS, "desmume_libretro_android.so"))
        assertNull(ScreenLayouts.switched(Console.N3DS, null))
        assertNull(ScreenLayouts.switched(Console.GBA, "azahar"))
    }

    @Test fun everyOrientationListsTheFourLayoutsAndNoTabletopOne() {
        for (orientation in listOf("portrait", "landscape")) {
            assertEquals(listOf("top", "bottom", "stacked", "side"), N3dsLayouts.of(orientation).map { it.id })
            assertTrue(N3dsLayouts.of(orientation).all { it.console == Console.N3DS })
        }
        assertEquals(emptyList<ScreenLayout>(), N3dsLayouts.of("portrait-tabletop"))
        assertFalse(N3dsLayouts.tabletop)
        assertTrue(NdsLayouts.tabletop)
    }

    @Test fun eachLayoutIsAzaharsOwnPictureAndOptions() {
        val top = layout("portrait", "top")
        val bottom = layout("portrait", "bottom")
        val stacked = layout("portrait", "stacked")
        val side = layout("landscape", "side")
        assertEquals(400f / 240f, top.aspect, 0f)
        assertEquals(320f / 240f, bottom.aspect, 0f)
        assertEquals(400f / 480f, stacked.aspect, 0f)
        assertEquals(720f / 240f, side.aspect, 0f)
        assertEquals(listOf("SET_CORE_OPTION citra_layout_option single_screen", "SET_CORE_OPTION citra_swap_screen Top"), top.commands)
        assertEquals(listOf("SET_CORE_OPTION citra_layout_option single_screen", "SET_CORE_OPTION citra_swap_screen Bottom"), bottom.commands)
        assertEquals("citra_layout_option = \"default\"\ncitra_swap_screen = \"Top\"\n", stacked.optionLines)
        assertEquals(listOf("SET_CORE_OPTION citra_layout_option side_by_side", "SET_CORE_OPTION citra_swap_screen Top"), side.commands)
        // The game's picture one over the other, as a package without pages and the console's grid show it.
        assertEquals(Console.N3DS.gameAspect, N3dsLayouts.stacked.aspect, 1e-6f)
        assertSame(stacked, N3dsLayouts.stacked)
    }

    @Test fun theDsKeepsDeSmuMEsOptions() {
        assertEquals(listOf("SET_CORE_OPTION desmume_screens_layout top/bottom"), NdsLayouts.stacked.commands)
        assertEquals("desmume_screens_layout = \"left/right\"\n", NdsLayouts.find("landscape", "side")!!.optionLines)
        assertTrue(NdsLayouts.of("portrait").all { it.console == Console.NDS })
    }

    @Test fun nothingSavedOpensBothOrientationsWithTheScreensOneOverTheOther() {
        val dir = tmp.newFolder()
        assertEquals("stacked" to "stacked", N3dsLayouts.load(dir).let { (p, l) -> p.id to l.id })
        assertEquals("", N3dsLayouts.savedText(dir))
    }

    @Test fun theChoiceIsRememberedInAFileOfItsOwnApartFromTheDs() {
        val dir = tmp.newFolder()
        NdsLayouts.save(dir, "portrait", NdsLayouts.find("portrait", "top")!!)
        N3dsLayouts.save(dir, "landscape", layout("landscape", "side"))
        assertEquals("portrait=stacked\nlandscape=side\n", File(dir, "n3ds-layout").readText())
        assertEquals("stacked" to "side", N3dsLayouts.load(dir).let { (p, l) -> p.id to l.id })
        assertEquals("top" to "stacked", NdsLayouts.load(dir).let { (p, l) -> p.id to l.id })
        assertEquals("portrait=stacked\nlandscape=side\n", N3dsLayouts.savedText(dir))
    }

    @Test fun theQuickCycleLeavesSideBySideToWhereItHasRoom() {
        assertEquals(listOf("top", "bottom", "stacked"), N3dsLayouts.cycle("portrait", gamepad = true, tablet = true).map { it.id })
        assertEquals(listOf("top", "bottom", "stacked"), N3dsLayouts.cycle("landscape", gamepad = false, tablet = false).map { it.id })
        assertEquals(listOf("top", "bottom", "stacked", "side"), N3dsLayouts.cycle("landscape", gamepad = true, tablet = false).map { it.id })
        assertEquals("side", N3dsLayouts.next("landscape", "stacked", tablet = true).id)
        assertEquals("top", N3dsLayouts.next("portrait", "stacked").id)
    }

    @Test fun theTabletopOverlayStaysOnTheWindowsOrientationWithoutATabletopPage() {
        assertEquals("portrait", N3dsLayouts.orientation(tabletopShown = true, landscape = false))
        assertEquals("landscape", N3dsLayouts.orientation(tabletopShown = true, landscape = true))
        assertEquals("portrait-tabletop", NdsLayouts.orientation(tabletopShown = true, landscape = false))
    }
}
