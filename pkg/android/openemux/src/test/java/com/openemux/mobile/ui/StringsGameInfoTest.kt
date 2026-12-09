package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Settings › Game info and the replace question (issue 1280): in every locale, translated, with their placeholders. */
class StringsGameInfoTest {
    private val res = File("src/main/res")
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")
    private val keys = listOf(
        "game_info_title", "game_info_desc", "game_info_lead", "game_info_sources",
        "game_info_screenscraper_subtitle", "game_info_libretro_subtitle", "game_info_retroachievements_subtitle",
    )

    private fun root(folder: String, file: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/$file")).documentElement

    private fun strings(folder: String): Map<String, String> {
        val nodes = root(folder, "strings_settings.xml").getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent.trim() }
    }

    /** The `other` item of the replace question's plural. */
    private fun replaceText(folder: String): String {
        val plurals = root(folder, "strings_metadata.xml").getElementsByTagName("plurals")
        val node = (0 until plurals.length).map { plurals.item(it) as Element }.single { it.getAttribute("name") == "details_lookup_replace_text" }
        val items = node.getElementsByTagName("item")
        return (0 until items.length).map { items.item(it) as Element }.single { it.getAttribute("quantity") == "other" }.textContent
    }

    @Test
    fun `every locale has the game info strings`() {
        val english = strings("values")
        keys.forEach { assertTrue(it, english[it].orEmpty().isNotEmpty()) }
        assertTrue(replaceText("values").contains("%1\$d"))
        for (locale in locales) {
            val translated = strings("values-$locale")
            for (key in keys) {
                val value = translated[key].orEmpty()
                assertTrue("$key in $locale", value.isNotEmpty())
                // "Sources" is French too.
                if (locale to key != "fr" to "game_info_sources") assertNotEquals("$key untranslated in $locale", english[key], value)
            }
            val text = replaceText("values-$locale")
            assertTrue("placeholder in $locale", text.contains("%1\$d"))
            assertNotEquals(replaceText("values"), text)
        }
        assertEquals(7, locales.size)
    }
}
