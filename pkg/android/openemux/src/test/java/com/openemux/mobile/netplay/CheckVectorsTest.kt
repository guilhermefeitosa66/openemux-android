package com.openemux.mobile.netplay

import com.openemux.mobile.data.Rom
import com.openemux.mobile.share.CoreIdentity
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

/**
 * The shared test vectors of the play-together check (issue 1285): `netplay/check_vectors.json` is OpenEmux's
 * `tests/fixtures/netplay/check_vectors.json` as merged by issue 1284 (commit 687ce390), copied as is: our own
 * synthetic data, MIT. The desktop's `tests/test_netplay_vectors.py` replays the same file, so a session between the
 * two apps says, byte for byte, what both expect.
 */
class CheckVectorsTest {
    private val vectors = JSONObject(javaClass.getResource("/netplay/check_vectors.json")!!.readText())

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun lines(transcript: JSONObject, from: String) =
        transcript.getJSONArray("lines").objects().filter { it.getString("from") == from }.map { it.getJSONObject("message") }

    private fun stream(messages: List<JSONObject>) = ByteArrayInputStream(messages.joinToString("") { "$it\n" }.toByteArray())

    private fun sent(out: ByteArrayOutputStream) = out.toString(Charsets.UTF_8.name()).lines().filter { it.isNotEmpty() }.map(::JSONObject)

    private fun assertSameLines(name: String, expected: List<JSONObject>, actual: List<JSONObject>) {
        assertEquals("$name: how many lines", expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals("$name: expected $e, sent $a", canon(e), canon(a)) }
    }

    /** A JSON value as plain maps, lists and longs: key order and number types aside. */
    private fun canon(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { canon(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { canon(value.get(it)) }
        is Int -> value.toLong()
        else -> value
    }

    @Test
    fun `the constants and the allowed table are the shared ones`() {
        assertEquals(vectors.getInt("protocol"), NetplayCheck.PROTOCOL)
        assertEquals(vectors.getJSONObject("ports").getInt("netplay"), Netplay.PORT)
        assertEquals(vectors.getJSONObject("ports").getInt("check"), NetplayAddress("h").channelPort)
        val table = vectors.getJSONObject("allowed_cores")
        assertEquals(table.keys().asSequence().toSet(), Netplay.ALLOWED.keys.map { it.id }.toSet())
        Netplay.ALLOWED.keys.forEach { console ->
            val stems = table.getJSONArray(console.id)
            assertEquals((0 until stems.length()).map(stems::getString), Netplay.allowedStems(console))
        }
    }

    @Test
    fun `every proof is the shared one`() {
        vectors.getJSONArray("proofs").objects().forEach {
            assertEquals(it.toString(), it.getString("proof"), NetplayCheck.proof(it.getString("code"), it.getString("nonce")))
        }
    }

    @Test
    fun `every core file has the shared stem and the shared consoles`() {
        vectors.getJSONArray("core_ids").objects().forEach { entry ->
            val file = entry.getString("filename")
            assertEquals(file, entry.getString("stem"), Netplay.coreStem(file))
            val allowed = entry.getJSONArray("allowed_on").let { a -> (0 until a.length()).map(a::getString).toSet() }
            assertEquals(file, allowed, Netplay.ALLOWED.keys.filter { Netplay.coreFor(it, file) != null }.map { it.id }.toSet())
        }
    }

    @Test
    fun `this app as the host says every host line of every transcript`() {
        vectors.getJSONArray("transcripts").objects().filter { "host" in it.getJSONArray("sides").toList() }.forEach { t ->
            val name = t.getString("name")
            val offer = Offer.fromJson(t.getJSONObject("offer"))!!
            val reports = mutableListOf<List<String>>()
            val nicks = mutableListOf<String>()
            val start = if (t.isNull("host_start")) null else t.getInt("host_start")
            val host = CheckHost(offer, t.getString("code"), { r ->
                reports += when (r) {
                    JoinerReport.OtherVersion -> listOf(NetplayCheck.PROTOCOL_MISMATCH, "")
                    is JoinerReport.Status -> listOf(r.status.id, r.nick)
                }
            }, { nick -> nicks += nick; start }, nonce = { t.getString("nonce") })
            host.failedProofs = t.getInt("failed_proofs_before")
            val out = ByteArrayOutputStream()
            host.serve(CheckLine(stream(lines(t, "joiner")), out))
            assertSameLines(name, lines(t, "host"), sent(out))
            val expected = t.getJSONArray("host_reports").let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { listOf(it.getString(0), it.getString(1)) } } }
            assertEquals(name, expected, reports)
            assertEquals(name, t.getInt("failed_proofs_after"), host.failedProofs)
            assertEquals(name, start != null && t.optString("joiner_status") == "ready", host.started)
        }
    }

