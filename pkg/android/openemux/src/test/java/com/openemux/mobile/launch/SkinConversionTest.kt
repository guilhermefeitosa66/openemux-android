package com.openemux.mobile.launch

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.SkinForm
import com.openemux.mobile.data.SkinFormat
import com.openemux.mobile.data.SkinLayoutId
import com.openemux.mobile.data.SkinStore
import com.openemux.mobile.data.SkinStoreException
import com.openemux.mobile.data.SkinVariant
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * "Create copy and edit" (issue 783): which bundled skins can be made into the player's own today (the packages in
 * OpenEmux's format), and every one of those copied reads back with the same layouts, elements and files.
 */
class SkinConversionTest {
    private val assets = File("src/main/assets")
    private lateinit var base: File
    private lateinit var store: SkinStore

    @Before fun setUp() {
        base = Files.createTempDirectory("skin-conversion").toFile()
        store = SkinStore(base)
    }

    @After fun tearDown() {
        base.deleteRecursively()
    }

    private fun lister(vararg folders: Pair<String, Array<String>>): (String) -> Array<String>? = folders.toMap()::get

    @Test fun aPackageInOpenEmuxsFormatCanBeConverted() {
        val list = lister("skins" to arrayOf("GG.zip", "SFC.deltaskin"), "skins/dark" to arrayOf("GG.zip"))
        assertEquals(SkinConversion.Kind.OPENEMUX, SkinConversion.kind(list, Console.GG, SkinVariant.CONSOLE))
        assertEquals(SkinConversion.Kind.OPENEMUX, SkinConversion.kind(list, Console.GG, SkinVariant.DARK))
    }

    @Test fun aBundledFileNotInOpenEmuxsFormatIsNoCopy() {
        // Issue 808: the app ships no Delta/Manic package any more; one in its assets would be offered no copy.
        val list = lister("skins" to arrayOf("SFC.deltaskin", "GB.manicskin", "N64.txt"))
        assertNull(SkinConversion.kind(list, Console.SFC, SkinVariant.CONSOLE))
        assertNull(SkinConversion.kind(list, Console.GB, SkinVariant.CONSOLE))
        assertNull(SkinConversion.kind(list, Console.N64, SkinVariant.CONSOLE))
        assertNull(SkinConversion.kind(File("Mine.MANICSKIN")))
        assertNull(SkinConversion.kind(File("notes.txt")))
        assertEquals(SkinConversion.Kind.OPENEMUX, SkinConversion.kind(File("NDS.zip")))
    }

    @Test fun aConsoleWithNoPackageConvertsItsDrawnSkin() {
        val list = lister("skins" to arrayOf("SFC.deltaskin"))
        assertEquals(SkinConversion.Kind.DRAWN, SkinConversion.kind(list, Console.O2, SkinVariant.CONSOLE))
        assertEquals(SkinConversion.Kind.DRAWN, SkinConversion.kind(list, Console.O2, SkinVariant.DARK))
        assertEquals(SkinConversion.Kind.DRAWN, SkinConversion.kind(lister(), Console.GG, SkinVariant.CONSOLE))
    }

    @Test fun aVariantWithNoPackageOfItsOwnFollowsTheConsolesOwn() {
        val list = lister("skins" to arrayOf("GG.zip"), "skins/dark" to arrayOf("FC.deltaskin"))
        assertEquals(SkinConversion.Kind.OPENEMUX, SkinConversion.kind(list, Console.GG, SkinVariant.RED))
        assertEquals(SkinConversion.Kind.OPENEMUX, SkinConversion.kind(list, Console.GG, SkinVariant.DARK))
        // The variant's own package wins over the console's, whatever its format.
        val delta = lister("skins" to arrayOf("FC.zip"), "skins/red" to arrayOf("FC.deltaskin"))
        assertNull(SkinConversion.kind(delta, Console.FC, SkinVariant.RED))
    }

