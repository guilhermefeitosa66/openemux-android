package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/** The play-together check's pieces and both its sides, beyond the shared vectors (issue 1285). */
class NetplayCheckTest {
    private val offer = Offer("Game", "SFC", "ab".repeat(32), 4096, "snes9x_libretro_android.so", "Snes9x", "1.62.3", "pixel")

    private fun stream(vararg lines: Any) = ByteArrayInputStream(lines.joinToString("") { "$it\n" }.toByteArray())

    private fun error(block: () -> Unit): CheckError? = try {
        block()
        null
    } catch (e: CheckException) {
        e.error
    }

    private fun joiner(input: InputStream, out: ByteArrayOutputStream = ByteArrayOutputStream(), status: JoinStatus = JoinStatus.READY, closed: CheckError = CheckError.PROTOCOL_ERROR) =
        runBlocking { CheckJoiner.check(CheckLine(input, out, closed = closed), "K7MQ2P", "phone") { status to "verdict" } }

    private fun hello(nonce: String = "00") = JSONObject().put("hello", 2).put("nonce", nonce)

    @Test
    fun `the code compares without spaces or dashes, in capitals`() {
        assertEquals("K7MQ2P", NetplayCheck.normalizeCode(" k7m-\tq2p\n"))
        assertEquals(NetplayCheck.proof("K7MQ2P", "aa"), NetplayCheck.proof("k7m q2p", "aa"))
        // HMAC pads an empty key with zeros: the same as one zero byte, never an exception.
        assertEquals(64, NetplayCheck.proof(" - ", "aa").length)
        assertTrue(NetplayCheck.sameProof("ab", "ab"))
        assertFalse(NetplayCheck.sameProof("ab", "ac"))
        assertTrue(NetplayCheck.nonce().matches(Regex("[0-9a-f]{32}")))
        assertFalse(NetplayCheck.nonce() == NetplayCheck.nonce())
    }

    @Test
    fun `a received name is made safe to show`() {
        assertEquals("Ana", NetplayCheck.cleanNick("  A\u0000n\u001fa\u007f \n"))
        assertEquals("", NetplayCheck.cleanNick(42))
        assertEquals("", NetplayCheck.cleanNick(null))
        assertEquals("x".repeat(31), NetplayCheck.cleanNick("x".repeat(40)))
        // Cut by characters, never in the middle of one.
        val emoji = "\uD83C\uDFAE".repeat(40)
        assertEquals(31, NetplayCheck.cleanNick(emoji).codePointCount(0, NetplayCheck.cleanNick(emoji).length))
    }

    @Test
    fun `an integer is a JSON integer`() {
        assertEquals(2L, NetplayCheck.integer(2))
        assertEquals(5_000_000_000L, NetplayCheck.integer(5_000_000_000L))
        assertNull(NetplayCheck.integer(2.0))
        assertNull(NetplayCheck.integer(true))
        assertNull(NetplayCheck.integer("2"))
    }

    @Test
    fun `an offer survives the trip, and a broken one is refused`() {
        assertEquals(offer, Offer.fromJson(offer.toJson()))
        assertEquals(offer, Offer.fromJson(offer.toJson().apply { getJSONObject("game").put("sha256", "AB".repeat(32)) }))
        // Optional: the title, the core's name and version, the nick.
        val bare = JSONObject().put("game", JSONObject().put("console", "SFC").put("sha256", "ab".repeat(32)).put("size", 1))
            .put("core", JSONObject().put("filename", "f.so"))
        assertEquals(Offer("", "SFC", "ab".repeat(32), 1, "f.so", "", "", ""), Offer.fromJson(bare))
        val broken = listOf<(JSONObject) -> Unit>(
            { it.remove("game") }, { it.put("core", "x") },
            { it.getJSONObject("game").put("sha256", "ab") }, { it.getJSONObject("game").put("sha256", "zz".repeat(32)) },
            { it.getJSONObject("game").put("size", -1) }, { it.getJSONObject("game").put("size", 1.5) },
            { it.getJSONObject("game").put("size", true) }, { it.getJSONObject("game").remove("console") },
            { it.getJSONObject("core").put("filename", 3) }, { it.getJSONObject("game").put("title", 3) },
            { it.getJSONObject("core").put("name", JSONObject.NULL) }, { it.getJSONObject("core").put("version", JSONArray()) },
        )
        broken.forEach { change -> assertNull(Offer.fromJson(offer.toJson().also(change))) }
        assertNull(Offer.fromJson("offer"))
        assertNull(Offer.fromJson(null))
    }

