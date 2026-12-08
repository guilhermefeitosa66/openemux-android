package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** "Bring over what you had" (issue 1179): every string and plural, translated, in every locale, placeholders kept. */
class StringsCarryOverTest {
    private val res = File("src/main/res")
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")

    private fun root(folder: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_carryover.xml")).documentElement

    private fun strings(folder: String): Map<String, String> {
        val nodes = root(folder).getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }

    /** Each plural's "other" form: the one every locale has. */
    private fun plurals(folder: String): Map<String, String> {
        val nodes = root(folder).getElementsByTagName("plurals")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { p ->
            val items = p.getElementsByTagName("item")
            p.getAttribute("name") to (0 until items.length).map { items.item(it) as Element }.single { it.getAttribute("quantity") == "other" }.textContent
        }
    }

    private val placeholders = Regex("""%(\d\$)?[sd]""")

    @Test
    fun `every locale has every string, translated, with its placeholders`() {
        val english = strings("values") + plurals("values")
        assertTrue(english.size >= 30)
        for (locale in locales) {
            val other = strings("values-$locale") + plurals("values-$locale")
            assertEquals("keys of $locale", english.keys, other.keys)
            for ((name, text) in english) {
                val translated = other.getValue(name)
                assertTrue("$name untranslated in $locale", translated.isNotBlank() && translated != text)
                assertEquals("$name placeholders in $locale", placeholders.findAll(text).map { it.value }.toSet(), placeholders.findAll(translated).map { it.value }.toSet())
            }
        }
    }
}
