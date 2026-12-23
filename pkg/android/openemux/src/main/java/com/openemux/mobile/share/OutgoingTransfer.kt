package com.openemux.mobile.share

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How a send ended: `done`, `declined`, `expired`, `cancelled` or `failed` ([error] then says why). */
data class SendResult(
    val status: String,
    val sent: List<String> = emptyList(),
    /** Item ids the receiver did not ask for, with its reason (null when it gave none). */
    val skipped: List<Pair<String, String?>> = emptyList(),
    val error: String? = null,
    /** What the receiver did with each battery save, by item id ([Outcome], issue 1260). */
    val outcomes: Map<String, String> = emptyMap(),
) {
    companion object {
        const val DONE = "done"
        const val DECLINED = "declined"
        const val EXPIRED = "expired"
        const val CANCELLED = "cancelled"
        const val FAILED = "failed"
    }
}

/**
 * One offer on its way out, on a worker thread ([run], or [start]): offer the
 * manifest, hand the verification code to [onCode], poll until the receiver's
 * user decides, then upload every item asked for, in manifest order, checking
 * first that its source is still the file that was offered. [cancel] stops it
 * from any thread: the upload in progress is cut and the receiver is told.
 *
 * Saves (issue 1260): a receiver that does not compare saves by content (no `save_sync` in its `/info`) would replace
 * its saves by date, so it is offered none, and a saves-only game not at all (nor to one without `saves_only`); they
 * come back skipped as `peer_outdated`. Each battery save carries the hash this device last agreed on with the
 * receiver ([sync], [peerId]) as `base_sha256`, and the saves the receiver answered with an outcome are recorded as
 * agreed once the transfer is done. A saves-only game's `match` gets the hash of its ROM ([hash]) when it had none.
 *
 * Play time (issue 1417): each game sent with its `playtime_seconds` carries the value this device last agreed on
 * with the receiver as `playtime_base_seconds`. The receiver answers its own values in `games`; once the transfer
 * succeeds (the last upload answered, or the accept when nothing is uploaded), [library] gets the merged play time of
 * each such game ([SaveSync.mergePlayTime]) and the record remembers it as agreed. Without a [library] nothing is
 * merged, nor recorded: a value recorded that the library never took would undercount the next merge.
 */
