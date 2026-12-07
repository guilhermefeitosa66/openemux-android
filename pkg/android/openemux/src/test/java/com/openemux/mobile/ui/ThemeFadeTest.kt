package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fade between themes (issue 1146). */
class ThemeFadeTest {
    @Test fun fadesOnlyWithAnimationsOnAndAScreen() {
        assertTrue(ThemeFade.enabled(animatorsEnabled = true, hasScreen = true))
        assertFalse(ThemeFade.enabled(animatorsEnabled = false, hasScreen = true))
        assertFalse(ThemeFade.enabled(animatorsEnabled = true, hasScreen = false))
    }

    @Test fun theFadeIsTheDesktopsLength() {
        assertEquals(280L, ThemeFade.FADE_MS)
    }

    @Test fun beforeWithNoScreenDoesNothing() {
        ThemeFade.before()
    }
}