    @Test
    fun `this app as the joiner says every joiner line and reaches every result`() {
        vectors.getJSONArray("transcripts").objects().filter { "joiner" in it.getJSONArray("sides").toList() }.forEach { t ->
            val name = t.getString("name")
            val status = JoinStatus.of(t.opt("joiner_status"))
            val out = ByteArrayOutputStream()
            val result = runCatching {
                runBlocking {
                    CheckJoiner.check(CheckLine(stream(lines(t, "host")), out), t.getString("joiner_code"), t.getString("joiner_nick")) { status!! to Unit }
                }
            }
            assertSameLines(name, lines(t, "joiner"), sent(out))
            val expected = t.getJSONObject("joiner_result")
            when {
                expected.has("go") -> assertEquals(name, expected.getInt("go"), (result.getOrThrow() as JoinOutcome.Go).port)
                JoinStatus.of(expected.getString("error")) != null ->
                    assertEquals(name, JoinStatus.of(expected.getString("error")), (result.getOrThrow() as JoinOutcome.Refused).status)
                else -> {
                    val error = (result.exceptionOrNull() as? CheckException)?.error ?: fail("$name: $result")
                    assertEquals(name, expected.getString("error"), WIRE_ERRORS.getValue(error as CheckError))
                }
            }
        }
    }

    @Test
    fun `every judging case gives the shared status`() {
        val dir = Files.createTempDirectory("vectors").toFile()
        vectors.getJSONArray("judging").objects().forEach { case ->
            val name = case.getString("name")
            val hashes = mutableMapOf<File, String>()
            val roms = case.getJSONArray("library").objects().mapIndexed { i, entry ->
                val path = entry.getString("path")
                val file = File(dir, "$name-$i-${File(path).name}")
                RandomAccessFile(file, "rw").use { it.setLength(entry.getLong("size")) }
                hashes[file] = entry.getString("sha256")
                Rom(path, Netplay.console(File(path).parentFile!!.name)!!, file, entry.getString("name")) to file
            }
            val installed = case.getJSONObject("installed")
            val picked = case.optString("picked").takeIf { !case.isNull("picked") }?.let { p -> roms.first { it.first.key == p }.first }
            val verdict = runBlocking {
                OfferJudge(
                    roms = { roms.map { it.first } },
                    sha256 = { hashes[it] },
                    installed = { installed.has(it.stem) },
                    ensureCore = {},
                    identity = { core -> installed.getJSONObject(core.stem).let { CoreIdentity(it.getString("name"), it.getString("version")) } },
                ).judge(Offer.fromJson(case.getJSONObject("offer"))!!, picked)
            }
            assertEquals(name, case.getString("expected"), verdict.status.id)
        }
    }

    private fun JSONArray.toList() = (0 until length()).map(::getString)

    companion object {
        private val WIRE_ERRORS = mapOf(
            CheckError.UNREACHABLE to "unreachable", CheckError.NOT_HOSTING to "unreachable", CheckError.WRONG_CODE to "wrong_code",
            CheckError.HOST_FAILED to "host_failed", CheckError.PROTOCOL_ERROR to "protocol_error",
        )
    }
}
