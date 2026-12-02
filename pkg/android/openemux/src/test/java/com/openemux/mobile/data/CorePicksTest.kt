package com.openemux.mobile.data

import com.retroarch.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Choosing a core that has to be downloaded first (issue 1030): applied only once installed, and only if still wanted. */
class CorePicksTest {
    private val target = CorePicks.console(Console.GBA)
    private val buildbot = Console.GBA.cores.first()
    private val pokedaisy = PokeDaisy.GBA

    private class Run(scope: CoroutineScope, installed: Set<String> = emptySet(), val install: suspend (CoreDef, (Long, Long) -> Unit) -> Unit = { _, _ -> }) {
        val applied = mutableListOf<String>()
        val results = mutableListOf<CorePicks.Result>()
        val picks = CorePicks(scope, { it.id in installed }) { core, progress -> install(core, progress) }

        fun pick(target: String, core: CoreDef) = picks.pick(target, core, { applied += core.id }) { results += it }
    }

    @Test
    fun targetsAreNamedPerConsoleAndPerGame() {
        assertEquals("console:GBA", CorePicks.console(Console.GBA))
        assertEquals("rom:GBA/a.gba", CorePicks.rom("GBA/a.gba"))
    }

    @Test
    fun aCoreWithNothingToDownloadIsAppliedAtOnce() = runBlocking {
        val run = Run(this, installed = setOf(pokedaisy.id))
        assertNull(run.pick(target, buildbot))
        assertNull(run.pick(target, pokedaisy))
        assertEquals(listOf(buildbot.id, pokedaisy.id), run.applied)
        assertTrue(run.results.isEmpty())
        assertTrue(run.picks.progress.value.isEmpty())
    }

    @Test
    fun aCoreToDownloadIsAppliedOnceInstalled() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val run = Run(this, install = { _, progress -> progress(10, 0); progress(50, 100); gate.await() })
        val job = run.pick(target, pokedaisy)
        assertNotNull(job)
        yield()
        assertTrue(run.applied.isEmpty())
        assertEquals(CorePicks.Progress(pokedaisy.id, 50, 100), run.picks.progress.value[target])
        gate.complete(Unit)
        job!!.join()
        assertEquals(listOf(pokedaisy.id), run.applied)
        assertEquals(listOf<CorePicks.Result>(CorePicks.Result.Installed(pokedaisy)), run.results)
        assertTrue(run.picks.progress.value.isEmpty())
    }

    @Test
    fun aFailedDownloadKeepsThePreviousChoice() = runBlocking {
        val error = Setup.SetupException(R.string.data_setup_mismatch, pokedaisy.name, "", IOException("bad"))
        val run = Run(this, install = { _, _ -> throw error })
        run.pick(target, pokedaisy)!!.join()
        assertTrue(run.applied.isEmpty())
        assertEquals(listOf<CorePicks.Result>(CorePicks.Result.Failed(pokedaisy, error)), run.results)
        assertTrue(run.picks.progress.value.isEmpty())
    }

    @Test
    fun anUnexpectedIoErrorGetsWordsToo() = runBlocking {
        val run = Run(this, install = { _, _ -> throw IOException("disk full") })
        run.pick(target, pokedaisy)!!.join()
        val failed = run.results.single() as CorePicks.Result.Failed
        assertEquals(R.string.data_setup_failed, failed.error.reason)
        assertEquals("disk full", failed.error.detail)
    }

    @Test
    fun aDownloadThatEndsAfterAnotherPickChangesNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val run = Run(this, install = { _, progress -> gate.await(); progress(99, 99) })
        val job = run.pick(target, pokedaisy)!!
        yield()
        // The player goes back to the console's own core while it downloads.
        run.pick(target, buildbot)
        assertTrue(run.picks.progress.value.isEmpty())
        gate.complete(Unit)
        job.join()
        assertEquals(listOf(buildbot.id), run.applied)
        assertEquals(listOf<CorePicks.Result>(CorePicks.Result.Superseded(pokedaisy)), run.results)
        assertTrue(run.picks.progress.value.isEmpty())
    }

    @Test
    fun aPlainChoiceEndsAPendingPick() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val run = Run(this, install = { _, _ -> gate.await() })
        val rom = CorePicks.rom("GBA/a.gba")
        val job = run.pick(rom, pokedaisy)!!
        yield()
        var cleared = false
        run.picks.choose(rom) { cleared = true }
        assertTrue(cleared)
        gate.complete(Unit)
        job.join()
        assertTrue(run.applied.isEmpty())
        assertEquals(listOf<CorePicks.Result>(CorePicks.Result.Superseded(pokedaisy)), run.results)
    }

    @Test
    fun picksForDifferentTargetsDoNotTouchEachOther() = runBlocking(Dispatchers.Unconfined) {
        val run = Run(this)
        run.pick(CorePicks.console(Console.GB), PokeDaisy.GB)!!.join()
        run.pick(CorePicks.console(Console.NDS), PokeDaisy.DS)!!.join()
        assertEquals(listOf(PokeDaisy.GB.id, PokeDaisy.DS.id), run.applied)
    }

    @Test
    fun aFailedDownloadThePlayerMovedOnFromSaysNothing() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val run = Run(this, install = { _, _ -> gate.await(); throw IOException("offline") })
        val job = run.pick(target, pokedaisy)!!
        yield()
        run.pick(target, buildbot)
        gate.complete(Unit)
        job.join()
        assertEquals(listOf(buildbot.id), run.applied)
        assertEquals(listOf<CorePicks.Result>(CorePicks.Result.Superseded(pokedaisy)), run.results)
    }

    @Test
    fun anErrorThatIsNotAnIoErrorFailsThePickWithoutACrash() = runBlocking {
        val run = Run(this, install = { _, _ -> throw SecurityException("denied") })
        run.pick(target, pokedaisy)!!.join()
        val failed = run.results.single() as CorePicks.Result.Failed
        assertEquals(R.string.data_setup_failed, failed.error.reason)
        assertEquals("denied", failed.error.detail)
        assertTrue(run.applied.isEmpty())
    }
}
