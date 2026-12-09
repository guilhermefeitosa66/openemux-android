package com.openemux.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The metadata form's and the Table view's strings (issue 1028) exist in every locale, with the same placeholders. */
class StringsMetadataTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("""%\d+\$[sd]""")

    private fun read(folder: String, tag: String): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_metadata.xml")).documentElement
            .getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { it.getAttribute("name") to it.textContent.trim() }
    }

    @Test
    fun `every locale has every metadata string`() {
        val english = read("values", "string")
        // The same in every language: a number pair, a separator, and "ROM hack" where it stays in English.
        val shared = setOf("metadata_notes_count", "library_field_line", "metadata_section_hack", "metadata_field_version", "metadata_field_genre",
            // Names of palettes, the same everywhere (issue 1146).
            "cart_palette_dracula", "cart_palette_nord", "cart_palette_gruvbox", "cart_palette_neon", "details_tab_info", "metadata_field_rom_hack",
            // The dump lists' names, and "Dump" where the language keeps the English word (issue 1279).
            "details_dump_source_no_intro", "details_dump_source_redump", "details_dump",
            // Names of services (issue 1280).
            "metadata_source_screenscraper", "metadata_source_retroachievements")
        for (locale in listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")) {
            val strings = read("values-$locale", "string")
            assertEquals("keys in $locale", english.keys, strings.keys)
            val untranslated = english.filter { (k, v) -> k !in shared && strings[k] == v }.keys
            // A few words are the same in some languages (Genre, Notes, Version...): at most a handful.
            assertTrue("untranslated in $locale: $untranslated", untranslated.size <= 4)
            for ((k, v) in english) {
                assertEquals("placeholders of $k in $locale", placeholder.findAll(v).map { it.value }.toSet(), placeholder.findAll(strings.getValue(k)).map { it.value }.toSet())
            }
        }
    }
}
