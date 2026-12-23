package com.openemux.mobile.share

import com.openemux.mobile.data.Console
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OutgoingTransferTest {
    private val lib = FakeLibrary()
    private val sender = OfferSender("a".repeat(32), "Phone", "phone", "b".repeat(64))

    private val built: BuiltManifest = run {
        val rom = lib.rom(Console.SFC, "Game.sfc", ByteArray(300 * 1024) { 1 })
        File(lib.paths.saves(Console.SFC), "Game.srm").put("save")
        File(lib.paths.states(Console.SFC), "Game.state1").put("state")
        ManifestBuilder(lib).build(listOf(rom))
    }

    private fun answer(status: String, vararg items: JSONObject) =
        JSONObject().put("status", status).apply { if (items.isNotEmpty()) put("items", JSONArray(items.toList())) }

    private fun send(id: String) = ItemAnswer.send(id).toJson()
    private fun skip(id: String, reason: String) = ItemAnswer.skip(id, reason).toJson()

    /** Answers polls from [polls] in turn; uploads are read in 128 KiB chunks. */
    private open inner class FakeClient(vararg polls: Any) : OfferClient {
        val polls = ArrayDeque(polls.toList())
        val puts = mutableListOf<String>()
        val cancels = mutableListOf<String>()
        var offers = 0
        var cancelError: ShareError? = null
        var features: Set<String> = ShareProtocol.FEATURES.toSet()
        val offered = mutableListOf<JSONObject>()

        override fun features(): Set<String> = features

        override fun offer(sender: OfferSender, manifest: JSONObject): OutgoingOffer {
            offers++
            offered += manifest
            ManifestParser.parse(manifest)
            return OutgoingOffer("offer1", "123456")
        }

        override fun poll(offerId: String): JSONObject = when (val next = polls.removeFirst()) {
            is ShareError -> throw next
            else -> next as JSONObject
        }

        override fun cancel(offerId: String) {
            cancels += offerId
            cancelError?.let { throw it }
        }

        override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) {
            var left = size
            while (left > 0) {
                val n = minOf(left, 128L * 1024).toInt()
                onChunk(n)
                left -= n
            }
            puts += itemId
        }
    }

    private fun transfer(client: OfferClient, progress: MutableList<TransferProgress> = mutableListOf(), codes: MutableList<String> = mutableListOf()) =
        OutgoingTransfer(client, sender, built, onCode = { codes += it }, onProgress = { progress += it }, pollIntervalMs = 1)

    @Test
    fun `an accepted offer uploads what was asked for, in manifest order`() {
        val client = FakeClient(
            answer("pending"),
            answer("accepted", send("g1i3"), skip("g1i2", "exists_skip"), send("g1i1"), JSONObject().put("id", 7), "junk".let { JSONObject().put("x", it) }, send("zzz"), send("g1i1")),
        )
        val progress = mutableListOf<TransferProgress>()
        val codes = mutableListOf<String>()
        val done = mutableListOf<SendResult>()
        val transfer = transfer(client, progress, codes).apply { onDone = { done += it } }
        val result = transfer.run()
        assertEquals(SendResult.DONE, result.status)
        assertEquals(listOf("g1i1", "g1i3"), client.puts)
        assertEquals(listOf("g1i1", "g1i3"), result.sent)
        assertEquals(listOf("g1i2" to "exists_skip"), result.skipped)
        assertEquals(listOf("123456"), codes)
        assertEquals("offer1", transfer.offerId)
        assertEquals(listOf(result), done)
        assertEquals(result, transfer.result)
        val total = 300L * 1024 + "state".length
        assertEquals(total, progress.last().doneBytes)
        assertEquals(total, progress.last().totalBytes)
        assertEquals(2, progress.last().filesDone)
        assertEquals("Game.state1", progress.last().name)
        assertTrue(client.cancels.isEmpty())
    }

    @Test
    fun `items the receiver did not answer are skipped without a reason`() {
        val result = transfer(FakeClient(JSONObject().put("status", "accepted").put("items", JSONArray().put("junk")))).run()
        assertEquals(listOf("g1i1" to null, "g1i2" to null, "g1i3" to null), result.skipped)
        assertTrue(result.sent.isEmpty())
    }

    @Test
    fun `a declined, expired or cancelled offer ends with that status`() {
        for (status in listOf("declined", "expired", "cancelled")) {
            val client = FakeClient(answer(status))
            assertEquals(status, transfer(client).run().status)
            assertTrue(client.puts.isEmpty())
        }
    }

    @Test
    fun `the receiver's cancel during an upload ends it as cancelled`() {
        val client = object : FakeClient(answer("accepted", send("g1i1"))) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) =
                throw ShareError(ErrorCode.CANCELLED, "offer cancelled")
        }
        assertEquals(SendResult.CANCELLED, transfer(client).run().status)
        assertTrue(client.cancels.isEmpty())
        val expired = object : FakeClient(answer("accepted", send("g1i1"))) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) =
                throw ShareError(ErrorCode.EXPIRED, "offer expired")
        }
        assertEquals(SendResult.EXPIRED, transfer(expired).run().status)
    }

    @Test
    fun `a cut connection asks once whether the receiver cancelled`() {
        val cut = ShareError(ErrorCode.UNREACHABLE, "reset")
        val cancelled = object : FakeClient(answer("accepted", send("g1i1")), answer("cancelled")) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) = throw cut
        }
        assertEquals(SendResult.CANCELLED, transfer(cancelled).run().status)
        val gone = object : FakeClient(answer("accepted", send("g1i1")), ShareError(ErrorCode.UNREACHABLE, "down")) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) = throw cut
        }
        val result = transfer(gone).run()
        assertEquals(SendResult.FAILED, result.status)
        assertEquals(ErrorCode.UNREACHABLE, result.error)
        assertEquals(listOf("offer1"), gone.cancels)
    }

    @Test
    fun `a local cancel mid-upload tells the receiver before the upload is cut`() {
        lateinit var transfer: OutgoingTransfer
        val client = object : FakeClient(answer("accepted", send("g1i1"), send("g1i3"))) {
            var toldWhileOpen: List<String>? = null

            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) {
                onChunk(1)
                transfer.cancel()
                try {
                    onChunk(1)
                } finally {
                    toldWhileOpen = cancels.toList()
                }
            }
        }
        transfer = transfer(client)
        val result = transfer.run()
        assertEquals(SendResult.CANCELLED, result.status)
        // Once, and already while the upload was open.
        assertEquals(listOf("offer1"), client.toldWhileOpen)
        assertEquals(listOf("offer1"), client.cancels)
        assertTrue(result.sent.isEmpty())
    }

    @Test
    fun `a cancel before the offer sends nothing at all`() {
        val client = FakeClient()
        val transfer = transfer(client)
        transfer.cancel()
        assertEquals(SendResult.CANCELLED, transfer.run().status)
        assertEquals(0, client.offers)
        assertTrue(client.cancels.isEmpty())
        assertNull(transfer.offerId)
    }

    @Test
    fun `a cancel while waiting for the answer stops the polling`() {
        lateinit var transfer: OutgoingTransfer
        val client = object : FakeClient() {
            override fun poll(offerId: String): JSONObject {
                transfer.cancel()
                return answer("pending")
            }
        }
        transfer = transfer(client)
        assertEquals(SendResult.CANCELLED, transfer.run().status)
        assertEquals(listOf("offer1"), client.cancels)
    }

    @Test
    fun `a source that changed since the offer fails the send`() {
        built.sources.getValue("g1i2").put("longer save")
        val client = FakeClient(answer("accepted", send("g1i1"), send("g1i2")))
        client.cancelError = ShareError(ErrorCode.UNREACHABLE, "gone")
        val result = transfer(client).run()
        assertEquals(SendResult.FAILED, result.status)
        assertEquals(ErrorCode.SOURCE_CHANGED, result.error)
        assertEquals(listOf("g1i1"), result.sent)
        assertEquals(listOf("offer1"), client.cancels)

        built.sources.getValue("g1i2").put("save", mtime = 1_800_000_000)
        assertEquals(ErrorCode.SOURCE_CHANGED, transfer(FakeClient(answer("accepted", send("g1i2")))).run().error)
        built.sources.getValue("g1i2").delete()
        assertEquals(ErrorCode.SOURCE_CHANGED, transfer(FakeClient(answer("accepted", send("g1i2")))).run().error)
    }

    @Test
    fun `other errors fail the send with their code`() {
        val result = transfer(FakeClient(ShareError(ErrorCode.INTERNAL, "boom"))).run()
        assertEquals(SendResult.FAILED, result.status)
        assertEquals(ErrorCode.INTERNAL, result.error)
        val unknown = transfer(FakeClient(answer("weird"))).run()
        assertEquals(ErrorCode.BAD_REQUEST, unknown.error)
        val refused = object : FakeClient() {
            override fun offer(sender: OfferSender, manifest: JSONObject): OutgoingOffer = throw ShareError(ErrorCode.BUSY, "busy")
        }
        assertEquals(ErrorCode.BUSY, transfer(refused).run().error)
        assertTrue(refused.cancels.isEmpty())
    }

    @Test
    fun `start runs it on its own thread`() {
        val transfer = transfer(FakeClient(answer("declined")))
        transfer.start().join(5_000)
        assertEquals(SendResult.DECLINED, transfer.result!!.status)
    }

    @Test
    fun `a peer without save sync is offered no battery save (issue 1260)`() {
        val client = FakeClient(answer("accepted", send("g1i1")))
        client.features = emptySet()
        val result = transfer(client).run()
        assertEquals(SendResult.DONE, result.status)
        val offered = client.offered.single().getJSONArray("games").getJSONObject(0).getJSONArray("items")
        assertTrue((0 until offered.length()).none { offered.getJSONObject(it).getString("kind") == Item.BATTERY_SAVE })
        assertTrue("g1i2" to SkipReason.PEER_OUTDATED in result.skipped)
    }

    @Test
    fun `saves sent alone to a peer that cannot take them are held back, and nothing is offered`() {
        val rom = lib.rom(Console.SFC, "Solo.sfc", ByteArray(10) { 2 })
        File(lib.paths.saves(Console.SFC), "Solo.srm").put("solo save")
        val full = ManifestBuilder(lib).build(listOf(rom))
        val selection = SendSelection.from(full, listOf(rom))
        val only = selection.toggle(selection.games.single().id, SendPart.GAME).filter(full)
        val client = FakeClient()
        client.features = setOf(ShareProtocol.FEATURE_SAVE_SYNC)
        val result = OutgoingTransfer(client, sender, only, pollIntervalMs = 1).run()
        assertEquals(SendResult.DONE, result.status)
        assertEquals(0, client.offers)
        assertEquals(listOf(SkipReason.PEER_OUTDATED), result.skipped.map { it.second }.distinct())
    }

    @Test
    fun `a save offered carries the agreed hash, and what the peer took is recorded (issue 1260)`() {
        val sync = SyncStore(File(lib.paths.internal, "share/sync.json"))
        val romSha = sha256(ByteArray(300 * 1024) { 1 })
        val key = SaveSync.recordKey("SFC", "sha256:$romSha", ".srm")
        val agreed = "0".repeat(64)
        sync.record("peer", mapOf(key to agreed))
        val client = FakeClient(answer("accepted", ItemAnswer("g1i2", ItemAnswer.SEND, null, Outcome.REPLACED).toJson(), send("g1i3")))
        val result = OutgoingTransfer(client, sender, built, pollIntervalMs = 1, sync = sync, peerId = "peer").run()
        assertEquals(SendResult.DONE, result.status)
        assertEquals(mapOf("g1i2" to Outcome.REPLACED), result.outcomes)
        val save = client.offered.single().getJSONArray("games").getJSONObject(0).getJSONArray("items").let { list ->
            (0 until list.length()).map { list.getJSONObject(it) }.single { it.getString("kind") == Item.BATTERY_SAVE }
        }
        assertEquals(agreed, save.getString("base_sha256"))
        assertEquals(sha256("save".toByteArray()), sync.base("peer", key))
    }

    @Test
    fun `a saves-only game whose ROM was too big to hash gets its hash before the offer`() {
        val rom = lib.rom(Console.SFC, "Big.sfc", ByteArray(20) { 3 })
        File(lib.paths.saves(Console.SFC), "Big.srm").put("big save")
        val full = ManifestBuilder(lib).build(listOf(rom))
        val selection = SendSelection.from(full, listOf(rom))
        val only = selection.toggle(selection.games.single().id, SendPart.GAME).filter(full)
        only.json.getJSONArray("games").getJSONObject(0).getJSONObject("match").remove("sha256")
        val client = FakeClient(answer("accepted"))
        OutgoingTransfer(client, sender, only, pollIntervalMs = 1, hash = { "f".repeat(64) }).run()
        assertEquals("f".repeat(64), client.offered.single().getJSONArray("games").getJSONObject(0).getJSONObject("match").getString("sha256"))
        val unreadable = FakeClient()
        val failed = OutgoingTransfer(unreadable, sender, only.also {
            it.json.getJSONArray("games").getJSONObject(0).getJSONObject("match").remove("sha256")
        }, pollIntervalMs = 1, hash = { null }).run()
        assertEquals(SendResult.FAILED, failed.status)
        assertEquals(0, unreadable.offers)
    }

    // -- play time (issue 1417) ----------------------------------------------

    private val peer = "p".repeat(32)

    /** One SFC game with [seconds] of play time here, and its play time key. */
    private fun timed(seconds: Long, name: String = "Timed"): Triple<BuiltManifest, File, String> {
        val bytes = name.toByteArray()
        val rom = lib.rom(Console.SFC, "$name.sfc", bytes)
        val file = lib.paths.playtime(Console.SFC, name).put(seconds.toString())
        return Triple(ManifestBuilder(lib).build(listOf(rom)), file, "SFC|sha256:${sha256(bytes)}")
    }

    private fun accepted(vararg games: Any, items: List<JSONObject> = emptyList()) =
        JSONObject().put("status", "accepted").put("items", JSONArray(items)).put("games", JSONArray(games.toList()))

    private fun played(id: String, seconds: Any, base: Any? = null) =
        JSONObject().put("id", id).put("playtime_seconds", seconds).apply { base?.let { put("playtime_base_seconds", it) } }

    @Test
    fun `the agreed play time is offered, and the receiver's answer merged on both sides once the files are sent`() {
        val (timedBuilt, file, key) = timed(28_800)
        val sync = SyncStore.of(lib.paths).apply { recordPlayTime(peer, mapOf(key to 18_000L)) }
        val client = object : FakeClient(accepted(played("g1", 25_200, 18_000), items = listOf(send("g1i1")))) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) {
                // A session that ended while the files travelled: its minute stays on top.
                lib.paths.playtime(Console.SFC, "Timed").writeText("28860")
                super.putFile(offerId, itemId, file, size, onChunk)
            }
        }
        val result = OutgoingTransfer(client, sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        assertEquals(SendResult.DONE, result.status)
        val meta = client.offered.single().getJSONArray("games").getJSONObject(0).getJSONObject("metadata")
        assertEquals(28_800L, meta.getLong("playtime_seconds"))
        assertEquals(18_000L, meta.getLong("playtime_base_seconds"))
        assertEquals("36060", file.readText())
        assertEquals(36_000L, sync.playBase(peer, key))
        assertEquals(1, lib.playtimeChanges)
    }

    @Test
    fun `a first share merges by the larger value, also when nothing is uploaded`() {
        val (timedBuilt, file, key) = timed(18_000)
        val sync = SyncStore.of(lib.paths)
        val client = FakeClient(accepted(played("g1", 25_200)))
        assertEquals(SendResult.DONE, OutgoingTransfer(client, sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run().status)
        assertTrue(client.puts.isEmpty())
        assertFalse(client.offered.single().getJSONArray("games").getJSONObject(0).getJSONObject("metadata").has("playtime_base_seconds"))
        assertEquals("25200", file.readText())
        assertEquals(25_200L, sync.playBase(peer, key))
    }

    @Test
    fun `answers it cannot use merge nothing`() {
        val (timedBuilt, file, key) = timed(600)
        val sync = SyncStore.of(lib.paths)
        val bad = accepted(
            "junk", JSONObject(), JSONObject().put("id", 7), played("g9", 900), played("g1", 1.5), played("g1", -1),
            played("g1", true), JSONObject().put("id", "g1"),
        )
        for (answer in listOf(bad, JSONObject().put("status", "accepted").put("games", "nope"), answer("accepted"))) {
            OutgoingTransfer(FakeClient(answer), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        }
        assertEquals("600", file.readText())
        assertNull(sync.playBase(peer, key))
        assertEquals(0, lib.playtimeChanges)
        // An invalid agreed value is no agreed value: the larger one.
        OutgoingTransfer(FakeClient(accepted(played("g1", 700, "x"))), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        assertEquals("700", file.readText())
    }

    @Test
    fun `a declined or failed send, or one without a library, merges nothing`() {
        val (timedBuilt, file, key) = timed(600)
        val sync = SyncStore.of(lib.paths)
        OutgoingTransfer(FakeClient(answer("declined")), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        val failing = object : FakeClient(accepted(played("g1", 900), items = listOf(send("g1i1")))) {
            override fun putFile(offerId: String, itemId: String, file: File, size: Long, onChunk: (Int) -> Unit) =
                throw ShareError(ErrorCode.NO_SPACE, "full")
        }
        assertEquals(SendResult.FAILED, OutgoingTransfer(failing, sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run().status)
        OutgoingTransfer(FakeClient(accepted(played("g1", 900))), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer).run()
        assertEquals("600", file.readText())
        assertNull(sync.playBase(peer, key))
    }

    @Test
    fun `a game that cannot be written keeps its time and records nothing`() {
        val (timedBuilt, file, key) = timed(600)
        file.delete()
        file.mkdirs()
        val sync = SyncStore.of(lib.paths)
        val result = OutgoingTransfer(FakeClient(accepted(played("g1", 900))), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        assertEquals(SendResult.DONE, result.status)
        assertNull(sync.playBase(peer, key))
        // A game the built manifest does not name, and no record at all: still nothing written, nothing thrown.
        val (other, otherFile, _) = timed(50, "Other")
        val nameless = BuiltManifest(other.json, other.sources, other.excluded, other.mains, other.saves)
        OutgoingTransfer(FakeClient(accepted(played("g1", 900))), sender, nameless, pollIntervalMs = 1, library = lib).run()
        assertEquals("50", otherFile.readText())
        OutgoingTransfer(FakeClient(accepted(played("g1", 900))), sender, other, pollIntervalMs = 1, library = lib).run()
        assertEquals("900", otherFile.readText())
    }

    @Test
    fun `a game started while the files travelled keeps its own play time`() {
        val (timedBuilt, file, key) = timed(600)
        val sync = SyncStore.of(lib.paths)
        lib.playingFiles = setOf(File(lib.paths.roms(Console.SFC), "Timed.sfc"))
        OutgoingTransfer(FakeClient(accepted(played("g1", 900))), sender, timedBuilt, pollIntervalMs = 1, sync = sync, peerId = peer, library = lib).run()
        assertEquals("600", file.readText())
        assertNull(sync.playBase(peer, key))
    }
}
