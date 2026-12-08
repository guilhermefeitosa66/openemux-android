package com.openemux.mobile.data.theme

import com.openemux.mobile.data.SkinColorMath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The person's own picture behind the library, on any theme (issue 1261, the desktop's `core/wallpapers.py`). */
class WallpapersTest {
    private lateinit var root: File
    private lateinit var work: File
    private lateinit var themes: ThemeStore
    private lateinit var walls: WallpaperStore

    /** "Decodes" anything that starts with the PNG signature, and "re-encodes" it by copying. */
    private val codec = ThemeImageCodec { input, output ->
        val bytes = input.readBytes()
        if (bytes.size >= 2 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) {
            output.parentFile?.mkdirs()
            output.writeBytes(bytes)
            true
        } else false
    }

    private fun picture(name: String = "pic.png", bytes: ByteArray = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 1, 2, 3)) =
        File(work, name).apply { writeBytes(bytes) }

    @Before fun setUp() {
        root = Files.createTempDirectory("wallpapers").toFile()
        work = Files.createTempDirectory("wallpaper-work").toFile()
        themes = ThemeStore(File(root, "themes"), codec)
        walls = WallpaperStore(File(root, "wallpapers"), codec)
    }

    @After fun tearDown() {
        root.deleteRecursively()
        work.deleteRecursively()
    }

    @Test fun onlyBuiltInsAndReadyMadeThemesKeepTheirWallpaperApart() {
        assertTrue(Wallpapers.holdsOverride("light"))
        assertTrue(Wallpapers.holdsOverride("dark"))
        assertTrue(Wallpapers.holdsOverride("dracula"))
        assertFalse(Wallpapers.holdsOverride("system"))
        assertFalse(Wallpapers.holdsOverride("midnight"))
        assertFalse(Wallpapers.holdsOverride(null))
        assertTrue(Wallpapers.isOwn("midnight"))
        assertFalse(Wallpapers.isOwn("dracula"))
        assertTrue(Wallpapers.usable("midnight"))
        assertTrue(Wallpapers.usable("light"))
        assertFalse(Wallpapers.usable("system"))
        assertFalse(Wallpapers.usable("../x"))
    }

    @Test fun theDimSnapsToTheSlidersSteps() {
        assertEquals(0, Wallpapers.snapDim(-10.0))
        assertEquals(90, Wallpapers.snapDim(200.0))
        assertEquals(35, Wallpapers.snapDim(33.0))
        assertEquals(30, Wallpapers.snapDim(32.4))
        assertEquals(40, Wallpapers.snapDim(Double.NaN, default = 40))
        assertEquals(50, Wallpapers.baseDim(ThemeBase.DARK))
        assertEquals(50, Wallpapers.baseDim(ThemeBase.LIGHT))
    }

    @Test fun theReadableDimIsTheLowestAtWhichTextReads() {
        // Dark text on a white picture reads at once; on a black one it needs the light library color over it.
        assertEquals(0, Wallpapers.readableDim(ThemeBase.LIGHT, emptyMap(), 0xFFFFFFFF.toInt()))
        val black = Wallpapers.readableDim(ThemeBase.LIGHT, emptyMap(), 0xFF000000.toInt())
        assertTrue(black in 5..90)
        val surface = Wallpapers.librarySurface(ThemeBase.LIGHT, emptyMap())
        val text = ThemeKeys.BY_NAME.getValue("text_primary").default(ThemeBase.LIGHT) as Int
        assertTrue(SkinColorMath.contrast(text, SkinColorMath.mix(0xFF000000.toInt(), surface, black / 100f)) >= 4.5)
        assertTrue(SkinColorMath.contrast(text, SkinColorMath.mix(0xFF000000.toInt(), surface, (black - 5) / 100f)) < 4.5)
        // Nothing reads: the top of the slider. No picture average: the base's own.
        val grey = 0xFF777777.toInt()
        assertEquals(90, Wallpapers.readableDim(ThemeBase.DARK, mapOf("library_bg" to grey, "text_primary" to grey), grey))
        assertEquals(50, Wallpapers.readableDim(ThemeBase.DARK, emptyMap(), null))
    }

    @Test fun theLibrarySurfaceIsTheOneTheBackdropPaints() {
        assertEquals(ThemeKeys.BY_NAME.getValue("library_bg").default(ThemeBase.DARK), Wallpapers.librarySurface(ThemeBase.DARK, emptyMap()))
        assertEquals(0xFF102030.toInt(), Wallpapers.librarySurface(ThemeBase.DARK, mapOf("window_bg" to 0xFF102030.toInt())))
        assertEquals(
            0xFF405060.toInt(),
            Wallpapers.librarySurface(ThemeBase.DARK, mapOf("window_bg" to 0xFF102030.toInt(), "library_bg" to 0xFF405060.toInt())),
        )
    }

    @Test fun builtInsPaintFromTheirBase() {
        assertEquals(ThemeBase.DARK to emptyMap<String, Any>(), Wallpapers.paintOf("dark", null))
        assertEquals(ThemeBase.LIGHT to emptyMap<String, Any>(), Wallpapers.paintOf("light", null))
        val theme = UserTheme("dracula", "Dracula", ThemeBase.DARK, mapOf("accent" to 0xFF00FF00.toInt()))
        assertEquals(ThemeBase.DARK to theme.values, Wallpapers.paintOf("dracula", theme))
    }

    @Test fun theStoreKeepsAPictureAndItsTransparencyPerTheme() {
        assertNull(walls.get("dark"))
        assertTrue(walls.put("dark", picture(), 35))
        val dark = walls.get("dark")!!
        assertEquals(File(walls.root, "dark.jpg"), dark.file)
        assertEquals(35, dark.dim)
        assertNull(walls.get("light"))
        // Each theme its own: System mode's two slots never share one.
        assertTrue(walls.put("light", picture(), 52))
        assertEquals(50, walls.get("light")!!.dim)
        walls.setDim("dark", 70)
        assertEquals(70, walls.get("dark")!!.dim)
        assertEquals(50, walls.get("light")!!.dim)
        walls.clear("dark")
        assertNull(walls.get("dark"))
        assertFalse(File(walls.root, "dark.jpg").exists())
        assertEquals(50, walls.get("light")!!.dim)
        walls.clear("dark")
    }

    @Test fun aPictureTheCodecRefusesChangesNothing() {
        assertTrue(walls.put("nord", picture(), 40))
        val before = walls.get("nord")!!.file.readBytes()
        assertFalse(walls.put("nord", picture("bad.png", byteArrayOf(1, 2, 3)), 10))
        assertEquals(40, walls.get("nord")!!.dim)
        assertTrue(before.contentEquals(walls.get("nord")!!.file.readBytes()))
        assertFalse(File(walls.root, ".nord.tmp.jpg").exists())
    }

    @Test fun onlyOverrideIdsBecomeFileNames() {
        assertNull(walls.get("midnight"))
        assertNull(walls.get(null))
        assertThrows(IllegalArgumentException::class.java) { walls.file("../themes/x") }
        assertThrows(IllegalArgumentException::class.java) { walls.put("midnight", picture(), 10) }
        assertThrows(IllegalArgumentException::class.java) { walls.setDim("system", 10) }
    }

    @Test fun anEntryCountsOnlyWhileItsPictureIsThere() {
        walls.root.mkdirs()
        File(walls.root, "dims").writeText("dark=40\nmidnight=20\nbroken\nlight=abc\nneon=33\n")
        assertNull(walls.get("dark"))
        File(walls.root, "neon.jpg").writeBytes(byteArrayOf(1))
        assertEquals(35, walls.get("neon")!!.dim)
    }

    @Test fun anOwnThemeTakesThePictureIn() {
        val theme = themes.create("Midnight", ThemeBase.DARK)
        val saved = Wallpapers.intoTheme(themes, theme, picture(), File(work, "staging"), { 0xFF000000.toInt() })!!
        val path = saved.values[ThemeKeys.LIBRARY_IMAGE] as String
        assertTrue(ThemeKeys.IMAGE_PATH.matches(path))
        assertTrue(themes.imageFile(saved.id, path)!!.isFile)
        // Light text on a black picture reads at once.
        assertEquals(0, Wallpapers.themeDim(saved))
        assertEquals(saved, themes.get(saved.id))
        assertFalse(File(work, "staging/${path.substringAfter('/')}").exists())

        val dimmed = themes.save(Wallpapers.withDim(saved, 42))
        assertEquals(40, Wallpapers.themeDim(themes.get(dimmed.id)!!))

        val removed = themes.save(Wallpapers.withoutPicture(dimmed))
        assertNull(removed.values[ThemeKeys.LIBRARY_IMAGE])
        assertNull(removed.values["library_image_dim"])
        assertFalse(themes.imageFile(saved.id, path)!!.exists())
    }

    @Test fun anOwnThemeRefusingThePictureStaysAsItWas() {
        val theme = themes.create("Midnight", ThemeBase.DARK)
        assertNull(Wallpapers.intoTheme(themes, theme, picture("bad.png", byteArrayOf(1)), File(work, "staging"), { null }))
        assertEquals(theme, themes.get(theme.id))
    }

    @Test fun duplicatingAReadyMadeThemeCarriesItsWallpaper() {
        val ready = UserTheme("dracula", "Dracula", ThemeBase.DARK, mapOf("library_image" to "images/library.webp"))
        assertTrue(walls.put("dracula", picture(), 25))
        val copy = themes.createFrom(ready.copy(values = ready.values - "library_image"), "Dracula")
        val wallpaper = walls.get("dracula")!!
        val carried = Wallpapers.intoTheme(themes, copy, wallpaper.file, File(work, "staging"), { null }, dim = wallpaper.dim, fit = ThemeFit.COVER)!!
        assertEquals(25, Wallpapers.themeDim(carried))
        assertEquals(ThemeFit.COVER, carried.choice("library_image_fit"))
        assertTrue(themes.imageFile(carried.id, carried.values[ThemeKeys.LIBRARY_IMAGE] as String)!!.isFile)
        // The ready-made theme's own wallpaper is still there for it.
        assertNotNull(walls.get("dracula"))
    }

    @Test fun theAverageIsWhatIsSeen() {
        assertNull(WallpaperColor.average(IntArray(0)))
        assertNull(WallpaperColor.average(intArrayOf(0x00FFFFFF)))
        assertEquals(0xFF808080.toInt(), WallpaperColor.average(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0x00FF0000)))
        assertEquals(0xFF102030.toInt(), WallpaperColor.average(intArrayOf(0x80102030.toInt())))
    }
}
