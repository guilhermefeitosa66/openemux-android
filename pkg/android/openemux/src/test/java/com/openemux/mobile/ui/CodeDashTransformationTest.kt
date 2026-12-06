package com.openemux.mobile.ui

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Test

/** The join code shown as `K7P-4QX` while the field holds `K7P4QX` (issue 1104). */
class CodeDashTransformationTest {
    private fun shown(raw: String) = CodeDashTransformation.filter(AnnotatedString(raw))

    @Test
    fun `no dash until there is a fourth character`() {
        for (raw in listOf("", "K", "K7P")) {
            val t = shown(raw)
            assertEquals(raw, t.text.text)
            for (i in 0..raw.length) assertEquals(i, t.offsetMapping.originalToTransformed(i))
        }
    }

    @Test
    fun `the dash comes after the third character and the cursor steps over it`() {
        val t = shown("K7P4QX")
        assertEquals("K7P-4QX", t.text.text)
        val m = t.offsetMapping
        assertEquals(listOf(0, 1, 2, 3, 5, 6, 7), (0..6).map(m::originalToTransformed))
        assertEquals(listOf(0, 1, 2, 3, 3, 4, 5, 6), (0..7).map(m::transformedToOriginal))
        assertEquals("K7P-4", shown("K7P4").text.text)
        assertEquals(4, shown("K7P4").offsetMapping.transformedToOriginal(5))
    }
}
