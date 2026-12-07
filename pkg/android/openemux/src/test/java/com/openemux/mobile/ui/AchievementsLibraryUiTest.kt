package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The library's RetroAchievements pieces that need no screen (issue 1041): the order, the chip, the Table field, the strings. */
class AchievementsLibraryUiTest {
    private data class G(val name: String, val completion: Float?, val hasSet: Boolean = completion != null)

    @Test
    fun `completion sorts the most complete first, then sets with nothing unlocked, then games without a set`() {
        val games = listOf(G("a", null), G("b", 0f), G("c", 0.5f), G("d", 1f), G("e", 0.25f), G("f", null), G("g", 0f))
        val sorted = sortGames(games, SortMode.Completion, { 0L }, { 0L }, { 0L }, { it.completion })
        assertEquals(listOf("d", "c", "e", "b", "g", "a", "f"), sorted.map { it.name })
        // The other orders ignore it; without the lambda every game reads as without a set.
        assertEquals(games, sortGames(games, SortMode.Az, { 0L }, { 0L }, { 0L }, { it.completion }))
        assertEquals(games, sortGames(games, SortMode.Completion, { 0L }, { 0L }, { 0L }))
    }

    @Test
    fun `the order and the chip show only with achievements on`() {
        assertTrue(SortMode.Completion in SortMode.visible(true))
        assertFalse(SortMode.Completion in SortMode.visible(false))
        assertEquals(SortMode.Az, SortMode.effective(SortMode.Completion, false))
        assertEquals(SortMode.Completion, SortMode.effective(SortMode.Completion, true))
        assertEquals(SortMode.Recent, SortMode.effective(SortMode.Recent, false))
        assertEquals(SortMode.Completion, SortMode.parse("completion"))
        assertTrue(LibraryFlag.Achievements in LibraryFlag.visible(true))
        assertFalse(LibraryFlag.Achievements in LibraryFlag.visible(false))
        assertEquals(setOf(LibraryFlag.Achievements), LibraryFlag.parse("cheevos"))
    }

    @Test
    fun `the with achievements chip keeps and counts games with a set`() {
        val games = listOf(G("a", null), G("b", 0f), G("c", 0.5f))
        val no = { _: G -> false }
        val flagged = flaggedGames(games, setOf(LibraryFlag.Achievements), no, no, no, { 0L }, achievements = { it.hasSet })
        assertEquals(listOf("b", "c"), flagged.map { it.name })
        assertEquals(2, flagCounts(games, no, no, no, { 0L }, achievements = { it.hasSet })[LibraryFlag.Achievements])
        // Without the lambda, no game has a set.
        assertEquals(0, flagCounts(games, no, no, no, { 0L })[LibraryFlag.Achievements])
        assertTrue(flaggedGames(games, setOf(LibraryFlag.Achievements), no, no, no, { 0L }).isEmpty())
    }

    @Test
    fun `the table can show achievements, hidden while the feature is off`() {
        assertEquals(listOf("region", ACHIEVEMENTS_FIELD), parseTableFields("region,achievements,developer"))
        assertEquals(listOf(ACHIEVEMENTS_FIELD), toggleTableField(emptyList(), ACHIEVEMENTS_FIELD))
        assertTrue(ACHIEVEMENTS_FIELD in tableFieldChoices(true))
        assertFalse(ACHIEVEMENTS_FIELD in tableFieldChoices(false))
        assertEquals(listOf("region"), shownTableFields(listOf("region", ACHIEVEMENTS_FIELD), false))
        assertEquals(listOf("region", ACHIEVEMENTS_FIELD), shownTableFields(listOf("region", ACHIEVEMENTS_FIELD), true))
        assertEquals("15/40 · 37%", tableValue(mapOf("achievements" to "ignored"), ACHIEVEMENTS_FIELD, "15/40 · 37%"))
        assertEquals("—", tableValue(emptyMap(), ACHIEVEMENTS_FIELD, null))
        assertEquals("USA", tableValue(mapOf("region" to "USA"), "region", "15/40"))
        assertEquals(com.retroarch.R.string.achievements_table_field, gameInfoLabel(ACHIEVEMENTS_FIELD))
    }

    @Test
    fun `unlock dates are written the locale's way, from utc`() {
        assertEquals("Nov 30, 2026", formatUnlockDate("2026-11-30 12:00:00", Locale.US))
        assertEquals("", formatUnlockDate("  ", Locale.US))
        assertEquals("yesterday", formatUnlockDate("yesterday", Locale.US))
        assertEquals("2026-11", formatUnlockDate("2026-11 garbage", Locale.US))
    }

    @Test
    fun `median times read in hours from one hour up, minutes below`() {
        assertEquals(PlayTime(true, 1), playTime(3600))
        assertEquals(PlayTime(true, 5), playTime(5 * 3600 + 1799))
        assertEquals(PlayTime(true, 6), playTime(5 * 3600 + 1800))
        assertEquals(PlayTime(false, 45), playTime(45 * 60))
        assertEquals(PlayTime(true, 1), playTime(3570))
        assertEquals(PlayTime(false, 59), playTime(3569))
        assertEquals(PlayTime(false, 1), playTime(10))
    }

    private val res = File("src/main/res")

    private fun read(folder: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_achievements.xml")).documentElement
        val strings = doc.getElementsByTagName("string")
        val plurals = doc.getElementsByTagName("item")
        return (0 until strings.length).map { strings.item(it) as Element }.associate { it.getAttribute("name") to it.textContent } +
            (0 until plurals.length).map { plurals.item(it) as Element }
                .associate { "${(it.parentNode as Element).getAttribute("name")}/${it.getAttribute("quantity")}" to it.textContent }
    }

    @Test
    fun `every locale translates the achievements strings`() {
        val english = read("values")
        // Numbers and symbols only, the same in every language.
        val universal = setOf("achievements_table_value", "achievements_hours", "achievements_minutes", "achievements_patch")
        for (locale in listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")) {
            val other = read("values-$locale")
            for ((name, text) in english) {
                if (name.contains('/')) {
                    // Plurals: the "other" form at least, in every locale.
                    if (name.endsWith("/other")) assertTrue("$name missing in $locale", !other[name].isNullOrBlank())
                    continue
                }
                val translated = other[name]
                assertTrue("$name missing in $locale", !translated.isNullOrBlank())
                if (name !in universal) assertTrue("$name untranslated in $locale", translated != text)
            }
        }
    }
}
