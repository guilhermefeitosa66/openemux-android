package com.openemux.mobile.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** System mode's light and dark slots (issue 1146, the desktop's core/theme.py). */
class ThemeSlotsTest {
    @Test fun aSlotKeepsItsBuiltInOrAThemeId() {
        assertEquals("light", ThemeSlots.normalize("light", ThemeSlots.LIGHT))
        assertEquals("dark", ThemeSlots.normalize("dark", ThemeSlots.DARK))
        assertEquals("nord-light", ThemeSlots.normalize("nord-light", ThemeSlots.LIGHT))
        assertEquals("my-theme", ThemeSlots.normalize("my-theme", ThemeSlots.DARK))
    }

    @Test fun systemTheOtherBuiltInOrJunkFallBackToTheSlotsOwn() {
        assertEquals("light", ThemeSlots.normalize("system", ThemeSlots.LIGHT))
        assertEquals("light", ThemeSlots.normalize("dark", ThemeSlots.LIGHT))
        assertEquals("dark", ThemeSlots.normalize("light", ThemeSlots.DARK))
        assertEquals("dark", ThemeSlots.normalize(null, ThemeSlots.DARK))
        assertEquals("dark", ThemeSlots.normalize("Not An Id!", ThemeSlots.DARK))
    }

    @Test fun systemModePaintsTheSlotOfThePhonesMode() {
        assertEquals("rose-pine", ThemeSlots.active("system", systemDark = true, light = "nord-light", dark = "rose-pine"))
        assertEquals("nord-light", ThemeSlots.active("system", systemDark = false, light = "nord-light", dark = "rose-pine"))
        assertEquals("dracula", ThemeSlots.active("dracula", systemDark = false, light = "nord-light", dark = "rose-pine"))
        assertEquals("dark", ThemeSlots.expectedBase("system", true))
        assertEquals("light", ThemeSlots.expectedBase("system", false))
        assertNull(ThemeSlots.expectedBase("dracula", true))
    }

    @Test fun aThemeOfTheWrongBaseOrGonePaintsTheBuiltIn() {
        val nord = UserTheme("nord", "Nord", ThemeBase.DARK)
        assertEquals(nord, ThemeSlots.resolve(nord, ThemeBase.DARK) { it.base })
        assertNull(ThemeSlots.resolve(nord, ThemeBase.LIGHT) { it.base })
        assertEquals(nord, ThemeSlots.resolve(nord, null) { it.base })
        assertNull(ThemeSlots.resolve<UserTheme>(null, ThemeBase.DARK) { it.base })
    }
}
