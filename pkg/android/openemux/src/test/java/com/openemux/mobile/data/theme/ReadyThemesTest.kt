package com.openemux.mobile.data.theme

import com.openemux.mobile.data.SkinColorMath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The ready-made themes the app ships (issue 1018). */
class ReadyThemesTest {
    private val assets = File("src/main/assets/themes")
    private val work = Files.createTempDirectory("ready").toFile()

    @After fun tearDown() {
        work.deleteRecursively()
    }

    private fun install(stamp: String = "1") = ReadyThemes.install(
        work, stamp,
        list = { (File(assets, it).list() ?: emptyArray()).toList() },
        open = { File(assets, it).inputStream() },
    )

    /** The project's own theme (issue 1597): the issue's values, exactly, and the desktop's file. */
    private val openEmuxValues = mapOf(
        "window_bg" to "#08060f", "sidebar_bg" to "#0e0a1c", "headerbar_bg" to "#0e0a1c", "library_bg" to "#08060f",
        "card_bg" to "#151029", "popover_bg" to "#151029", "details_bg" to "#08060f", "console_list_bg" to "#0e0a1c",
        "text_primary" to "#f4f1ff", "text_secondary" to "#a9a2c4", "sidebar_text_primary" to "#f4f1ff",
        "sidebar_text_secondary" to "#a9a2c4", "accent" to "#ffd21e", "selection_bg" to "#2a2148",
        "accent_button_bg" to "#7340d6", "accent_button_fg" to "#ffffff", "border_color" to "#2a2148",
        "shadow_color" to "#000000", "icon_color" to "#8b5cf6",
    )

    @Test fun openEmuxIsFirstWithTheIssuesValuesAndNoPicture() {
        assertEquals(ReadyThemes.OPENEMUX, ReadyThemes.IDS.first())
        val dropped = mutableListOf<String>()
        val theme = UserTheme.parse(ThemeYaml.parse(File(assets, "openemux/theme.yaml").readText()), "openemux") { dropped += it }
        assertEquals("OpenEmux", theme.name)
        assertEquals(ThemeBase.DARK, theme.base)
        // The desktop's list stripe: a key this app does not know, ignored on read.
        assertEquals(listOf("row_alt_bg"), dropped)
        for ((key, hex) in openEmuxValues) assertEquals(key, hex, SkinColorMath.hex(theme.color(key)).lowercase())
        assertEquals(18.0, (theme.values["corner_radius"] as Number).toDouble(), 0.0)
        assertEquals(0.35, (theme.values["shadow_strength"] as Number).toDouble(), 0.0)
        assertNull(theme.values[ThemeKeys.LIBRARY_IMAGE])
        assertFalse(File(assets, "openemux/images").exists())
    }

    @Test fun theSixteenShipWithTheirPicturesAndOnlyKnownKeys() {
        assertEquals(ReadyThemes.IDS.toSet(), assets.list()!!.toSet())
        for (id in ReadyThemes.IDS - ReadyThemes.OPENEMUX) {
            val dropped = mutableListOf<String>()
            val theme = UserTheme.parse(ThemeYaml.parse(File(assets, "$id/theme.yaml").readText()), id) { dropped += it }
            assertTrue("$id dropped $dropped", dropped.isEmpty())
            // The consoles' own colors were made for Light and Dark: each ready theme gives its console list one.
            assertTrue(id, theme.isChanged("console_list_bg"))
            val image = theme.values[ThemeKeys.LIBRARY_IMAGE] as String
            assertTrue(id, File(assets, "$id/$image").isFile)
            // Every shape the app picks from (issue 1146), each small enough for the APK.
            for ((suffix, _) in BackgroundShapes.SHAPES) {
                val shape = File(assets, "$id/${BackgroundShapes.variant(image, suffix)}")
                assertTrue("$id$suffix", shape.isFile)
                assertTrue("$id$suffix too large", shape.length() < 200 * 1024)
            }
        }
    }

    @Test fun everyTextPairPassesAA() {
        for (id in ReadyThemes.IDS) {
            val theme = UserTheme.parse(ThemeYaml.parse(File(assets, "$id/theme.yaml").readText()), id)
            for ((fg, backgrounds) in ThemeKeys.CONTRAST_PAIRS) for (bg in backgrounds) {
                val ratio = SkinColorMath.contrast(theme.color(fg), theme.color(bg))
                assertTrue("$id: $fg on $bg is $ratio", ratio >= ThemeKeys.WCAG_AA)
            }
        }
    }

