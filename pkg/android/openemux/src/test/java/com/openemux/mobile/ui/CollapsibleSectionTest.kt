package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which cards of a collapsible list are open (issue 1422): the BIOS screen's consoles. */
class CollapsibleSectionTest {

    @Test
    fun everythingStartsFolded() {
        assertTrue(openAtStart(null).isEmpty())
        // An empty route argument is no console.
        assertTrue(openAtStart("").isEmpty())
    }

    @Test
    fun theConsoleTheScreenWasOpenedForStartsOpen() {
        assertEquals(setOf("PS1"), openAtStart("PS1"))
    }

    @Test
    fun togglingOpensAndFoldsOneCard() {
        val opened = toggledSection(emptySet(), "PS1")
        assertEquals(setOf("PS1"), opened)
        assertEquals(setOf("PS1", "SAT"), toggledSection(opened, "SAT"))
        assertEquals(setOf("SAT"), toggledSection(setOf("PS1", "SAT"), "PS1"))
        assertTrue(toggledSection(opened, "PS1").isEmpty())
    }

    @Test
    fun foldingIsQuickerThanOpening() {
        // The anchor card's durations (foundations, Motion).
        assertEquals(220, SECTION_OPEN_MS)
        assertEquals(180, SECTION_CLOSE_MS)
    }
}
