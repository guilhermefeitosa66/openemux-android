package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Any cartridge colour (issue 1146): the desktop's hex rules, palettes, mix and saved colours. */
class CartColorsTest {
    private val root: File = Files.createTempDirectory("cart-colors").toFile()

    @After fun tearDown() { root.deleteRecursively() }

    @Test fun hexIsParsedLikeTheDesktop() {
        assertEquals("#aabbcc", CartColors.parseHex("#AABBCC"))
        assertEquals("#aabbcc", CartColors.parseHex(" aabbcc "))
        assertEquals("#aabbcc", CartColors.parseHex("abc"))
        assertNull(CartColors.parseHex("#abcd"))
        assertNull(CartColors.parseHex("red"))
        assertNull(CartColors.parseHex(null))
        assertTrue(CartColors.isCustom("#a1b2c3"))
        assertFalse(CartColors.isCustom("red"))
        assertFalse(CartColors.isCustom(null))
    }

    @Test fun whatMayBeStoredAndShared() {
        assertTrue(CartColors.storable("red"))
        assertTrue(CartColors.storable("#123456"))
        assertFalse(CartColors.storable("magenta"))
        assertFalse(CartColors.storable(null))
        assertEquals("#123456", CartColors.shareable("#123456"))
        assertEquals("red", CartColors.shareable("red"))
        assertNull(CartColors.shareable("default"))
        assertNull(CartColors.shareable("nonsense"))
    }

    @Test fun swatches() {
        assertEquals(0xFF123456L, CartColors.argb("#123456"))
        assertEquals(0xFFB23A34L, CartColors.argb("red"))
        // An unknown id shows the default shell's swatch.
        assertEquals(CartColors.argb("default"), CartColors.argb("nonsense"))
    }

    @Test fun theMixReachesTheTargetOnTheShellsOwnSwatches() {
        val black = CartColors.argb("black").toInt()
        val white = CartColors.argb("white").toInt()
        // The black shell's swatch, mixed toward a target, lands on the target.
        assertEquals(0xFF3167B0.toInt(), CartColors.mix(black, white, CartColors.mixFactors("#3167b0")))
        // Black and white themselves give back their own shells.
        assertEquals(black, CartColors.mix(black, white, CartColors.mixFactors(String.format("#%06x", CartColors.argb("black") and 0xFFFFFF))))
        // Out of the span: clamped, and the alpha is the black shell's.
        val out = CartColors.mix(0x80000000.toInt(), 0x80FFFFFF.toInt(), floatArrayOf(2f, -1f, 0.5f))
        assertEquals(0x80FF0080.toInt(), out)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), CartColors.mixFactors(String.format("#%06x", CartColors.argb("black") and 0xFFFFFF)), 0.0001f)
    }

    @Test fun palettes() {
        assertEquals(CART_COLORS.size - 1, CartColors.palette(CartColors.SHELL, emptyList()).size)
        assertEquals(listOf("#111111"), CartColors.palette(CartColors.SAVED, listOf("#111111")))
        assertEquals("#f472b6", CartColors.palette("basic", emptyList()).first())
        assertEquals(4, CartColors.palette("green-screen", emptyList()).size)
        assertTrue(CartColors.palette("nope", emptyList()).isEmpty())
        assertEquals(8, CartColors.PRESETS.size)
    }

    @Test fun savedColorsAreMostRecentFirstAndCapped() {
        assertEquals(listOf("#000001"), CartColors.remember(listOf("#000001"), "blue"))
        assertEquals(listOf("#000002", "#000001"), CartColors.remember(listOf("#000001"), "#000002"))
        assertEquals(listOf("#000001"), CartColors.remember(listOf("#000001"), "#000001"))
        val store = SavedCartColors(File(root, "internal/cart_colors.json"))
        assertEquals(emptyList<String>(), store.load())
        (1..10).forEach { store.add(String.format("#%06d", it)) }
        val saved = store.load()
        assertEquals(CartColors.SAVED_MAX, saved.size)
        assertEquals("#000010", saved.first())
        // Named shells are never saved; a broken file reads as none.
        assertEquals(saved, store.add("red"))
        File(root, "internal/cart_colors.json").writeText("{")
        assertEquals(emptyList<String>(), store.load())
    }
}
