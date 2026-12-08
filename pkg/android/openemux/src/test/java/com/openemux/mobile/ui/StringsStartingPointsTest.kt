package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The starting point strings (issue 1261) exist in every locale, with the placeholders English has. */
class StringsStartingPointsTest {
    private val res = listOf(File("src/main/res"), File("pkg/android/openemux/src/main/res")).first { it.isDirectory }
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")
    private val placeholder = Regex("""%\d\$[ds]""")

    private fun read(folder: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_game.xml")).documentElement
        val strings = root.getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }
            .filter { it.getAttribute("name").startsWith("starting_point") }
            .associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun everyLocaleTranslatesThem() {
        val english = read("values")
        assertEquals(28, english.size)
        for (locale in locales) {
            val other = read("values-$locale")
            assertEquals("keys of $locale", english.keys, other.keys)
            for ((name, text) in english) {
                assertEquals("$name in $locale", placeholder.findAll(text).map { it.value }.toList(), placeholder.findAll(other.getValue(name)).map { it.value }.toList())
                assertTrue("$name in $locale is blank", other.getValue(name).isNotBlank())
            }
        }
    }
}