    @Test
    fun `a line is one JSON object in UTF-8, bounded`() {
        val timeouts = mutableListOf<Int>()
        val line = CheckLine(stream("{\"a\":1}", "{\"b\":\"é\"}"), ByteArrayOutputStream(), { timeouts += it })
        line.timeout(7)
        assertEquals(listOf(7), timeouts)
        assertEquals(1, line.receive().getInt("a"))
        assertEquals("é", line.receive().getString("b"))
        assertEquals(CheckError.PROTOCOL_ERROR, error { line.receive() })
        assertEquals(CheckError.UNREACHABLE, error { CheckLine(stream(), ByteArrayOutputStream(), closed = CheckError.UNREACHABLE).receive() })
        assertEquals(CheckError.PROTOCOL_ERROR, error { CheckLine(stream("[1]"), ByteArrayOutputStream()).receive() })
        assertEquals(CheckError.PROTOCOL_ERROR, error { CheckLine(stream("hello"), ByteArrayOutputStream()).receive() })
        val invalid = ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28, '\n'.code.toByte()))
        assertEquals(CheckError.PROTOCOL_ERROR, error { CheckLine(invalid, ByteArrayOutputStream()).receive() })
        val long = ByteArrayInputStream(ByteArray(NetplayCheck.MAX_LINE + 1) { 'a'.code.toByte() })
        assertEquals(CheckError.PROTOCOL_ERROR, error { CheckLine(long, ByteArrayOutputStream()).receive() })
        assertEquals(1, CheckLine(stream("{\"x\":\"${"a".repeat(NetplayCheck.MAX_LINE - 8)}\"}"), ByteArrayOutputStream()).receive().length())
        assertNull(JoinStatus.of("maybe"))
    }

    @Test
    fun `the joiner stops on anything that is not the exchange`() {
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream()) })
        assertEquals(CheckError.UNREACHABLE, error { joiner(stream(), closed = CheckError.UNREACHABLE) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(JSONObject().put("hello", 2))) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(JSONObject().put("t", "challenge"))) })
        // A hang-up after the proof is a protocol error whatever the stream's own hang-up meant.
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(hello()), closed = CheckError.UNREACHABLE) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(hello(), JSONObject().put("offer", "x"))) })
        val offered = arrayOf<Any>(hello(), JSONObject().put("offer", offer.toJson()))
        // A host that hangs up after its offer went quiet: its wait for the status ran out.
        assertEquals(CheckError.UNREACHABLE, error { joiner(stream(*offered)) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(*offered, JSONObject().put("go", 0))) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(*offered, JSONObject().put("go", 65536))) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(*offered, JSONObject().put("go", "55435"))) })
        assertEquals(CheckError.PROTOCOL_ERROR, error { joiner(stream(*offered, JSONObject().put("error", "busy"))) })
        assertEquals(CheckError.HOST_FAILED, error { joiner(stream(*offered, JSONObject().put("error", "host_failed"))) })
        assertEquals(JoinOutcome.Go(offer, "verdict", 1), joiner(stream(*offered, JSONObject().put("go", 1))))
    }

    @Test
    fun `the joiner tells the host its refusal and its name`() {
        val out = ByteArrayOutputStream()
        val outcome = joiner(stream(hello(), JSONObject().put("offer", offer.toJson())), out, JoinStatus.CORE_VERSION)
        assertEquals(JoinOutcome.Refused(offer, "verdict", JoinStatus.CORE_VERSION), outcome)
        val last = JSONObject(out.toString().trim().lines().last())
        assertEquals("core_version", last.getString("status"))
        assertEquals("phone", last.getString("nick"))
    }

    @Test
    fun `a host gone quiet or a broken stream is unreachable`() {
        val silent = object : InputStream() {
            override fun read(): Int = throw SocketTimeoutException("Read timed out")
        }
        assertEquals(CheckError.UNREACHABLE, error { joiner(silent) })
        val timeouts = mutableListOf<Int>()
        runCatching {
            runBlocking {
                CheckJoiner.check(CheckLine(stream(hello(), JSONObject().put("offer", offer.toJson())), ByteArrayOutputStream(), { timeouts += it }), "K7MQ2P", "p") { JoinStatus.READY to Unit }
            }
        }
        assertEquals(listOf(NetplayCheck.IO_TIMEOUT_MS, NetplayCheck.JUDGE_TIMEOUT_MS, NetplayCheck.IO_TIMEOUT_MS, NetplayCheck.GO_TIMEOUT_MS), timeouts)
    }

    private fun host(start: (String) -> Int? = { 55435 }, reports: MutableList<JoinerReport> = mutableListOf()) =
        CheckHost(offer, "K7MQ2P", { reports += it }, start, nonce = { "00" })

    private val proof = JSONObject().put("proof", NetplayCheck.proof("K7MQ2P", "00"))

    @Test
    fun `the host keeps waiting through a joiner that breaks the exchange`() {
        val reports = mutableListOf<JoinerReport>()
        val host = host(reports = reports)
        assertFalse(host.serve(CheckLine(stream(), ByteArrayOutputStream())))
        assertFalse(host.serve(CheckLine(stream(proof, JSONObject().put("status", "perhaps")), ByteArrayOutputStream())))
        assertFalse(host.serve(CheckLine(stream(proof), ByteArrayOutputStream())))
        assertTrue(reports.isEmpty())
        assertEquals(0, host.failedProofs)
        // An Android hello without a version, or nothing like a proof, is a wrong code.
        assertFalse(host.serve(CheckLine(stream(JSONObject().put("t", "hello")), ByteArrayOutputStream())))
        assertFalse(host.serve(CheckLine(stream(JSONObject().put("proof", 7)), ByteArrayOutputStream())))
        assertEquals(2, host.failedProofs)
    }

    @Test
    fun `another version is told once and never counted`() {
        val reports = mutableListOf<JoinerReport>()
        val host = host(reports = reports)
        repeat(2) { host.serve(CheckLine(stream(JSONObject().put("error", "protocol").put("protocol", 3)), ByteArrayOutputStream())) }
        host.serve(CheckLine(stream(JSONObject().put("t", "hello").put("v", 1)), ByteArrayOutputStream()))
        assertEquals(listOf(JoinerReport.OtherVersion), reports)
        assertEquals(0, host.failedProofs)
    }

    @Test
    fun `a game that cannot start is host_failed, and the next joiner may try`() {
        val host = host(start = { null })
        val out = ByteArrayOutputStream()
        assertFalse(host.serve(CheckLine(stream(proof, JSONObject().put("status", "ready").put("nick", "p")), out)))
        assertEquals("host_failed", JSONObject(out.toString().trim().lines().last()).getString("error"))
        assertFalse(host.started)
    }

    @Test
    fun `once the game started, or the host stopped, a joiner gets no answer`() {
        val nicks = mutableListOf<String>()
        val host = host(start = { nicks += it; 55435 })
        assertTrue(host.serve(CheckLine(stream(proof, JSONObject().put("status", "ready").put("nick", " Ana\u0007 ")), ByteArrayOutputStream())))
        assertEquals(listOf("Ana"), nicks)
        val out = ByteArrayOutputStream()
        assertTrue(host.serve(CheckLine(stream(), out)))
        assertEquals(0, out.size())
        val stopped = host()
        stopped.stop()
        assertFalse(stopped.serve(CheckLine(stream(), out)))
        assertEquals(0, out.size())
    }

    @Test
    fun `a joiner and a host meet over a real connection, and the listener closes after go`() = runBlocking<Unit> {
        val reports = mutableListOf<JoinerReport>()
        val check = CheckHost(offer, "K7M-Q2P", { synchronized(reports) { reports += it } }, { 55435 })
        val listener = NetplayHost(check, 0).also { it.start() }
        val address = NetplayAddress("127.0.0.1", listener.boundPort - 1)
        val refused = NetplayClient.join(address, "K7MQ2P", "phone") { JoinStatus.MISSING_GAME to 1 }
        assertEquals(JoinStatus.MISSING_GAME, (refused as JoinOutcome.Refused).status)
        val go = NetplayClient.join(address, "k7m q2p", "phone") { JoinStatus.READY to 2 }
        assertEquals(JoinOutcome.Go(offer, 2, 55435), go)
        assertEquals(listOf<JoinerReport>(JoinerReport.Status(JoinStatus.MISSING_GAME, "phone"), JoinerReport.Status(JoinStatus.READY, "phone")), reports)
        // Nobody else gets in: the port no longer listens.
        withTimeout(5_000) {
            while (runCatching { NetplayClient.join(address, "K7MQ2P", "x") { JoinStatus.READY to 3 } }.exceptionOrNull()
                    .let { (it as? CheckException)?.error } != CheckError.NOT_HOSTING) delay(50)
        }
        listener.close()
        listener.close()
    }

    @Test
    fun `a taken port cannot listen, and a closed listener stops at once`() {
        ServerSocket(0).use { taken ->
            try {
                NetplayHost(host(), taken.localPort).start()
                fail()
            } catch (_: IOException) {
            }
        }
        val listener = NetplayHost(host(), 0).also { it.start() }
        listener.close()
        assertEquals(CheckError.NOT_HOSTING, error { runBlocking { NetplayClient.join(NetplayAddress("127.0.0.1", listener.boundPort - 1), "K7MQ2P", "x") { JoinStatus.READY to 0 } } })
        assertEquals(0, NetplayHost(host(), 0).boundPort)
    }

    @Test
    fun `a refused connection is a device not hosting, anything else unreachable`() {
        assertEquals(CheckError.NOT_HOSTING, NetplayClient.connectError(ConnectException("Connection refused")))
        assertEquals(CheckError.UNREACHABLE, NetplayClient.connectError(ConnectException("Network is unreachable")))
        assertEquals(CheckError.UNREACHABLE, NetplayClient.connectError(ConnectException(null)))
        assertEquals(CheckError.UNREACHABLE, NetplayClient.connectError(SocketTimeoutException("connect timed out")))
    }

    @Test
    fun `leaving while the host is silent closes the connection at once`() = runBlocking<Unit> {
        ServerSocket(0).use { silent ->
            val held = thread { runCatching { silent.accept().use { Thread.sleep(10_000) } } }
            val join = async(Dispatchers.Default) {
                NetplayClient.join(NetplayAddress("127.0.0.1", silent.localPort - 1), "K7MQ2P", "x") { JoinStatus.READY to 0 }
            }
            delay(300)
            join.cancel()
            withTimeout(3_000) { runCatching { join.await() } }
            assertTrue(join.isCancelled)
            held.interrupt()
        }
    }

    @Test
    fun `consoles resolve by id or alias, cores by their stem`() {
        assertEquals(Console.SFC, Netplay.console(" snes "))
        assertEquals(Console.FC, Netplay.console("fc"))
        assertEquals(Console.MD, Netplay.console("Genesis"))
        assertEquals(Console.SMS, Netplay.console("MASTERSYSTEM"))
        assertNull(Netplay.console("XX"))
        assertEquals("snes9x_libretro", Netplay.coreStem("/data/cores/snes9x_libretro_android.so"))
        assertEquals("snes9x_libretro", Netplay.coreStem("C:\\cores\\snes9x_libretro.dll"))
        assertEquals("android_libretro", Netplay.coreStem("android_libretro.so"))
        assertEquals("snes9x", Netplay.coreFor(Console.SFC, "snes9x_libretro.dylib")?.id)
        assertNull(Netplay.coreFor(Console.SFC, "snes9x.so"))
        assertNull(Netplay.coreFor(Console.SFC, "bsnes_libretro.so"))
        assertNull(Netplay.coreFor(Console.GBA, "mgba_libretro.so"))
        assertEquals(emptyList<String>(), Netplay.allowedStems(Console.GBA))
    }
}
