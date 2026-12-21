package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PlayStation 2's DVD case (issue 1414): the one frame that holds the cover rather than a label. */
class GameCaseTest {
    @Test fun onlyThePs2sFrameIsAGameCase() {
        assertEquals(listOf(Console.PS2), Console.entries.filter { it.frame?.cover == true })
        assertEquals("cart_ps2", Console.PS2.frame!!.name)
    }

    @Test fun aGameCaseShowsTheCoverNotALabel() {
        assertTrue(Console.GB.usesLabels)
        assertTrue(Console.N3DS.usesLabels)
        // No frame: the box art, as before.
        assertFalse(Console.PS.usesLabels)
        // A frame, but a case's: the box art in its window.
        assertFalse(Console.PS2.usesLabels)
        assertEquals(Console.entries.filter { it.frame != null } - Console.PS2, Console.entries.filter { it.usesLabels })
    }

    @Test fun theCasesWindowHasTheCoversShape() {
        // Its window is filled by the box art crop-to-fill: the same 0.71 the cover grid draws PS2 covers in.
        val frame = Console.PS2.frame!!
        val window = frame.aspect * frame.label.width / frame.label.height
        assertEquals(Console.PS2.coverAspect, window, 0.005f)
        // The DVD case: 135 x 190 mm.
        assertEquals(135f / 190f, frame.aspect, 0.005f)
    }
}