    @Test fun installCopiesOncePerStampAndLoads() {
        install()
        val all = ReadyThemes.all(work)
        assertEquals(
            listOf(
                "OpenEmux", "Pastel", "Dracula", "Kitty", "Neon", "Tokyo Night", "Rosé Pine", "Rosé Pine Dawn", "Nord", "Nord Light",
                "Gruvbox", "Gruvbox Light", "Solarized", "Solarized Light", "Everforest", "Everforest Light",
            ),
            all.map { it.name },
        )
        // The new ones come in pairs: a dark theme and its light variant (issue 1146).
        assertEquals(ThemeBase.LIGHT, all.first { it.id == "nord-light" }.base)
        assertEquals(ThemeBase.DARK, all.first { it.id == "nord" }.base)
        // The three shapes are copied with the theme.
        assertTrue(File(work, "nord/images/library-landscape.webp").isFile)
        // OpenEmux has no picture: only its theme file is copied.
        assertEquals(listOf("theme.yaml"), File(work, "openemux").list()!!.toList())
        assertTrue(ReadyThemes.images(work, all.first()).isEmpty())
        assertEquals(ThemeBase.LIGHT, all.first { it.id == "pastel" }.base)
        val dracula = all.first { it.id == "dracula" }
        assertEquals(0xFF282A36.toInt(), dracula.color("window_bg"))
        assertEquals(1, ReadyThemes.images(work, dracula).size)
        // The same stamp leaves the files alone; a new one copies them again.
        val marker = File(work, "dracula/theme.yaml").apply { writeText("broken") }
        install()
        assertEquals("broken", marker.readText())
        assertNull(ReadyThemes.load(work, "dracula"))
        install("2")
        assertNotEquals("broken", marker.readText())
        assertNull(ReadyThemes.load(work, "midnight"))
    }

    @Test fun readyIdsAreNeverAUserTheme() {
        for (id in ReadyThemes.IDS) {
            assertTrue(ReadyThemes.isReadyId(id))
            assertFalse(UserTheme.isCustomId(id))
        }
        assertFalse(ReadyThemes.isReadyId(null))
        val store = ThemeStore(File(work, "themes"), { _, _ -> false })
        assertEquals("dracula-2", store.newId("Dracula"))
        assertEquals("tokyo-night-2", store.create("Tokyo Night", ThemeBase.DARK).id)
    }

    @Test fun aUserThemeUnderAReservedIdMovesToAFreeOne() {
        val root = File(work, "themes")
        File(root, "neon").apply { mkdirs() }.resolve("theme.yaml").writeText("version: 1\nname: Neon\nbase: dark\naccent: '#00ff00'\n")
        // Issue 1597 reserved "openemux": a theme someone had made under it is kept too.
        File(root, "openemux").apply { mkdirs() }.resolve("theme.yaml").writeText("version: 1\nname: Mine\nbase: light\n")
        File(root, "pastel").mkdirs() // no theme file: left alone
        val store = ThemeStore(root, { _, _ -> false })
        assertEquals(mapOf("neon" to "neon-2", "openemux" to "openemux-2"), store.moveReserved())
        assertEquals(listOf("neon-2", "openemux-2"), store.list().map { it.id }.sorted())
        assertEquals("Mine", store.get("openemux-2")!!.name) // its own name kept
        assertEquals(0xFF00FF00.toInt(), store.get("neon-2")!!.color("accent"))
        // Named like the ready-made one: "(2)", so the two can be told apart (issue 1597).
        assertEquals("Neon (2)", store.get("neon-2")!!.name)
        assertTrue(store.moveReserved().isEmpty())
    }

    @Test fun theConsoleListIsCheckedOnlyWhenTheThemeSetsIt() {
        val dark = UserTheme("t", "T", ThemeBase.DARK).with("text_primary", "#202020").with("card_bg", "#f0f0f0")
            .with("library_bg", "#f0f0f0").with("window_bg", "#f0f0f0").with("popover_bg", "#f0f0f0").with("details_bg", "#f0f0f0")
        assertFalse(UserTheme.contrastProblems(dark).any { it.bg == "console_list_bg" })
        assertTrue(UserTheme.contrastProblems(dark.with("console_list_bg", "#1c1c23")).any { it.bg == "console_list_bg" })
    }
}
