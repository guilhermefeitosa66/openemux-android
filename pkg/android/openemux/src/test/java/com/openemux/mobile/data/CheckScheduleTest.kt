package com.openemux.mobile.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** The automatic online checks run at most once a week (issue 1423). */
class CheckScheduleTest {
    private lateinit var root: File
    private lateinit var file: File
    private var now = 1_797_854_400_000L
    private val day = 24L * 60 * 60 * 1000
    private lateinit var schedule: CheckSchedule

    @Before
    fun setUp() {
        root = Files.createTempDirectory("checks").toFile()
        file = File(root, "online_checks.json")
        schedule = CheckSchedule(file) { now }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // The week applies to the core checks; the new-version check runs at every start (issue 1585).
    private val app = CheckSchedule.OPTIONAL_CORES

    @Test fun theNewVersionCheckIsDueAtEveryStart() {
        val update = CheckSchedule.APP_UPDATE
        assertEquals(setOf(update), CheckSchedule.EVERY_START)
        schedule.record(update, result = "kept")
        schedule.record(CheckSchedule.CORE_INDEX)
        now += 3_600_000
        assertTrue(schedule.due(update))
        assertFalse(schedule.due(CheckSchedule.CORE_INDEX))
        // A server's Retry-After still holds it.
        schedule.record(update, HttpError(429, "60"))
        assertFalse(schedule.due(update))
        now += 60_000
        assertTrue(schedule.due(update))
    }

    @Test fun neverCheckedIsDueAndAWeekLaterAgain() {
        assertTrue(schedule.due(app))
        schedule.record(app)
        assertEquals(now, schedule.lastRun(app))
        now += CheckSchedule.INTERVAL_MS - 1
        assertFalse(schedule.due(app))
        now += 1
        assertTrue(schedule.due(app))
    }

    @Test fun aFailureAlsoWaitsTheWeekAndEachCheckHasItsOwnRecord() {
        schedule.record(app, IOException("offline"))
        now += day
        assertFalse(schedule.due(app))
        assertTrue(schedule.due(CheckSchedule.CORE_INDEX))
        // It survives a new schedule on the same file (a restart).
        assertFalse(CheckSchedule(file) { now }.due(app))
    }

    @Test fun aRecordInTheFutureIsDue() {
        schedule.record(app)
        now -= day
        assertTrue(schedule.due(app))
    }

    @Test fun aDamagedRecordCountsAsNeverChecked() {
        for (text in listOf("{", "[]", """{"checks":[]}""", """{"checks":{"optional_cores":"x"}}""", """{"checks":{"optional_cores":{"last_run":"x"}}}""")) {
            file.writeText(text)
            assertTrue(text, schedule.due(app))
        }
        file.writeText("{")
        schedule.record(app)
        assertFalse(schedule.due(app))
    }

    @Test fun aRecordThatCannotBeWrittenOnlyMeansAnotherCheck() {
        val blocked = CheckSchedule(File(File(root, "a-file").apply { writeText("") }, "online_checks.json")) { now }
        blocked.record(app)
        assertTrue(blocked.due(app))
    }

    @Test fun retryAfterHoldsEvenTheRequestsThePlayerMakes() {
        schedule.record(app, HttpError(429, (CheckSchedule.INTERVAL_MS / 1000 + 3600).toString()))
        now += CheckSchedule.INTERVAL_MS
        assertFalse(schedule.due(app))
        try {
            schedule.ensureAllowed(app)
            fail("expected the wait to hold")
        } catch (e: CheckSchedule.RateLimitedException) {
            assertTrue(e.message!!.contains("retry after"))
        }
        // A refusal made before asking is no run: it keeps the wait and leaves the week where it was.
        val answered = schedule.lastRun(app)
        schedule.record(app, CheckSchedule.RateLimitedException(now + 3_600_000))
        assertEquals(answered, schedule.lastRun(app))
        assertFalse(schedule.due(app))
        now += 3_600_000
        schedule.ensureAllowed(app)
        assertTrue(schedule.due(app))
        // A failure with no wait of its own keeps the one it was under.
        schedule.record(app, HttpError(429, "600"))
        schedule.record(app, java.net.UnknownHostException("offline"))
        assertEquals(now + 600_000, schedule.blockedUntil(app))
        // A good check clears what is left of one.
        schedule.record(app, HttpError(429, "60"))
        schedule.record(app)
        assertNull(schedule.blockedUntil(app))
    }

    @Test fun githubsPrimaryRateLimitWaitsUntilItsReset() {
        // Issue 1585: a spent primary limit is a 403 with X-RateLimit-Reset and no Retry-After.
        val reset = (now / 1000 + 1800).toString()
        assertEquals("1800", waitHeader(null, "0", reset, now))
        assertEquals("1800", waitHeader(null, " 0 ", " $reset ", now))
        assertEquals("120", waitHeader("120", "0", reset, now))
        assertEquals("0", waitHeader(null, "0", (now / 1000 - 60).toString(), now))
        assertNull(waitHeader(null, "12", reset, now))
        assertNull(waitHeader(null, null, reset, now))
        assertNull(waitHeader(null, "0", null, now))
        assertNull(waitHeader(null, "0", "soon", now))
        schedule.record(CheckSchedule.APP_UPDATE, HttpError(403, waitHeader(null, "0", reset, now)))
        assertFalse(schedule.due(CheckSchedule.APP_UPDATE))
        now += 1_800_000
        assertTrue(schedule.due(CheckSchedule.APP_UPDATE))
    }

    @Test fun githubsSecondaryRateLimitIsA403WithAWait() {
        assertEquals(60L, retryAfterSeconds(HttpError(403, "60"), now))
        assertNull(retryAfterSeconds(HttpError(403), now))
    }

    @Test fun aWaitTooLongToBeTrueIsCapped() {
        schedule.record(app, HttpError(503, "999999999"))
        assertEquals(now + CheckSchedule.MAX_RETRY_AFTER_MS, schedule.blockedUntil(app))
    }

    @Test fun whatACheckKeeps() {
        schedule.record(app, result = "kept")
        assertEquals("kept", schedule.result(app))
        schedule.record(app, IOException("offline"), keepResult = true)
        assertEquals("kept", schedule.result(app))
        now += day
        schedule.keep(app, "left")
        assertEquals("left", schedule.result(app))
        assertEquals(now - day, schedule.lastRun(app))
        schedule.keep(app, null)
        assertNull(schedule.result(app))
        schedule.record(app, result = "x")
        schedule.record(app)
        assertNull(schedule.result(app))
    }

    @Test fun theRetryAfterHeader() {
        assertEquals(120L, parseRetryAfter(" 120 ", now))
        assertEquals(3600L, parseRetryAfter("Mon, 21 Dec 2026 13:00:00 GMT", now))
        assertEquals(0L, parseRetryAfter("Mon, 21 Dec 2026 11:00:00 GMT", now))
        assertEquals(0L, parseRetryAfter("-5", now))
        assertNull(parseRetryAfter("soon", now))
        assertNull(parseRetryAfter("", now))
        assertNull(parseRetryAfter(null, now))
    }

    @Test fun onlyA429Or503SaysToWait() {
        assertEquals(60L, retryAfterSeconds(HttpError(429, "60"), now))
        assertEquals(60L, retryAfterSeconds(IOException("wrapped", HttpError(503, "60")), now))
        assertNull(retryAfterSeconds(HttpError(404, "60"), now))
        assertNull(retryAfterSeconds(HttpError(429), now))
        assertNull(retryAfterSeconds(IOException("offline"), now))
        assertNull(retryAfterSeconds(null, now))
    }

    @Test fun aStartUpCheckNeverTakesTheAppDown() = runBlocking {
        val logged = mutableListOf<String>()
        assertTrue(runQuietly("a", { m, _ -> logged += m }) {})
        assertFalse(runQuietly("b", { m, _ -> logged += m }) { throw IllegalStateException("boom") })
        assertEquals(listOf("b failed"), logged)
        try {
            runQuietly("c") { throw CancellationException("gone") }
            fail("a cancellation goes through")
        } catch (_: CancellationException) {
        }
        assertFalse(runQuietly("d") { throw SecurityException("no") })
    }
}
