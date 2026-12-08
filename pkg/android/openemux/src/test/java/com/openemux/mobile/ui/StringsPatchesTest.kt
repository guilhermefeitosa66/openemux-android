package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The patch and save history strings (issue 1175) exist in every locale, with the placeholders English has. */
class StringsPatchesTest {
    private val res = listOf(File("src/main/res"), File("pkg/android/openemux/src/main/res")).first { it.isDirectory }
    private val locales = listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")
    private val placeholder = Regex("""%\d\$[ds]""")

    private fun read(folder: String, file: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/$file")).documentElement
        val strings = root.getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }
            .filter { it.getAttribute("name").let { n -> n.startsWith("patch_") || n.startsWith("save_history") || n == "share_reason_patch" } }
            .associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun everyLocaleTranslatesThem() {
        for (file in listOf("strings_game.xml", "strings_share.xml")) {
            val english = read("values", file)
            assertTrue(english.isNotEmpty())
            for (locale in locales) {
                val other = read("values-$locale", file)
                assertEquals("keys of $locale", english.keys, other.keys)
                for ((name, text) in english) {
                    assertEquals("$name in $locale", placeholder.findAll(text).map { it.value }.toSet(), placeholder.findAll(other.getValue(name)).map { it.value }.toSet())
                    assertTrue("$name in $locale is blank", other.getValue(name).isNotBlank())
                }
            }
        }
        // Three save history labels for Share nearby (issue 1260).
        assertEquals(35, read("values", "strings_game.xml").size)
    }
}
