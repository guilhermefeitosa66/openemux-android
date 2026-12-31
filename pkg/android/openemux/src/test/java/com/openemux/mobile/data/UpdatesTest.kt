package com.openemux.mobile.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class UpdateVersionTest {
    @Test fun parsesTheFirstDottedNumber() {
        assertEquals(listOf(1, 2, 3), UpdateVersion.parse("v1.2.3"))
        assertEquals(listOf(1, 2), UpdateVersion.parse("1.2"))
        assertEquals(listOf(1, 2), UpdateVersion.parse("OpenEmux 1.2"))
    }

    @Test fun noNumberIsNull() {
        assertNull(UpdateVersion.parse(""))
        assertNull(UpdateVersion.parse(null))
        assertNull(UpdateVersion.parse("latest"))
    }

    @Test fun aNumberTooLargeForAnIntIsNull() {
        assertNull(UpdateVersion.parse("1.99999999999"))
    }

    @Test fun comparesNumerically() {
        assertTrue(UpdateVersion.isNewer("1.10.0", "1.9.0"))
        assertFalse(UpdateVersion.isNewer("1.9.0", "1.10.0"))
        assertTrue(UpdateVersion.isNewer("1.2.1", "1.2"))
    }

    @Test fun missingPartsAreZero() {
        assertFalse(UpdateVersion.isNewer("v1.2", "1.2.0"))
        assertFalse(UpdateVersion.isNewer("1.2.0", "1.2"))
        assertFalse(UpdateVersion.isNewer("1.17.0", "1.17.0"))
    }

    @Test fun noNumberIsNeverNewer() {
        assertFalse(UpdateVersion.isNewer("latest", "1.0.0"))
        assertFalse(UpdateVersion.isNewer("2.0.0", "dev"))
    }
}

class ParseReleaseTest {
    @Test fun readsTheTagAndThePage() {
        val release = parseRelease("""{"tag_name":"v1.18.0","name":"OpenEmux 1.18.0","html_url":"https://github.com/o/r/1.18.0"}""")
        assertEquals(Release("1.18.0", "https://github.com/o/r/1.18.0"), release)
    }

    @Test fun withoutAPageFallsBackToTheLatestRelease() {
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), parseRelease("""{"tag_name":"1.18.0"}"""))
    }

    @Test fun aPageOutsideGitHubFallsBackToTheLatestRelease() {
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), parseRelease("""{"tag_name":"1.18.0","html_url":"javascript:alert(1)"}"""))
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), parseRelease("""{"tag_name":"1.18.0","html_url":null}"""))
    }

    @Test fun withoutATagUsesTheName() {
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), parseRelease("""{"name":"OpenEmux 1.18.0"}"""))
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), parseRelease("""{"tag_name":null,"name":"OpenEmux 1.18.0"}"""))
    }

    @Test fun withoutAVersionIsNull() {
        assertNull(parseRelease("""{"html_url":"https://example"}"""))
        assertNull(parseRelease("""{"tag_name":"nightly"}"""))
    }

    @Test fun invalidJsonIsNull() {
        assertNull(parseRelease("not json"))
        assertNull(parseRelease("""["v1.18.0"]"""))
    }
}

class UpdateCheckerTest {
    private val latest = """{"tag_name":"v1.18.0","html_url":"https://github.com/o/r"}"""

    @Test fun aNewerReleaseIsAvailable() = runBlocking {
        assertEquals(UpdateState.Available(Release("1.18.0", "https://github.com/o/r")), UpdateChecker("1.17.0") { Reply(latest) }.check())
    }

    @Test fun theSameReleaseIsUpToDate() = runBlocking {
        assertSame(UpdateState.UpToDate, UpdateChecker("1.18.0") { Reply(latest) }.check())
    }

    @Test fun noReplyIsUnknown() = runBlocking {
        assertSame(UpdateState.Unknown, UpdateChecker("1.17.0") { null }.check())
    }

    @Test fun anUnreadableReplyIsUnknown() = runBlocking {
        assertSame(UpdateState.Unknown, UpdateChecker("1.17.0") { Reply("<html>") }.check())
    }

    @Test fun aFailureIsUnknown() = runBlocking {
        assertSame(UpdateState.Unknown, UpdateChecker("1.17.0") { throw IllegalStateException("boom") }.check())
    }

