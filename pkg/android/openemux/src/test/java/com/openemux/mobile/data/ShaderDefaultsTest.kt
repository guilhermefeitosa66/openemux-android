package com.openemux.mobile.data

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The LCD-era consoles start with no shader, and an install upgraded from the old defaults moves to it once (issue 1550). */
class ShaderDefaultsTest {
    private lateinit var root: File
    private lateinit var paths: Paths

    @Before fun setUp() {
        root = Files.createTempDirectory("shader-defaults").toFile()
        paths = Paths(File(root, "external"), File(root, "internal"))
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun library() = Library(paths, { true }, storageRetryMs = 0, metaDebounceMs = 0)

    private val clean = listOf(Console.GC, Console.WII, Console.N3DS, Console.DC, Console.PSP, Console.PS2)

    private fun settings(core: String, shader: String) = ConsoleSettings(core = core, shader = shader, color = "red")

    /** A meta.json as a build before issue 1550 wrote it: no migration flag. */
    private fun writeOldMeta(consoles: Map<String, ConsoleSettings>, romShader: String? = null, flag: Boolean = false) {
        val json = JSONObject()
        json.put("roms", JSONObject().apply {
            if (romShader != null) put("N3DS/game.3ds", JSONObject().apply { put("fav", false); put("shader", romShader) })
        })
        json.put("consoles", JSONObject().apply { consoles.forEach { (k, c) -> put(k, c.toJson()) } })
        if (flag) json.put("shaderDefaultsMigrated", true)
        paths.meta.parentFile?.mkdirs()
        paths.meta.writeText(json.toString())
    }

    @Test fun theLcdEraConsolesDefaultToNoShader() {
        clean.forEach { assertEquals(it.id, "none", it.defaultShader) }
    }

    @Test fun theOtherConsolesKeepTheirDefaults() {
        assertEquals("geom", Console.FC.defaultShader)
        assertEquals("geom", Console.SFC.defaultShader)
        assertEquals("geom", Console.PS.defaultShader)
        assertEquals("dot", Console.GBA.defaultShader)
        assertEquals("sharp", Console.NDS.defaultShader)
    }

    @Test fun anUntouchedConsoleFollowsTheNewDefault() {
        val lib = library()
        clean.forEach { assertEquals(it.id, "none", lib.consoleSettings(it).shader) }
        val rom = Rom("GC/game.iso", Console.GC, File(root, "game.iso"), "game")
        assertEquals("none", lib.effectiveShader(rom).id)
    }

    @Test fun aSavedOldDefaultMovesToNone() {
        writeOldMeta(mapOf(
            "GC" to settings("dolphin", "geom"),
            "N3DS" to settings("azahar", "sharp"),
            "PSP" to settings("ppsspp", "sharp"),
        ))
        val lib = library()
        assertEquals("none", lib.consoleSettings(Console.GC).shader)
        assertEquals("none", lib.consoleSettings(Console.N3DS).shader)
        assertEquals("none", lib.consoleSettings(Console.PSP).shader)
        // The rest of the console's settings stays as saved.
        assertEquals("red", lib.consoleSettings(Console.GC).color)
        assertTrue(lib.meta.value.shaderDefaultsMigrated)
    }

    @Test fun aShaderOtherThanTheOldDefaultIsThePlayersAndStays() {
        writeOldMeta(mapOf(
            "GC" to settings("dolphin", "zfast"),
            "N3DS" to settings("azahar", "geom"),
            "PSP" to settings("ppsspp", "dot"),
            // Other consoles' saved geom and sharp are their own default, not one that changed.
            "SFC" to settings("snes9x", "geom"),
            "NDS" to settings("desmume", "sharp"),
        ))
        val lib = library()
        assertEquals("zfast", lib.consoleSettings(Console.GC).shader)
        assertEquals("geom", lib.consoleSettings(Console.N3DS).shader)
        assertEquals("dot", lib.consoleSettings(Console.PSP).shader)
        assertEquals("geom", lib.consoleSettings(Console.SFC).shader)
        assertEquals("sharp", lib.consoleSettings(Console.NDS).shader)
    }

    @Test fun aGamesOwnShaderIsKept() {
        writeOldMeta(mapOf("N3DS" to settings("azahar", "sharp")), romShader = "sharp")
        val lib = library()
        assertEquals("none", lib.consoleSettings(Console.N3DS).shader)
        assertEquals("sharp", lib.meta.value.roms["N3DS/game.3ds"]?.shader)
    }

    @Test fun theMigrationIsWrittenAndRunsOnce() {
        writeOldMeta(mapOf("GC" to settings("dolphin", "geom")))
        val lib = library()
        // The player picks the old default again: it is a choice now, and a restart keeps it.
        lib.updateConsole(Console.GC) { it.copy(shader = "geom") }
        assertTrue(JSONObject(paths.meta.readText()).optBoolean("shaderDefaultsMigrated"))
        assertEquals("geom", library().consoleSettings(Console.GC).shader)
    }

    @Test fun aMetaAlreadyMigratedIsLeftAsIs() {
        writeOldMeta(mapOf("GC" to settings("dolphin", "geom")), flag = true)
        assertEquals("geom", library().consoleSettings(Console.GC).shader)
    }

    @Test fun aFreshInstallIsMigratedFromTheStart() {
        val lib = library()
        assertTrue(lib.meta.value.shaderDefaultsMigrated)
        // A pick of CRT Geom made before anything else was ever saved survives a restart.
        lib.updateConsole(Console.GC) { it.copy(shader = "geom") }
        assertEquals("geom", library().consoleSettings(Console.GC).shader)
    }

    @Test fun anUnreadableMetaCountsAsMigrated() {
        paths.meta.parentFile?.mkdirs()
        paths.meta.writeText("{not json")
        assertTrue(library().meta.value.shaderDefaultsMigrated)
    }

    @Test fun theTransformIsPureAndIdempotent() {
        val old = Meta(consoles = mapOf("PSP" to settings("ppsspp", "sharp")))
        assertFalse(old.shaderDefaultsMigrated)
        val once = old.withShaderDefaultsMigrated()
        assertEquals("none", once.consoles["PSP"]?.shader)
        assertEquals(once, once.withShaderDefaultsMigrated())
        assertNull(once.consoles["GC"])
        assertEquals("sharp", old.consoles["PSP"]?.shader)
    }
}
