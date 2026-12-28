package com.openemux.mobile.data

import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

/** The console's core options (issue 1146): Game Boy colors and Flycast's threaded rendering. */
class ConsoleOptionsTest {
    private var games = WiiGames.EMPTY

    // Automatic reads the app's own table (issue 1519), as a launch does.
    @Before fun readTheWiiGames() {
        games = WiiGames.current
        WiiGames.current = WiiGames.parse(java.io.File("src/main/assets/${WiiGames.ASSET}").readText())
    }

    @After fun forgetTheWiiGames() {
        WiiGames.current = games
    }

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

    @Test fun theWiiPlaysOnTheGameCubesDolphin() {
        val dolphin = Console.WII.cores.single()
        assertEquals("dolphin", dolphin.id)
        assertEquals(Console.GC.cores.single(), dolphin)
        assertEquals(16, Console.WII.screenScraperId)
        assertEquals("Nintendo_-_Wii", Console.WII.artworkDir)
        assertEquals("Nintendo Wii", Console.WII.displayName)
        assertEquals("Wii", Console.WII.short)
        assertEquals(Console.WII, Console.byId("WII"))
        assertEquals(R.drawable.console_wii, Console.WII.icon)
        assertEquals(setOf("wbfs", "iso", "rvz", "wia", "ciso"), Console.WII.extensions)
        // No .wad (a channel goes through the NAND) and no .m3u, as for the GameCube.
        assertFalse(Console.WII in Console.forExtension("wad"))
        assertFalse(Console.WII in Console.forExtension("m3u"))
        assertTrue("wia" in Console.GC.extensions)
    }

    @Test fun theWiiControllerIsAPortDeviceAutomaticByDefault() {
        assertEquals(listOf(ConsoleOptions.WII_CONTROLLER), ConsoleOptions.of(Console.WII))
        // Automatic, then the core's own ids (dolphin's Input.cpp): Nunchuk, sideways, upright, Classic, GameCube controller.
        assertEquals(listOf("auto", "769", "513", "1", "1025", "1537"), ConsoleOptions.WII_CONTROLLER.choices.map { it.first })
        assertEquals("auto", ConsoleOptions.WII_CONTROLLER.default)
        // Automatic writes a device, never "auto": the Nunchuk for a game it does not know or could not read...
        assertEquals(mapOf("input_libretro_device_p1" to "769"), ConsoleOptions.configKeys(Console.WII, "dolphin", emptyMap()))
        assertEquals(mapOf("input_libretro_device_p1" to "769"), ConsoleOptions.configKeys(Console.WII, "dolphin", emptyMap(), "RMGE01"))
        // ...and the remote on its side for a game played that way (New Super Mario Bros. Wii, the maintainer's QA).
        assertEquals(mapOf("input_libretro_device_p1" to "513"), ConsoleOptions.configKeys(Console.WII, "dolphin", emptyMap(), "SMNE01"))
        // A device picked by hand is kept whatever the game.
        assertEquals(
            mapOf("input_libretro_device_p1" to "769"),
            ConsoleOptions.configKeys(Console.WII, "dolphin", mapOf("input_libretro_device_p1" to "769"), "SMNE01"),
        )
        assertEquals(
            mapOf("input_libretro_device_p1" to "1025"),
            ConsoleOptions.configKeys(Console.WII, "dolphin", mapOf("input_libretro_device_p1" to "1025")),
        )
        // An id the core does not publish falls back to the default, Automatic.
        assertEquals(
            mapOf("input_libretro_device_p1" to "513"),
            ConsoleOptions.configKeys(Console.WII, "dolphin", mapOf("input_libretro_device_p1" to "1281"), "SUKE01"),
        )
        // Never in the core options file, and nothing for another console or core.
        assertEquals("", ConsoleOptions.lines(Console.WII, "dolphin", mapOf("input_libretro_device_p1" to "513")))
        assertEquals(emptyMap<String, String>(), ConsoleOptions.configKeys(Console.GC, "dolphin", emptyMap()))
        assertEquals(emptyMap<String, String>(), ConsoleOptions.configKeys(Console.WII, "other", emptyMap()))
        assertEquals(emptyMap<String, String>(), ConsoleOptions.configKeys(Console.DC, "flycast", emptyMap()))
    }

