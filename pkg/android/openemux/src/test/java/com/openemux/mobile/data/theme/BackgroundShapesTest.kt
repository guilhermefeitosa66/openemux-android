package com.openemux.mobile.data.theme

import org.junit.Assert.assertEquals
import org.junit.Test

/** Sharp, uncropped backgrounds and the "Background picture" strength (issue 1146). */
class BackgroundShapesTest {
    private val all = setOf("images/library-landscape.webp", "images/library-square.webp")

    @Test fun variantsAreNamedBeforeTheExtension() {
        assertEquals("images/library.webp", BackgroundShapes.variant("images/library.webp", ""))
        assertEquals("images/library-square.webp", BackgroundShapes.variant("images/library.webp", "-square"))
        assertEquals("images/library-square", BackgroundShapes.variant("images/library", "-square"))
        assertEquals("a.b/library-square", BackgroundShapes.variant("a.b/library", "-square"))
    }

    @Test fun theClosestShapeIsPicked() {
        val path = "images/library.webp"
        assertEquals(path, BackgroundShapes.pick(path, 1080f, 2400f) { it in all })
        assertEquals("images/library-landscape.webp", BackgroundShapes.pick(path, 2400f, 1080f) { it in all })
        assertEquals("images/library-square.webp", BackgroundShapes.pick(path, 1800f, 2200f) { it in all })
        assertEquals("images/library-square.webp", BackgroundShapes.pick(path, 2200f, 1800f) { it in all })
    }

    @Test fun aPictureWithoutVariantsOrAnAreaWithoutSizeStaysAsItIs() {
        val path = "images/mine.jpg"
        assertEquals(path, BackgroundShapes.pick(path, 2400f, 1080f) { false })
        assertEquals(path, BackgroundShapes.pick(path, 0f, 1080f) { true })
        assertEquals(path, BackgroundShapes.pick(path, 1080f, 0f) { true })
    }

    @Test fun strengthFadesThePictureNeverLessThanTheThemesDim() {
        assertEquals(0.7f, BackgroundShapes.fadedDim(0.7f, 100), 0.001f)
        assertEquals(1f, BackgroundShapes.fadedDim(0.7f, 0), 0.001f)
        assertEquals(0.85f, BackgroundShapes.fadedDim(0.7f, 50), 0.001f)
        assertEquals(0.5f, BackgroundShapes.fadedDim(0f, 50), 0.001f)
        assertEquals(0.7f, BackgroundShapes.fadedDim(0.7f, 140), 0.001f)
        assertEquals(1f, BackgroundShapes.fadedDim(1.5f, -3), 0.001f)
    }
}
