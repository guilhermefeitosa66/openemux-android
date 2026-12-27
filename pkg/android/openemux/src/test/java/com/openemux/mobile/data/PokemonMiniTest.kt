package com.openemux.mobile.data

import com.openemux.mobile.data.carryover.EsDeSystems
import com.openemux.mobile.launch.SkinBinds
import com.openemux.mobile.launch.missingBios
import com.openemux.mobile.netplay.Netplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.runBlocking
import java.nio.file.Files

/** The Pokémon Mini on PokeMini (issue 1512): the console, its rules carried over from the Game Boy, and its art. */
class PokemonMiniTest {
    private val mini = Console.POKEMINI

    @Test fun theConsoleIsDeclaredWithItsCoreCoversAndScreen() {
        assertEquals("POKEMINI", mini.id)
        assertEquals("Pokémon Mini", mini.displayName)
        assertEquals("MINI", mini.short)
        assertEquals("MINI - Pokémon Mini", mini.fullName)
        assertEquals(setOf("min"), mini.extensions)
        assertEquals("Nintendo_-_Pokemon_Mini", mini.artworkDir)
        assertEquals(listOf("pokemini"), mini.cores.map { it.id })
        assertEquals("pokemini_libretro_android.so", mini.core(null).fileName)
        assertEquals(211, mini.screenScraperId)
        // The 96 x 64 LCD, with the small handhelds' shader.
        assertEquals(3f / 2f, mini.gameAspect, 0.0001f)
        assertEquals(Console.GB.defaultShader, mini.defaultShader)
        assertNotNull(mini.icon)
        assertEquals(mini, Console.byId("POKEMINI"))
    }

    @Test fun aMinFileIsAPokemonMiniGameAndNothingElse() {
        assertEquals(listOf(mini), Console.forExtension("min"))
        assertEquals(listOf(mini), Console.forExtension("MIN"))
    }

    @Test fun itsCartridgeFrameHoldsALabel() {
        val frame = mini.frame!!
        assertEquals("cart_pokemini", frame.name)
        assertFalse(frame.cover)
        assertTrue(mini.usesLabels)
        assertEquals(180f / 200f, frame.aspect, 0.0001f)
        // The label window sits inside the frame.
        with(frame.label) { assertTrue(left > 0f && top > 0f && left + width < 1f && top + height < 1f) }
    }

    @Test fun theFrameComesInEveryColourAndClear() {
        val drawables = File("src/main/res/drawable-nodpi")
        assertTrue(File(drawables, "cart_pokemini.webp").isFile)
        CART_COLORS.filter { it.id != "default" }.forEach {
            assertTrue(it.id, File(drawables, "cart_pokemini_${it.id}.webp").isFile)
        }
        assertTrue(File(drawables, "console_pokemini.png").isFile)
    }

    @Test fun itsBiosIsOptionalSoAGameStartsWithoutOne() {
        val defs = KNOWN_BIOS.filter { it.console == mini }
        assertEquals(listOf(listOf("bios.min")), defs.map { it.files })
        assertFalse(defs.single().required)
        val system = Files.createTempDirectory("pokemini-system").toFile()
        try {
            assertNull(missingBios(mini, system))
        } finally {
            system.deleteRecursively()
        }
    }

    @Test fun achievementsHashTheWholeFileAsOnTheGameBoy() {
        assertEquals(24, CheevosHash.RA_CONSOLE_IDS["POKEMINI"])
        assertTrue(CheevosHash.isSupported("POKEMINI"))
        val rom = File.createTempFile("synthetic", ".min")
        try {
            // A made-up file: a few bytes of filler, never a game.
            val bytes = ByteArray(4096) { (it % 7).toByte() }
            rom.writeBytes(bytes)
            assertEquals(CheevosHash.md5Hex(bytes), CheevosHash.gameHash(rom, "POKEMINI", mini.extensions))
        } finally {
            rom.delete()
        }
    }

