package com.openemux.mobile.data

import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The console's core options (issue 1146): Game Boy colors and Flycast's threaded rendering. */
class ConsoleOptionsTest {
    @Test fun eachConsoleOffersItsOwn() {
        assertEquals(listOf(ConsoleOptions.GB_COLORS), ConsoleOptions.of(Console.GB))
        assertEquals(listOf(ConsoleOptions.DC_THREADED), ConsoleOptions.of(Console.DC))
        assertEquals(emptyList<ConsoleOption>(), ConsoleOptions.of(Console.SFC))
    }

    @Test fun theDefaultsAreWrittenUntilThePlayerChanges() {
        assertEquals("gambatte_gb_colorization = \"disabled\"\n", ConsoleOptions.lines(Console.GB, "gambatte", emptyMap()))
        // One memory card per game (issue 1260): written whatever the console's settings say.
        assertEquals(
            "reicast_threaded_rendering = \"enabled\"\nreicast_per_content_vmus = \"VMU A1\"\n",
            ConsoleOptions.lines(Console.DC, "flycast", emptyMap()),
        )
        assertEquals(
            "gambatte_gb_colorization = \"SGB\"\n",
            ConsoleOptions.lines(Console.GB, "gambatte", mapOf("gambatte_gb_colorization" to "SGB")),
        )
    }

    @Test fun anotherCoreOrAnUnknownValueIsNotPassedOn() {
        // mGBA has no such option: nothing is written for it.
        assertEquals("", ConsoleOptions.lines(Console.GB, "mgba", mapOf("gambatte_gb_colorization" to "GBC")))
        assertEquals(
            "gambatte_gb_colorization = \"disabled\"\n",
            ConsoleOptions.lines(Console.GB, "gambatte", mapOf("gambatte_gb_colorization" to "internal")),
        )
        assertEquals("disabled", ConsoleOptions.DC_THREADED.valid("disabled"))
        assertEquals("enabled", ConsoleOptions.DC_THREADED.valid(null))
    }

    @Test fun theSettingsKeepTheOptions() {
        val s = ConsoleSettings("gambatte", "none", options = mapOf("gambatte_gb_colorization" to "GBC"))
        assertEquals(s, ConsoleSettings.fromJson(s.toJson()))
        val plain = ConsoleSettings("gambatte", "none")
        assertEquals(false, plain.toJson().has("options"))
        assertEquals(plain, ConsoleSettings.fromJson(plain.toJson()))
    }

    @Test fun theNewConsolesAreTheDesktops() {
        assertEquals("flycast", Console.DC.cores.single().id)
        assertEquals(23, Console.DC.screenScraperId)
        assertEquals(75, Console.ARCADE.screenScraperId)
        assertEquals("FBNeo_-_Arcade_Games", Console.ARCADE.artworkDir)
        assertEquals(true, Console.ARCADE.keepsFiles)
        assertEquals(false, Console.DC.keepsFiles)
        assertEquals(Console.PS, Console.forExtension("cue").first())
        assertEquals(listOf(Console.DC), Console.forExtension("gdi"))
    }

    @Test fun theThreeDsPlaysOnAzaharWithItsCStickAndTheGlDriver() {
        // Issue 1391: the C-stick alone on the right stick, so R3 steps the screens; GL like every other console.
        assertEquals(
            "citra_analog_function = \"c_stick\"\ncitra_graphics_api = \"OpenGL\"\n",
            ConsoleOptions.lines(Console.N3DS, "azahar", emptyMap()),
        )
        assertEquals(emptyList<ConsoleOption>(), ConsoleOptions.of(Console.N3DS))
        val azahar = Console.N3DS.cores.single()
        assertEquals("azahar", azahar.id)
        // Azahar's Android build has no _android suffix on the buildbot.
        assertEquals("azahar_libretro.so", azahar.fileName)
        assertEquals("desmume_libretro_android.so", Console.NDS.cores.first().fileName)
        assertEquals(17, Console.N3DS.screenScraperId)
        assertEquals("Nintendo_-_Nintendo_3DS", Console.N3DS.artworkDir)
        for (ext in listOf("3ds", "cci", "cxi", "3dsx", "zcci", "zcxi", "z3dsx")) assertEquals(listOf(Console.N3DS), Console.forExtension(ext))
        // Encrypted installs and bare executables are not games the core opens.
        for (ext in listOf("cia", "app", "elf", "axf")) assertEquals(false, Console.N3DS in Console.forExtension(ext))
    }

    @Test fun theThreeDsOffersNoCheatsNetplayOrAchievements() {
        assertEquals(false, Cheats.offered(Console.N3DS))
        assertEquals(true, Cheats.offered(Console.NDS))
        // Off for this console (issue 1391): Azahar has no netplay, and no hash is computed for RetroAchievements.
        assertEquals(false, com.openemux.mobile.netplay.Netplay.offered(Console.N3DS))
        assertEquals(false, CheevosHash.isSupported("N3DS"))
    }

    @Test fun thePs2PlaysOnPcsx2OnTheGlDriver() {
        // Issue 1414: "Auto" would follow RetroArch's preferred context; OpenGL keeps it on the gl driver.
        assertEquals("pcsx2_renderer = \"OpenGL\"\n", ConsoleOptions.lines(Console.PS2, "pcsx2", emptyMap()))
        assertEquals(emptyList<ConsoleOption>(), ConsoleOptions.of(Console.PS2))
        val pcsx2 = Console.PS2.cores.single()
        assertEquals("pcsx2", pcsx2.id)
        assertEquals("pcsx2_libretro_android.so", pcsx2.fileName)
        assertEquals(R.string.data_core_pcsx2, pcsx2.description)
        assertEquals(58, Console.PS2.screenScraperId)
        assertEquals("Sony_-_PlayStation_2", Console.PS2.artworkDir)
        assertEquals("PlayStation 2", Console.PS2.displayName)
        assertEquals(Console.PS2, Console.byId("PS2"))
        assertEquals(R.drawable.console_ps2, Console.PS2.icon)
    }

    @Test fun ps2DiscsAreAskedAboutAfterThePlayStationsOwn() {
        // Every PS2 extension is another console's too: the import asks, PS1 first where both take it (issue 1414).
        for (ext in listOf("iso", "chd", "cue", "bin")) {
            val consoles = Console.forExtension(ext)
            assertTrue(ext, Console.PS2 in consoles)
            assertTrue(ext, consoles.indexOf(Console.PS) < consoles.indexOf(Console.PS2))
        }
        assertEquals(listOf(Console.PSP, Console.PS2), Console.forExtension("cso"))
        assertEquals(listOf(Console.DC, Console.PS2), Console.forExtension("m3u"))
        // Left out on purpose: generic or rare (the parent plan).
        for (ext in listOf("elf", "gz", "img", "dump", "zso", "mdf", "nrg")) assertFalse(ext, Console.PS2 in Console.forExtension(ext))
    }

    @Test fun thePs2OffersNoCheatsNetplayOrAchievements() {
        assertEquals(false, Cheats.offered(Console.PS2))
        assertEquals(false, com.openemux.mobile.netplay.Netplay.offered(Console.PS2))
        assertEquals(false, CheevosHash.isSupported("PS2"))
    }
}