    @Test fun theAppsOwnAssetsAnswerForEveryConsole() {
        val list = { dir: String -> File(assets, dir).list() }
        fun kind(k: SkinConversion.Kind) = Console.entries.filter { SkinConversion.kind(list, it, SkinVariant.CONSOLE) == k }.map { it.id }.sorted()
        // Issue 770 shipped eight consoles in OpenEmux's format, issue 771 seven more, issue 772 the four with a keypad,
        // issue 806 the eleven single-screen consoles that shipped Delta/Manic packages, issue 808 the DS, issue 1146
        // the Dreamcast and Arcade, issue 1391 the 3DS, issue 1414 the PS2, issue 1511 the Wii, issue 1512 the Pokémon Mini.
        assertEquals(
            listOf(
                "A2600", "A5200", "A7800", "ARCADE", "CV", "DC", "FC", "FDS", "GB", "GBA", "GBC", "GC", "GG", "INTV", "LYNX", "MCD", "MD", "N3DS", "N64",
            "NDS", "NGP", "O2", "PCE", "PCECD", "POKEMINI", "PS", "PS2", "PSP", "S32X", "SATURN", "SFC", "SG1000", "SMS", "VB", "VECTREX", "WII", "WS",
            ),
            kind(SkinConversion.Kind.OPENEMUX),
        )
        // Every variant of each has the same kind, its own package or the console's.
        for (console in Console.entries) {
            val k = SkinConversion.kind(list, console, SkinVariant.CONSOLE)
            for (variant in SkinVariant.entries) assertEquals("${console.id} ${variant.id}", k, SkinConversion.kind(list, console, variant))
        }
        // Issue 798's drawn copy was for those four; with their packages no bundled console is left on the drawn skin.
        assertEquals(emptyList<String>(), kind(SkinConversion.Kind.DRAWN))
    }

    @Test fun aDrawnSkinIsCopiedWithItsImagesAndNothingLeftInTheCache() {
        val cache = File(base, "cache").apply { mkdirs() }
        val painted = mutableListOf<String>()
        val ref = SkinConversion.convertDrawn(store, Console.O2, "My Odyssey", cache) { art, file ->
            painted += "${art.layout.id}/${art.file}"
            file.writeBytes(byteArrayOf(art.width.toByte()))
        }
        val dir = store.file(Console.O2, ref)!!
        val copy = SkinFormat.readFolder(dir)
        assertEquals("My Odyssey", copy.skin.name)
        assertEquals(DrawnSkinCopy.convert(Console.O2, "My Odyssey").skin, copy.skin)
        assertEquals(painted.toSet() + SkinFormat.SKIN_JSON, copy.source.files)
        assertEquals(24, painted.size)
        val listed = store.list(Console.O2).single { it.ref == ref }
        assertEquals(SkinForm.entries.toSet(), listed.forms)
        assertEquals(emptyList<String>(), cache.list()!!.toList())
    }

    @Test fun aDrawnCopyCutShortLeavesNothing() {
        val cache = File(base, "cache").apply { mkdirs() }
        assertThrows(IllegalStateException::class.java) {
            SkinConversion.convertDrawn(store, Console.CV, "Mine", cache) { _, _ -> throw IllegalStateException("disk full") }
        }
        assertEquals(emptyList<Any>(), store.list(Console.CV))
        assertEquals(emptyList<String>(), cache.list()!!.toList())
        // A cache that cannot hold the folder is refused before anything is written.
        val file = File(base, "not-a-folder").apply { writeText("x") }
        assertThrows(SkinStoreException::class.java) { SkinConversion.convertDrawn(store, Console.CV, "Mine", file) { _, _ -> } }
        assertEquals(emptyList<Any>(), store.list(Console.CV))
    }

    @Test fun noPackageOrOneOfNeitherKindIsRefused() {
        assertThrows(SkinStoreException::class.java) { SkinConversion.convert(store, Console.GG, null, "Mine") }
        val other = File(base, "SFC.txt").apply { writeText("x") }
        assertThrows(SkinStoreException::class.java) { SkinConversion.convert(store, Console.SFC, other, "Mine") }
        assertEquals(emptyList<Any>(), store.list(Console.SFC))
    }

    /** [SkinConversion.convertPackage] swapped for [stub] (the bitmap work needs Android) while [block] runs. */
    private fun withConverter(stub: (SkinStore, Console, File, String) -> String, block: () -> Unit) {
        val real = SkinConversion.convertPackage
        SkinConversion.convertPackage = stub
        try {
            block()
        } finally {
            SkinConversion.convertPackage = real
        }
    }

