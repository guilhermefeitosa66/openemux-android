package com.openemux.mobile.data.dumps

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DumpPassTest {
    @get:Rule val tmp = TemporaryFolder()

    private val gbBody = DumpFixtures.filler(32_768, seed = 3)
    private val gbcBody = DumpFixtures.filler(16_384, seed = 8)
    private val dumps = listOf(
        DumpFixtures.Dump(2, "GB", "Test Blocks (World) (Rev 2)", listOf(DumpFixtures.hashOf(gbBody)), "World", "En,Ja", "Rev 2"),
        DumpFixtures.Dump(3, "GBC", "Test Colors (Japan)", listOf(DumpFixtures.hashOf(gbcBody)), "Japan"),
    )
    private val info = mutableMapOf<String, Map<String, String>>()
    private val logs = mutableListOf<String>()
    private lateinit var roms: File
    private lateinit var pass: DumpPass

    private fun rom(console: Console, name: String, bytes: ByteArray): Rom {
        val file = File(roms, name).apply { writeBytes(bytes) }
        return Rom("${console.id}/$name", console, file, file.nameWithoutExtension)
    }

    private fun pass(list: DumpList, onLog: (String) -> Unit = {}) = DumpPass(
        Identifier(list, DumpCache(File(tmp.root, "checksums-${list.hashCode()}.json"))),
        { key -> info[key].orEmpty() },
        { changes -> changes.forEach { (key, change) -> info[key] = change(info[key].orEmpty()) } },
        { logs += it; onLog(it) },
    )

    @Before
    fun setUp() {
        roms = tmp.newFolder("roms")
        pass = pass(DumpFixtures.list(tmp.newFolder("app"), dumps))
    }

    @Test
    fun `a pass reads every game once and fills only the empty fields`() = runBlocking {
        val blocks = rom(Console.GB, "Blocks.gb", gbBody)
        val colors = rom(Console.GBC, "Colors.gbc", gbcBody)
        val other = rom(Console.GB, "Other.gb", DumpFixtures.filler(100, seed = 40))
        val arcade = rom(Console.ARCADE, "sf.zip", ByteArray(4))
        info[blocks.key] = mapOf("region" to "Brazil")
        assertFalse(pass.available())
        assertEquals(Identification.Status.PENDING, pass.status(blocks)!!.status)
        assertNull(pass.status(arcade))

        pass.refresh(listOf(blocks, colors, other, arcade))

        assertTrue(pass.available())
        // The player's region stays; the rest is filled.
        assertEquals(mapOf("region" to "Brazil", "languages" to "En,Ja", "version" to "Rev 2"), info[blocks.key])
        assertEquals(mapOf("region" to "Japan"), info[colors.key])
        assertNull(info[other.key])
        assertEquals("Test Blocks (World) (Rev 2)", pass.verifiedName(blocks))
        assertNull(pass.verifiedName(other))
        assertEquals(Identification.Status.UNKNOWN, pass.status(other)!!.status)
        val progress = pass.progress.value
        assertFalse(progress.running)
        assertEquals(3, progress.total)
        assertEquals(3, progress.done)
        assertTrue(progress.finishedAt > 0)
        assertTrue(pass.revision.value > 0)

        // Filled once: a field the player empties afterwards stays empty, and nothing is read again.
        info[colors.key] = emptyMap()
        val finished = progress.finishedAt
        pass.refresh(listOf(blocks, colors, other))
        assertEquals(emptyMap<String, String>(), info[colors.key])
        assertEquals("a pass that reads nothing shows nothing", finished, pass.progress.value.finishedAt)
    }

    @Test
    fun `a game with every field typed is marked filled without a write`() = runBlocking {
        val colors = rom(Console.GBC, "Colors.gbc", gbcBody)
        info[colors.key] = mapOf("region" to "USA")
        var writes = 0
        val counting = DumpPass(pass.identifier, { info[it].orEmpty() }, { writes++ })
        counting.refresh(listOf(colors))
        assertEquals(0, writes)
        assertTrue(pass.identifier.isFilled(colors.file))
    }

    @Test
    fun `Cancel stops the pass, and the next one goes on`() = runBlocking {
        lateinit var cancelling: DumpPass
        cancelling = pass(DumpFixtures.list(tmp.newFolder("c"), dumps)) { if (it.startsWith("dump pass start")) cancelling.cancel() }
        val blocks = rom(Console.GB, "Blocks.gb", gbBody)
        cancelling.refresh(listOf(blocks))
        assertEquals(0, cancelling.progress.value.done)
        assertTrue(cancelling.identifier.needsReading(blocks.file, "GB"))
        assertNull(info[blocks.key])
    }

    @Test
    fun `without a list nothing is read and nothing shows`() = runBlocking {
        val none = pass(DumpList(File(tmp.root, "none/identity.db"), { null }, ::JdbcSql))
        val blocks = rom(Console.GB, "Blocks.gb", gbBody)
        none.refresh(listOf(blocks))
        assertFalse(none.available())
        assertEquals(0, none.progress.value.total)
        assertEquals(Identification.Status.NOT_CHECKED, none.status(blocks)!!.status)
        // Only arcade: nothing to do either.
        pass.refresh(listOf(rom(Console.ARCADE, "sf.zip", ByteArray(4))))
        assertEquals(0, pass.progress.value.total)
    }

    @Test
    fun `Game details reads one game on demand`() = runBlocking {
        val blocks = rom(Console.GB, "Blocks.gb", gbBody)
        val before = pass.revision.value
        assertEquals("Test Blocks (World) (Rev 2)", pass.check(blocks)!!.name)
        assertTrue(pass.revision.value > before)
        assertEquals(Identification.Status.VERIFIED, pass.status(blocks)!!.status)
        assertNull(pass.check(rom(Console.ARCADE, "sf.zip", ByteArray(4))))
    }

    @Test
    fun `a game that fails to read is skipped, not the pass`() = runBlocking {
        val broken = DumpPass(
            Identifier(DumpFixtures.list(tmp.newFolder("b"), dumps), object : DumpCache(File(tmp.root, "b.json")) {
                override fun put(path: String, entry: DumpEntry) = throw IllegalStateException("disk full")
            }),
            { info[it].orEmpty() }, { }, { logs += it },
        )
        val blocks = rom(Console.GB, "Blocks.gb", gbBody)
        broken.refresh(listOf(blocks))
        assertEquals(1, broken.progress.value.done)
        assertTrue(logs.any { it.startsWith("dump pass skipped") })
        assertEquals(Identification.Status.NOT_CHECKED, broken.check(blocks)!!.status)
    }
}
