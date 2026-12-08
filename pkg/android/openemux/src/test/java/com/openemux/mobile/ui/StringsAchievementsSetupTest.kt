package com.openemux.mobile.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The missing Web API key hint on a game's page (issue 1261) exists, translated, in every locale. */
class StringsAchievementsSetupTest {
    private val res = File("src/main/res")

    private fun read(folder: String): Map<String, String> {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_achievements.xml")).documentElement
            .getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun `every locale translates the hint and its button`() {
        val english = read("values")
        for (key in listOf("achievements_setup_key", "achievements_setup_open")) {
            assertTrue(!english[key].isNullOrBlank())
            for (locale in listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")) {
                val text = read("values-$locale")[key]
                assertTrue("$key missing in $locale", !text.isNullOrBlank())
                assertTrue("$key untranslated in $locale", text != english.getValue(key))
            }
        }
    }
}
