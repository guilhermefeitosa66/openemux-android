package com.openemux.mobile.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Play together over the internet's strings (issue 1278) exist, translated, in every locale, with their placeholders. */
class StringsInternetPlayTest {
    private val res = File("src/main/res")

    private fun read(folder: String): Map<String, String> {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings_netplay.xml")).documentElement
            .getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
    }

    private val names = listOf(
        "netplay_host_internet", "netplay_host_internet_body", "netplay_warning_title", "netplay_warning_body", "netplay_warning_accept",
        "netplay_internet_title", "netplay_internet_body", "netplay_invite", "netplay_copy", "netplay_share", "netplay_copied",
        "netplay_connecting", "netplay_relay_footnote", "netplay_region_madrid", "netplay_region_singapore", "netplay_try_again",
        "netplay_address_or_invite", "netplay_via_relay", "netplay_err_relay_title", "netplay_err_relay", "netplay_err_invite_used_title",
        "netplay_err_invite_used", "netplay_err_invite_invalid_title", "netplay_err_invite_invalid", "netplay_err_invite_version_title",
        "netplay_err_invite_version", "netplay_share_title", "netplay_notif_channel", "netplay_notif_channel_ready", "netplay_notif_ongoing",
        "netplay_notif_ready", "netplay_notif_ready_body", "netplay_host", "netplay_host_body", "netplay_choice_body", "netplay_join_other_body",
    )
    private val placeholders = listOf("netplay_relay_footnote", "netplay_via_relay", "netplay_notif_ready")
    /** Proper names that read the same in some languages. */
    private val sameIn = mapOf("netplay_region_madrid" to setOf("de", "es", "fr"))

    @Test
    fun `every locale translates the internet play strings`() {
        val english = read("values")
        for (name in names) assertTrue("$name missing in English", !english[name].isNullOrBlank())
        for (locale in listOf("de", "es", "fr", "ja", "pt-rBR", "ta", "zh-rCN")) {
            val other = read("values-$locale")
            for (name in names) {
                val text = other[name]
                assertTrue("$name missing in $locale", !text.isNullOrBlank())
                if (locale !in sameIn[name].orEmpty()) assertTrue("$name untranslated in $locale", text != english.getValue(name))
                if (name in placeholders) assertTrue("$name lost its placeholder in $locale", "%1\$s" in text!!)
            }
        }
    }

    @Test
    fun `the lobby is the only host reached without TLS`() {
        val xml = File(res, "xml/network_security_config.xml").readText()
        assertTrue(Regex("""<domain[^>]*>lobby\.libretro\.com</domain>""").containsMatchIn(xml))
        assertTrue("one domain only", Regex("<domain[ >]").findAll(xml).count() == 1)
        assertTrue("no base-config opening cleartext", "base-config" !in xml)
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains("@xml/network_security_config"))
    }
}
