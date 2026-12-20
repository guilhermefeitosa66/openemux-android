package com.openemux.mobile.launch

import android.graphics.Bitmap
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickTravelTest {

    @Test fun theKnobLeavesTheWell() {
        assertEquals(240f, StickTravel.travel(well = 200f, density = 2f), 1e-3f)
        // Its near edge, half a radius behind its centre, is past half the well: the knob is seen outside it.
        assertTrue(StickTravel.OF_WELL + 0.5f > 1f)
    }

    @Test fun aSmallStickTravelsALeastDistanceInDp() {
        assertEquals(StickTravel.LEAST_DP * 3f, StickTravel.travel(well = 100f, density = 3f), 1e-3f)
    }

    @Test fun aTinyStickKeepsItsKnobBesideIt() {
        assertEquals(40f, StickTravel.travel(well = 20f, density = 3f), 1e-3f)
    }

    /** The stub android.jar's Bitmap: no pixels, only an instance. */
    private val knob: Bitmap = Bitmap::class.java.declaredConstructors.first().run {
        isAccessible = true
        newInstance(*arrayOfNulls<Any>(parameterCount)) as Bitmap
    }

    private fun stick(name: String, knob: Bitmap? = this.knob) = OverlayDesc(name, RectF(), radial = true, knob = knob)

    @Test fun knobsAreDrawnOverTheOtherControlsAndArrowsOverThem() {
        val page = listOf(OverlayDesc("nul", RectF()), stick("analog_left"), OverlayDesc("a", RectF()), stick("analog_right"), OverlayDesc("b", RectF()))
        val staged = OverlayWriter.staged(page) { OverlayDesc("nul", it.rect, arrowOf = it.name) }
        assertEquals(listOf("nul", "a", "b", "analog_left", "analog_right", "nul", "nul"), staged.map { it.name })
        assertEquals(listOf("analog_left", "analog_right"), staged.mapNotNull { it.arrowOf })
    }

    @Test fun aStickWithNoKnobStaysInItsPlaceWithNoArrow() {
        val page = listOf(stick("analog_left", knob = null), OverlayDesc("dpad_area", RectF(), dpad = listOf("up", "down", "left", "right"), knob = knob))
        assertEquals(page, OverlayWriter.staged(page) { error("no arrow") })
    }
}
