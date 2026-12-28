package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The graphics catalog (issue 1531): what each core offers, and what a launch writes. */
class GraphicsSettingsTest {
    private val arm = GraphicsSettings.arm

    @After
    fun restore() {
        GraphicsSettings.arm = arm
    }

    @Test fun everyDefaultIsOneOfItsChoicesAndEveryKeyBelongsToOneCore() {
        GraphicsSettings.ALL.forEach { s ->
            s.default?.let { assertTrue("${s.key} default $it", s.choice(it) != null) }
            assertTrue(s.key, s.choices.map { it.value }.distinct().size == s.choices.size)
        }
        assertEquals(GraphicsSettings.ALL.size, GraphicsSettings.ALL.map { it.key }.distinct().size)
        // Each core lists a kind once.
        GraphicsSettings.ALL.groupBy { it.core }.values.forEach { list -> assertEquals(list.size, list.map { it.kind }.distinct().size) }
    }

    @Test fun everyConsoleOfTheIssueHasAResolutionWithACoreOfItsOwn() {
        GraphicsSettings.arm = true
        listOf(Console.GC, Console.WII, Console.N3DS, Console.PS2, Console.PSP, Console.DC, Console.N64, Console.PS, Console.NDS).forEach { console ->
            assertTrue(console.id, console.cores.any { GraphicsSettings.find(it.id, GraphicsKind.RESOLUTION) != null })
        }
        // Every core of the catalog is a core the app plays.
        val cores = Console.entries.flatMap { it.cores }.map { it.id }.toSet()
        GraphicsSettings.ALL.forEach { assertTrue(it.core, it.core in cores) }
    }

    @Test fun aCoreListsItsSettingsInTheGroupsOrderAndArmOnlyOnesOnlyOnArm() {
        assertEquals(
            listOf(GraphicsKind.RESOLUTION, GraphicsKind.ANISOTROPIC, GraphicsKind.SHADER_COMPILATION, GraphicsKind.WIDESCREEN),
            GraphicsSettings.of("dolphin").map { it.kind },
        )
        GraphicsSettings.arm = false
        assertEquals(emptyList<GraphicsSetting>(), GraphicsSettings.of("pcsx_rearmed"))
        GraphicsSettings.arm = true
        assertEquals(listOf("pcsx_rearmed_neon_enhancement_enable"), GraphicsSettings.of("pcsx_rearmed").map { it.key })
        assertEquals(emptyList<GraphicsSetting>(), GraphicsSettings.of("melonds"))
        assertNull(GraphicsSettings.find("melonds", GraphicsKind.RESOLUTION))
    }

    @Test fun thePlayStationOnItsSoftwareCoreIsOfferedTheHardwareOne() {
        assertTrue(GraphicsSettings.psHardwareOffer(Console.PS, "mednafen_psx"))
        assertFalse(GraphicsSettings.psHardwareOffer(Console.PS, "mednafen_psx_hw"))
        assertFalse(GraphicsSettings.psHardwareOffer(Console.GC, "mednafen_psx"))
        assertTrue(GraphicsSettings.offered(Console.PS, "mednafen_psx"))
        assertTrue(GraphicsSettings.offered(Console.GC, "dolphin"))
        assertFalse(GraphicsSettings.offered(Console.FC, "nestopia"))
        assertTrue(Console.PS.cores.any { it.id == GraphicsSettings.PS_HW_CORE })
        // Never the default: the console's first core stays the software one.
        assertEquals("mednafen_psx", Console.PS.cores.first().id)
    }

