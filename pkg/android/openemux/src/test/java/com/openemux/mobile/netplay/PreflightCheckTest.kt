package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Rom
import com.openemux.mobile.share.CoreIdentity
import com.openemux.mobile.share.HashCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Whether this phone can join the host's game, decided before the game starts (issue 1076). */
class PreflightCheckTest {
    private val dir = Files.createTempDirectory("preflight").toFile()
    private val game = File(dir, "game.nes").apply { writeBytes(ByteArray(100) { it.toByte() }) }
    private val other = File(dir, "other.nes").apply { writeBytes(ByteArray(100) { 7 }) }
    private val big = File(dir, "big.nes").apply { writeBytes(ByteArray(200)) }
    private val sha = fileSha256(game)
    private val info = HostInfo("Game", "FC", sha, 100, "fceumm", "FCEUmm", "v2.0", Netplay.PORT)
    private val roms = listOf(
        Rom("FC/big.nes", Console.FC, big, "Big"),
        Rom("FC/other.nes", Console.FC, other, "Other"),
        Rom("SFC/game.nes", Console.SFC, game, "Wrong console"),
        Rom("FC/game.nes", Console.FC, game, "Game"),
    )
    private val read = mutableListOf<File>()
    private val ensured = mutableListOf<CoreDef>()

    private fun check(
        info: HostInfo = this.info,
        installed: Boolean = true,
        identity: CoreIdentity = CoreIdentity("FCEUmm", "v2.0"),
        wanted: Rom? = null,
    ) = runBlocking {
        PreflightCheck(
            roms = { roms },
            sha256 = { read += it; fileSha256(it) },
            installed = { installed },
            ensureCore = { ensured += it },
            identity = { identity },
        ).check(info, wanted)
    }

    @Test
    fun `joining from the host's game starts that very game`() {
        val copy = Rom("FC/copy.nes", Console.FC, File(dir, "copy.nes").apply { writeBytes(game.readBytes()) }, "Copy")
        val result = check(wanted = copy) as PreflightResult.Ready
        // The game the join started from, not the first identical file of the library.
        assertEquals(copy, result.rom)
        assertEquals(listOf(copy.file), read)
    }

    @Test
    fun `joining from another game names the host's`() {
        val other = roms[1]
        assertEquals(PreflightResult.OtherGame(info, other), check(wanted = other))
        val bigRom = roms[0]
        assertEquals(PreflightResult.OtherGame(info, bigRom), check(wanted = bigRom))
        // Another size is never read; the same file on another console is another game too.
        assertTrue(bigRom.file !in read)
        val wrongConsole = roms[2]
        assertEquals(PreflightResult.OtherGame(info, wrongConsole), check(wanted = wrongConsole))
        // A host that plays nothing allowed says so first.
        assertEquals(PreflightResult.NotAllowed(info.copy(core = "bsnes")), check(info.copy(core = "bsnes"), wanted = other))
    }

    @Test
    fun `joining from another game when the library lacks the host's is no game`() {
        val missing = info.copy(sha256 = "f".repeat(64))
        assertEquals(PreflightResult.NoGame(missing), check(missing, wanted = roms[1]))
    }

    @Test
    fun `the same file and the same core are ready`() {
        val result = check() as PreflightResult.Ready
        assertEquals(game, result.rom.file)
        assertEquals(Console.FC, result.rom.console)
        assertEquals("fceumm", result.core.id)
        // Files of another size are never read.
        assertTrue(big !in read)
        assertTrue(ensured.isEmpty())
    }

    @Test
    fun `a core the phone knows but never downloaded comes down first`() {
        assertTrue(check(installed = false) is PreflightResult.Ready)
        assertEquals(listOf("fceumm"), ensured.map { it.id })
    }

    @Test
    fun `a console or core that does not play together is not allowed`() {
        assertEquals(PreflightResult.NotAllowed(info.copy(console = "GBA")), check(info.copy(console = "GBA")))
        assertEquals(PreflightResult.NotAllowed(info.copy(console = "XX")), check(info.copy(console = "XX")))
        assertEquals(PreflightResult.NotAllowed(info.copy(core = "bsnes")), check(info.copy(core = "bsnes")))
    }

    @Test
    fun `no file with the host's hash is no game`() {
        assertEquals(PreflightResult.NoGame(info.copy(sha256 = "f".repeat(64))), check(info.copy(sha256 = "f".repeat(64))))
        assertEquals(PreflightResult.NoGame(info.copy(size = 5)), check(info.copy(size = 5)))
    }

    @Test
    fun `another core or another version is said apart`() {
        assertEquals(PreflightResult.OtherCore(info), check(identity = CoreIdentity("Mesen", "v2.0")))
        assertEquals(PreflightResult.OtherVersion(info, "v1.9"), check(identity = CoreIdentity("FCEUmm", "v1.9")))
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
