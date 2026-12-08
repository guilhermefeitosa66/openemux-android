package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EsDeSystemsTest {
    @Test
    fun `every console has an ES-DE name, and regional ones go to it`() {
        assertEquals(Console.entries.toSet(), EsDeSystems.consoles)
        assertEquals(Console.MD, EsDeSystems.consoleOf("megadrive"))
        assertEquals(Console.MD, EsDeSystems.consoleOf(" Genesis "))
        assertEquals(Console.PS, EsDeSystems.consoleOf("psx"))
        assertNull(EsDeSystems.consoleOf("amiga"))
        assertNull(EsDeSystems.consoleOf(null))
    }
}