    @Test fun theGamesValueWinsOverTheConsolesAndOnlyKnownValuesOfThisCoreCount() {
        val console = mapOf("dolphin_efb_scale" to "2", "dolphin_max_anisotropy" to "4", "gambatte_gb_colorization" to "GBC")
        val game = mapOf("dolphin_efb_scale" to "3", "dolphin_widescreen_hack" to "maybe", "ppsspp_internal_resolution" to "960x544")
        assertEquals(mapOf("dolphin_efb_scale" to "3", "dolphin_max_anisotropy" to "4"), GraphicsSettings.values("dolphin", console, game))
        assertEquals("dolphin_efb_scale = \"3\"\ndolphin_max_anisotropy = \"4\"\n", GraphicsSettings.lines("dolphin", console, game))
        // Another core keeps nothing of Dolphin's: a change of core carries nothing over.
        assertEquals(emptyMap<String, String>(), GraphicsSettings.values("azahar", console, game))
    }

    @Test fun nothingSetWritesNothing() {
        GraphicsSettings.ALL.map { it.core }.distinct().forEach { assertEquals("", GraphicsSettings.lines(it, emptyMap(), emptyMap())) }
    }

    @Test fun aResetDropsOnlyTheCoresGraphicsKeys() {
        val values = mapOf("dolphin_efb_scale" to "3", "reicast_threaded_rendering" to "disabled", "citra_resolution_factor" to "2")
        assertEquals(mapOf("reicast_threaded_rendering" to "disabled", "citra_resolution_factor" to "2"), GraphicsSettings.cleared("dolphin", values))
    }

    @Test fun theTestsCandidatesGoFromTheOriginalUpToTheScreen() {
        // A 1080p phone: Dolphin's 1x, 2x and 3x (for 1080p).
        assertEquals(listOf("1", "2", "3"), GraphicsSettings.candidates("dolphin", 1080).map { it.value })
        // A 1440p tablet, at most four, from the original up with none skipped: the test stops at the first short.
        assertEquals(listOf("1", "2", "3", "4"), GraphicsSettings.candidates("dolphin", 1440).map { it.value })
        assertEquals(listOf("480x272", "960x544", "1440x816", "1920x1088"), GraphicsSettings.candidates("ppsspp", 1440).map { it.value })
        // A screen higher than any: the four lowest.
        assertEquals(listOf("640x480", "1280x960", "1920x1440", "2560x1920"), GraphicsSettings.candidates("flycast", 4000).map { it.value })
        assertEquals(listOf("640x480", "1280x960"), GraphicsSettings.candidates("flycast", 600).map { it.value })
        // A Resolution that needs a restart, or none.
        assertEquals(emptyList<GraphicsChoice>(), GraphicsSettings.candidates("pcsx2", 1080))
        assertEquals(emptyList<GraphicsChoice>(), GraphicsSettings.candidates("melonds", 1080))
    }

    @Test fun screenNamesReadAsTheirHeight() {
        assertEquals(720, GraphicsSettings.screenLines("720p"))
        assertEquals(1080, GraphicsSettings.screenLines("1080p"))
        assertEquals(1440, GraphicsSettings.screenLines("1440p"))
        assertEquals(2160, GraphicsSettings.screenLines("4K"))
        assertNull(GraphicsSettings.screenLines(null))
    }

    @Test fun resolutionsReadAsMultiples() {
        val mupen = GraphicsSettings.find("mupen64plus_next_gles3", GraphicsKind.RESOLUTION)!!
        assertEquals("4.5", mupen.choice("1440x1080")!!.arg)
        assertEquals("1080p", mupen.choice("1440x1080")!!.screen)
        assertNull(mupen.choice("320x240")!!.arg)
        assertNull(mupen.choice("7x7"))
    }

    @Test fun valuesTravelThroughTheIntentAndBadTextReadsAsNone() {
        val values = mapOf("dolphin_efb_scale" to "3", "pcsx2_upscale_multiplier" to "1x (Native)")
        assertEquals(values, GraphicsExtras.decode(GraphicsExtras.encode(values)))
        assertEquals(emptyMap<String, String>(), GraphicsExtras.decode(null))
        assertEquals(emptyMap<String, String>(), GraphicsExtras.decode("{"))
    }
}