class OutgoingTransfer(
    private val client: OfferClient,
    private val sender: OfferSender,
    private val built: BuiltManifest,
    var onCode: (String) -> Unit = {},
    var onProgress: (TransferProgress) -> Unit = {},
    var onDone: (SendResult) -> Unit = {},
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
    private val sync: SyncStore? = null,
    private val peerId: String? = null,
    private val hash: (File) -> String? = SaveSync::hashOrNull,
    private val library: ShareLibrary? = null,
) {
    @Volatile var offerId: String? = null
        private set

    @Volatile var result: SendResult? = null
        private set

    private val cancelled = CountDownLatch(1)
    private var told = false
    /** The items of the manifest actually offered, by id. */
    private var items: Map<String, JSONObject> = emptyMap()
    /** Each battery save's sync record key. */
    private val saveKeys = mutableMapOf<String, String>()
    private val outcomes = linkedMapOf<String, String>()
    /** Each game's play time sync record key, by game id. */
    private val playKeys = mutableMapOf<String, String>()
    /** The play time each game was offered with, and the merged one once the receiver answered its own, by game id. */
    private val offeredPlay = mutableMapOf<String, Long>()
    /** The agreed play time each game was offered with, by game id: the receiver merges with this one. */
    private val sentBase = mutableMapOf<String, Long>()
    private val mergedPlay = linkedMapOf<String, Long>()

    private class LocalCancel : RuntimeException()

    fun cancel() = cancelled.countDown()

    fun start(): Thread = Thread(::run, "share-send").apply { isDaemon = true; start() }

    fun run(): SendResult {
        val sent = mutableListOf<String>()
        val skipped = mutableListOf<Pair<String, String?>>()
        return try {
            checkCancel()
            val manifest = offerable(client.features(), skipped)
            items = itemsOf(manifest)
            if (items.isEmpty()) return done(SendResult.DONE, sent, skipped)
            checkCancel()
            val offer = client.offer(sender, manifest)
            offerId = offer.offerId
            onCode(offer.code)
            val answer = waitForAnswer()
            val status = answer.getString("status")
            if (status != ACCEPTED) return done(status, sent, skipped)
            val toSend = accepted(answer.optJSONArray("items"), skipped)
            answeredGames(answer.opt("games"))
            upload(toSend, sent)
            recordSync()
            mergePlayTime()
            done(SendResult.DONE, sent, skipped)
        } catch (_: LocalCancel) {
            tellReceiver()
            done(SendResult.CANCELLED, sent, skipped)
        } catch (e: ShareError) {
            when {
                e.code == ErrorCode.CANCELLED -> done(SendResult.CANCELLED, sent, skipped)
                e.code == ErrorCode.DECLINED || e.code == ErrorCode.EXPIRED -> done(e.code, sent, skipped)
                e.code == ErrorCode.UNREACHABLE && receiverCancelled() -> done(SendResult.CANCELLED, sent, skipped)
                else -> {
                    Log.w(TAG, "share send $offerId failed: ${e.code} (${e.message})")
                    tellReceiver()
                    done(SendResult.FAILED, sent, skipped, e.code)
                }
            }
        }
    }

    private fun checkCancel() {
        if (cancelled.count == 0L) throw LocalCancel()
    }

    private fun itemsOf(manifest: JSONObject): Map<String, JSONObject> = linkedMapOf<String, JSONObject>().apply {
        val games = manifest.getJSONArray("games")
        for (g in 0 until games.length()) {
            val list = games.getJSONObject(g).getJSONArray("items")
            for (i in 0 until list.length()) list.getJSONObject(i).let { put(it.getString("id"), it) }
        }
    }

    /**
     * The manifest this receiver may be offered, with each save's `base_sha256` and each saves-only game's complete
     * `match`; what it may not be offered goes to [skipped] as `peer_outdated`.
     */
    private fun offerable(features: Set<String>, skipped: MutableList<Pair<String, String?>>): JSONObject {
        val saveSync = ShareProtocol.FEATURE_SAVE_SYNC in features
        val savesOnly = saveSync && ShareProtocol.FEATURE_SAVES_ONLY in features
        val source = built.json.getJSONArray("games")
        val games = JSONArray()
        var total = 0L
        var count = 0
        for (g in 0 until source.length()) {
            val game = JSONObject(source.getJSONObject(g).toString())
            val list = game.getJSONArray("items")
            val all = (0 until list.length()).map { list.getJSONObject(it) }
            val match = game.optJSONObject("match")
            val held = all.filter { match != null && !savesOnly || !saveSync && it.getString("kind") == Item.BATTERY_SAVE }
            held.forEach { skipped += it.getString("id") to SkipReason.PEER_OUTDATED }
            val kept = all - held.toSet()
            if (kept.isEmpty()) continue
            if (match != null && !match.has("sha256")) {
                checkCancel()
                val main = built.mains[game.getString("id")]
                val sha = main?.let(hash) ?: throw ShareError(ErrorCode.SOURCE_CHANGED, "${match.optString("name")} could not be read")
                match.put("sha256", sha)
            }
            val identity = identity(game, all, match)
            val metadata = game.optJSONObject("metadata")
            val offered = metadata?.let { SaveSync.playSeconds(it.opt("playtime_seconds")) }
            if (match == null && metadata != null && offered != null) {
                offeredPlay[game.getString("id")] = offered
                if (identity != null) {
                    val key = SaveSync.playKey(game.getString("console"), identity)
                    playKeys[game.getString("id")] = key
                    sync?.playBase(peerId, key)?.let {
                        metadata.put("playtime_base_seconds", it)
                        sentBase[game.getString("id")] = it
                    }
                }
            }
            for (item in kept) {
                val save = built.saves[item.getString("id")] ?: continue
                val key = SaveSync.recordKey(save.console, identity ?: continue, save.suffix)
                saveKeys[item.getString("id")] = key
                sync?.base(peerId, key)?.let { item.put("base_sha256", it) }
            }
            game.put("items", JSONArray(kept))
            games.put(game)
            total += kept.sumOf { it.getLong("size") }
            count += kept.size
        }
        return JSONObject(built.json.toString()).put("games", games).put("total_size", total).put("file_count", count)
    }

    /** The sync record's name for a game's ROM: from its main ROM item or its `match`, else its file. */
    private fun identity(game: JSONObject, items: List<JSONObject>, match: JSONObject?): String? {
        val main = built.mains[game.getString("id")] ?: return null
        val rom = items.firstOrNull { Item.isMainRom(it.getString("kind"), it) } ?: match
        val size = rom?.optLong("size", -1L)?.takeIf { it >= 0 } ?: main.length()
        return SaveSync.romIdentity(main, size, rom?.opt("sha256") as? String, hash)
    }

    /** Remembers the saves this receiver now agrees on with this device. */
    private fun recordSync() {
        val agreed = outcomes.keys.mapNotNull { id -> saveKeys[id]?.let { key -> (items[id]?.opt("sha256") as? String)?.let { key to it } } }.toMap()
        try {
            sync?.record(peerId, agreed)
        } catch (e: Exception) {
            Log.w(TAG, "share send: sync record not written", e)
        }
    }

    /** The merged play time of every game the receiver answered with its own (an entry it cannot use is ignored). */
    private fun answeredGames(games: Any?) {
        val list = games as? JSONArray ?: return
        for (i in 0 until list.length()) {
            val entry = list.opt(i) as? JSONObject ?: continue
            val id = entry.opt("id") as? String ?: continue
            val offered = offeredPlay[id] ?: continue
            val receiver = SaveSync.playSeconds(entry.opt("playtime_seconds")) ?: continue
            val receiverBase = SaveSync.playSeconds(entry.opt("playtime_base_seconds"))
            mergedPlay[id] = SaveSync.mergePlayTime(offered, receiver, sentBase[id], receiverBase)
        }
    }

    /** Gives the library and the sync record the play time both sides now share; a game that fails is left as it was. */
    private fun mergePlayTime() {
        val library = library ?: return
        if (mergedPlay.isEmpty()) return
        val agreed = mutableMapOf<String, Long>()
        // Started while the files travelled: its session is counting, and would write over the merge.
        val playing = runCatching { library.playing().map { it.absoluteFile }.toSet() }.getOrDefault(emptySet())
        for ((id, merged) in mergedPlay) {
            val rom = built.roms[id] ?: continue
            if (rom.file.absoluteFile in playing) continue
            try {
                SaveSync.writePlayTime(library.paths.playtime(rom.console, rom.baseName), merged, offeredPlay.getValue(id))
            } catch (e: Exception) {
                Log.w(TAG, "share send: play time of ${rom.key} not merged", e)
                continue
            }
            playKeys[id]?.let { agreed[it] = merged }
        }
        try {
            sync?.recordPlayTime(peerId, agreed)
        } catch (e: Exception) {
            Log.w(TAG, "share send: play time record not written", e)
        }
        runCatching { library.playtimeChanged() }.onFailure { Log.w(TAG, "share send: library not refreshed", it) }
    }

    private fun waitForAnswer(): JSONObject {
        while (true) {
            checkCancel()
            val answer = client.poll(offerId!!)
            when (answer.getString("status")) {
                ACCEPTED, SendResult.DECLINED, SendResult.EXPIRED, SendResult.CANCELLED -> return answer
                PENDING -> cancelled.await(pollIntervalMs, TimeUnit.MILLISECONDS)
                else -> throw ShareError.badRequest("unknown offer status")
            }
        }
    }

    /** The items to upload, in manifest order; the others go to [skipped]. */
    private fun accepted(answers: JSONArray?, skipped: MutableList<Pair<String, String?>>): List<JSONObject> {
        val wanted = mutableSetOf<String>()
        for (i in 0 until (answers?.length() ?: 0)) {
            val entry = answers!!.opt(i) as? JSONObject ?: continue
            val id = entry.opt("id") as? String ?: continue
            if (id !in items || id in wanted || skipped.any { it.first == id }) continue
            if (entry.opt("action") == ItemAnswer.SEND) wanted += id else skipped += id to (entry.opt("reason") as? String)
            val outcome = entry.opt("outcome") as? String
            if (outcome in Outcome.ALL && items[id]?.optString("kind") == Item.BATTERY_SAVE) outcomes[id] = outcome!!
        }
        // An item the receiver did not answer is not to be sent.
        items.keys.filter { it !in wanted && skipped.none { s -> s.first == it } }.forEach { skipped += it to null }
        return items.filterKeys { it in wanted }.values.toList()
    }

    private fun upload(toSend: List<JSONObject>, sent: MutableList<String>) {
        val total = toSend.sumOf { it.getLong("size") }
        var done = 0L
        for (item in toSend) {
            checkCancel()
            val id = item.getString("id")
            val source = built.sources.getValue(id)
            val size = item.getLong("size")
            // The mtime too: a battery save keeps its size when the game writes it.
            if (!source.isFile || source.length() != size || source.lastModified() / 1000 != item.getLong("mtime")) {
                throw ShareError(ErrorCode.SOURCE_CHANGED, "${source.name} changed since it was offered")
            }
            var bytes = 0L
            client.putFile(offerId!!, id, source, size) { n ->
                if (cancelled.count == 0L) {
                    // The receiver hears the cancel while the upload is still open: cut first, and
                    // it would end the transfer as a failed short upload rather than as cancelled.
                    tellReceiver()
                    throw LocalCancel()
                }
                bytes += n
                done += n
                report(item, bytes, done, total, sent.size, toSend.size)
            }
            sent += id
            report(item, size, done, total, sent.size, toSend.size)
        }
    }

    private fun report(item: JSONObject, bytes: Long, done: Long, total: Long, filesDone: Int, fileCount: Int) {
        onProgress(
            TransferProgress(
                item.getString("id"), item.getString("name"), item.getString("kind"), bytes, item.getLong("size"),
                done, total, filesDone, fileCount,
            ),
        )
    }

    /** After a cut connection: did the receiver cancel? Asked once. */
    private fun receiverCancelled(): Boolean {
        val id = offerId ?: return false
        return try {
            client.poll(id).optString("status") == SendResult.CANCELLED
        } catch (_: ShareError) {
            false
        }
    }

    private fun tellReceiver() {
        val id = offerId ?: return
        if (told) return
        told = true
        try {
            client.cancel(id)
        } catch (e: ShareError) {
            Log.d(TAG, "share send $id: cancel not delivered (${e.code})")
        }
    }

    private fun done(status: String, sent: List<String>, skipped: List<Pair<String, String?>>, error: String? = null): SendResult =
        SendResult(status, sent.toList(), skipped.toList(), error, outcomes.toMap()).also {
            result = it
            onDone(it)
        }

    companion object {
        const val POLL_INTERVAL_MS = 1_000L
        private const val ACCEPTED = "accepted"
        private const val PENDING = "pending"
    }
}
