package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** What "Update emulators" reads from the buildbot without downloading an archive (issue 1361). */
class EmulatorUpdatesTest {
    private lateinit var root: File
    private lateinit var bot: FakeBuildbot

    @Before
    fun setUp() {
        root = Files.createTempDirectory("updates").toFile()
        bot = FakeBuildbot()
    }

    @After
    fun tearDown() {
        bot.close()
        root.deleteRecursively()
    }

    @Test
    fun anIndexRecordCountsOnlyForItsEntryAndTheFileInstalledThen() {
        val records = CoreIndexRecords(File(root, "setup"))
        assertFalse(records.matches("ppsspp.so", 0x0494dfd7L, 0x5f66908dL))
        records.record("ppsspp.so", 0x0494dfd7L, 0x5f66908dL)
        assertEquals("0494dfd7 5f66908d", File(root, "setup/core-ppsspp.so.index").readText())
        assertTrue(records.matches("ppsspp.so", 0x0494dfd7L, 0x5f66908dL))
        // A new index entry, a file changed since, no file at all, another core.
        assertFalse(records.matches("ppsspp.so", 0x12345678L, 0x5f66908dL))
        assertFalse(records.matches("ppsspp.so", 0x0494dfd7L, 0x1L))
        assertFalse(records.matches("ppsspp.so", 0x0494dfd7L, null))
        assertFalse(records.matches("mgba.so", 0x0494dfd7L, 0x5f66908dL))
        // A record that is not two CRCs counts for nothing.
        File(root, "setup/core-ppsspp.so.index").writeText("0494dfd7")
        assertFalse(records.matches("ppsspp.so", 0x0494dfd7L, 0x5f66908dL))
        assertEquals("0000abcd", crcHex(0xabcdL))
    }

    @Test
    fun theCoreIndexKeepsWellFormedLinesOnly() {
        val index = parseCoreIndex(
            """
            2026-12-11 0387a1fc gw_libretro_android.so.zip

            2026-12-11 a1296380 ppsspp_libretro_android.so.zip
            not a line
            2026-12-11 zzzz bad_libretro_android.so.zip
            """.trimIndent(),
        )
        assertEquals(mapOf("gw_libretro_android.so.zip" to 0x0387a1fcL, "ppsspp_libretro_android.so.zip" to 0xa1296380L), index)
    }

