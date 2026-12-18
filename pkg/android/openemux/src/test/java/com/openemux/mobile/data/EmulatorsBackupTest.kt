package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The emulators stay out of Android's backup and device transfer (issue 1393): a `setup.done` stamp restored onto a
 * new tablet, without its cores, hid the way to download them.
 */
class EmulatorsBackupTest {
    private fun res(name: String) = listOf(File("src/main/res/xml/$name"), File("pkg/android/openemux/src/main/res/xml/$name")).first { it.isFile }.readText()

    private val paths = listOf("cores", "info", "setup", "setup.done")

    @Test
    fun `no backup or device transfer carries the emulators or their markers`() {
        for (path in paths) {
            val line = """<exclude domain="file" path="$path" />"""
            assertTrue("$path in backup_rules.xml", res("backup_rules.xml").contains(line))
            // Once under cloud-backup and once under device-transfer.
            assertEquals("$path in data_extraction_rules.xml", 3, res("data_extraction_rules.xml").split(line).size)
        }
    }

    @Test
    fun `the excluded paths are where Setup keeps the emulators`() {
        val p = Paths(File("external"), File("internal"))
        assertEquals("cores", p.cores.name)
        assertEquals("info", p.info.name)
        assertEquals(File("internal"), p.cores.parentFile)
        assertEquals(File("internal"), p.info.parentFile)
    }
}
