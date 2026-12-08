package com.openemux.mobile.share

import com.openemux.mobile.data.Rom
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections

/** The manifest behind the Share screen: built when it opens, then checked and unchecked by the user. */
sealed interface SendPrep {
    data object None : SendPrep
    data class Building(val done: Long, val total: Long) : SendPrep
    data class Ready(val built: BuiltManifest, val selection: SendSelection) : SendPrep
    data class Failed(val message: ShareMessage) : SendPrep
}

enum class ResultKind { RECEIVED, SENT, CANCELLED, DECLINED, EXPIRED, FAILED, CONNECTION_LOST }

/** How a transfer ended, as the result card (spec 08) and the final notification say it. */
data class ShareResult(
    val kind: ResultKind,
    val outgoing: Boolean,
    val peer: String,
    /** The games that arrived (#615): not the ones offered. */
    val games: Int = 0,
    /** Saves kept because the one here was played since the two devices last agreed on it (issue 1260). */
    val keptNewer: Int = 0,
    val error: ShareMessage? = null,
    /** The console of the first game received, for "Show in Library"; of the skin, when one was. */
    val firstConsole: String? = null,
    /** The games the transfer was about; [missing] are the ones of them that did not arrive. */
    val total: Int = games,
    val missing: List<MissingGame> = emptyList(),
    /** The BIOS files that went through (#678), by name. */
    val bios: List<String> = emptyList(),
    /** The transfer was of a controller skin ([SkinShare]), not of games: the card and the notification say so. */
    val skin: Boolean = false,
    /** Saves received over one here, each kept in save history first (issue 1260). */
    val savesReplaced: Int = 0,
)

/** The one transfer this device runs at a time. */
sealed interface TransferState {
    data object Idle : TransferState
    /** The sender's wait for the receiver's answer; [code] once the offer is revealed. */
    data class Waiting(val peer: String, val code: String?) : TransferState
    /** [skin] when a controller skin moves, not games. */
    data class Running(val outgoing: Boolean, val peer: String, val games: Int, val progress: TransferProgress?, val skin: Boolean = false) : TransferState
    data class Finished(val result: ShareResult) : TransferState

    val busy: Boolean get() = this is Waiting || this is Running
}

/** Where the main activity shows the transfer, besides an offer's own sheet. */
enum class TransferSurface { NONE, SHEET, CHIP }

/**
 * [hidden] when the player left the progress view with the transfer running;
 * [sendScreen] when a send screen is open, which draws an outgoing transfer in
 * place. A result always shows, so the end of a hidden transfer is not missed.
 */
fun transferSurface(state: TransferState, hidden: Boolean, sendScreen: Boolean): TransferSurface = when (state) {
    is TransferState.Running -> when {
        state.outgoing && sendScreen -> TransferSurface.NONE
        hidden -> TransferSurface.CHIP
        else -> TransferSurface.SHEET
    }
    is TransferState.Finished -> if (state.result.outgoing && sendScreen) TransferSurface.NONE else TransferSurface.SHEET
    else -> TransferSurface.NONE
}

/** What the coordinator posts when the app is not in front. */
interface ShareNotifier {
    /** [skin] when the offer is of a controller skin, not of games. */
    fun offer(sender: String, code: String, skin: Boolean)
    fun clearOffer()
    fun finished(result: ShareResult)
}

/** One-off things a screen shows as a toast. */
sealed interface ShareEvent {
    data class OfferExpired(val sender: String) : ShareEvent
}

/** What Connect by Address got: the peer it added, or why not ([peerVersion] for an incompatible one). */
data class ConnectOutcome(val peer: Peer? = null, val error: ShareMessage? = null, val peerVersion: Int? = null)

/**
 * The app side of Share nearby (#591): owns the share layer's lifetime, the
 * one transfer at a time, the pending offer and the send selection, as
 * [StateFlow]s the screens collect. The only class that talks to the
 * [ShareLayer]; the blocking calls go to [io], which the app makes serial.
 */