    @Test fun noCheatsAndNoNetplay() {
        assertFalse(Cheats.offered(mini))
        assertTrue(Cheats.offered(Console.GB))
        assertFalse(Netplay.offered(mini))
    }

    @Test fun pokeMiniKeepsItsSaveAsAnEepromFile() {
        assertEquals("eep", GameFiles.defaultSuffix(mini.cores.single()))
        assertEquals("srm", GameFiles.defaultSuffix(Console.GB.cores.first()))
        assertTrue(GameFiles.importSupported(mini))
        assertEquals(8_192L..8_192L, GameFiles.SIZE_RANGES[mini])
    }

    @Test fun carryOverAndCoversKnowIt() {
        assertEquals(mini, EsDeSystems.consoleOf("pokemini"))
        assertEquals(0.98f, mini.coverAspect, 0.0001f)
        val titles = Covers.readTitles(mini) { File("src/main/assets/covers/covers_pokemini.txt").inputStream() }
        assertTrue(titles.isNotEmpty())
        assertTrue(titles.all { "/" !in it })
    }

    @Test fun theSkinsButtonsPressWhatPokeMiniReads() {
        // PokeMini: C on R, the shock sensor on L, Power on Select; A and B where they are.
        assertEquals("r", SkinBinds.bind(mini, "c", false))
        assertEquals("l", SkinBinds.bind(mini, "shake", false))
        assertEquals("select", SkinBinds.bind(mini, "power", false))
        assertEquals("a", SkinBinds.bind(mini, "a", false))
        assertEquals("b", SkinBinds.bind(mini, "b", false))
        // Elsewhere Power and Shake press nothing.
        assertNull(SkinBinds.bind(Console.GB, "power", false))
        assertNull(SkinBinds.bind(Console.GB, "shake", false))
        assertTrue("power" in SkinBinds.NAMES && "shake" in SkinBinds.NAMES)
        assertEquals(BindWords.Name("Power"), SkinTry.words("power"))
        assertEquals(BindWords.Name("Shake"), SkinTry.words("shake"))
    }

    @Test fun theDrawnSkinHasEveryButton() {
        val skin = mini.skin
        val face = skin.clusters.filterIsInstance<SkinCluster.Face>().single()
        assertEquals(listOf("b", "a", "r"), face.buttons.map { it.bind })
        assertEquals(listOf("B", "A", "C"), face.buttons.map { it.label })
        assertEquals(face.buttons.size, face.slots.size)
        assertEquals(listOf("select", "l"), skin.pills.map { it.bind })
        assertTrue(skin.clusters.any { it is SkinCluster.DPad })
    }

    @Test fun aBiosFileAmongTheGamesIsNoGame() {
        // bios.min has the games' extension: named as the BIOS, it is not a game, whatever its case.
        assertFalse(isGame(mini, "bios.min"))
        assertFalse(isGame(mini, "BIOS.MIN"))
        assertTrue(isGame(mini, "Tide Racer (World).min"))
        // Another console's BIOS name is that console's business only.
        assertTrue(isGame(Console.GB, "bios.min"))
        val root = Files.createTempDirectory("pokemini-scan").toFile()
        try {
            val paths = Paths(File(root, "external"), File(root, "internal"))
            paths.roms(mini).mkdirs()
            // Made-up files: a few bytes of filler, never a game or a BIOS.
            File(paths.roms(mini), "Tide Racer (World).min").writeBytes(ByteArray(64))
            File(paths.roms(mini), "bios.min").writeBytes(ByteArray(64))
            val library = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)
            runBlocking { library.scan() }
            assertEquals(listOf("Tide Racer (World).min"), library.roms.value.filter { it.console == mini }.map { it.file.name })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun pokeMiniSendsTheLcdAsItIsForTheShader() {
        // At 1x the core turns its own dot-matrix filter off; the "dot" shader draws the grid once.
        assertEquals("pokemini_video_scale = \"1x\"\n", ConsoleOptions.lines(mini, "pokemini", emptyMap()))
        assertEquals("dot", mini.defaultShader)
    }
}
