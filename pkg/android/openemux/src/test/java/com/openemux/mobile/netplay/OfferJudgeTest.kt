package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Rom
import com.openemux.mobile.share.CoreIdentity
import com.openemux.mobile.share.HashCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Whether this phone can join the host's game, decided before the game starts (issues 1076 and 1285). */
class OfferJudgeTest {
    private val dir = Files.createTempDirectory("judge").toFile()
    private val game = File(dir, "game.nes").apply { writeBytes(ByteArray(100) { it.toByte() }) }
    private val other = File(dir, "other.nes").apply { writeBytes(ByteArray(100) { 7 }) }
    private val big = File(dir, "big.nes").apply { writeBytes(ByteArray(200)) }
    private val sha = fileSha256(game)
    private val offer = Offer("Game", "FC", sha, 100, "fceumm_libretro.so", "FCEUmm", "v2.0", "pc")
    private val roms = listOf(
        Rom("FC/big.nes", Console.FC, big, "Big"),
        Rom("FC/other.nes", Console.FC, other, "Other"),
        Rom("SFC/game.nes", Console.SFC, game, "Wrong console"),
        Rom("FC/game.nes", Console.FC, game, "Game"),
    )
    private val read = mutableListOf<File>()
    private val ensured = mutableListOf<CoreDef>()

    private fun judge(
        offer: Offer = this.offer,
        installed: () -> Boolean = { true },
        identity: CoreIdentity = CoreIdentity("FCEUmm", "v2.0"),
        wanted: Rom? = null,
        ensure: suspend (CoreDef) -> Unit = { ensured += it },
    ) = runBlocking {
        OfferJudge(
            roms = { roms },
            sha256 = { read += it; fileSha256(it) },
            installed = { installed() },
            ensureCore = ensure,
            identity = { identity },
        ).judge(offer, wanted)
    }

    @Test
    fun `the same file and the same core are ready, from any platform's core file`() {
        listOf("fceumm_libretro.so", "fceumm_libretro.dll", "fceumm_libretro.dylib", "fceumm_libretro_android.so").forEach { file ->
            val verdict = judge(offer.copy(coreFile = file))
            assertEquals(JoinStatus.READY, verdict.status)
            assertEquals(game, verdict.rom!!.file)
            assertEquals(Console.FC, verdict.rom!!.console)
            assertEquals("fceumm", verdict.core!!.id)
        }
        // Files of another size are never read, nor is a core fetched that is there.
        assertTrue(big !in read)
        assertTrue(ensured.isEmpty())
    }

    @Test
    fun `joining from the host's game starts that very game, searched first`() {
        val copy = Rom("FC/copy.nes", Console.FC, File(dir, "copy.nes").apply { writeBytes(game.readBytes()) }, "Copy")
        val verdict = judge(wanted = copy)
        assertEquals(copy, verdict.rom)
        assertEquals(listOf(copy.file), read)
    }

    @Test
    fun `joining from another game names the host's`() {
        assertEquals(Verdict(JoinStatus.OTHER_GAME, roms[3]), judge(wanted = roms[1]))
        // Another size is never read; the same file on another console is another game too.
        assertEquals(JoinStatus.OTHER_GAME, judge(wanted = roms[0]).status)
        assertTrue(big !in read)
        assertEquals(JoinStatus.OTHER_GAME, judge(wanted = roms[2]).status)
    }

    @Test
    fun `no file with the host's hash is a missing game, or another version of one of the same name`() {
        assertEquals(JoinStatus.MISSING_GAME, judge(offer.copy(sha256 = "f".repeat(64), title = "Nothing alike")).status)
        assertEquals(JoinStatus.MISSING_GAME, judge(offer.copy(size = 5, title = "")).status)
        // The same name on letters and digits, case aside: the game's name, or its file's.
        assertEquals(JoinStatus.DIFFERENT_GAME, judge(offer.copy(sha256 = "f".repeat(64), title = "  g-a-m-e!")).status)
        assertEquals(JoinStatus.DIFFERENT_GAME, judge(offer.copy(sha256 = "f".repeat(64), title = "BIG")).status)
        assertEquals(JoinStatus.DIFFERENT_GAME, judge(offer.copy(sha256 = "f".repeat(64)), wanted = roms[1]).status)
    }

    @Test
    fun `a console that never plays together, or one this app does not know, is a missing game`() {
        assertEquals(Verdict(JoinStatus.MISSING_GAME), judge(offer.copy(console = "GBA")))
        assertEquals(Verdict(JoinStatus.MISSING_GAME), judge(offer.copy(console = "XX")))
        assertTrue(read.isEmpty())
        // An alias is the console.
        assertEquals(JoinStatus.READY, judge(offer.copy(console = "nes")).status)
    }

    @Test
    fun `a core that does not play together, or is not there, is a missing core`() {
        assertEquals(Verdict(JoinStatus.CORE_MISSING, roms[3]), judge(offer.copy(coreFile = "bsnes_libretro.so")))
        assertEquals(Verdict(JoinStatus.CORE_MISSING, roms[3]), judge(offer.copy(coreFile = "something.so")))
        val missing = judge(installed = { false })
        assertEquals(JoinStatus.CORE_MISSING, missing.status)
        assertEquals("fceumm", missing.core!!.id)
    }

    @Test
    fun `a core the phone knows but never downloaded comes down first`() {
        var there = false
        assertEquals(JoinStatus.READY, judge(installed = { there }, ensure = { ensured += it; there = true }).status)
        assertEquals(listOf("fceumm"), ensured.map { it.id })
        // A download that fails is a missing core; leaving stops the check.
        val offline = java.io.IOException("offline")
        assertEquals(Verdict(JoinStatus.CORE_MISSING, roms[3], judge().core, failure = offline), judge(installed = { false }, ensure = { throw offline }))
        try {
            judge(installed = { false }, ensure = { throw CancellationException("left") })
            fail()
        } catch (_: CancellationException) {
        }
    }

    @Test
    fun `another core name or another version is another version`() {
        assertEquals(Verdict(JoinStatus.CORE_VERSION, roms[3], judge().core, "v2.0"), judge(identity = CoreIdentity("Mesen", "v2.0")))
        assertEquals("v1.9", judge(identity = CoreIdentity("FCEUmm", "v1.9")).mine)
        // Unknown on both sides is the same.
        assertEquals(JoinStatus.READY, judge(offer.copy(coreName = "", coreVersion = ""), identity = CoreIdentity.UNKNOWN).status)
    }

    @Test
    fun `titles match on their letters and digits`() {
        assertTrue(OfferJudge.sameTitle(roms[1], "other"))
        assertFalse(OfferJudge.sameTitle(roms[1], "--"))
        assertFalse(OfferJudge.sameTitle(roms[1], "Another"))
    }

    @Test
    fun `hashes are remembered between checks`() {
        val cache = HashCache(File(dir, "hashes.json"))
        val hashes = RomHashes(cache)
        assertEquals(sha, hashes.sha256(game))
        assertEquals(sha, cache.lookup(game.path, game.length(), game.lastModified()))
        assertEquals(sha, RomHashes(HashCache(File(dir, "hashes.json"))).sha256(game))
        assertNull(hashes.sha256(File(dir, "missing.nes")))
    }
}