    @Test
    fun aFilesCrcIsReadAndAMissingOneHasNone() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val file = File(root, "a").apply { writeBytes(data) }
        assertEquals(FakeBuildbot.crc(data), crc32(file))
        assertNull(crc32(File(root, "missing")))
    }

    @Test
    fun theDirectoryIsReadFromTheTail() {
        val zip = FakeBuildbot.zip(mapOf("dir/" to ByteArray(0), "dir/a.ini" to "abc".toByteArray(), "b.info" to ByteArray(5000) { 1 }), comment = "made by a test")
        val parsed = ZipDirectory.parse(zip, zip.size.toLong()) as ZipDirectory.Parsed.Entries
        assertEquals(listOf("dir/", "dir/a.ini", "b.info"), parsed.entries.map { it.name })
        assertTrue(parsed.entries[0].directory)
        assertFalse(parsed.entries[1].directory)
        assertEquals(FakeBuildbot.crc("abc".toByteArray()), parsed.entries[1].crc)
        assertEquals(5000L, parsed.entries[2].size)
    }

    @Test
    fun aTailTooShortForTheDirectorySaysHowMuchItNeeds() {
        val zip = FakeBuildbot.zip((1..50).associate { "file-$it.ini" to ByteArray(10) })
        val needs = ZipDirectory.parse(zip.copyOfRange(zip.size - 100, zip.size), zip.size.toLong()) as ZipDirectory.Parsed.Needs
        val again = ZipDirectory.parse(zip.copyOfRange((zip.size - needs.bytes).toInt(), zip.size), zip.size.toLong())
        assertEquals(50, (again as ZipDirectory.Parsed.Entries).entries.size)
    }

    @Test
    fun whatIsNotAReadableZipIsUnreadable() {
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(ByteArray(100) { 7 }, 100))
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(ByteArray(10), 10))
        val zip = FakeBuildbot.zip(mapOf("a" to "x".toByteArray()))
        // ZIP64: the end record's count says "see the ZIP64 record".
        val zip64 = zip.copyOf().also { val end = it.size - 22; it[end + 10] = -1; it[end + 11] = -1 }
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(zip64, zip64.size.toLong()))
        // A damaged header where the directory should start.
        val damaged = zip.copyOf().also { val end = it.size - 22; val at = le32(it, end + 16); it[at] = 0 }
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(damaged, damaged.size.toLong()))
        // A directory that runs past the end of what was read.
        val shortened = zip.copyOf().also { val end = it.size - 22; it[end + 10] = 2; it[end + 8] = 2 }
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(shortened, shortened.size.toLong()))
        // A name longer than the tail holds.
        val longName = zip.copyOf().also { val end = it.size - 22; val at = le32(it, end + 16); it[at + 28] = -1; it[at + 29] = 0x7F }
        assertEquals(ZipDirectory.Parsed.Unreadable, ZipDirectory.parse(longName, longName.size.toLong()))
    }

    @Test
    fun theHttpRequestsReadTextTailsAndSizes() {
        val body = ByteArray(10_000) { (it % 13).toByte() }
        bot.files["/a.zip"] = body
        bot.files["/index"] = "hello".toByteArray()
        assertEquals("hello", UrlBuildbotHttp.text("${bot.base}/index"))
        val tail = UrlBuildbotHttp.tail("${bot.base}/a.zip", 100)!!
        assertEquals(10_000L, tail.total)
        assertArrayEquals(body.copyOfRange(9_900, 10_000), tail.bytes)
        assertEquals(10_000L, UrlBuildbotHttp.size("${bot.base}/a.zip"))
        assertEquals("GET /a.zip bytes=-100", bot.requests[1])
    }

    @Test
    fun theHttpRequestsReportWhatTheyCannotRead() {
        bot.files["/a.zip"] = ByteArray(1000)
        bot.failing += "/a.zip"
        assertEquals(404, runCatching { UrlBuildbotHttp.text("${bot.base}/none") }.exceptionOrNull().let { (it as HttpError).code })
        assertEquals(500, runCatching { UrlBuildbotHttp.tail("${bot.base}/a.zip", 10) }.exceptionOrNull().let { (it as HttpError).code })
        assertEquals(404, runCatching { UrlBuildbotHttp.size("${bot.base}/none") }.exceptionOrNull().let { (it as HttpError).code })
        bot.failing.clear()
        // A server that sends the whole file instead of its end: nothing read, nothing known.
        bot.ignoreRanges = true
        assertNull(UrlBuildbotHttp.tail("${bot.base}/a.zip", 10))
    }

    @Test
    fun aRangeAnswerWithoutTotalOrLongerThanAskedIsNotTrusted() {
        bot.files["/a.zip"] = ByteArray(1000)
        // Asked for more than the file: the server sends all of it, within the limit.
        assertEquals(1000, UrlBuildbotHttp.tail("${bot.base}/a.zip", 5000)!!.bytes.size)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/nototal") { ex -> ex.sendResponseHeaders(206, 3); ex.responseBody.use { it.write(byteArrayOf(1, 2, 3)) } }
        server.createContext("/long") { ex ->
            ex.responseHeaders.add("Content-Range", "bytes 0-99999/100000")
            ex.sendResponseHeaders(206, 100_000)
            ex.responseBody.use { it.write(ByteArray(100_000)) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertNull(UrlBuildbotHttp.tail("$base/nototal", 3))
            assertNull(UrlBuildbotHttp.tail("$base/long", 10))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun anArchiveIsOutdatedWhenAnyFileItKeepsDiffers() {
        val dir = File(root, "system").apply { mkdirs() }
        val files = mapOf("PPSSPP/compat.ini" to "new".toByteArray(), "PPSSPP/font.pgf" to ByteArray(300) { 3 }, "PPSSPP/" to ByteArray(0))
        bot.files["/PPSSPP.zip"] = FakeBuildbot.zip(files)
        val url = "${bot.base}/PPSSPP.zip"
        val keepAll: (String) -> String? = { it }
        // Nothing on the device yet: outdated, with the archive's size.
        assertEquals(true to bot.files.getValue("/PPSSPP.zip").size.toLong(), archiveOutdated(UrlBuildbotHttp, url, dir, keepAll))
        File(dir, "PPSSPP").mkdirs()
        File(dir, "PPSSPP/compat.ini").writeText("new")
        File(dir, "PPSSPP/font.pgf").writeBytes(ByteArray(300) { 3 })
        assertEquals(false, archiveOutdated(UrlBuildbotHttp, url, dir, keepAll)!!.first)
        // Same size, other bytes.
        File(dir, "PPSSPP/compat.ini").writeText("old")
        assertEquals(true, archiveOutdated(UrlBuildbotHttp, url, dir, keepAll)!!.first)
        // Only what the install keeps counts.
        assertEquals(false, archiveOutdated(UrlBuildbotHttp, url, dir) { it.takeIf { name -> name.endsWith(".pgf") } }!!.first)
        assertEquals(0, bot.downloads())
    }

    @Test
    fun aBigDirectoryTakesASecondLookAndAnUnreadableOneIsUnknown() {
        val dir = File(root, "info").apply { mkdirs() }
        val entries = (1..1500).associate { "a-rather-long-core-name-to-fill-the-directory-number-$it.info" to "v$it".toByteArray() }
        entries.forEach { (name, data) -> File(dir, name).writeBytes(data) }
        bot.files["/info.zip"] = FakeBuildbot.zip(entries)
        assertEquals(false, archiveOutdated(UrlBuildbotHttp, "${bot.base}/info.zip", dir) { it }!!.first)
        assertEquals(2, bot.requests.count { it.startsWith("GET /info.zip bytes=") })
        // The second look refused: unknown.
        var asked = 0
        val once = object : BuildbotHttp by UrlBuildbotHttp {
            override fun tail(url: String, bytes: Long) = if (asked++ == 0) UrlBuildbotHttp.tail(url, bytes) else null
        }
        assertNull(archiveOutdated(once, "${bot.base}/info.zip", dir) { it })
        bot.files["/junk.zip"] = ByteArray(500) { 9 }
        assertNull(archiveOutdated(UrlBuildbotHttp, "${bot.base}/junk.zip", dir) { it })
        bot.ignoreRanges = true
        assertNull(archiveOutdated(UrlBuildbotHttp, "${bot.base}/info.zip", dir) { it })
        assertEquals(0, bot.downloads())
    }

    private fun le32(b: ByteArray, at: Int) = (0..3).sumOf { (b[at + it].toInt() and 0xFF) shl (8 * it) }
}