    @Test fun theRealReplyFor132IsNewerThan131() = runBlocking {
        // The shape of GitHub's releases/latest for 1.32.0 (synthetic, trimmed), issue 1585.
        val body = """{"url":"https://api.github.com/repos/guilhermefeitosa66/OpenEmux/releases/1","tag_name":"v1.32.0",
            "name":"OpenEmux 1.32.0","draft":false,"prerelease":false,
            "html_url":"https://github.com/guilhermefeitosa66/OpenEmux/releases/tag/v1.32.0","assets":[]}"""
        val page = "https://github.com/guilhermefeitosa66/OpenEmux/releases/tag/v1.32.0"
        assertEquals(UpdateState.Available(Release("1.32.0", page)), UpdateChecker("1.31.0") { Reply(body) }.check())
        assertEquals(UpdateState.Available(Release("1.32.0", page)), UpdateChecker("1.31.5") { Reply(body) }.check())
        assertSame(UpdateState.UpToDate, UpdateChecker("1.32.0") { Reply(body) }.check())
        assertSame(UpdateState.UpToDate, UpdateChecker("1.32.1") { Reply(body) }.check())
    }

    @Test fun theEtagGitHubSentIsKeptAndSentBack() = runBlocking {
        val asked = mutableListOf<String?>()
        val checker = UpdateChecker("1.17.0") { asked += it; Reply(latest, "W/\"abc\"") }
        val read = checker.read()
        assertEquals(Release("1.18.0", "https://github.com/o/r", "W/\"abc\""), read.release)
        checker.read(read.release)
        assertEquals(listOf(null, "W/\"abc\""), asked)
    }

    @Test fun aNotModifiedReplyIsTheReleaseLastRead() = runBlocking {
        val kept = Release("v1.18.0", "https://github.com/o/r", "\"e\"")
        val checker = UpdateChecker("1.17.0") { Reply(null, it) }
        assertEquals(UpdateRead(kept, null), checker.read(kept))
        // Without an ETag nothing was conditional: a 304 then is a failure, never a release.
        val unconditional = checker.read(Release("v1.18.0", "https://github.com/o/r"))
        assertNull(unconditional.release)
        assertEquals(304, (unconditional.error as HttpError).code)
        assertNull(checker.read().release)
    }

    @Test fun cancellationIsNotSwallowed() = runBlocking {
        try {
            UpdateChecker("1.17.0") { throw CancellationException("gone") }.check()
            fail("expected the cancellation to propagate")
        } catch (_: CancellationException) {
        }
    }
}

class UpdateStoreTest {
    private val newer = UpdateState.Available(Release("1.18.0", "https://github.com/o/r"))

    private class Fetches(private val body: String? = """{"tag_name":"1.18.0","html_url":"https://github.com/o/r"}""") {
        var count = 0
        val fetch: suspend (String?) -> Reply? = { count++; body?.let { Reply(it) } }
    }

    private fun store(fetches: Fetches, enabled: Boolean = true, saved: MutableList<Boolean> = mutableListOf()) =
        UpdateStore(enabled, { saved += it }, UpdateChecker("1.17.0", fetches.fetch), Dispatchers.Unconfined)

    @Test fun checksOncePerProcess() = runBlocking {
        val fetches = Fetches()
        val store = store(fetches)
        store.checkOnce(this)!!.join()
        assertNull(store.checkOnce(this))
        assertEquals(1, fetches.count)
        assertEquals(newer, store.state.value)
    }

    @Test fun offNeverTouchesTheNetwork() = runBlocking {
        val fetches = Fetches()
        val store = store(fetches, enabled = false)
        assertNull(store.checkOnce(this))
        assertEquals(0, fetches.count)
        assertSame(UpdateState.Unknown, store.state.value)
    }

    @Test fun notNowOnlyHidesTheBanner() = runBlocking {
        val store = store(Fetches())
        store.checkOnce(this)!!.join()
        assertFalse(store.dismissed.value)
        store.dismiss()
        assertTrue(store.dismissed.value)
        assertEquals(newer, store.state.value)
    }

    @Test fun turningItOffForgetsTheResultAndIsSaved() = runBlocking {
        val saved = mutableListOf<Boolean>()
        val store = store(Fetches(), saved = saved)
        store.checkOnce(this)!!.join()
        store.setEnabled(false)
        assertFalse(store.enabled.value)
        assertSame(UpdateState.Unknown, store.state.value)
        store.setEnabled(true)
        assertTrue(store.enabled.value)
        // On again waits for the next start.
        assertSame(UpdateState.Unknown, store.state.value)
        assertEquals(listOf(false, true), saved)
    }

