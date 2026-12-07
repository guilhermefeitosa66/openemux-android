package com.openemux.mobile

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The errors nothing else caught. In 1.27.0 one exception on a background thread (a console with no cover list)
 * closed the whole app, again on every start. Now an uncaught exception is logged (logcat and `files/logs/errors.log`)
 * and [current] carries it to the screen, which shows it and goes back to the library.
 *
 * Only a crash of the main thread's own loop cannot be survived: Android has no loop left to run the app on. That one
 * is written down before the process ends and shown on the next start ([install]).
 */
object AppErrors {
    const val TAG = "OpenEmux"
    private const val MAX_LOG_BYTES = 256 * 1024L

    /** What went wrong: [crashed] when the app had to close and this is the next start telling it. */
    data class Report(val thread: String, val summary: String, val trace: String, val crashed: Boolean = false)

    private val _current = MutableStateFlow<Report?>(null)

    /** The error the screen shows; the first one stays until [dismiss], so a burst shows once. */
    val current: StateFlow<Report?> = _current.asStateFlow()

    @Volatile private var dir: File? = null

    /** Installs the handler for the whole process, over the system's, and brings back a crash of the last run. */
    fun install(logDir: File) {
        dir = logDir
        readPending(logDir)?.let { _current.compareAndSet(null, it) }
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val stack = Thread.currentThread().stackTrace
            val report = reportOf(thread, error)
            if (survivable(thread === android.os.Looper.getMainLooper().thread, stack)) {
                record(report)
                _current.compareAndSet(null, report)
            } else {
                // The main loop is gone: keep it for the next start, then let Android end the process as it would.
                runCatching { record(report); writePending(report) }
                system?.uncaughtException(thread, error)
            }
        }
    }

    /** An error caught where it happened, still worth showing and keeping (it took the screen's work down). */
    fun report(where: String, error: Throwable) {
        val report = Report(where, summary(error), error.stackTraceToString())
        record(report)
        _current.compareAndSet(null, report)
    }

    fun dismiss() {
        _current.value = null
    }

    /**
     * Whether the app goes on after an uncaught [error][Thread.UncaughtExceptionHandler]: always off the main thread
     * (that thread ends, the app does not), and on the main thread when the handler was called from inside its loop,
     * which is how a failed coroutine reports. Called as the main thread dies, the loop is no longer on the stack.
     */
    internal fun survivable(onMain: Boolean, stack: Array<StackTraceElement>): Boolean =
        !onMain || stack.any { it.className == "android.os.Looper" && it.methodName == "loop" }

    internal fun summary(error: Throwable): String =
        error.javaClass.simpleName + (error.message?.let { ": $it" } ?: "")

    private fun reportOf(thread: Thread, error: Throwable) = Report(thread.name, summary(error), error.stackTraceToString())

    private fun record(report: Report) {
        Log.e(TAG, "uncaught error on ${report.thread}: ${report.summary}\n${report.trace}")
        val d = dir ?: return
        runCatching { append(d, report) }.onFailure { Log.w(TAG, "error log not written", it) }
    }

    /** Appends to `errors.log`; past [MAX_LOG_BYTES] the old file becomes `errors.log.1`, so the log never grows unbounded. */
    internal fun append(dir: File, report: Report, now: Date = Date()) {
        dir.mkdirs()
        val log = File(dir, "errors.log")
        if (log.length() > MAX_LOG_BYTES) log.renameTo(File(dir, "errors.log.1").also { it.delete() })
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(now)
        log.appendText("[$stamp] ${report.thread}: ${report.summary}\n${report.trace}\n")
    }

    internal fun writePending(report: Report) {
        val d = dir ?: return
        d.mkdirs()
        File(d, PENDING).writeText("${report.thread}\n${report.summary}\n${report.trace}")
    }

    /** The crash [writePending] kept, once: the file goes as it is read. */
    internal fun readPending(dir: File): Report? {
        val file = File(dir, PENDING)
        if (!file.exists()) return null
        val lines = runCatching { file.readText() }.getOrNull()?.split('\n', limit = 3)
        file.delete()
        if (lines == null || lines.size < 2) return null
        return Report(lines[0], lines[1], lines.getOrElse(2) { "" }, crashed = true)
    }

    private const val PENDING = "crash-pending.txt"
}
