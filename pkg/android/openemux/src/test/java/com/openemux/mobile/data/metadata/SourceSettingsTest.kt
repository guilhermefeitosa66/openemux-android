package com.openemux.mobile.data.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings › Game info (issue 1280): the order and the switches, as the desktop keeps them. */
class SourceSettingsTest {
    @Test
    fun `the default is the desktop's order, ScreenScraper following its artwork switch`() {
        assertEquals(listOf(SourceId.SCREENSCRAPER, SourceId.LIBRETRO, SourceId.RETROACHIEVEMENTS), SourceSettings.parse(null).enabled)
        val off = SourceSettings.parse(null, screenScraperArt = false)
        assertFalse(off.isEnabled(SourceId.SCREENSCRAPER))
        assertEquals(listOf(SourceId.LIBRETRO, SourceId.RETROACHIEVEMENTS), off.enabled)
        // Unreadable: the same defaults.
        assertEquals(off, SourceSettings.parse("not json", screenScraperArt = false))
        assertEquals(SourceSettings(), SourceSettings.parse("  "))
    }

    @Test
    fun `moving and switching round-trip through json`() {
        val s = SourceSettings().move(SourceId.LIBRETRO, -1).setEnabled(SourceId.RETROACHIEVEMENTS, false)
        assertEquals(listOf(SourceId.LIBRETRO, SourceId.SCREENSCRAPER), s.enabled)
        assertEquals(s, SourceSettings.parse(s.toJson(), screenScraperArt = false))
        // At either end, and for a source that is not there, nothing moves.
        assertEquals(s, s.move(SourceId.LIBRETRO, -1))
        assertEquals(s, s.move(SourceId.RETROACHIEVEMENTS, 1))
        assertEquals(SourceSettings(listOf(SourceSetting(SourceId.SCREENSCRAPER))), SourceSettings(listOf(SourceSetting(SourceId.SCREENSCRAPER))).move(SourceId.LIBRETRO, 1))
    }

    @Test
    fun `unknown and repeated sources are dropped, missing ones appended`() {
        val raw = """[{"id":"retroachievements","enabled":false},{"id":"thegamesdb"},7,{"id":"retroachievements"},{"id":"screenscraper"}]"""
        val s = SourceSettings.parse(raw)
        assertEquals(listOf(SourceId.RETROACHIEVEMENTS, SourceId.SCREENSCRAPER, SourceId.LIBRETRO), s.order.map { it.source })
        assertFalse(s.isEnabled(SourceId.RETROACHIEVEMENTS))
        assertTrue(s.isEnabled(SourceId.LIBRETRO))
        assertEquals(null, SourceId.of("nope"))
        assertEquals(MatchBy.NAME, MatchBy.of("name"))
        assertEquals(LookupStatus.ERROR, LookupStatus.of("error"))
    }
}
