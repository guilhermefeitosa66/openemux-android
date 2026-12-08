package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which theme is on screen, for the wallpaper rows (issue 1261): what was painted, else the built-in in its place. */
class ActiveThemeShownTest {
    @Test fun aPaintedThemeIsTheOneShown() {
        assertEquals("dracula", ActiveTheme.shownOf("dracula", "dracula", null, systemDark = false))
        assertEquals("midnight", ActiveTheme.shownOf("midnight", "midnight", "dark", systemDark = true))
    }

    @Test fun theBuiltInsShowThemselves() {
        assertEquals("light", ActiveTheme.shownOf("light", null, null, systemDark = true))
        assertEquals("dark", ActiveTheme.shownOf("dark", null, "dark", systemDark = false))
    }

    @Test fun aThemeNotPaintedShowsTheBuiltInInItsPlace() {
        // A System slot holding a theme of the other base paints the slot's own built-in.
        assertEquals("light", ActiveTheme.shownOf("dracula", null, "light", systemDark = true))
        // A theme that is gone paints as System: the phone's mode.
        assertEquals("dark", ActiveTheme.shownOf("gone", null, null, systemDark = true))
        assertEquals("light", ActiveTheme.shownOf("gone", null, null, systemDark = false))
    }
}
