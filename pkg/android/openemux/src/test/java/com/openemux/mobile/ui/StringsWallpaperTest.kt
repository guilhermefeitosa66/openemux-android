package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The wallpaper rows' strings (issue 1261) exist in every locale, translated, with the theme's name in them. */
class StringsWallpaperTest {
    private val res = File("src/main/res")
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")
    private val keys = listOf(
        "theme_wallpaper", "theme_wallpaper_for", "theme_wallpaper_for_light", "theme_wallpaper_for_dark", "theme_wallpaper_choose",
        "theme_wallpaper_reset", "theme_wallpaper_remove", "theme_wallpaper_refused", "theme_wallpaper_thumbnail",
        "theme_wallpaper_transparency", "theme_wallpaper_transparency_desc", "theme_wallpaper_transparency_warning",
    )

    private fun read(folder: String): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_theme.xml")).documentElement
            .getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent.trim() }
    }

    @Test
    fun `every locale has the wallpaper strings, translated`() {
        val english = read("values")
        for (key in keys) assertTrue("$key in English", english[key]?.isNotBlank() == true)
        for (key in listOf("theme_wallpaper_for", "theme_wallpaper_for_light", "theme_wallpaper_for_dark")) {
            assertTrue(key, "%1\$s" in english.getValue(key))
        }
        for (locale in locales) {
            val strings = read("values-$locale")
            for (key in keys) {
                val text = strings[key]
                assertTrue("$key in $locale", text?.isNotBlank() == true)
                assertEquals("$key placeholder in $locale", "%1\$s" in english.getValue(key), "%1\$s" in text!!)
            }
            assertNotEquals("the row's name in $locale", english.getValue("theme_wallpaper_reset"), strings.getValue("theme_wallpaper_reset"))
            assertNotEquals("the warning in $locale", english.getValue("theme_wallpaper_transparency_warning"), strings.getValue("theme_wallpaper_transparency_warning"))
        }
    }
}
