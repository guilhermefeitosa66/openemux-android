package com.openemux.mobile.netplay

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread

/** The app's own channel between the two phones: the code proved both ways, never sent (issue 1076). */
class ChannelTest {
    private val info = HostInfo("Game", "FC", "ab".repeat(32), 4096, "fceumm", "FCEUmm", "v2.0", 55435)

    private fun lines(vararg json: JSONObject) = ByteArrayInputStream(json.joinToString("") { "$it\n" }.toByteArray())

    /** Runs the host's half against the client's over pipes; returns the client's result. */
    private fun exchange(hostCode: String, clientCode: String, answer: (Channel.Admission, String, String) -> JSONObject?): Result<HostInfo> {
        val toHost = PipedInputStream(); val clientOut = PipedOutputStream(toHost)
        val toClient = PipedInputStream(); val hostOut = PipedOutputStream(toClient)
        val host = thread {
            val nonce = Channel.nonce()
            val (admission, clientNonce) = Channel.hostHandshake(toHost, hostOut, hostCode, nonce)
            answer(admission, clientNonce, nonce)?.let { Channel.write(hostOut, it) }
            hostOut.close()
        }
        val result = runCatching { Channel.clientHandshake(toClient, clientOut, clientCode, Channel.ROLE_PREFLIGHT) }
        host.join(5000)
        return result
    }

    private fun honest(code: String) = { admission: Channel.Admission, clientNonce: String, nonce: String ->
        when (admission) {
            is Channel.Admission.Accepted -> Channel.info(Channel.hostMac(code, clientNonce, nonce), info)
            Channel.Admission.BadCode -> Channel.error("bad-code")
            Channel.Admission.Malformed -> null
        }
    }

    private fun error(result: Result<HostInfo>): ChannelError? = (result.exceptionOrNull() as? ChannelException)?.error

    @Test
    fun `the same code on both sides hands the client the host's game`() {
        assertEquals(info, exchange("K7P4QX", "K7P4QX", honest("K7P4QX")).getOrThrow())
    }

    @Test
    fun `a wrong code is refused`() {
        assertEquals(ChannelError.BAD_CODE, error(exchange("K7P4QX", "AAAAAA", honest("K7P4QX"))))
    }

    @Test
    fun `a host already playing says so`() {
        assertEquals(ChannelError.BUSY, error(exchange("K7P4QX", "K7P4QX") { _, _, _ -> Channel.error("busy") }))
    }

    @Test
    fun `a host that does not know the code is not trusted`() {
        val result = exchange("K7P4QX", "K7P4QX") { _, clientNonce, nonce -> Channel.info(Channel.hostMac("ZZZZZZ", clientNonce, nonce), info) }
        assertEquals(ChannelError.NOT_OPENEMUX, error(result))
    }

    @Test
    fun `an answer with a broken game is not OpenEmux`() {
        val result = exchange("K7P4QX", "K7P4QX") { _, clientNonce, nonce ->
            Channel.info(Channel.hostMac("K7P4QX", clientNonce, nonce), info.copy(sha256 = "nope"))
        }
        assertEquals(ChannelError.NOT_OPENEMUX, error(result))
        assertEquals(ChannelError.NOT_OPENEMUX, error(exchange("K7P4QX", "K7P4QX") { _, _, _ -> Channel.ping() }))
        assertEquals(ChannelError.BAD_CODE, error(exchange("K7P4QX", "K7P4QX") { _, _, _ -> null }))
    }

    @Test
    fun `a peer that does not speak the protocol is not OpenEmux`() {
        val out = ByteArrayOutputStream()
        fun client(input: ByteArrayInputStream) = runCatching { Channel.clientHandshake(input, out, "K7P4QX", Channel.ROLE_SESSION) }
        assertEquals(ChannelError.NOT_OPENEMUX, error(client(ByteArrayInputStream(ByteArray(0)))))
        assertEquals(ChannelError.NOT_OPENEMUX, error(client(lines(Channel.ping()))))
        assertEquals(ChannelError.NOT_OPENEMUX, error(client(lines(JSONObject().put("t", "challenge")))))
        assertEquals(ChannelError.NOT_OPENEMUX, error(client(ByteArrayInputStream("HTTP/1.1 200 OK\n".toByteArray()))))
        assertEquals(ChannelError.NOT_OPENEMUX, error(client(ByteArrayInputStream(ByteArray(Channel.MAX_LINE + 10) { 'a'.code.toByte() }))))
    }

    @Test
    fun `the host turns away a client that does not follow the exchange`() {
        val out = ByteArrayOutputStream()
        fun host(input: ByteArrayInputStream) = Channel.hostHandshake(input, out, "K7P4QX").first
        assertEquals(Channel.Admission.Malformed, host(ByteArrayInputStream(ByteArray(0))))
        assertEquals(Channel.Admission.Malformed, host(lines(Channel.ping())))
        assertEquals(Channel.Admission.Malformed, host(lines(JSONObject().put("t", "hello"))))
        assertEquals(Channel.Admission.Malformed, host(lines(Channel.hello("aa"))))
        assertEquals(Channel.Admission.Malformed, host(lines(Channel.hello("aa"), Channel.ping())))
        assertEquals(Channel.Admission.Malformed, host(lines(Channel.hello("aa"), Channel.auth("spectator", "x"))))
        assertEquals(Channel.Admission.BadCode, host(lines(Channel.hello("aa"), Channel.auth(Channel.ROLE_SESSION, "x"))))
    }

    @Test
    fun `the two MACs differ by side, and comparing them is exact`() {
        assertFalse(Channel.clientMac("C", "a", "b") == Channel.hostMac("C", "a", "b"))
        assertTrue(Channel.sameMac(Channel.mac("C", "m"), Channel.mac("C", "m")))
        assertFalse(Channel.sameMac(null, "x"))
        assertFalse(Channel.sameMac("x", "y"))
        assertEquals(32, Channel.nonce().length)
    }

    @Test
    fun `the host's game survives the trip as JSON, and a bad one does not`() {
        assertEquals(info, HostInfo.fromJson(info.toJson()))
        assertNull(HostInfo.fromJson(info.copy(port = 0).toJson()))
        assertNull(HostInfo.fromJson(info.copy(size = -1).toJson()))
        assertNull(HostInfo.fromJson(JSONObject().put("title", "x")))
    }

    @Test
    fun `end reasons read back from their ids`() {
        EndReason.entries.forEach { assertEquals(it, EndReason.of(it.id)) }
        assertNull(EndReason.of("?"))
        assertNull(EndReason.of(null))
    }

    @Test
    fun `a line read ends at the newline or the stream's end`() {
        val input = ByteArrayInputStream("{\"t\":\"ping\"}\n{\"t\":\"bye\"}".toByteArray())
        assertEquals("ping", Channel.read(input)!!.getString("t"))
        assertEquals("bye", Channel.read(input)!!.getString("t"))
        assertNull(Channel.read(input))
        try {
            Channel.read(ByteArrayInputStream("[1]\n".toByteArray()))
            fail()
        } catch (e: ChannelException) {
            assertEquals(ChannelError.NOT_OPENEMUX, e.error)
        }
    }
}
