package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The game cases: the PlayStation 2's DVD case (issue 1414) and the Wii's keep case (issue 1511) hold the cover. */
class GameCaseTest {
    @Test fun onlyThePs2sAndTheWiisFramesAreGameCases() {
        assertEquals(listOf(Console.WII, Console.PS2), Console.entries.filter { it.frame?.cover == true })
        assertEquals("cart_ps2", Console.PS2.frame!!.name)
        assertEquals("cart_wii", Console.WII.frame!!.name)
    }

    @Test fun aGameCaseShowsTheCoverNotALabel() {
        assertTrue(Console.GB.usesLabels)
        assertTrue(Console.N3DS.usesLabels)
        // No frame: the box art, as before.
        assertFalse(Console.PS.usesLabels)
        // A frame, but a case's: the box art in its window.
        assertFalse(Console.PS2.usesLabels)
        assertFalse(Console.WII.usesLabels)
        assertEquals(Console.entries.filter { it.frame != null } - Console.PS2 - Console.WII, Console.entries.filter { it.usesLabels })
    }

    @Test fun theCasesWindowHasTheCoversShape() {
        // Its window is filled by the box art crop-to-fill: the same 0.71 the cover grid draws PS2 and Wii covers in.
        for (console in listOf(Console.PS2, Console.WII)) {
            val frame = console.frame!!
            val window = frame.aspect * frame.label.width / frame.label.height
            assertEquals(console.id, console.coverAspect, window, 0.005f)
            // The DVD case: 135 x 190 mm.
            assertEquals(console.id, 135f / 190f, frame.aspect, 0.005f)
        }
    }
}
