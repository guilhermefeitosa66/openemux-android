package com.openemux.mobile.launch

import com.openemux.mobile.data.PointSandbox
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The keys a starting point adds to the launch config (issue 1261). */
class PointKeysTest {
    private val box = PointSandbox(File("/tmp/oe-point"))

    @Test
    fun aPlainLaunchAddsNothing() {
        assertEquals(emptyMap<String, String>(), pointKeys(null, false))
    }

    @Test
    fun aPointPlaysInItsSandbox() {
        assertEquals(box.configKeys(), pointKeys(box, false))
    }

    @Test
    fun softcoreTurnsHardcoreOffForThisLaunch() {
        assertEquals(box.configKeys() + ("cheevos_hardcore_mode_enable" to "false"), pointKeys(box, true))
        assertEquals(mapOf("cheevos_hardcore_mode_enable" to "false"), pointKeys(null, true))
    }
}