    @Test fun theWiiRemotePointsWithTheRightStickOnAGamepadAndATouchOnTheSkin() {
        assertEquals("dolphin_ir_mode = \"1\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", gamepad = true))
        assertEquals("dolphin_ir_mode = \"2\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", gamepad = false))
        assertEquals("", ConsoleOptions.pointerLines(Console.GC, "dolphin", gamepad = false))
        assertEquals("", ConsoleOptions.pointerLines(Console.WII, "other", gamepad = false))
        // The right stick points only for a Wii Remote: a Classic Controller's right stick stays its own.
        val key = ConsoleOptions.WII_CONTROLLER.key
        for (remote in listOf("769", "513", "1")) {
            assertEquals(remote, "dolphin_ir_mode = \"1\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", true, mapOf(key to remote)))
        }
        assertEquals("dolphin_ir_mode = \"2\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", true, mapOf(key to "1025")))
        assertEquals("dolphin_ir_mode = \"2\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", false, mapOf(key to "769")))
        // An unknown value falls back to the default, Automatic, which is a Wii Remote for every game.
        assertEquals("dolphin_ir_mode = \"1\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", true, mapOf(key to "9999")))
        assertEquals("dolphin_ir_mode = \"1\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", true, emptyMap(), "SMNE01"))
    }

    @Test fun aGamesOwnChoiceComesBeforeTheConsoles() {
        val key = ConsoleOptions.WII_CONTROLLER.key
        // Picked in game (issue 1519): the game's own device, whatever the console's setting says.
        assertEquals("1537", ConsoleOptions.wiiDevice(Console.WII, "dolphin", mapOf(key to "769"), "RSBE01", "1537"))
        assertEquals(
            mapOf(key to "1025"), ConsoleOptions.configKeys(Console.WII, "dolphin", mapOf(key to "769"), "SMNE01", "1025"),
        )
        // Automatic picked in game is Automatic for that game, even when the console holds a device.
        assertEquals("513", ConsoleOptions.wiiDevice(Console.WII, "dolphin", mapOf(key to "769"), "SUKE01", "auto"))
        assertEquals("auto", ConsoleOptions.wiiChoice(mapOf(key to "769"), "auto"))
        // No choice, or one that is none: the console's.
        assertEquals("769", ConsoleOptions.wiiChoice(mapOf(key to "769"), null))
        assertEquals("769", ConsoleOptions.wiiChoice(mapOf(key to "769"), "2049"))
        assertEquals("auto", ConsoleOptions.wiiChoice(emptyMap(), null))
        // The pointer follows the game's own device: the GameCube controller has no Wii Remote to point with.
        assertEquals("dolphin_ir_mode = \"2\"\n", ConsoleOptions.pointerLines(Console.WII, "dolphin", true, emptyMap(), "SMNE01", "1537"))
        assertEquals("1", ConsoleOptions.pointerMode(true, "513"))
        assertEquals("2", ConsoleOptions.pointerMode(true, "1025"))
        assertEquals("2", ConsoleOptions.pointerMode(false, "769"))
    }

    @Test fun theWiiDeviceIsResolvedOnlyForTheWiiOnDolphin() {
        assertEquals("513", ConsoleOptions.wiiDevice(Console.WII, "dolphin", emptyMap(), "SMNP01"))
        assertEquals("769", ConsoleOptions.wiiDevice(Console.WII, "dolphin", emptyMap(), null))
        assertEquals("1", ConsoleOptions.wiiDevice(Console.WII, "dolphin", mapOf(ConsoleOptions.WII_CONTROLLER.key to "1"), "SMNP01"))
        assertEquals(null, ConsoleOptions.wiiDevice(Console.GC, "dolphin", emptyMap(), "SMNP01"))
        assertEquals(null, ConsoleOptions.wiiDevice(Console.WII, "other", emptyMap(), "SMNP01"))
    }

    @Test fun theWiiOffersNoCheatsNetplayAchievementsBiosOrSaveImport() {
        assertEquals(false, Cheats.offered(Console.WII))
        assertEquals(false, com.openemux.mobile.netplay.Netplay.offered(Console.WII))
        assertEquals(false, CheevosHash.isSupported("WII"))
        assertEquals(emptyList<BiosDef>(), KNOWN_BIOS.filter { it.console == Console.WII })
        assertEquals(false, GameFiles.importSupported(Console.WII))
        assertEquals(0.71f, Console.WII.coverAspect, 0.001f)
    }
}
