package com.openemux.mobile.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EngineAssetsTest {
    private val apkAssets = File("src/main/assets")

    private fun listing(root: File): (String) -> List<String> = { path ->
        File(root, path).takeIf { it.isDirectory }?.list()?.sorted().orEmpty()
    }

    @Test fun installsTheIconTreeAndTheAppsFontsWhereTheEngineLooks() {
        val apk = Files.createTempDirectory("apk").toFile()
        val target = Files.createTempDirectory("engine").toFile()
        try {
            File(apk, "retroarch/glui").mkdirs()
            File(apk, "retroarch/glui/back.png").writeText("back")
            File(apk, "retroarch/xmb/monochrome/png").mkdirs()
            File(apk, "retroarch/xmb/monochrome/png/menu_achievements.png").writeText("trophy")
            // Something an older build left behind goes away.
            File(target, "stale.png").writeText("old")

            EngineAssets.install(
                target, listing(apk), { File(apk, it).inputStream() },
                { face -> face.name.byteInputStream() },
            )

            assertEquals("back", File(target, "glui/back.png").readText())
            assertEquals("trophy", File(target, "xmb/monochrome/png/menu_achievements.png").readText())
            assertEquals("REGULAR", File(target, "ozone/regular.ttf").readText())
            assertEquals("BOLD", File(target, "ozone/bold.ttf").readText())
            assertEquals("REGULAR", File(target, "glui/font.ttf").readText())
            assertFalse(File(target, "stale.png").exists())
        } finally {
            apk.deleteRecursively()
            target.deleteRecursively()
        }
    }

    @Test fun theApkCarriesEveryIconTheWidgetsLoad() {
        // gfx/gfx_widgets.c (gfx_widgets_icons_names) and gfx_widget_volume.c: a missing one is a blank slot.
        val icons = listOf(
            "menu_pause", "menu_frameskip", "menu_rewind", "resume", "menu_hourglass", "menu_check", "menu_add",
            "menu_exit", "menu_info", "menu_achievements", "menu_volume_med", "menu_volume_max", "menu_volume_min",
            "menu_volume_mute",
        )
        icons.forEach { assertTrue(it, File(apkAssets, "retroarch/xmb/monochrome/png/$it.png").isFile) }
        // glui's own icons (menu/drivers/materialui.c): a few the pause menu always shows.
        listOf("back", "settings", "resume", "close", "save_state", "load_state").forEach {
            assertTrue(it, File(apkAssets, "retroarch/glui/$it.png").isFile)
        }
    }

    @Test fun theFontsTheEngineGetsAreTheAppsOwn() {
        listOf("inter_regular", "inter_bold").forEach { assertTrue(it, File("src/main/res/font/$it.ttf").isFile) }
        assertEquals(setOf("ozone/regular.ttf", "ozone/bold.ttf", "glui/font.ttf"), EngineAssets.FONTS.keys)
    }
}
