package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The one console order of every list (issue 1421, the desktop's issue 1420): grouped by maker, Nintendo, Sega, Sony,
 * Arcade, NEC, SNK, Bandai, Atari, then the others; home consoles then handhelds, each in release order. The list
 * below is the desktop's test's, so both apps show the same order.
 */
class ConsoleOrderTest {
    private lateinit var root: File

    @Before fun setUp() {
        root = Files.createTempDirectory("console-order").toFile()
        File(root, "external").mkdirs()
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() =
        Library(Paths(File(root, "external"), File(root, "internal")), { true }, storageRetryMs = 0, metaDebounceMs = 0)

    @Test fun everyConsoleIsInTheCanonicalOrder() {
        assertEquals(CANONICAL, Console.entries.map { it.id })
    }

    @Test fun withNoShelfOrderTheShelfIsCanonical() {
        assertEquals(CANONICAL, library().orderedConsoles(emptyList()).map { it.id })
    }

    @Test fun aShelfOrderComesFirstAndTheRestFollowTheCanonicalOrder() {
        val ordered = library().orderedConsoles(listOf("GBA", "PS2", "NOPE", "GBA")).map { it.id }
        assertEquals(listOf("GBA", "PS2") + (CANONICAL - setOf("GBA", "PS2")), ordered)
    }

    @Test fun anAmbiguousExtensionKeepsItsDefaultConsole() {
        // The first choice of each shared extension comes from the preferred lists, not from the declaration order,
        // so reordering the consoles changed no import default.
        val firsts = mapOf(
            "bin" to "MD", "rom" to "A2600", "iso" to "PS", "chd" to "PS", "cue" to "PS",
            "cso" to "PSP", "m3u" to "DC", "pbp" to "PS", "md" to "MD", "rvz" to "GC", "wia" to "GC", "ciso" to "GC",
        )
        val shared = Console.entries.flatMap { it.extensions }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        assertEquals(firsts.keys, shared)
        firsts.forEach { (ext, id) -> assertEquals(ext, id, Console.forExtension(ext).first().id) }
    }

    @Test fun theRestOfAnAmbiguousExtensionFollowsTheCanonicalOrder() {
        // "rom": the preferred four, then the Atari 5200 in its place.
        assertEquals(listOf("A2600", "CV", "INTV", "O2", "A5200"), Console.forExtension("rom").map { it.id })
        val rest = Console.forExtension("bin").drop(6).map { it.id }
        assertEquals(CANONICAL.filter { it in rest }, rest)
    }

    private companion object {
        val CANONICAL = listOf(
            // Nintendo
            "FC", "FDS", "SFC", "N64", "GC", "WII", "GB", "VB", "GBC", "GBA", "POKEMINI", "NDS", "N3DS",
            // Sega
            "SG1000", "SMS", "MD", "MCD", "S32X", "SATURN", "DC", "GG",
            // Sony
            "PS", "PS2", "PSP",
            "ARCADE",
            // NEC
            "PCE", "PCECD",
            // SNK
            "NGP",
            // Bandai
            "WS",
            // Atari
            "A2600", "A5200", "A7800", "LYNX",
            // Others
            "O2", "INTV", "CV", "VECTREX",
        )
    }
}