    @Test fun aBundledDeltaOrManicPackageIsRefusedNotConverted() {
        // Issue 808: a bundled skin is copied, never converted; a player's import goes through duplicatePackage.
        val delta = File(base, "SFC.deltaskin").apply { writeText("x") }
        val calls = mutableListOf<File>()
        withConverter({ s, _, f, _ -> assertSame(store, s); calls += f; "own:done" }) {
            assertThrows(SkinStoreException::class.java) { SkinConversion.convert(store, Console.SFC, delta, "Mine") }
        }
        assertEquals(emptyList<File>(), calls)
        assertEquals(emptyList<Any>(), store.list(Console.SFC))
    }

    @Test fun duplicateConvertsThePlayersImportedPackageAndNothingElse() {
        val root = store.root(Console.GBA).apply { mkdirs() }
        val pkg = File(root, "Mine.deltaskin").apply { writeText("x") }
        File(root, "own").mkdirs()
        File(root, "own/skin.json").writeText("{}")
        File(root, "notes.txt").writeText("x")
        val calls = mutableListOf<File>()
        withConverter({ _, _, f, _ -> calls += f; "own:copy" }) {
            assertEquals("own:copy", SkinConversion.duplicatePackage(store, Console.GBA, "Mine.deltaskin", "Mine (copy)"))
            for (id in listOf("own", "notes.txt", "missing.deltaskin", "../GBA/Mine.deltaskin", ".hidden.deltaskin", "")) {
                assertThrows(id, SkinStoreException::class.java) { SkinConversion.duplicatePackage(store, Console.GBA, id, "x") }
            }
            val link = File(root, "link.deltaskin")
            java.nio.file.Files.createSymbolicLink(link.toPath(), pkg.toPath())
            assertThrows(SkinStoreException::class.java) { SkinConversion.duplicatePackage(store, Console.GBA, "link.deltaskin", "x") }
        }
        assertEquals(listOf(pkg), calls)
    }

    @Test fun theRealConverterIsThePackageConverters() {
        assertEquals("convert", (SkinConversion.convertPackage as kotlin.reflect.KFunction<*>).name)
    }

    /** Every own-format package the app ships, in every variant folder. */
    private fun ownFormatPackages(): List<Pair<SkinVariant, File>> = SkinVariant.entries.flatMap { v ->
        File(assets, v.assetDir).listFiles().orEmpty().filter { it.isFile && ImportedSkinRenderer.isOpenEmuxPackage(it) }.map { v to it }
    }

    @Test fun everyOwnFormatBundledSkinCopiesWithEveryLayoutElementAndFile() {
        val packages = ownFormatPackages()
        // Thirty-seven consoles (the Dreamcast and Arcade since issue 1146, the 3DS since issue 1391, the PS2 since issue
        // 1414, the Wii since issue 1511, the Pokémon Mini since issue 1512) in their own colours and Dark, the 33 official
        // colours of the eleven issue 806 moved, the DS's five (issue 808), the 3DS's five, the PS2's four, the Wii's three
        // and the Pokémon Mini's two; and the Wii's three controller packages in its five colours, and the GameCube
        // controller's in the GameCube's own colours and Dark (issue 1519).
        assertEquals(37 * 2 + 52 + 3 * 5 + 2, packages.size)
        for ((variant, zip) in packages) {
            val where = "${variant.id} ${zip.name}"
            val source = SkinFormat.readZip(zip)
            val console = source.skin.console
            val before = zip.readBytes()
            val ref = SkinConversion.convert(store, console, zip, "${source.skin.name} copy")
            val dir = store.file(console, ref)!!
            val copy = SkinFormat.readFolder(dir)
            assertEquals(where, source.skin.copy(name = "${source.skin.name} copy"), copy.skin)
            assertEquals(where, SkinLayoutId.entries.toSet(), copy.skin.layouts.keys)
            assertEquals(where, source.source.files, copy.source.files)
            for (path in source.source.files - SkinFormat.SKIN_JSON) {
                assertArrayEquals("$where $path", source.source.open(path)!!.use { it.readBytes() }, File(dir, path).readBytes())
            }
            assertEquals(where, source.skin.forms.toSet(), store.list(console).first { it.ref == ref }.forms)
            assertArrayEquals("$where is only read", before, zip.readBytes())
        }
    }
}
