package com.openemux.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** A collapsible card's state, read by TalkBack (issue 1422), in every locale and translated. */
class StringsCollapsibleSectionTest {
    private val res = File("src/main/res")
    private val locales = listOf("", "-de", "-es", "-fr", "-ja", "-pt-rBR", "-ta", "-zh-rCN")
    private val keys = listOf("settings_section_expanded", "settings_section_collapsed")

    private fun strings(folder: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_settings.xml")).documentElement
        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun everyLocaleHasBothStatesWithoutArguments() {
        for (locale in locales) {
            val s = strings("values$locale")
            for (key in keys) {
                val text = s[key]
                assertTrue("values$locale/$key", !text.isNullOrBlank())
                assertFalse("values$locale/$key takes no argument", text!!.contains('%'))
            }
            assertNotEquals("values$locale: the two states read differently", s[keys[0]], s[keys[1]])
        }
    }

    @Test
    fun translationsAreNotLeftInEnglish() {
        val english = strings("values")
        for (locale in locales.drop(1)) {
            val s = strings("values$locale")
            for (key in keys) assertNotEquals("values$locale/$key", english[key], s[key])
        }
    }
}
