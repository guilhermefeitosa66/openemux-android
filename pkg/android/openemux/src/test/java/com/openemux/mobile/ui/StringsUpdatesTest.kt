package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** "Update emulators" (issue 1361) and the emulators' banner (issue 1393): every string and plural in every locale, translated, placeholders kept. */
class StringsUpdatesTest {
    private val res = File("src/main/res")

    /** Each name to its text (a plural: its "other" item). */
    private fun read(folder: String): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_updates.xml")).documentElement
        val strings = doc.getElementsByTagName("string").let { list -> (0 until list.length).map { list.item(it) as Element } }
            .associate { it.getAttribute("name") to it.textContent }
        val plurals = doc.getElementsByTagName("plurals").let { list -> (0 until list.length).map { list.item(it) as Element } }
            .associate { p ->
                val items = p.getElementsByTagName("item").let { l -> (0 until l.length).map { l.item(it) as Element } }
                p.getAttribute("name") to items.first { it.getAttribute("quantity") == "other" }.textContent
            }
        return strings + plurals
    }

    private fun placeholders(text: String) = Regex("%\\d\\$[sd]").findAll(text).map { it.value }.toSortedSet()

    @Test
    fun `every locale translates the update strings with their placeholders`() {
        val english = read("values")
        assertEquals(31, english.size)
        for (locale in listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")) {
            val other = read("values-$locale")
            assertEquals("keys differ in $locale", english.keys, other.keys)
            for ((name, text) in english) {
                val translated = other.getValue(name)
                assertTrue("$name blank in $locale", translated.isNotBlank())
                // "Update" stays "Update" nowhere, but a short word may match: compare only the long ones.
                if (text.length > 12) assertTrue("$name untranslated in $locale", translated != text)
                assertEquals("$name placeholders in $locale", placeholders(text), placeholders(translated))
            }
        }
    }
}