    @Test fun turnedOffWhileCheckingShowsNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val body = """{"tag_name":"1.18.0"}"""
        val store = UpdateStore(true, {}, UpdateChecker("1.17.0") { gate.await(); Reply(body) }, Dispatchers.Unconfined)
        val job = store.checkOnce(this)!!
        store.setEnabled(false)
        gate.complete(Unit)
        job.join()
        assertSame(UpdateState.Unknown, store.state.value)
    }

    @Test fun offThenOnWhileCheckingStillShowsNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val body = """{"tag_name":"1.18.0"}"""
        val store = UpdateStore(true, {}, UpdateChecker("1.17.0") { gate.await(); Reply(body) }, Dispatchers.Unconfined)
        val job = store.checkOnce(this)!!
        store.setEnabled(false)
        store.setEnabled(true)
        gate.complete(Unit)
        job.join()
        assertSame(UpdateState.Unknown, store.state.value)
    }

    @Test fun aFailedCheckStaysUnknown() = runBlocking {
        val store = store(Fetches(body = null))
        store.checkOnce(this)!!.join()
        assertSame(UpdateState.Unknown, store.state.value)
    }

    @Test fun everyStartAsksAndARetryAfterShowsTheLastRelease() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("updates").toFile()
        try {
            var now = 1_797_854_400_000L
            val schedule = CheckSchedule(java.io.File(root, "online_checks.json")) { now }
            fun recorded(fetches: Fetches) = UpdateStore(true, {}, UpdateChecker("1.17.0", fetches.fetch), Dispatchers.Unconfined, schedule)
            val first = Fetches()
            recorded(first).checkOnce(this)!!.join()
            assertEquals(1, first.count)
            // Issue 1585: a restart an hour later asks GitHub again.
            now += 3_600_000
            val second = Fetches()
            val restarted = recorded(second)
            restarted.checkOnce(this)!!.join()
            assertEquals(1, second.count)
            assertEquals(newer, restarted.state.value)
            // A 429 shows the last release it read, and its Retry-After holds the next start.
            val failing = Fetches()
            val broken = UpdateStore(true, {}, UpdateChecker("1.17.0") { failing.count++; throw HttpError(429, "60") }, Dispatchers.Unconfined, schedule)
            broken.checkOnce(this)!!.join()
            assertEquals(1, failing.count)
            assertEquals(newer, broken.state.value)
            val held = Fetches()
            assertEquals(newer, recorded(held).also { assertNull(it.checkOnce(this)) }.state.value)
            assertEquals(0, held.count)
            // Once the wait is over it asks again.
            now += 60_000
            val after = Fetches()
            recorded(after).checkOnce(this)!!.join()
            assertEquals(1, after.count)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun aNotModifiedStartKeepsTheBannerAndTheEtag() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("updates").toFile()
        try {
            val schedule = CheckSchedule(java.io.File(root, "online_checks.json"))
            val body = """{"tag_name":"1.18.0","html_url":"https://github.com/o/r"}"""
            val asked = mutableListOf<String?>()
            val checker = UpdateChecker("1.17.0") { asked += it; if (it == null) Reply(body, "\"e\"") else Reply(null, it) }
            UpdateStore(true, {}, checker, Dispatchers.Unconfined, schedule).checkOnce(this)!!.join()
            val again = UpdateStore(true, {}, checker, Dispatchers.Unconfined, schedule)
            again.checkOnce(this)!!.join()
            assertEquals(listOf(null, "\"e\""), asked)
            assertEquals(UpdateState.Available(Release("1.18.0", "https://github.com/o/r", "\"e\"")), again.state.value)
            assertEquals("\"e\"", UpdateStore.parseKept(schedule.result(CheckSchedule.APP_UPDATE)!!)!!.etag)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun whatTheRecordKeeps() {
        val release = Release("1.18.0", "https://github.com/o/r")
        assertEquals(release, UpdateStore.parseKept(UpdateStore.kept(release)))
        val tagged = release.copy(etag = "W/\"x\"")
        assertEquals(tagged, UpdateStore.parseKept(UpdateStore.kept(tagged)))
        assertEquals(Release("1.18.0", DEFAULT_RELEASE_URL), UpdateStore.parseKept("""{"version":"1.18.0","url":"https://evil.example"}"""))
        assertNull(UpdateStore.parseKept("""{"url":"x"}"""))
        assertNull(UpdateStore.parseKept("not json"))
    }
}
