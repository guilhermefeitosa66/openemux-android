package com.openemux.mobile.data

import org.junit.Assert.assertEquals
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
}
