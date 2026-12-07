package com.openemux.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppErrorsTest {
    private fun frame(cls: String, method: String) = StackTraceElement(cls, method, null, -1)

    @Test
    fun `a background thread's error never ends the app`() {
        assertTrue(AppErrors.survivable(onMain = false, stack = emptyArray()))
    }

    @Test
    fun `on the main thread it goes on only from inside the loop`() {
        // A failed coroutine on Dispatchers.Main reports from inside Looper.loop: the loop is still there.
        val inLoop = arrayOf(frame("kotlinx.coroutines.X", "handle"), frame("android.os.Looper", "loop"), frame("android.app.ActivityThread", "main"))
        assertTrue(AppErrors.survivable(onMain = true, stack = inLoop))
        // Called as the main thread dies, the loop has unwound: nothing left to run the app on.
        assertFalse(AppErrors.survivable(onMain = true, stack = arrayOf(frame("java.lang.Thread", "dispatchUncaughtException"))))
    }

    @Test
    fun `the summary names the exception and its message`() {
        assertEquals("FileNotFoundException: covers/covers_dc.txt", AppErrors.summary(java.io.FileNotFoundException("covers/covers_dc.txt")))
        assertEquals("IllegalStateException", AppErrors.summary(IllegalStateException()))
    }

    @Test
    fun `the log appends and rolls over past its size`() {
        val dir = Files.createTempDirectory("errors").toFile()
        val report = AppErrors.Report("worker-1", "Boom: x", "trace")
        AppErrors.append(dir, report)
        AppErrors.append(dir, report)
        val log = File(dir, "errors.log")
        assertEquals(2, log.readText().split("worker-1: Boom: x").size - 1)
        log.writeText("x".repeat(300 * 1024))
        AppErrors.append(dir, report)
        assertTrue(File(dir, "errors.log.1").length() >= 300 * 1024)
        assertTrue(log.length() < 1024)
        dir.deleteRecursively()
    }

    @Test
    fun `a crash kept for the next start is read once`() {
        val dir = Files.createTempDirectory("pending").toFile()
        assertNull(AppErrors.readPending(dir))
        File(dir, "crash-pending.txt").writeText("main\nNullPointerException: x\nat a\nat b")
        val report = AppErrors.readPending(dir)!!
        assertEquals("main", report.thread)
        assertEquals("NullPointerException: x", report.summary)
        assertEquals("at a\nat b", report.trace)
        assertTrue(report.crashed)
        assertNull(AppErrors.readPending(dir))
        File(dir, "crash-pending.txt").writeText("garbled")
        assertNull(AppErrors.readPending(dir))
        dir.deleteRecursively()
    }

    @Test
    fun `the first error stays until dismissed`() {
        AppErrors.dismiss()
        AppErrors.report("screen", IllegalStateException("first"))
        AppErrors.report("screen", IllegalStateException("second"))
        assertEquals("IllegalStateException: first", AppErrors.current.value?.summary)
        AppErrors.dismiss()
        assertNull(AppErrors.current.value)
    }
}
