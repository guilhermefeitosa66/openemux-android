package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The Cheats screen's strings (issue 1043) exist, translated, in every locale, with the placeholders English has. */
class StringsCheatsTest {
    private val res = File("src/main/res")
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")
    private val placeholder = Regex("""%\d\$[ds]""")

    /** Each string, and each plural as its "other" form, by name. */
    private fun read(folder: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_cheats.xml")).documentElement
        val strings = root.getElementsByTagName("string")
        val plurals = root.getElementsByTagName("plurals")
        val out = (0 until strings.length).map { strings.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }.toMutableMap()
        for (i in 0 until plurals.length) {
            val plural = plurals.item(i) as Element
            val items = plural.getElementsByTagName("item")
            val other = (0 until items.length).map { items.item(it) as Element }.first { it.getAttribute("quantity") == "other" }
            out[plural.getAttribute("name")] = other.textContent
        }
        return out
    }

    @Test
    fun everyLocaleTranslatesTheCheatsStrings() {
        val english = read("values")
        assertTrue(english.size >= 30)
        // Product and format names, the same in every language.
        val same = setOf("cheats_title")
        for (locale in locales) {
            val other = read("values-$locale")
            assertEquals("keys of $locale", english.keys, other.keys)
            for ((name, text) in english) {
                val translated = other.getValue(name)
                assertTrue("$name blank in $locale", translated.isNotBlank())
                if (name !in same && locale != "de") assertTrue("$name untranslated in $locale", translated != text)
                assertEquals("$name placeholders in $locale", placeholder.findAll(text).map { it.value }.toSet(), placeholder.findAll(translated).map { it.value }.toSet())
            }
        }
    }

    @Test
    fun theComingSoonRowIsGone() {
        for (folder in listOf("values") + locales.map { "values-$it" }) {
            assertTrue(folder, "detail_coming_soon" !in File(res, "$folder/strings_game.xml").readText())
        }
    }
}