class ShareCoordinator(
    private val layer: ShareLayer,
    private val scheduler: Scheduler,
    private val notifier: ShareNotifier,
    /** Starts the foreground service that keeps a transfer alive; called only from a visible screen's action. */
    private val startService: () -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    /** Where the manifest is hashed: off [io], so a long hash does not hold up offers, Connect by Address or start/stop. */
    private val work: CoroutineDispatcher = io,
) {
    private val _availability = MutableStateFlow<ShareAvailability?>(null)
    val availability: StateFlow<ShareAvailability?> = _availability.asStateFlow()

    val peers: StateFlow<List<Peer>> get() = layer.peers
    val lan: StateFlow<Boolean> get() = layer.lan

    private val _warnings = MutableStateFlow<List<String>>(emptyList())
    val warnings: StateFlow<List<String>> = _warnings.asStateFlow()

    /** The layer runs: this device is discoverable and searching. */
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _nothingFound = MutableStateFlow(false)
    val nothingFound: StateFlow<Boolean> = _nothingFound.asStateFlow()

    private val _deviceName = MutableStateFlow<String?>(null)
    val deviceName: StateFlow<String?> = _deviceName.asStateFlow()

    private val _ownAddress = MutableStateFlow<ShareAddress?>(null)
    val ownAddress: StateFlow<ShareAddress?> = _ownAddress.asStateFlow()

    private val _sendPrep = MutableStateFlow<SendPrep>(SendPrep.None)
    val sendPrep: StateFlow<SendPrep> = _sendPrep.asStateFlow()

    private val _sendRoms = MutableStateFlow<List<Rom>>(emptyList())
    val sendRoms: StateFlow<List<Rom>> = _sendRoms.asStateFlow()

    /** The controller skin the Share screen sends, in place of games ([startSendSkin]). */
    private val _sendSkin = MutableStateFlow<SkinToSend?>(null)
    val sendSkin: StateFlow<SkinToSend?> = _sendSkin.asStateFlow()

    private val _pendingOffer = MutableStateFlow<OfferModel?>(null)
    val pendingOffer: StateFlow<OfferModel?> = _pendingOffer.asStateFlow()

    private val _transfer = MutableStateFlow<TransferState>(TransferState.Idle)
    val transfer: StateFlow<TransferState> = _transfer.asStateFlow()

    private val _progressHidden = MutableStateFlow(false)
    /** The player left the progress view; the transfer goes on. */
    val progressHidden: StateFlow<Boolean> = _progressHidden.asStateFlow()

    private val _sendScreens = MutableStateFlow(0)
    /** How many send screens are open: one draws an outgoing transfer in place. */
    val sendScreens: StateFlow<Int> = _sendScreens.asStateFlow()

    private val _events = MutableSharedFlow<ShareEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ShareEvent> = _events.asSharedFlow()

    /** An `openemux-share://` link to open Connect by Address with; the root screen consumes it. */
    val link = MutableStateFlow<String?>(null)

    private var foreground = false
    private var cancelTransfer: (() -> Unit)? = null
    private var cancelRequested = false
    private var prepareJob: Job? = null
    private var expiry: Cancellable? = null
    private var nothingCheck: Cancellable? = null
    /** The offer the layer last revealed, while it is still being planned or shown. */
    @Volatile private var incomingId: String? = null
    private val nothing = NothingFound()
    private val answered: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private val discoverability = Discoverability(
        scheduler,
        onStart = { scope.launch(io) { startLayer() } },
        onStop = { scope.launch(io) { stopLayer() } },
    )

    init {
        scope.launch { layer.peers.collect { onPeers(it) } }
        scope.launch { layer.incoming.collect { onIncoming(it) } }
    }

    // -- the layer's lifetime ------------------------------------------------

    /** A share screen opened; [send] when it shows the games picked by [startSend], or the skin of [startSendSkin]. */
    fun openScreen(send: Boolean) {
        discoverability.open()
        if (send) _sendScreens.update { it + 1 }
        val picked = _sendRoms.value.isNotEmpty() || _sendSkin.value != null
        if (send && _sendPrep.value == SendPrep.None && picked) prepare(emptySet())
    }

    /** A share screen closed; [send] as it was opened. */
    fun closeScreen(send: Boolean = false) {
        if (send) _sendScreens.update { (it - 1).coerceAtLeast(0) }
        discoverability.close()
    }

    private fun startLayer() {
        val availability = layer.availability()
        _availability.value = availability
        if (availability !is ShareAvailability.Available) return discoverability.failed()
        try {
            _warnings.value = layer.start()
        } catch (e: Exception) {
            _availability.value = ShareAvailability.Unavailable((e as? ShareError)?.details?.get("reason") as? String ?: ErrorCode.INTERNAL)
            return discoverability.failed()
        }
        _deviceName.value = layer.deviceName()
        _ownAddress.value = layer.ownAddress()
        _searching.value = true
        synchronized(nothing) { nothing.started(scheduler.now()) }
        onPeers(layer.peers.value)
    }

    private fun stopLayer() {
        layer.stop()
        _searching.value = false
        _warnings.value = emptyList()
        _ownAddress.value = null
        synchronized(nothing) { nothing.stopped() }
        refreshNothing()
    }

    private fun onPeers(peers: List<Peer>) {
        if (!_searching.value) return
        synchronized(nothing) { nothing.peers(peers, scheduler.now()) }
        refreshNothing()
    }

    private fun refreshNothing(): Unit = synchronized(nothing) {
        val now = scheduler.now()
        _nothingFound.value = nothing.isNothingFound(now)
        nothingCheck?.cancel()
        nothingCheck = nothing.remaining(now)?.takeIf { it > 0 }?.let { scheduler.schedule(it) { refreshNothing() } }
    }

    // -- sending ---------------------------------------------------------------

    /** The games the next Share screen opens with (navigation carries no lists). */
    fun startSend(roms: List<Rom>) {
        prepareJob?.cancel()
        _sendRoms.value = roms
        _sendSkin.value = null
        _sendPrep.value = SendPrep.None
    }

    /** The controller skin the next Share screen opens with, in place of games. */
    fun startSendSkin(skin: SkinToSend) {
        prepareJob?.cancel()
        _sendRoms.value = emptyList()
        _sendSkin.value = skin
        _sendPrep.value = SendPrep.None
    }

    private fun prepare(keep: Set<Pair<String, SendPart>>) {
        val roms = _sendRoms.value
        val skin = _sendSkin.value
        prepareJob?.cancel()
        _sendPrep.value = SendPrep.Building(0, 0)
        prepareJob = scope.launch(work) {
            try {
                // A cancelled build must not write over the state the next one starts from.
                val built = if (skin != null) {
                    layer.buildSkinManifest(skin) { !isActive }
                } else {
                    layer.buildManifest(roms, { done, total -> if (isActive) _sendPrep.value = SendPrep.Building(done, total) }, { !isActive })
                }
                if (isActive) _sendPrep.value = SendPrep.Ready(built, SendSelection.from(built, roms).copy(unchecked = keep))
            } catch (e: ShareError) {
                if (isActive) _sendPrep.value = SendPrep.Failed(ShareFormat.errorKey(e.code))
            } catch (e: Exception) {
                if (isActive) _sendPrep.value = SendPrep.Failed(ShareMessage.GENERIC)
            }
        }
    }

    fun updateSelection(selection: SendSelection) {
        val ready = _sendPrep.value as? SendPrep.Ready ?: return
        _sendPrep.value = ready.copy(selection = selection)
    }

    /** Offers the checked part of the selection to [peer]. */
    fun send(peer: Peer) {
        val ready = _sendPrep.value as? SendPrep.Ready ?: return
        if (ready.selection.isEmpty || !peer.compatible || _transfer.value.busy) return
        val skin = _sendSkin.value != null
        // The desktop app has no skins: it would only answer the offer with a skip.
        if (skin && !SkinShare.accepts(peer)) return
        val built = ready.selection.filter(ready.built)
        val excluded = ready.selection.excluded
        val games = ready.selection.gameCount
        begin(TransferState.Waiting(peer.name, null))
        scope.launch(io) {
            try {
                val cancel = layer.send(
                    peer, built,
                    onCode = { code -> if (_transfer.value is TransferState.Waiting) _transfer.value = TransferState.Waiting(peer.name, code) },
                    onProgress = { progress -> if (_transfer.value.busy) _transfer.value = TransferState.Running(true, peer.name, games, progress, skin) },
                    onDone = { finish(sendResult(peer.name, built, excluded, it, skin)) },
                )
                holdCancel(cancel)
            } catch (e: ShareError) {
                finish(sendResult(peer.name, built, excluded, SendResult(SendResult.FAILED, error = e.code), skin))
            } catch (e: Exception) {
                // Anything else would leave the transfer busy for good (and take the app down).
                finish(sendResult(peer.name, built, excluded, SendResult(SendResult.FAILED, error = ErrorCode.INTERNAL), skin))
            }
        }
    }

    private fun sendResult(peer: String, built: BuiltManifest, excluded: List<ExcludedGame>, result: SendResult, skin: Boolean): ShareResult {
        val kind = when (result.status) {
            SendResult.DONE -> ResultKind.SENT
            SendResult.DECLINED -> ResultKind.DECLINED
            SendResult.EXPIRED -> ResultKind.EXPIRED
            SendResult.CANCELLED -> ResultKind.CANCELLED
            else -> failure(result.error)
        }
        // A file changed while the screen was open: the next try needs a fresh manifest.
        if (result.error == ErrorCode.SOURCE_CHANGED) {
            // Left running, no screen is waiting for it: hashing now would be for nobody, the next screen builds it.
            if (_sendScreens.value > 0) prepare((_sendPrep.value as? SendPrep.Ready)?.selection?.unchecked.orEmpty()) else _sendPrep.value = SendPrep.None
        }
        if (kind != ResultKind.SENT) return ShareResult(kind, true, peer, error = errorOf(kind, result.error), skin = skin)
        val report = sendReport(built, excluded, result)
        return ShareResult(kind, true, peer, report.delivered, total = report.total, missing = report.missing, bios = report.bios, skin = skin)
    }

    // -- receiving -------------------------------------------------------------

    private fun onIncoming(offer: IncomingOffer?) {
        if (offer == null) {
            // The sender cancelled, or the layer stopped: an offer still being planned must not show up afterwards.
            val stale = incomingId
            incomingId = null
            if (stale != null) answered += stale
            if (stale != null || _pendingOffer.value != null) dropOffer()
            return
        }
        if (offer.offerId in answered || _pendingOffer.value?.offer?.offerId == offer.offerId) return
        if (_transfer.value.busy) {
            // One transfer at a time: the sheet never stacks on a running one.
            answered += offer.offerId
            scope.launch(io) { quietly { layer.decline(offer.offerId) } }
            return
        }
        incomingId = offer.offerId
        // Arrived in the grace: the layer stays up for the offer's whole 60 s.
        discoverability.offerShown()
        val receivedAt = scheduler.now()
        expiry?.cancel()
        expiry = scheduler.schedule(ShareProtocol.OFFER_TTL_MS) { expire(offer.offerId) }
        if (!foreground) notifier.offer(offer.sender.name, offer.code, offer.manifest.skinOnly)
        scope.launch(io) {
            try {
                val model = OfferModel.build(offer, { o, c -> layer.plan(offer, o, c) }, emptyMap(), receivedAt)
                if (offer.offerId !in answered) _pendingOffer.value = model
            } catch (e: Exception) {
                // An offer this side cannot even plan is not shown half-built.
                answered += offer.offerId
                dropOffer()
                quietly { layer.decline(offer.offerId) }
            }
        }
    }

    private fun dropOffer() {
        expiry?.cancel()
        expiry = null
        _pendingOffer.value = null
        notifier.clearOffer()
        discoverability.offerEnded()
    }

    private fun expire(offerId: String) {
        val model = _pendingOffer.value?.takeIf { it.offer.offerId == offerId }
        answered += offerId
        dropOffer()
        if (model != null) _events.tryEmit(ShareEvent.OfferExpired(model.sender))
    }

    /** The user's choice for one conflicting item; the plan and the space check follow it. */
    fun setOverride(itemId: String, policy: Policy) = replan { it.overrides + (itemId to policy) to it.choices }

    /** The user's answer to one save conflict (issue 1260); the plan and the space check follow it. */
    fun setSaveChoice(itemId: String, choice: SaveChoice) = replan { it.overrides to it.choices + (itemId to choice) }

    private fun replan(change: (OfferModel) -> Pair<Map<String, Policy>, Map<String, SaveChoice>>) {
        val offerId = _pendingOffer.value?.offer?.offerId ?: return
        scope.launch(io) {
            // The latest model, read in turn: two quick choices both count.
            val model = _pendingOffer.value?.takeIf { it.offer.offerId == offerId } ?: return@launch
            val next = try {
                val (overrides, choices) = change(model)
                model.replan({ o, c -> layer.plan(model.offer, o, c) }, overrides, choices)
            } catch (e: Exception) {
                return@launch
            }
            if (_pendingOffer.value?.offer?.offerId == offerId) _pendingOffer.value = next
        }
    }

    fun accept() {
        val model = _pendingOffer.value ?: return
        if (_transfer.value.busy || !model.canAccept) return
        val offerId = model.offer.offerId
        begin(TransferState.Running(false, model.sender, model.plan.games.count { g -> g.decisions.any { it.send } }, null, model.skinOnly))
        scope.launch(io) {
            // A choice made just before Accept replans on [io] first: accept what it planned.
            val model = _pendingOffer.value?.takeIf { it.offer.offerId == offerId } ?: model
            val games = model.plan.games.count { g -> g.decisions.any { it.send } }
            if (!model.canAccept) {
                _transfer.value = TransferState.Idle
                discoverability.transferEnded()
                return@launch
            }
            try {
                val cancel = layer.accept(
                    offerId, model.plan,
                    onProgress = { progress -> if (_transfer.value.busy) _transfer.value = TransferState.Running(false, model.sender, games, progress, model.skinOnly) },
                    onDone = { finish(receiveResult(model, it)) },
                )
                answered += offerId
                dropOffer()
                holdCancel(cancel)
            } catch (e: ShareError) {
                // Not enough room after all, or the offer went away: the sheet says so and stays.
                _transfer.value = TransferState.Idle
                discoverability.transferEnded()
                if (_pendingOffer.value?.offer?.offerId == offerId) _pendingOffer.value = model.withError(ShareFormat.errorKey(e.code))
            } catch (e: Exception) {
                _transfer.value = TransferState.Idle
                discoverability.transferEnded()
                if (_pendingOffer.value?.offer?.offerId == offerId) _pendingOffer.value = model.withError(ShareMessage.GENERIC)
            }
        }
    }

    private fun receiveResult(model: OfferModel, result: ReceiveResult): ShareResult {
        val kind = when (result.status) {
            TransferStatus.DONE -> ResultKind.RECEIVED
            TransferStatus.CANCELLED -> ResultKind.CANCELLED
            else -> failure(result.error)
        }
        // Kept because the save here was played since the two devices last agreed on it (issue 1260).
        val keptNewer = result.skipped.count { (_, reason) -> reason == SkipReason.RECEIVER_NEWER }
        val skin = model.skinOnly
        val first = model.plan.games.firstOrNull {
            it.romStatus.placed || it.romStatus == RomStatus.REPLACED || skin && it.decisions.any { d -> d.send }
        }?.console?.id
        if (kind != ResultKind.RECEIVED) {
            return ShareResult(kind, false, model.sender, keptNewer = keptNewer, error = errorOf(kind, result.error), firstConsole = first, skin = skin)
        }
        val report = receiveReport(model.plan, result)
        return ShareResult(
            kind, false, model.sender, report.delivered, keptNewer, null, first, report.total, report.missing, report.bios, skin,
            result.savesReplaced,
        )
    }

    fun decline() {
        val model = _pendingOffer.value ?: return
        answered += model.offer.offerId
        dropOffer()
        scope.launch(io) { quietly { layer.decline(model.offer.offerId) } }
    }

    // -- the transfer ----------------------------------------------------------

    private fun begin(state: TransferState) {
        synchronized(this) {
            cancelTransfer = null
            cancelRequested = false
        }
        _progressHidden.value = false
        _transfer.value = state
        discoverability.transferStarted()
        startService()
    }

    private fun holdCancel(cancel: () -> Unit) {
        val now = synchronized(this) {
            if (!_transfer.value.busy) return
            cancelTransfer = cancel
            cancelRequested
        }
        if (now) cancel()
    }

    /** Leaves the progress view; only bytes on the move can go on without it. */
    fun hideProgress() {
        if (_transfer.value is TransferState.Running) _progressHidden.value = true
    }

    /** Back to the progress view: from the chip or the notification. */
    fun showProgress() {
        _progressHidden.value = false
    }

    /** From the screen or the notification. */
    fun cancel() {
        val cancel = synchronized(this) {
            if (!_transfer.value.busy) return
            cancelRequested = true
            cancelTransfer
        } ?: return
        // Called on the main thread: cancelling closes sockets, which Android refuses there.
        scope.launch(io) {
            try {
                cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun finish(result: ShareResult) {
        synchronized(this) { cancelTransfer = null }
        _transfer.value = TransferState.Finished(result)
        discoverability.transferEnded()
        if (!foreground) notifier.finished(result)
    }

    /** The result card was closed. */
    fun dismissResult() {
        if (_transfer.value is TransferState.Finished) _transfer.value = TransferState.Idle
    }

    private fun failure(code: String?) =
        if (code == ErrorCode.UNREACHABLE || code == ErrorCode.IDLE_TIMEOUT) ResultKind.CONNECTION_LOST else ResultKind.FAILED

    private fun errorOf(kind: ResultKind, code: String?) = if (kind == ResultKind.FAILED) ShareFormat.errorKey(code) else null

    // -- the rest ----------------------------------------------------------------

    /** The clock offers are timed with: the sheet's countdown reads it too. */
    fun now(): Long = scheduler.now()

    /** The main activity is visible (offers and results show in the app) or not (they go to notifications). */
    fun setForeground(visible: Boolean) {
        foreground = visible
        if (visible) notifier.clearOffer()
    }

    fun loadName() {
        scope.launch(io) { quietly { _deviceName.value = layer.deviceName() } }
    }

    fun defaultName(): String = layer.defaultName()

    /** Trimmed and cut to the protocol's limit; empty goes back to the default. Takes effect on the next start. */
    fun rename(name: String) {
        val clean = name.trim().take(ShareProtocol.MAX_NAME_CHARS)
        scope.launch(io) { quietly { _deviceName.value = layer.setName(clean) } }
    }

    /** Connect by Address: checks [text], reaches the device and lists it. */
    suspend fun connect(text: String): ConnectOutcome = withContext(io) {
        val address = try {
            ShareAddress.parse(text)
        } catch (_: ShareError) {
            return@withContext ConnectOutcome(error = ShareMessage.BAD_REQUEST)
        }
        try {
            val peer = layer.addManualPeer(address)
            if (peer.compatible) ConnectOutcome(peer) else ConnectOutcome(peer, ShareMessage.INCOMPATIBLE_VERSION, peer.versions.max)
        } catch (e: ShareError) {
            ConnectOutcome(
                error = when (e.code) {
                    ErrorCode.FINGERPRINT_MISMATCH -> ShareMessage.FINGERPRINT_MISMATCH
                    ErrorCode.INCOMPATIBLE_VERSION -> ShareMessage.INCOMPATIBLE_VERSION
                    ErrorCode.BAD_REQUEST -> ShareMessage.BAD_REQUEST
                    else -> ShareMessage.UNREACHABLE
                },
            )
        }
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (_: ShareError) {
        }
    }
}
