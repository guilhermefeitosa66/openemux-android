package com.openemux.mobile.game

import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import android.content.BroadcastReceiver
import android.content.Context
import com.openemux.mobile.launch.SessionMarks
import android.view.View
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentDialog
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import com.openemux.mobile.AppLocale
import com.openemux.mobile.data.AnchorPicks
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.NdsLayouts
import com.openemux.mobile.data.ScreenLayouts
import com.openemux.mobile.data.NdsShown
import com.openemux.mobile.data.ScreenLayout
import com.openemux.mobile.data.SkinPicks
import com.openemux.mobile.data.SkinStore
import com.openemux.mobile.data.SkinVariant
import com.openemux.mobile.data.ConsoleOptions
import com.openemux.mobile.data.WiiController
import com.openemux.mobile.data.WiiControllerPicks
import com.openemux.mobile.data.WiiGames
import com.openemux.mobile.launch.GameSkin
import com.openemux.mobile.launch.OverlayName
import com.openemux.mobile.launch.SkinGeometry
import com.openemux.mobile.launch.SkinRenderer
import com.openemux.mobile.launch.SkinSize
import com.openemux.mobile.launch.TABLETOP
import com.openemux.mobile.launch.ndsLaunchLayout
import com.openemux.mobile.launch.overlayNames
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.netplay.NetplayGame
import com.openemux.mobile.netplay.NetplayRole
import com.openemux.mobile.netplay.NetplaySkin
import com.openemux.mobile.ui.Fold
import com.openemux.mobile.ui.InputMode
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.ProvideWindowLayout
import com.openemux.mobile.ui.ControllerLayoutPref
import com.openemux.mobile.ui.PauseComboPref
import com.openemux.mobile.ui.pauseComboHint
import com.openemux.mobile.ui.gamepadSkin
import com.openemux.mobile.ui.padsCount
import com.openemux.mobile.ui.ThemePref
import com.openemux.mobile.ui.ButtonLabelsPref
import com.openemux.mobile.ui.PadLabels
import com.openemux.mobile.ui.WindowLayout
import com.openemux.mobile.ui.folds
import com.retroarch.BuildConfig
import com.retroarch.R
import com.retroarch.browser.retroactivity.RetroActivityFuture
import androidx.window.layout.WindowMetricsCalculator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * The RetroArch NativeActivity, with the in-game menu swapped for the
 * OpenEmux pause sheet. Runs in its own process (see the manifest).
 */
class GameActivity : RetroActivityFuture() {
    private var resumedAt = 0L
    var sessionStart = 0L
    /** How long after [sessionStart] the engine showed its first overlay; 0 until it did. */
    @Volatile private var firstOverlayMs = 0L
        private set
    private val contentUpOnce = java.util.concurrent.atomic.AtomicBoolean(false)
    private var dialog: ComponentDialog? = null
    private var sheetView: ComposeView? = null

    /** Read on the engine thread: whether the pause sheet takes the gamepad. */
    @Volatile private var sheetOpen = false

    /** Written on the engine thread (onToggleStates): whether fast forward is on, for the pause sheet. */
    @Volatile private var fastForwardOn = false
    /** Written on the engine thread (onToggleStates): whether slow motion is on, for the pause sheet. */
    @Volatile private var slowMotionOn = false
    /**
     * Whether the game is muted, for the pause sheet's Audio tile: written on the engine thread (onMuteChanged) and by
     * the sheet's own tap, so an engine library that never reports it still keeps the sheet right. A game starts
     * with sound (GameLauncher pins audio_mute_enable).
     */
    @Volatile private var mutedOn = false
    /** Anchor mode (issue 841) as the launch set it, then as the engine reports it: a change is kept for the console. */
    private var anchor = AnchorFollow(false)
    private var anchorToast: android.widget.Toast? = null
    /** Draws what anchor mode holds over the game (main thread): added on the first report with something held. */
    private var anchorLayer: AnchorLayer? = null
    /** The cartridge over the black until the engine's first overlay (issue 923); main thread. */
    private var splash: View? = null
    /** The card explaining anchor mode, shown when the player turns it on, until swiped down (main thread). */
    private var anchorCard: ComponentDialog? = null
    /** A game together (issue 1076), or null for a game played alone. */
    private var netplay: NetplayGame? = null
    /** The host's waiting panel, up until player 2 joins. */
    private var netplayPanel: ComponentDialog? = null
    /** Between onStart and onStop: the anchor windows are added only then, and removed at onStop (main thread). */
    private var started = false
    /**
     * The speed the pause sheet's fast-forward and slow-motion tiles asked for and the engine has not been sent yet;
     * null = nothing pending. A sheet opened before it is applied shows it and takes it over.
     */
    @Volatile private var speedWanted: Speed? = null
    /** Bumped each time the pause sheet opens, so a deferred speed change knows a newer sheet took over. */
    @Volatile private var sheetCount = 0
    /** Armed by the sheet's "RetroArch menu" row: the next menu request opens RetroArch's own menu. */
    private val retroArchMenu = RetroArchMenuGate()
    private var stickKey = 0

    // The NDS overlay last shown: its orientation, and the layout each orientation was left on (engine thread only).
    private var ndsOrientation = "portrait"
    private val ndsLayouts = mutableMapOf<String, String>()
    private var ndsRestoring: String? = null
    /** The NDS screens in use, which the pause sheet shows and changes (main thread writes). */
    private val ndsShown = mutableStateOf(NdsShown("portrait", ""))
    /** Bumped when R3 steps the layout while the sheet is open, so the sheet names it (main thread). */
    private val ndsCycles = mutableIntStateOf(0)
    private var layoutToast: android.widget.Toast? = null
    /** The overlay switch the app asked for last and the engine has not shown yet (under ndsLayouts' lock). */
    private var ndsAsked: NdsShown? = null
    /** The app's overlay switches, one at a time and in order, so a quick second R3 never lands first. */
    private val ndsSwitches = Executors.newSingleThreadExecutor()
    private val r3 = PadShortcut.Press()

    // The window the skin in use was drawn for, and the one a redraw is under way for (skin thread writes).
    @Volatile private var skinSize: SkinSize? = null
    /** The skin the game plays: the launch's until one is picked or edited from the sheet (read by the skin thread too). */
    private val skinVariantId = mutableStateOf(SkinVariant.CONSOLE.id)
    private val skinCustom = mutableStateOf<String?>(null)
    /** A skin was picked or edited since the last redraw: the next one sets the core's NDS screens for it. */
    @Volatile private var skinPicked = false
    /** The editor is open (or opening): a second tap on its row must not stack another one. */
    private var editingSkin = false
    private val skinWanted = AtomicReference<SkinSize?>(null)
    private var skinSeq = 0
    private var engineReady = false
    private val skinThread = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val skinCheck = Runnable { checkSkinSize() }
    /** A fold turned up that the skin shown has no tabletop overlays for: redraw it at the same size. */
    @Volatile private var skinStale = false
    /** The fold a redraw was last asked for: one that still gives no tabletop overlays is not asked for again. */
    private var staleFold: Fold? = null

    /** The skin's tabletop overlays: the launcher's, then each redrawn skin's. */
    @Volatile private var tabletopSkin: TabletopSkin? = null
    /** The fold last seen, which a redrawn skin is drawn for. */
    @Volatile private var lastFold: Fold? = null

    // The overlay shown, which a redrawn skin opens on, the last flat one (to go back to), and whether the posture asks
    // for tabletop (under ndsLayouts' lock).
    private var overlay: String? = null
    private var flatOverlay: String? = null
    private var wantTabletop = false
    private var postureSeq = 0
    /**
     * The overlay the app itself last asked the engine for, until the engine shows it (under ndsLayouts' lock): a
     * switch to it is the app's, never the touch controls key (issue 865), even when the gamepad came back meanwhile.
     */
    private var appSelected: String? = null

    /** The skin's overlays, in skin.cfg's order: the launcher's, then each redrawn skin's. */
    @Volatile private var skinOverlays: List<String> = emptyList()
    /** Where each of the skin's overlays has the game end, from the window's top (GameViewport): the pause sheet opens under it. */
    @Volatile private var skinBottoms: Map<String, Float> = emptyMap()
    /**
     * Whether the skin shows its gamepad layout (under ndsLayouts' lock): a gamepad is connected (the interface mode not
     * Touch screen, issue 873) and the player has not brought the touch controls back for it, or none is and the player
     * turned them off (issue 865).
     */
    private var wantGamepad = false

    /**
     * A Wii game's controller (issue 1519): what the game plays with, Automatic or a device ([wiiOffered] when the
     * launch said); the skin's core id as the redraws draw it ([skinCore], WiiController.skinCore: the device in it);
     * the device the core plays now; and the Controller button over the game, under the skin's menu key ([skinCfg]),
     * over the Controller key the skin drew there ([wiiKeyDrawn]: the overlays that have it) or drawn by itself.
     */
    private val wiiChoice = androidx.compose.runtime.mutableStateOf(WiiController.AUTO)
    private var wiiOffered = false
    /** The choice the game plays with now: a pick the engine refuses goes back to it. */
    @Volatile private var wiiChoiceSaved = WiiController.AUTO
    @Volatile private var skinCore: String? = null
    @Volatile private var wiiDevicePlayed: String? = null
    @Volatile private var skinCfg: String? = null
    @Volatile private var wiiKeyDrawn: Set<String> = emptySet()
    /** Where the button draws its key inside its window, and whether the skin drew it already (only the touches then). */
    private val wiiButtonKey = androidx.compose.runtime.mutableStateOf(WiiControllerKey.Box(0, 0, 0, 0))
    private val wiiButtonOverDrawn = androidx.compose.runtime.mutableStateOf(false)
    private var wiiButton: ComponentDialog? = null
    /**
     * The touch controls turned on (false) or off (true) with the key or the pause sheet's tile in this session (under
     * ndsLayouts' lock): it wins until the detected pads change, when the automatic rule applies again (issue 865).
     */
    private var manualGamepad: Boolean? = null
    /** The pads that count as last read (none with Touch screen), to tell a controller connected or gone; null before the first read. */
    private var seenPads: Pair<Boolean, Set<String>>? = null
    /** Whether a gamepad is detected, touch controls or not. */
    @Volatile private var padDetected = false
    /** The detected pads by TouchControls.keys, which the touch controls choice is kept for. */
    @Volatile private var padKeys: Set<String> = emptySet()
    /** The pads last written to the log, so each change is logged once. */
    private var loggedPads: Set<String>? = null
    private val touchStore by lazy { TouchControlsStore.of(filesDir) }
    /** The consoles the player turned the touch controls off for with no pad (issue 865). */
    private val consoleStore by lazy { TouchControlsStore.consoles(filesDir) }
    /** Debug builds: a gamepad said to be connected or not (DEBUG_GAMEPAD), over what the devices say (main thread). */
    private var gamepadOverride: Boolean? = null
    /** Debug builds: the pads the override says are connected (DEBUG_GAMEPAD's "pads"), to stand for a second controller. */
    private var debugPads: Set<String>? = null
    private var debugReceiver: BroadcastReceiver? = null

    // NativeActivity is no LifecycleOwner: the posture is followed from start to stop.
    private val scope = MainScope()
    private var postureJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before the engine starts: it reports the overlays from its own thread.
        // The skin's folder: a kept one (issue 917), or the launch folder's for a config written without the extra.
        val skinDir = intent.getStringExtra(GameExtras.SKIN_DIR)?.let(::File)
            ?: intent.getStringExtra("CONFIGFILE")?.let { File(File(it).parentFile, "skin") }
        skinVariantId.value = intent.getStringExtra(GameExtras.SKIN_VARIANT) ?: SkinVariant.CONSOLE.id
        skinCustom.value = intent.getStringExtra(GameExtras.SKIN_CUSTOM)
        tabletopSkin = skinDir?.let(::readTabletopSkin)
        skinOverlays = skinDir?.let(::readOverlays).orEmpty()
        skinBottoms = skinDir?.let(::readBottoms).orEmpty()
        skinCfg = skinDir?.let(::readSkinCfg)
        wiiKeyDrawn = skinDir?.let(::readWiiKeyDrawn).orEmpty()
        skinCore = intent.getStringExtra(GameExtras.SKIN_CORE) ?: intent.getStringExtra(GameExtras.CORE_ID)
        intent.getStringExtra(GameExtras.WII_CHOICE)?.let { choice ->
            wiiOffered = true
            wiiChoice.value = choice
            wiiChoiceSaved = choice
            wiiDevicePlayed = WiiController.deviceOf(skinCore)
            // The app's table of the controllers each game takes, for Automatic: a few lines, read once per process.
            WiiGames.load(assets)
        }
        // The interface mode decides with the pads whether the gamepad skin shows (issue 873).
        ControllerLayoutPref.load(this)
        readPads()
        wantGamepad = skinRule()
        anchor = AnchorFollow(intent.getBooleanExtra(GameExtras.ANCHOR, false))
        super.onCreate(savedInstanceState)
        registerDebugGamepad()
        sessionStart = System.currentTimeMillis()
        if (intent.hasExtra(GameExtras.LOAD_SLOT)) loadSlotWhenRunning(intent.getIntExtra(GameExtras.LOAD_SLOT, 0))
        netplay = NetplayGame.from(intent, RaCommand::send, netplayUi)
        skinSize = SkinSize.parse(intent.getStringExtra(GameExtras.SKIN_SIZE))
        // The launcher drew for the largest window: a game opened in split screen or free form needs its own.
        window.decorView.post { scheduleSkinCheck() }
        // A rotation, a fold or split screen moves the skin's menu key, and the Controller button with it.
        if (wiiOffered) window.decorView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol || b - t != ob - ot) handler.post { refreshWiiButton() }
        }
        // Over the game, not the black before it.
        handler.postDelayed({ maybeShowPauseHint() }, PAUSE_HINT_DELAY_MS)
        watchContentUp()
    }

    /**
     * The engine answers GET_STATUS with PLAYING once the content runs: that is the first frame the player can act
     * on (issue 923; the engine reports no overlay until the first switch, so that callback cannot be the signal).
     * Leaves the session's mark for the library, takes the splash down and logs the time.
     */
    private fun watchContentUp() {
        Thread {
            val deadline = System.currentTimeMillis() + CONTENT_UP_MAX_MS
            while (!isFinishing && !isDestroyed && System.currentTimeMillis() < deadline) {
                if (RaCommand.ask("GET_STATUS", 300)?.contains("PLAYING") == true) {
                    contentUp()
                    return@Thread
                }
                Thread.sleep(ENGINE_POLL_MS)
            }
        }.start()
    }

    /** The content is up (any thread): once. */
    private fun contentUp() {
        // Two threads can get here at once (the status poll and the overlay callback): only one goes on.
        if (!contentUpOnce.compareAndSet(false, true)) return
        firstOverlayMs = System.currentTimeMillis() - sessionStart
        Log.i(TAG, "content up $firstOverlayMs ms after start")
        markSession(SessionMarks.STARTED)
        runOnUiThread {
            hideSplash()
            // Over the internet the joiner is already on its way (issue 1278): nothing to wait for on screen.
            if (netplay?.role == NetplayRole.HOST && netplay?.internet != true) showNetplayPanel()
            refreshWiiButton()
        }
        netplay?.let { session -> Thread({ session.contentUp() }, "netplay-up").start() }
        // The Wii Remote held the other way from the game's: its D-pad turned from the first frame on (issue 1519).
        if (wiiOffered) Thread({ turnWiiDpad(always = false) }, "wii-dpad").start()
    }

    /** The host's last joiner, as its waiting panel says it (issue 1285). */
    private val netplayJoiner = androidx.compose.runtime.mutableStateOf<JoinerReport?>(null)

    /** What a game together does to this screen (issue 1076). */
    private val netplayUi = object : NetplayGame.Ui {
        override fun joined() = runOnUiThread {
            closeNetplayPanel()
            android.widget.Toast.makeText(this@GameActivity, R.string.netplay_joined_toast, android.widget.Toast.LENGTH_SHORT).show()
        }

        override fun joiner(report: JoinerReport) = runOnUiThread { netplayJoiner.value = report }

        override fun end(reason: EndReason) {
            runOnUiThread {
                closeNetplayPanel()
                dialog?.setOnDismissListener(null)
                dialog?.dismiss()
            }
            // The reason is marked for the library: the game quits as the sheet's Quit does.
            Thread { flushPlaytime(); RaCommand.send("QUIT") }.start()
        }
    }

    /** The host's panel at the bottom of the game: what to type on the other phone, and Cancel (issue 1076). */
    private fun showNetplayPanel() {
        val session = netplay ?: return
        if (session.playerJoined || session.ended || isFinishing || window.decorView.windowToken == null) return
        val d = ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val game = listOfNotNull(intent.getStringExtra(GameExtras.TITLE), intent.getStringExtra(GameExtras.CORE_NAME)).joinToString(" · ")
        d.setContentView(ComposeView(d.context).apply {
            setContent {
                ProvideWindowLayout {
                    // A short landscape window: the panel scrolls, so Cancel stays reachable (issue 1355's QR made it taller).
                    Box(Modifier.verticalScroll(rememberScrollState())) {
                        NetplayWaitingPanel(session.address, session.code, game, netplayJoiner.value, intent.getStringExtra(GameExtras.CORE_NAME).orEmpty()) {
                            closeNetplayPanel()
                            Thread {
                                session.leave()
                                markSession(SessionMarks.QUIT)
                                RaCommand.send("QUIT")
                            }.start()
                        }
                    }
                }
            }
        })
        d.setCancelable(false)
        d.window?.let { w ->
            w.attributes = overGameParams(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).apply {
                width = WindowManager.LayoutParams.MATCH_PARENT
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
                title = "OpenEmux netplay panel"
            }
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        netplayPanel = d
        d.show()
    }

    private fun closeNetplayPanel() {
        netplayPanel?.let { runCatching { it.dismiss() } }
        netplayPanel = null
    }

    /**
     * Names the controller combination that pauses (issue 924), once ever, the first time a pad is seen in a game:
     * a player holding a controller has no other way to learn it than the Settings.
     */
    private fun maybeShowPauseHint() {
        if (!padDetected || isFinishing || sheetOpen) return
        val text = pauseComboHint(intent.getStringExtra(GameExtras.PAUSE_COMBO)) ?: return
        val prefs = getSharedPreferences(HINTS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(PAUSE_HINT_SHOWN, false)) return
        prefs.edit().putBoolean(PAUSE_HINT_SHOWN, true).apply()
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        scheduleSkinCheck()
    }

    /** An unfocused engine stops polling commands: a redraw it missed is tried again once it has focus back. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) scheduleSkinCheck()
    }

    override fun onDestroy() {
        debugReceiver?.let(::unregisterReceiver)
        debugReceiver = null
        wiiButton?.takeIf { it.isShowing }?.dismiss()
        wiiButton = null
        handler.removeCallbacks(skinCheck)
        skinThread.shutdownNow()
        ndsSwitches.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    /** Below API 30 the window is not followed, but a skin picked in game is still drawn, for the size the launcher used. */
    private fun followsSkin() = Build.VERSION.SDK_INT >= 30 || skinStale

    /** A free-form drag sends a burst of changes: look once it settles. */
    private fun scheduleSkinCheck() {
        if (!followsSkin() || isFinishing || isDestroyed) return
        handler.removeCallbacks(skinCheck)
        handler.postDelayed(skinCheck, SKIN_DEBOUNCE_MS)
    }

    private fun checkSkinSize() {
        if (!followsSkin() || isFinishing || isDestroyed || skinThread.isShutdown) return
        // Unfocused, the engine stops polling: an OVERLAY_LOAD sent now would wait in its socket and be
        // replayed, stale, once focus is back. onWindowFocusChanged looks again then.
        if (!hasWindowFocus()) return
        val size = (if (Build.VERSION.SDK_INT >= 30) SkinSize.of(windowManager.currentWindowMetrics) else skinSize) ?: return
        if (!skinStale && !size.differs(skinWanted.get() ?: skinSize)) return
        skinWanted.set(size)
        // One redraw at a time; a newer window supersedes one still waiting.
        skinThread.execute {
            // shutdownNow() in onDestroy interrupts a wait for the engine: an uncaught exception here would kill :game.
            try {
                if (skinWanted.get() === size) {
                    // Back to the window the shown skin was drawn for: nothing to redraw.
                    if (skinStale || size.differs(skinSize)) redrawSkin(size) else skinWanted.compareAndSet(size, null)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * Draws the skin for [size] into a fresh directory (the engine skips
     * reloading a path it already has) and swaps it in with OVERLAY_LOAD,
     * the core running on. A refused one leaves the old skin in place.
     */
    private fun redrawSkin(size: SkinSize) {
        val launchDir = intent.getStringExtra(GameExtras.LAUNCH_DIR)?.let(::File)
        val console = Console.byId(intent.getStringExtra(GameExtras.CONSOLE))
        val base = intent.getStringExtra(GameExtras.SKINS_BASE)?.let(::File)
        if (launchDir == null || console == null || base == null || !engineRunning()) {
            skinWanted.compareAndSet(size, null)
            return
        }
        val dir = File(launchDir, "skin-${++skinSeq}")
        val stale = skinStale
        skinStale = false
        val picked = skinPicked
        skinPicked = false
        val bounds = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this).bounds
        val first = overlayToReopen()
        val drawn = runCatching {
            // Chosen as at launch: the console's package skin, else the drawn one.
            GameSkin.render(
                this, base, console, size, dir,
                density = resources.displayMetrics.density,
                // A game together draws the speed keys off, as hardcore does (issue 1076).
                hardcore = intent.getBooleanExtra(GameExtras.HARDCORE, false) || netplay != null,
                // The Wii's follows the controller picked in game (issue 1519).
                coreId = skinCore,
                variant = SkinVariant.byId(skinVariantId.value),
                custom = skinCustom.value,
                first = first,
                gamepad = synchronized(ndsLayouts) { wantGamepad },
                // Drawn upright, as the launcher does: the fold goes with it.
                fold = SkinGeometry.portraitFold(lastFold, bounds.width(), bounds.height()),
            )
        }.getOrNull()
        // Player 2's strip has no Load: the host would drop a player who loads a state (issue 1076).
        if (drawn != null && netplay?.role == NetplayRole.CLIENT) runCatching { NetplaySkin.patchWithoutLoad(dir) }
        val reply = drawn?.let { d -> runCatching { RaCommand.ask("OVERLAY_LOAD ${d.file.absolutePath}", 2000) }.getOrNull() }
        val ok = reply?.startsWith("OK") == true
        if (ok) {
            Log.i(SKIN_TAG, "OVERLAY_LOAD skin for $size: ${dir.name}")
            skinSize = size
            skinBottoms = readBottoms(dir)
            skinCfg = readSkinCfg(dir)
            wiiKeyDrawn = readWiiKeyDrawn(dir)
            followRedrawnSkin(readTabletopSkin(dir), readOverlays(dir))
            if (picked && drawn != null) setNdsScreensFor(drawn)
            launchDir.listFiles { f -> f.isDirectory && f.name.startsWith("skin") && f != dir }?.forEach { it.deleteRecursively() }
        } else {
            Log.w(SKIN_TAG, "Skin for $size not loaded, keeping the one shown")
            // A redraw for the fold is still owed: the next look (focus back, a new window) tries again.
            if (stale) skinStale = true
            if (picked) skinPicked = true
            // No answer is not a refusal: the engine may be loading this skin right now, so it stays on disk.
            if (reply != null) dir.deleteRecursively()
        }
        // Only this redraw's own request is cleared: a newer one set meanwhile still runs.
        skinWanted.compareAndSet(size, null)
    }

    /**
     * The launcher sets the core's NDS screens for the skin a game opens with; a skin picked in game may want others
     * (a package with no layout pages draws them one over the other). Not in tabletop, whose overlay sets them itself.
     */
    private fun setNdsScreensFor(drawn: GameSkin.Drawn) {
        if (!ndsScreens || synchronized(ndsLayouts) { overlay?.contains(TABLETOP) == true }) return
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val layout = drawn.ndsLayouts?.let { ndsLaunchLayout(it, landscape) } ?: layouts.stacked.takeIf { drawn.packaged } ?: return
        layout.commands.forEach(RaCommand::send)
    }

    private fun readTabletopSkin(dir: File): TabletopSkin? =
        runCatching { TabletopSkin.parse(File(dir, SkinRenderer.TABLETOP_FILE).readText()) }.getOrNull()

    /** Whether [a] and [b] are the same page, whatever NDS layout each names. */
    private fun samePage(a: String, b: String?): Boolean {
        if (b == null) return false
        if (a == b) return true
        val pa = OverlayName.parse(a) ?: return false
        val pb = OverlayName.parse(b) ?: return false
        return pa.copy(layout = null) == pb.copy(layout = null)
    }

    private fun readOverlays(dir: File): List<String> =
        runCatching { overlayNames(File(dir, "skin.cfg").readText()) }.getOrDefault(emptyList())

    private fun readSkinCfg(dir: File): String? = runCatching { File(dir, "skin.cfg").readText() }.getOrNull()

    private fun readWiiKeyDrawn(dir: File): Set<String> =
        WiiControllerKey.drawnOverlays(runCatching { File(dir, WiiControllerKey.DRAWN_MARK).readText() }.getOrNull())

    private fun readBottoms(dir: File): Map<String, Float> =
        runCatching { GameViewport.bottoms(File(dir, "skin.cfg").readText()) }.getOrDefault(emptyMap())

    /**
     * The engine opens a redrawn skin on its first overlay and says nothing: the drawn skin puts the one shown first
     * when it still has it, a package skin only its own flat ones. A tabletop overlay is selected again by name (a
     * no-op when it is the one shown); one the new window has none of is left for the flat one, which is selected too,
     * and the core goes back with it. A package skin opens on its own page: a gamepad page shown is selected again
     * too. Then the posture and the gamepad are looked at again, against the new skin.
     */
    private fun followRedrawnSkin(tabletop: TabletopSkin?, overlays: List<String>) {
        val target = synchronized(ndsLayouts) {
            val shown = overlay?.takeIf { TABLETOP in it }
            val target = when {
                // A package skin opens on its own page: one shown in another mode is selected again. The drawn
                // skin opened on overlayToReopen(), which may name another NDS layout of the same page: kept.
                shown == null -> overlay?.takeIf { it in overlays && !samePage(it, overlays.firstOrNull()) }
                tabletop?.overlays?.contains(shown) == true -> {
                    // The same tabletop layout around a fold the new window puts elsewhere.
                    if (ndsScreens && layouts.tabletop) tabletop?.gaps?.get(shown)?.let { gap -> Thread { RaCommand.send("SET_CORE_OPTION desmume_screens_gap $gap") }.start() }
                    shown
                }
                else -> {
                    // The old skin's band and package layout still apply to leaving it, in the mode shown.
                    wantTabletop = false
                    val mode = OverlayName.parse(shown)
                    val flat = OverlayName.parse(flatTarget() ?: "portrait")
                    val back = if (mode != null && flat != null) available(flat.withModeOf(mode), overlays) else null
                    (back ?: "portrait").also(::onOverlayChanged)
                }
            }
            tabletopSkin = tabletop
            skinOverlays = overlays
            target
        }
        // Outside the lock, which the engine thread takes to report the switch; before the posture is looked at
        // again, so a switch that sends comes after this one.
        if (target != null) RaCommand.ask("OVERLAY_SELECT $target", 300)
        runOnUiThread {
            if (!isDestroyed) {
                onFold(lastFold)
                followGamepad()
            }
        }
    }

    /**
     * The overlay a redrawn skin opens on. An NDS layout picked from the pause
     * sheet leaves the hidden overlay behind: reopen on the layout the core shows.
     */
    private fun overlayToReopen(): String? = synchronized(ndsLayouts) {
        val shown = overlay ?: return null
        val name = OverlayName.parse(shown)
        if (!ndsScreens || name?.layout == null) return shown
        ndsLayouts[name.orientation]?.let { name.copy(layout = it).toString() } ?: shown
    }

    /** The engine answers commands once the content is up; a game opened in split screen gets here early. */
    private fun engineRunning(): Boolean {
        val deadline = System.currentTimeMillis() + 30_000
        while (!engineReady && System.currentTimeMillis() < deadline) {
            engineReady = RaCommand.isRunning(300)
            if (!engineReady) Thread.sleep(ENGINE_POLL_MS)
        }
        return engineReady
    }

    /** Opening at a chosen state: wait for the content, then load it. */
    private fun loadSlotWhenRunning(slot: Int) {
        Thread {
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline) {
                if (RaCommand.ask("GET_STATUS", 300)?.contains("PLAYING") == true) {
                    val reply = RaCommand.ask("LOAD_STATE_SLOT $slot", 3000)
                    if (reply?.contains("ERROR") == true) runOnUiThread {
                        android.widget.Toast.makeText(this, getString(R.string.game_toast_state_saved_other_core), android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }
                Thread.sleep(ENGINE_POLL_MS)
            }
        }.start()
    }

    @OptIn(FlowPreview::class)
    override fun onStart() {
        super.onStart()
        started = true
        showSplash()
        // Followed without tabletop overlays too: a skin redrawn for a fold gets them.
        postureJob?.cancel()
        // Postures flicker while the device is being folded: act once it settles.
        postureJob = scope.launch { folds().distinctUntilChanged().debounce(250).collect(::onFold) }
        followGamepad()
    }

    override fun onInputDeviceAdded(deviceId: Int) {
        super.onInputDeviceAdded(deviceId)
        followGamepad()
    }

    override fun onInputDeviceChanged(deviceId: Int) {
        super.onInputDeviceChanged(deviceId)
        followGamepad()
    }

    override fun onInputDeviceRemoved(deviceId: Int) {
        super.onInputDeviceRemoved(deviceId)
        followGamepad()
    }

    /** A gamepad connected or gone (main thread): the skin switches to its gamepad layout or back; the core keeps running. */
    private fun followGamepad() {
        val changed = readPads()
        // This process has no MainActivity to follow the pads for the pause sheet's gamepad layout.
        InputMode.padConnected = padDetected
        // A controller connected or gone: the touch controls turned on or off by hand give way to the automatic rule,
        // the console's pick of the gamepad layout with no pad included (issue 865).
        if (changed) forgetConsolePick()
        val rule = skinRule()
        synchronized(ndsLayouts) {
            if (changed) manualGamepad = null
            wantGamepad = manualGamepad ?: rule
            switchGamepad()
        }
        if (changed) maybeShowPauseHint()
        if (wiiOffered) refreshWiiButton()
    }

    /**
     * Whether the skin shows its gamepad layout by what is kept (issue 865): the pads detected, unless the touch controls
     * were brought back for them; with none, the console's pick.
     */
    private fun skinRule(): Boolean {
        val pref = ControllerLayoutPref.value
        // Only the store the rule reads is read: this runs on the main thread on every input device event.
        val counts = padsCount(pref, padDetected)
        val console = intent.getStringExtra(GameExtras.CONSOLE)
        val picked = !counts && console != null && runCatching { console in consoleStore }.getOrDefault(false)
        return gamepadSkin(pref, padDetected, counts && touchStore.forced(padKeys), picked)
    }

    /** The console's pick of the gamepad layout with no pad, forgotten once a controller connects or goes. */
    private fun forgetConsolePick() {
        val console = intent.getStringExtra(GameExtras.CONSOLE) ?: return
        runCatching { if (console in consoleStore) consoleStore.set(setOf(console), on = false) }
            .onFailure { Log.w(TAG, "Gamepad layout pick not forgotten", it) }
    }

    /**
     * Keeps the touch controls turned [on] or off by hand: for the pads detected now, or, with none (or the interface
     * mode Touch screen), for the console, so the next launch opens the same way (issue 865).
     */
    private fun keepTouchControls(on: Boolean) {
        runCatching {
            if (padsCount(ControllerLayoutPref.value, padDetected)) touchStore.set(padKeys, on)
            else intent.getStringExtra(GameExtras.CONSOLE)?.let { consoleStore.set(setOf(it), on = !on) }
        }.onFailure { Log.w(TAG, "Touch controls not kept", it) }
    }

    /**
     * The pads detected now, into [padDetected] and [padKeys]: the debug override's, else the devices'. Each device
     * counted as a gamepad is logged when the set changes, so a report names what fooled the detection (issue 865).
     */
    private fun readPads(): Boolean {
        val override = gamepadOverride
        if (override != null) {
            padDetected = override
            padKeys = if (override) debugPads ?: setOf(TouchControls.DEBUG_PAD) else emptySet()
        } else {
            val pads = Gamepads.pads(Gamepads.devices())
            padDetected = pads.isNotEmpty()
            padKeys = TouchControls.keys(pads)
            if (padKeys != loggedPads) {
                loggedPads = padKeys
                pads.forEach { Log.i(TAG, "counted as a gamepad: ${it.describe()}") }
            }
        }
        // With the interface mode Touch screen the pads do not count (issue 873): plugging one in is no change, and
        // neither forgets the console's pick nor the choice made by hand.
        val counts = padsCount(ControllerLayoutPref.value, padDetected)
        val now = counts to (if (counts) padKeys else emptySet())
        val before = seenPads
        seenPads = now
        return before != null && before != now
    }

    /** The pause sheet's Touch controls tile: kept, and the skin follows at once, with or without a controller. */
    private fun setTouchControls(on: Boolean) {
        keepTouchControls(on)
        synchronized(ndsLayouts) { manualGamepad = !on }
        followGamepad()
    }

    /**
     * Under ndsLayouts' lock: sends the overlay the gamepad asks for, if it is not the one shown. True when it sent
     * one: the overlay shown is about to change.
     */
    private fun switchGamepad(): Boolean {
        val current = overlay ?: skinOverlays.firstOrNull() ?: return false
        val target = gamepadTarget(current, wantGamepad, skinOverlays) ?: return false
        if (BuildConfig.DEBUG) Log.d(TAG, "gamepad $wantGamepad: $current -> $target")
        val seq = ++postureSeq
        appSelected = target
        Thread { selectOverlay(target, seq) }.start()
        return true
    }

    /**
     * Debug builds only: QA has no gamepad on the emulator, so one is said to be connected or not with
     * `adb shell am broadcast -a com.openemux.mobile.DEBUG_GAMEPAD --ez connected true|false` (`--ez clear true` goes
     * back to the devices; `--es pads a,b` names the pads connected, standing for a second controller, issue 865). Only the shell (it holds DUMP) can send it.
     */
    private fun registerDebugGamepad() {
        if (!BuildConfig.DEBUG) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // A vendor says which pad names the buttons in the pause sheet, the way it does in the library.
                if (PadLabels.debug(intent)) return
                gamepadOverride = if (intent.getBooleanExtra("clear", false)) null else intent.getBooleanExtra("connected", true)
                // "--es pads a,b": which pads, so a new one can be told from the one the touch controls were kept for.
                debugPads = TouchControls.debugPads(intent.getStringExtra("pads"))
                Log.i(TAG, "debug gamepad: $gamepadOverride ${debugPads?.joinToString(",").orEmpty()}")
                followGamepad()
            }
        }
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(DEBUG_GAMEPAD), android.Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED,
        )
        debugReceiver = receiver
    }

    override fun onStop() {
        // A game together cannot wait behind a phone in the background (issue 1076): the library will say why, and
        // the engine leaves as this returns (QUITFOCUS), which RetroArch tells the other side.
        netplay?.takeIf { !it.ended && !isFinishing }?.let {
            it.leave(mark = EndReason.SELF_BACKGROUND)
            // The process ends as this returns: count the time played now.
            flushPlaytime()
        }
        closeNetplayPanel()
        postureJob?.cancel()
        postureJob = null
        // Windows of this activity's own: gone with it, never left behind, nor added again until it is back.
        started = false
        closeAnchorCard()
        anchorLayer?.let { windowManager.removeViewImmediate(it) }
        anchorLayer = null
        hideSplash()
        super.onStop()
    }

    /** The posture changed: switch to the tabletop skin, or back to the flat one, by name; the core keeps running. */
    private fun onFold(fold: Fold?) {
        val bounds = WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(this).bounds
        val density = resources.displayMetrics.density
        val window = WindowLayout.of(bounds.width() / density, bounds.height() / density, fold = fold, density = density)
        lastFold = fold
        val skin = tabletopSkin
        val want = wantsTabletop(window, skin)
        // A fold the skin was not drawn for (it showed up after the window changed, or a redraw drew for the fold of
        // the window before): the skin is drawn again for it.
        if (fold != staleFold && Build.VERSION.SDK_INT >= 30 &&
            skinMissesFold(SkinGeometry.tabletopBandFor(fold, bounds.width(), bounds.height(), density), density, skin)
        ) {
            staleFold = fold
            skinStale = true
            scheduleSkinCheck()
        }
        if (BuildConfig.DEBUG) Log.d(TAG, "fold $fold in ${bounds.width()}x${bounds.height()}: tabletop $want")
        synchronized(ndsLayouts) {
            wantTabletop = want
            switchPosture()
        }
    }

    /**
     * Under ndsLayouts' lock: sends the overlay the posture asks for, if it is not the one shown. True when it sent
     * one: the overlay shown is about to change.
     */
    private fun switchPosture(): Boolean {
        val skin = tabletopSkin ?: return false
        val current = overlay ?: skin.overlays.first()
        // The engine reports no overlay until the first switch: the one it opened on is the flat one to come back to.
        if (flatOverlay == null && TABLETOP !in current) flatOverlay = current
        if (ndsScreens) loadNdsLayouts()
        // A newer switch supersedes one still waiting for the engine.
        val seq = ++postureSeq
        val posture = tabletopTarget(current, wantTabletop, skin.overlays, flatTarget(), ndsLayouts[TABLETOP]) ?: return false
        // In the layout the gamepad asks for, which may have changed while the posture did.
        val target = gamepadTarget(posture, wantGamepad, skinOverlays) ?: posture
        appSelected = target
        Thread { selectOverlay(target, seq) }.start()
        return true
    }

    /**
     * Under ndsLayouts' lock: the flat overlay to go back to. On NDS, the portrait layout in use: the pause sheet may
     * have changed it under the hidden overlay, and landing on another would step the overlays on from there, past
     * the portrait ones.
     */
    private fun flatTarget(): String? {
        if (ndsScreens) loadNdsLayouts()
        return flatOverlay?.let { f ->
            val name = OverlayName.parse(f)
            if (ndsScreens && name != null && name.orientation == "portrait" && name.layout != null) name.copy(layout = ndsLayouts["portrait"]).toString() else f
        }
    }

    /**
     * Sends OVERLAY_SELECT until the engine answers it: a game opened half open sees its posture before the engine's
     * command interface and overlay are up, and a datagram sent then is lost. Gives up when a newer switch [seq] comes.
     */
    private fun selectOverlay(target: String, seq: Int) {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline && synchronized(ndsLayouts) { seq == postureSeq }) {
            val reply = RaCommand.ask("OVERLAY_SELECT $target", 300)
            if (reply != null && "no overlay is loaded" !in reply) break
            Thread.sleep(250)
        }
        // Answered (the engine reports a switch before it replies; none when it was shown already) or given up.
        synchronized(ndsLayouts) { if (appSelected == target) appSelected = null }
    }

    override fun onResume() {
        super.onResume()
        resumedAt = System.currentTimeMillis()
    }

    override fun onPause() {
        // A request armed, or still waiting to arm, when leaving must not reach a later sheet request.
        retroArchMenu.cancel()
        flushPlaytime()
        super.onPause()
    }

    /**
     * Called on the engine thread when fast forward, turbo, slow motion or anchor mode goes on or off, whatever
     * flipped it: the skin's strip, the pause sheet or a gamepad hotkey. The strip draws its own "on" look
     * (overlayN_descM_lit_by); the pause sheet reads fast forward and slow motion from here. Anchor mode turned on or
     * off is kept for the console (AnchorPicks) and told to the player, whose pad behaves differently now.
     */
    override fun onToggleStates(fastForward: Boolean, turbo: Boolean, slowMotion: Boolean, anchor: Boolean) {
        fastForwardOn = fastForward
        slowMotionOn = slowMotion
        if (this.anchor.report(anchor)) anchorChanged(anchor)
    }

    /** Called on the engine thread when the game is muted or unmuted, whatever did it: the sheet, a hotkey, RetroArch's menu. */
    override fun onMuteChanged(muted: Boolean) {
        mutedOn = muted
    }

    private fun anchorChanged(on: Boolean) {
        val console = intent.getStringExtra(GameExtras.CONSOLE)
        val dir = intent.getStringExtra(GameExtras.ANCHOR_PICKS)?.let(::File)
        // Off the engine thread, which calls this between frames: a file write there would stall the game. The time
        // is taken here, so two quick changes keep their order whichever write lands first.
        if (console != null && dir != null) {
            val at = System.currentTimeMillis()
            Thread({ AnchorPicks.record(dir, console, on, at) }, "anchor-pick").start()
        }
        // Turned on, the card explains it at the bottom of the screen until swiped down or its timeout runs out; turned
        // off, a short toast says so and the card goes.
        runOnUiThread {
            anchorToast?.cancel()
            closeAnchorCard()
            if (on) {
                showAnchorCard()
            } else {
                anchorLayer?.marks = emptyList()
                anchorToast = android.widget.Toast.makeText(this, getString(R.string.game_toast_anchor_off), android.widget.Toast.LENGTH_SHORT)
                    .also { it.show() }
            }
        }
    }

    /**
     * Called on the engine thread when the buttons anchor mode holds change or a finger holding one moves: ringed, with
     * a line to a finger off its button, in a window over the game that takes no touch (AnchorLayer).
     */
    override fun onAnchorFeedback(anchors: FloatArray) {
        val marks = AnchorMark.parse(anchors)
        runOnUiThread {
            if (!started || isFinishing || isDestroyed) return@runOnUiThread
            // Nothing held needs no window yet; one is added once something is, with the game's window up.
            val layer = anchorLayer
                ?: if (marks.isEmpty() || window.decorView.windowToken == null) return@runOnUiThread else addAnchorLayer()
            layer.marks = marks
        }
    }

    private fun addAnchorLayer(): AnchorLayer {
        val layer = AnchorLayer(this, window.decorView)
        windowManager.addView(layer, overGameParams(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
            title = "OpenEmux anchor"
        })
        anchorLayer = layer
        return layer
    }

    /** Leaves [mark] next to the config, for the library to read when the session is over (issue 923). */
    private fun markSession(mark: String) {
        val dir = intent.getStringExtra(GameExtras.LAUNCH_DIR) ?: return
        runCatching { File(dir, mark).createNewFile() }.onFailure { Log.w(TAG, "session mark $mark not written", it) }
    }

    /**
     * The cartridge and the core's name over the black while the engine loads (issue 923), in a window of its own
     * like the anchor layer's: gone at the first overlay, or after [SPLASH_MAX_MS] whatever happens.
     */
    private fun showSplash() {
        if (splash != null || firstOverlayMs != 0L || isFinishing) return
        val dp = resources.displayMetrics.density
        val frame = android.widget.FrameLayout(this).apply { setBackgroundColor(SPLASH_BG) }
        val column = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
        }
        val picture = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
        val side = (resources.displayMetrics.widthPixels.coerceAtMost(resources.displayMetrics.heightPixels) * 0.4f).toInt()
        column.addView(picture, android.widget.LinearLayout.LayoutParams(side, side))
        val core = intent.getStringExtra(GameExtras.CORE_NAME).orEmpty()
        val text = android.widget.TextView(this).apply {
            text = getString(R.string.game_starting, core)
            setTextColor(SPLASH_TEXT)
            textSize = 15f
            gravity = android.view.Gravity.CENTER
            setPadding(0, (20 * dp).toInt(), 0, 0)
        }
        column.addView(text, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        frame.addView(column, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        windowManager.addView(frame, overGameParams(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
            title = "OpenEmux splash"
        })
        splash = frame
        // The picture is decoded off the main thread; the frame is up meanwhile.
        intent.getStringExtra(GameExtras.CART)?.let { path ->
            Thread {
                val bitmap = android.graphics.BitmapFactory.decodeFile(path) ?: return@Thread
                runOnUiThread { if (splash === frame) picture.setImageBitmap(bitmap) }
            }.start()
        }
        handler.postDelayed(::hideSplash, SPLASH_MAX_MS)
    }

    private fun hideSplash() {
        handler.removeCallbacks(::hideSplash)
        splash?.let { runCatching { windowManager.removeViewImmediate(it) } }
        splash = null
    }

    /**
     * A window over the game's that never takes its focus (unfocused, the engine stops polling) and lays out across
     * the whole screen as the game's does, cutout included, with [flags] on top.
     */
    private fun overGameParams(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.TYPE_APPLICATION,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        android.graphics.PixelFormat.TRANSLUCENT,
    ).apply {
        // No token: the activity's window manager gives an application window the activity's own.
        gravity = android.view.Gravity.TOP or android.view.Gravity.START
        if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = window.attributes.layoutInDisplayCutoutMode
    }

    /** The card explaining anchor mode, at the bottom of the screen. */
    private fun showAnchorCard() {
        if (!started || isFinishing || isDestroyed || window.decorView.windowToken == null) return
        val d = ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val timeout = anchorCardTimeout()
        val view = ComposeView(d.context).apply {
            setContent {
                ProvideWindowLayout {
                    AnchorCard(timeout, onClosed = { if (anchorCard === d) closeAnchorCard() })
                }
            }
        }
        d.setContentView(view)
        d.setCancelable(false)
        d.window?.let { w ->
            // Only the card takes touches: around it, the pad and the strip stay the game's.
            w.attributes = overGameParams(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).apply {
                height = WindowManager.LayoutParams.WRAP_CONTENT
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.START
                title = "OpenEmux anchor card"
            }
            placeAnchorCard(w)
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
                w.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        anchorCard = d
        // A rotation, a fold or split screen resizes the game's window: the card stays centred at its bottom.
        window.decorView.addOnLayoutChangeListener(anchorCardFollower)
        d.show()
    }

    /** How long the card stays up on its own: 8 s, or longer if the system's "Time to take action" asks for it. */
    private fun anchorCardTimeout(): Long {
        val recommended = if (Build.VERSION.SDK_INT >= 29) {
            getSystemService(AccessibilityManager::class.java)
                ?.getRecommendedTimeoutMillis(
                    AnchorCardTimeout.READ_MS,
                    // Text to read, and a swipe to act on: the longer of the two timeouts the system keeps.
                    AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS,
                )
        } else null
        return AnchorCardTimeout.millis(recommended)
    }

    private val anchorCardFollower = android.view.View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
        if (r - l != or_ - ol || b - t != ob - ot) anchorCard?.takeIf { it.isShowing }?.window?.let(::placeAnchorCard)
    }

    /**
     * Puts the card's window [w] at the bottom of the game's window, as it is now. Both are measured against the frame
     * the card is laid out in: the activity's window bounds (the display in full screen, the task's in split screen).
     */
    private fun placeAnchorCard(w: android.view.Window) {
        val dp = resources.displayMetrics.density
        val screen = window.decorView
        val at = IntArray(2).also(screen::getLocationOnScreen)
        val frame = if (Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds else null
        val place = AnchorCardPlace.of(
            at[0], screen.width, at[1] + screen.height,
            frame?.left ?: 0, frame?.bottom ?: (at[1] + screen.height),
            (8 * dp).toInt(), (360 * dp).toInt(),
        )
        w.attributes = w.attributes.apply {
            width = place.width
            x = place.x
            y = place.bottom
        }
    }

    private fun closeAnchorCard() {
        window.decorView.removeOnLayoutChangeListener(anchorCardFollower)
        anchorCard?.takeIf { it.isShowing }?.dismiss()
        anchorCard = null
    }

    /**
     * Called on the engine thread when the skin's overlay changes; a redrawn
     * skin opens on it. An NDS
     * overlay is named "<orientation>@<layout>": DeSmuME is set to that
     * screen layout, which is kept for the orientation.
     */
    override fun onOverlayChanged(name: String): Unit = synchronized(ndsLayouts) {
        // The Controller button follows the menu key of the overlay shown (issue 1519), once this is done.
        if (wiiOffered) handler.post { refreshWiiButton() }
        // An overlay switch before GET_STATUS answered: the content is up all the same (off this thread, the engine's).
        if (firstOverlayMs == 0L) Thread { contentUp() }.start()
        val previous = overlay
        overlay = name
        val byApp = name == appSelected
        if (BuildConfig.DEBUG) Log.d(TAG, "overlay $previous -> $name${if (byApp) " (app)" else ""}")
        if (byApp) appSelected = null
        if (TABLETOP !in name) flatOverlay = name
        // The overlay shown is not the one the posture asks for: turned back upright while half open (auto-rotate
        // picked the flat overlay), or a switch that reached the engine after the posture changed again. The overlay
        // switched to sets the core; stepping this one to its saved layout would race the switch.
        if ((TABLETOP in name) != wantTabletop && switchPosture()) return
        // The gamepad layout's touch controls key (issue 865): kept, and not switched back below, with or without a pad.
        // The engine reports no overlay until the first switch: before it, the skin's first one is shown.
        if (!byApp && TouchControls.tapped(previous ?: skinOverlays.firstOrNull(), name, wantGamepad)) {
            wantGamepad = false
            manualGamepad = false
            keepTouchControls(true)
            runOnUiThread { showTouchControlsToast() }
        }
        // The same for the gamepad: connected or gone while the overlay was switching.
        val page = OverlayName.parse(name)
        if (page != null && page.gamepad != wantGamepad && switchGamepad()) return
        if (!ndsScreens) return
        // Back from tabletop to a package skin, whose overlays name no layout: the screens one over the other, no gap.
        val flatLayout = tabletopSkin?.flatLayout
        if (flatLayout != null && TABLETOP !in name && previous != null && TABLETOP in previous) {
            Thread {
                RaCommand.send("SET_CORE_OPTION desmume_screens_gap 0")
                RaCommand.send("SET_CORE_OPTION desmume_screens_layout $flatLayout")
            }.start()
            return
        }
        // The 3DS's plain tabletop page (issue 1391) is drawn for the screens one over the other: the core shows them so
        // while it is up, and the flat page it goes back to sets its own layout again.
        if (plainTabletop(name)) {
            Thread { layouts.stacked.commands.forEach(RaCommand::send) }.start()
            return
        }
        val orientation = page?.orientation ?: return
        val layout = layouts.find(orientation, page.layout) ?: return
        loadNdsLayouts()
        val sameOrientation = orientation == ndsOrientation
        if (!sameOrientation) ndsRestoring = ndsLayouts[orientation]
        ndsOrientation = orientation
        // Turning lands on the layout saved at launch: on to the one used last here, in the mode shown (stepping to
        // the next overlay would leave the mode when the skin opened on a page pulled ahead of its own).
        val restoring = ndsRestoring
        if (restoring != null && restoring != layout.id) {
            val target = page.copy(layout = restoring).toString()
            Thread { RaCommand.ask("OVERLAY_SELECT $target", 300) }.start()
            return
        }
        ndsRestoring = null
        // R3 pressed again before the engine showed the first switch: the newer one lands next.
        if (layouts.superseded(ndsAsked, orientation, layout.id)) return
        if (ndsAsked?.orientation == orientation) ndsAsked = null
        // The skin's screens key steps the overlay: name the layout it landed on, as R3 does.
        if (layouts.announce(sameOrientation, ndsLayouts[orientation], layout.id)) runOnUiThread { showLayoutToast(layout) }
        ndsLayouts[orientation] = layout.id
        publishNdsShown(orientation, layout.id)
        // One per half puts the fold in the gap between the screens; every other layout has none.
        val gap = tabletopSkin?.takeIf { layouts.tabletop }?.let { it.gaps[name] ?: 0 }
        Thread {
            layouts.save(filesDir, orientation, layout)
            gap?.let { RaCommand.send("SET_CORE_OPTION desmume_screens_gap $it") }
            layout.commands.forEach(RaCommand::send)
        }.start()
    }

    /**
     * A two-screen console on the core that switches its screens (the DS on DeSmuME, the 3DS on Azahar, issue 1391):
     * the skin and the pause sheet switch its screen layout. Null for every other game.
     */
    private val screenLayouts: ScreenLayouts? by lazy {
        ScreenLayouts.switched(Console.byId(intent.getStringExtra(GameExtras.CONSOLE)), intent.getStringExtra("LIBRETRO"))
    }

    /** Whether the game's screen layouts switch: [screenLayouts] is set. */
    private val ndsScreens: Boolean get() = screenLayouts != null

    /** The layouts in use: read only while [ndsScreens]. */
    private val layouts: ScreenLayouts get() = screenLayouts ?: NdsLayouts

    /**
     * Whether [name] is the tabletop overlay of a console with no tabletop layouts (the 3DS, issue 1391): one page,
     * the screens one over the other, which R3 and the pause sheet leave as it is.
     */
    private fun plainTabletop(name: String?): Boolean = name != null && TABLETOP in name && !layouts.tabletop

    private fun loadNdsLayouts() {
        if (ndsLayouts.isEmpty()) {
            layouts.load(filesDir).let { (p, l) -> ndsLayouts["portrait"] = p.id; ndsLayouts["landscape"] = l.id }
            if (layouts.tabletop) ndsLayouts[TABLETOP] = layouts.loadTabletop(filesDir).id
        }
    }

    /** The orientation whose NDS layouts apply now: the tabletop overlay's when it is shown, else the window's. */
    private fun shownNdsOrientation(): String = layouts.orientation(
        tabletopShown = overlay?.let(OverlayName::parse)?.tabletop == true,
        landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
    )

    /** The NDS screens in use for the orientation shown. */
    private fun currentNdsShown(): NdsShown = synchronized(ndsLayouts) {
        loadNdsLayouts()
        val orientation = shownNdsOrientation()
        NdsShown(orientation, (layouts.find(orientation, ndsLayouts[orientation]) ?: layouts.default(orientation)).id)
    }

    /**
     * From R3, in game or on the sheet: the orientation's next layout in the gamepad cycle (R3 is a gamepad's, so side
     * by side is in it in landscape). The skin's screens key steps its pages itself (onOverlayChanged follows).
     */
    private fun nextNdsLayout(): ScreenLayout = synchronized(ndsLayouts) {
        loadNdsLayouts()
        val orientation = shownNdsOrientation()
        applyNdsLayout(orientation, layouts.next(orientation, ndsLayouts[orientation], gamepad = true))
    }

    /**
     * Puts the orientation's screens on [layout]. An overlay that names its layout (the drawn skin, in whichever mode
     * it shows) switches with them, which sets the core; one that names none (a package skin's flat pages), or no
     * overlay answering, leaves the core to be set here.
     */
    private fun applyNdsLayout(orientation: String, layout: ScreenLayout): ScreenLayout = synchronized(ndsLayouts) {
        if (plainTabletop(overlay)) return layouts.stacked
        val shown = overlay?.let(OverlayName::parse)
        ndsLayouts[orientation] = layout.id
        publishNdsShown(orientation, layout.id)
        // Supersedes a switch still waiting for the engine, which would land on the old layout.
        ++postureSeq
        val name = shown?.takeIf { it.layout != null && it.orientation == orientation }?.copy(layout = layout.id)?.toString()
        val gap = if (orientation == TABLETOP && layouts.tabletop) tabletopSkin?.gaps?.get(name ?: "$TABLETOP@${layout.id}") ?: 0 else null
        // The overlay already shown (its own layout picked again) is selected without a word from the engine: no
        // switch is coming to wait for, and a stale wait would swallow the skin's next screens key.
        val asked = NdsShown(orientation, layout.id).takeIf { name != null && name != overlay }
        ndsAsked = asked
        ndsSwitches.execute {
            val reply = name?.let { RaCommand.ask("OVERLAY_SELECT $it", 300) }
            if (reply == null || "no overlay is loaded" in reply) {
                // No overlay switch is coming: nothing to wait for.
                synchronized(ndsLayouts) { if (ndsAsked == asked) ndsAsked = null }
                layouts.save(filesDir, orientation, layout)
                gap?.let { RaCommand.send("SET_CORE_OPTION desmume_screens_gap $it") }
                layout.commands.forEach(RaCommand::send)
            }
        }
        layout
    }

    /** Tells the pause sheet which layout is in use, from whichever thread changed it. */
    private fun publishNdsShown(orientation: String, layout: String) {
        val shown = NdsShown(orientation, layout)
        // At once on the main thread: R3 on the sheet names the layout right after setting it.
        if (Looper.myLooper() == Looper.getMainLooper()) ndsShown.value = shown else handler.post { ndsShown.value = shown }
    }

    /** Where the touch controls brought back over a gamepad are turned off again: the pause sheet. */
    private fun showTouchControlsToast() {
        if (isFinishing) return
        android.widget.Toast.makeText(this, R.string.game_toast_touch_controls, android.widget.Toast.LENGTH_LONG).show()
    }

    /** Names the layout just switched to, over the game: the sheet, when open, names it itself. */
    private fun showLayoutToast(layout: ScreenLayout) {
        if (sheetOpen || isFinishing) return
        layoutToast?.cancel()
        layoutToast = android.widget.Toast.makeText(this, getString(R.string.game_toast_screens_layout, getString(layout.label)), android.widget.Toast.LENGTH_SHORT)
            .also { it.show() }
    }

    /**
     * Called on the engine thread with R3 while the game plays (never while paused: the sheet gets it then). On the
     * NDS it steps the screen layout, in place of the core's own quick screen switch; both the press and the release
     * are taken, so the core never sees it. Anything else goes on to the core.
     */
    override fun onPadShortcut(keycode: Int, action: Int): Boolean {
        if (!PadShortcut.claims(keycode, ndsScreens)) return false
        if (r3.act(PadShortcut.Place.GAME, action)) runOnUiThread { showLayoutToast(nextNdsLayout()) }
        return true
    }

    /**
     * Called on the engine thread when RetroArch would open its menu. False lets it open its own: once, after the
     * sheet's "RetroArch menu" row.
     */
    override fun onExternalMenuRequested(): Boolean {
        if (retroArchMenu.consume()) return false
        runOnUiThread {
            // Unfocusable, the sheet never sees BACK: the engine does, and asks again.
            if (dialog?.isShowing == true) dialog?.dismiss() else showPauseSheet()
        }
        return true
    }

    /** Asked by the engine at start-up: closing the device saves the state. */
    override fun autoSaveOnPause(): Boolean = true

    /**
     * Called on the engine thread when the game is back after a pause that
     * saved it: the content is paused, so the sheet opens over it. Never a
     * toggle, unlike [onExternalMenuRequested]: a sheet left open stays open.
     */
    override fun onResumedIntoPause() {
        runOnUiThread {
            if (ReturnPause.shouldOpenSheet(dialog?.isShowing == true, isFinishing)) showPauseSheet()
        }
    }

    /**
     * Called on the engine thread with gamepad input while the content is
     * paused. The sheet's window cannot take focus (the engine must keep
     * it), so the sheet is driven from here.
     */
    override fun onExternalMenuInput(type: Int, keycode: Int, action: Int, x: Float, y: Float): Boolean {
        if (!sheetOpen) return false
        runOnUiThread { routeToSheet(type, keycode, action, x, y) }
        return true
    }

    private fun routeToSheet(type: Int, keycode: Int, action: Int, x: Float, y: Float) {
        val view = sheetView ?: return
        val d = dialog ?: return
        InputMode.gamepad = true
        if (type == INPUT_KEY) {
            when (keycode) {
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK ->
                    if (action == KeyEvent.ACTION_UP) d.onBackPressedDispatcher.onBackPressed()
                KeyEvent.KEYCODE_BUTTON_START -> if (action == KeyEvent.ACTION_UP) d.dismiss()
                KeyEvent.KEYCODE_BUTTON_THUMBR -> if (ndsScreens && r3.act(PadShortcut.Place.SHEET, action)) {
                    nextNdsLayout()
                    ndsCycles.intValue++
                }
                KeyEvent.KEYCODE_BUTTON_A -> view.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_DPAD_CENTER))
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER -> {
                    view.dispatchKeyEvent(KeyEvent(action, keycode))
                }
            }
            return
        }
        // Stick or hat: one step per push.
        val key = when {
            x < -0.5f -> KeyEvent.KEYCODE_DPAD_LEFT
            x > 0.5f -> KeyEvent.KEYCODE_DPAD_RIGHT
            y < -0.5f -> KeyEvent.KEYCODE_DPAD_UP
            y > 0.5f -> KeyEvent.KEYCODE_DPAD_DOWN
            else -> 0
        }
        if (key != 0 && key != stickKey) {
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
        stickKey = key
    }

    private fun flushPlaytime() {
        if (resumedAt == 0L) return
        val path = intent.getStringExtra(GameExtras.PLAYTIME) ?: return
        val delta = (System.currentTimeMillis() - resumedAt) / 1000
        resumedAt = 0L
        runCatching {
            val file = File(path)
            val total = (runCatching { file.readText().trim().toLong() }.getOrDefault(0L)) + delta
            file.parentFile?.mkdirs()
            file.writeText(total.toString())
        }
        if (!isFinishing) resumedAt = System.currentTimeMillis()
    }

    /**
     * The engine turns fast forward off on any toggle it gets while paused (runloop.c, "Don't allow fastmotion
     * while paused") and ignores slow motion then ("Don't allow slowmotion while paused"), so the sheet's choice is
     * sent only after the resume has taken: wait until the engine reports it is playing, then toggle whatever still
     * differs. Blocks: call from a background thread. Gives up, and leaves the choice to the next sheet, when that
     * sheet opens first.
     */
    private fun applySpeed(sheet: Int) {
        if (!awaitPlaying(attempts = 20) { sheetCount != sheet }) {
            // Never seen running: drop the choice, so the next sheet shows the engine's own state.
            if (sheetCount == sheet) speedWanted = null
            return
        }
        val wanted = speedWanted ?: return
        if (sheetCount != sheet) return
        wanted.commandsFrom(fastForwardOn, slowMotionOn).forEach { RaCommand.send(it) }
        speedWanted = null
    }

    /**
     * Polls until the engine reports it is playing: true once it does, false when [attempts] run out, [deadlineMs]
     * (if given) passes, or [cancelled] says the wait no longer matters. A status request with no reply takes its
     * own timeout on top of the 50 ms between attempts, so only the deadline bounds the wait in time.
     * Blocks: call from a background thread.
     */
    private fun awaitPlaying(attempts: Int, deadlineMs: Long? = null, cancelled: () -> Boolean): Boolean {
        val deadline = deadlineMs?.let { System.currentTimeMillis() + it }
        repeat(attempts) {
            if (cancelled()) return false
            if (RaCommand.isPlaying()) return true
            if (deadline != null && System.currentTimeMillis() >= deadline) return false
            Thread.sleep(50)
        }
        return false
    }

    /**
     * After the sheet's "RetroArch menu" row: once the sheet's resume has taken, let the next menu request through
     * and ask for one. Armed only while the game plays: the engine unpauses after RetroArch's menu closes only when
     * the content was not paused before the request. Blocks: call from a background thread.
     */
    private fun openRetroArchMenu(request: Int) {
        // Never seen running within 2 s, or a newer sheet took over: the game simply resumed.
        if (!awaitPlaying(attempts = 40, deadlineMs = 2000L) { false }) return
        if (!retroArchMenu.arm(request)) return
        RaCommand.send("MENU_TOGGLE")
        // The engine answers within a frame; a request it never got must not open RetroArch's menu later.
        Thread.sleep(1000)
        retroArchMenu.disarm(request)
    }

    /** The sheet's way to the console's skins; null when the launch named none to draw (never in practice). */
    private fun gameSkins(): GameSkins? {
        val console = Console.byId(intent.getStringExtra(GameExtras.CONSOLE)) ?: return null
        val base = intent.getStringExtra(GameExtras.SKINS_BASE)?.let(::File) ?: return null
        return GameSkins(console, SkinStore(base), skinVariantId, skinCustom, ::pickSkin, ::openSkinEditor)
    }

    /** Plays [custom], or the bundled [variant] when there is none: drawn at once, the choice saved for the library. */
    private fun pickSkin(variant: String, custom: String?) {
        skinVariantId.value = variant
        skinCustom.value = custom
        skinPicked = true
        skinStale = true
        scheduleSkinCheck()
        val dir = intent.getStringExtra(GameExtras.SKIN_PICKS)?.let(::File) ?: return
        val console = intent.getStringExtra(GameExtras.CONSOLE) ?: return
        // Off the main thread, and off the sheet: closing it right after the pick must not cancel the write.
        Thread({ SkinPicks.record(dir, console, variant.takeIf { custom == null }, custom) }, "skin-pick").start()
    }

    private fun openSkinEditor() {
        if (editingSkin) return
        editingSkin = true
        val edit = Intent(this, GameSkinActivity::class.java)
            .putExtra(GameExtras.CONSOLE, intent.getStringExtra(GameExtras.CONSOLE))
            .putExtra(GameExtras.SKINS_BASE, intent.getStringExtra(GameExtras.SKINS_BASE))
            .putExtra(GameExtras.SKIN_VARIANT, skinVariantId.value)
            .putExtra(GameExtras.SKIN_CUSTOM, skinCustom.value)
        startActivityForResult(edit, REQUEST_EDIT_SKIN)
    }

    /** Back from the editor: a skin saved is drawn over the paused game once the window has focus again. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EDIT_SKIN) return
        editingSkin = false
        if (resultCode != RESULT_OK) return
        data?.getStringExtra(GameExtras.SKIN_CUSTOM)?.let { pickSkin(skinVariantId.value, it) }
    }

    private fun showPauseSheet(openOnController: Boolean = false) {
        if (dialog?.isShowing == true || isFinishing) return
        // A "RetroArch menu" request still waiting for the game to play is overtaken by this sheet.
        retroArchMenu.cancel()
        val sheet = ++sheetCount
        // A choice from the previous sheet not sent yet is what the tile shows, and this sheet's dismissal sends it.
        val session = PauseSession.fromIntent(intent, sessionStart, speedWanted ?: Speed.of(fastForwardOn, slowMotionOn), mutedOn)
            .copy(netplay = netplay?.role)
        // The sheet follows the app's theme; it may have changed since this process started.
        ThemePref.load(this)
        ControllerLayoutPref.load(this)
        // The pads now: one connected or gone while nothing listened applies the automatic rule first.
        followGamepad()
        // Offered with or without a controller, lit while the on-screen controls show (issue 865).
        val touch = if (TouchControls.offered(skinOverlays)) TouchToggle(!synchronized(ndsLayouts) { wantGamepad }, ::setTouchControls) else null
        ButtonLabelsPref.load(this)
        // This process has no library screen to follow the pad in use: the pads connected now decide, read again on
        // every sheet so one plugged in (or swapped) since the last pause names the buttons. A debug override still wins.
        PadLabels.scan()
        Oe.syncSystem(this)
        if (ndsScreens) ndsShown.value = currentNdsShown()
        // The skin's box is a fraction of this window, which may start under a cutout: on screen, in pixels.
        val gameBottom = synchronized(ndsLayouts) { overlay ?: skinOverlays.firstOrNull() }?.let { skinBottoms[it] }?.let { fraction ->
            val origin = IntArray(2).also(window.decorView::getLocationOnScreen)
            origin[1] + fraction * window.decorView.height
        }
        val d = object : ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) InputMode.gamepad = false
                return super.dispatchTouchEvent(ev)
            }
        }
        // Built once per sheet, out of the composition: a recomposition must not lose a test in progress (issue 1531).
        // Restart now waits for a running test to put the game back, as closing the sheet does.
        val graphics = gameGraphics { graphicsState?.leave { quitFromSheet(d, relaunch = true) } }
        val view = ComposeView(d.context).apply {
            setContent {
                ProvideWindowLayout {
                    PauseSheet(
                        session = session,
                        gameBottom = gameBottom,
                        // With Find the best settings running, the game resumes once the test has put it back.
                        onResume = { graphics?.leave { d.dismiss() } ?: d.dismiss() },
                        onQuit = { quitFromSheet(d, relaunch = false) },
                        screens = if (ndsScreens) NdsScreens(
                            shown = ndsShown,
                            cycles = ndsCycles,
                            pick = { layout -> applyNdsLayout(ndsShown.value.orientation, layout) },
                            layouts = layouts,
                        ) else null,
                        skins = gameSkins(),
                        onSpeed = { speedWanted = it },
                        onMute = { mutedOn = it },
                        touchControls = touch,
                        wii = wiiControllers(),
                        graphics = graphics,
                        openOnController = openOnController,
                        onRetroArchMenu = {
                            // The dismissal resumes the game as Back to game does; the menu is asked for after.
                            d.dismiss()
                            val request = retroArchMenu.request()
                            Thread { openRetroArchMenu(request) }.start()
                        },
                    )
                }
            }
        }
        d.setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        d.setOnDismissListener {
            sheetOpen = false
            val pending = speedWanted != null
            refreshWiiButton()
            Thread {
                // A controller picked on the sheet is plugged in before the game goes on (issue 1519).
                applyWiiController()
                RaCommand.resume()
                if (pending) applySpeed(sheet)
            }.start()
        }
        d.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // Keep the engine's window focused: unfocused, it stops polling
            // the command interface the sheet talks through.
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        dialog = d
        sheetView = view
        d.show()
        // Compose's own view takes key events only while it holds view focus.
        view.post {
            (view.getChildAt(0) ?: view).apply { isFocusableInTouchMode = true; requestFocus() }
        }
        sheetOpen = true
    }

    /** The sheet's Wii controller (issue 1519): none out of a Wii game, or in a game together. */
    /**
     * Quits from the sheet: the auto state saved, playtime flushed. With [relaunch] (a graphics setting that applies
     * only at start, issue 1531), the library is asked to start the game again, resumed where it was.
     */
    private fun quitFromSheet(d: ComponentDialog, relaunch: Boolean) {
        sheetOpen = false
        flushPlaytime()
        d.setOnDismissListener(null)
        d.dismiss()
        // A quit the player asked for: the library has nothing to explain (issue 923).
        Thread {
            // The picks of a change that needs the restart are on disk before the quit ends the process.
            if (relaunch) graphicsState?.flush()
            if (relaunch) intent.getStringExtra(GameExtras.LAUNCH_DIR)?.let { dir ->
                runCatching { java.io.File(dir, com.openemux.mobile.data.GraphicsExtras.RELAUNCH).writeText("") }
            }
            // Player 1 or 2 leaving a game together: nothing for this library to explain.
            netplay?.leave()
            markSession(SessionMarks.QUIT)
            RaCommand.send("QUIT")
        }.start()
    }

    /** The Graphics page's state (issue 1531), kept across sheets; null when the game has no graphics settings. */
    private var graphicsState: GameGraphics? = null

    private fun gameGraphics(onRestart: () -> Unit): GameGraphics? {
        if (!intent.hasExtra(GameExtras.GRAPHICS)) return null
        val console = Console.byId(intent.getStringExtra(GameExtras.CONSOLE).orEmpty()) ?: return null
        val kept = graphicsState
        val g = GameGraphics(
            console, intent.getStringExtra(GameExtras.CORE_ID).orEmpty(), intent.getStringExtra(GameExtras.ROM_KEY).orEmpty(),
            kept?.own ?: com.openemux.mobile.data.GraphicsExtras.decode(intent.getStringExtra(GameExtras.GRAPHICS)),
            kept?.consoleValues ?: com.openemux.mobile.data.GraphicsExtras.decode(intent.getStringExtra(GameExtras.GRAPHICS_CONSOLE)),
            intent.getStringExtra(GameExtras.GRAPHICS_PICKS)?.let { java.io.File(it) },
            achievements = intent.getBooleanExtra(GameExtras.ACHIEVEMENTS, false),
            hardcore = intent.getBooleanExtra(GameExtras.HARDCORE, false),
            resumable = intent.getBooleanExtra(GameExtras.RESUMABLE, false),
            screenHeight = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels),
            onRestart = onRestart,
        )
        graphicsState = g
        return g
    }

    private fun wiiControllers(): WiiControllers? =
        if (!wiiOffered || netplay != null) null
        else WiiControllers(wiiChoice, intent.getStringExtra(GameExtras.WII_GAME_ID), WiiGames.current, ::pickWiiController)

    /** Keeps [choice] for the game, applied (and saved for the library) when the sheet closes. */
    private fun pickWiiController(choice: String) {
        wiiChoice.value = choice
    }

    /**
     * Player 1's D-pad turned for the device the game plays now (WiiController.dpadTurn, issue 1519): a remote held the
     * other way from the game's reads every direction a quarter off. Through the engine's remap, so the touch controls
     * and a gamepad both. Any thread but the main one; one at a time, and the device read under the lock, so the start's
     * turn and a switch's never land in the wrong order (the last one sent is always the device played). At the start
     * ([always] false) only when there is something to turn.
     */
    private fun turnWiiDpad(always: Boolean = true) = synchronized(wiiDpadLock) {
        val device = wiiDevicePlayed ?: return@synchronized
        val gameId = intent.getStringExtra(GameExtras.WII_GAME_ID)
        if (!always && WiiController.dpadTurn(device, gameId) == 0) return@synchronized
        val command = WiiController.dpadTurnCommand(device, gameId)
        val reply = runCatching { RaCommand.ask(command, 2000) }.getOrNull()?.trim()
        if (reply != command) Log.w(TAG, "Wii D-pad not turned ($command): $reply") else Log.i(TAG, "Wii D-pad: $command")
    }

    private val wiiDpadLock = Any()

    /** Saves [choice] as the game's own, for the library: only once the engine plays it. */
    private fun recordWiiController(choice: String) {
        val dir = intent.getStringExtra(GameExtras.WII_PICKS)?.let(::File) ?: return
        val rom = intent.getStringExtra(GameExtras.ROM_KEY)?.takeIf { it.isNotEmpty() } ?: return
        WiiControllerPicks.record(dir, rom, choice)
    }

    /**
     * On the sheet's thread, before the game resumes: the device the choice plays with, plugged into player 1's port
     * (SET_PORT_DEVICE, the core switching it live), the pointer moved to suit it, and the skin redrawn for it. A device
     * the engine refuses leaves everything as it was.
     */
    private fun applyWiiController() {
        if (!wiiOffered) return
        val choice = wiiChoice.value
        if (choice == wiiChoiceSaved) return
        val device = WiiController.device(choice, intent.getStringExtra(GameExtras.WII_GAME_ID))
        if (device != wiiDevicePlayed) {
            val reply = runCatching { RaCommand.ask("SET_PORT_DEVICE 1 $device", 2000) }.getOrNull()?.trim()
            // Only the exact echo is a yes: a refusal reads "SET_PORT_DEVICE ERROR ...". The choice goes back with it.
            if (reply != "SET_PORT_DEVICE 1 $device") {
                Log.w(TAG, "Wii controller $device not plugged in: $reply")
                runOnUiThread { wiiChoice.value = wiiChoiceSaved }
                return
            }
            Log.i(TAG, "Wii controller: $wiiDevicePlayed -> $device")
            wiiDevicePlayed = device
            turnWiiDpad()
            val gamepad = synchronized(ndsLayouts) { wantGamepad }
            RaCommand.send("SET_CORE_OPTION dolphin_ir_mode ${ConsoleOptions.pointerMode(gamepad, device)}")
            skinCore = WiiController.skinCore(WiiController.CORE, device)
            runOnUiThread {
                skinStale = true
                scheduleSkinCheck()
            }
        }
        // Played now (or the same device under another name, Automatic picking it): the game's own from now on.
        wiiChoiceSaved = choice
        recordWiiController(choice)
    }

    /**
     * The Controller button over a Wii game (issue 1519), under the skin's menu key, while the on-screen controls show;
     * gone with a gamepad (the pause sheet's Controller tile is there) and in a game together. Named once ever.
     */
    private fun refreshWiiButton() {
        if (!wiiOffered || netplay != null || isFinishing || isDestroyed) return
        val screen = window.decorView
        val shown = synchronized(ndsLayouts) { if (wantGamepad) null else overlay ?: skinOverlays.firstOrNull() ?: "" }
        if (shown == null || screen.windowToken == null || screen.width == 0 || !contentUpOnce.get()) {
            wiiButton?.takeIf { it.isShowing }?.dismiss()
            wiiButton = null
            return
        }
        if (sheetOpen && wiiButton == null) return
        val dp = resources.displayMetrics.density
        val cfg = skinCfg.orEmpty()
        val name = shown.ifEmpty { null }
        // The skin drew the key on this overlay: a page of the package's own (not a tabletop or gamepad page after it).
        val drawn = name != null && name in wiiKeyDrawn
        val place = WiiControllerKey.place(
            WiiControllerKey.menuKey(cfg, name), WiiControllerKey.otherKeys(cfg, name), WiiControllerKey.picture(cfg, name),
            screen.width, screen.height, (WII_BUTTON_DP * dp).toInt(), (8 * dp).toInt(), drawn,
        )
        wiiButtonKey.value = place.key
        wiiButtonOverDrawn.value = drawn && place.under
        val at = IntArray(2).also(screen::getLocationOnScreen)
        val d = wiiButton ?: wiiButtonDialog().also { wiiButton = it }
        d.window?.let { w ->
            w.attributes = w.attributes.apply {
                width = place.hit.width
                height = place.hit.height
                x = at[0] + place.hit.left
                y = at[1] + place.hit.top
            }
        }
        if (!d.isShowing) {
            d.show()
            maybeShowWiiHint()
        }
    }

    private fun wiiButtonDialog(): ComponentDialog {
        val d = ComponentDialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        d.setContentView(ComposeView(d.context).apply {
            setContent {
                WiiControllerButton(drawn = wiiButtonOverDrawn.value, key = wiiButtonKey.value) {
                    if (!sheetOpen) showPauseSheet(openOnController = true)
                }
            }
        })
        d.setCancelable(false)
        d.window?.let { w ->
            // Only the button takes touches: around it, the pad and the strip stay the game's.
            w.attributes = overGameParams(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL).apply { title = "OpenEmux Wii controller" }
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            if (Build.VERSION.SDK_INT >= 30) {
                w.setDecorFitsSystemWindows(false)
                w.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        return d
    }

    /** The first time the button shows, ever: what it is for. */
    private fun maybeShowWiiHint() {
        val prefs = getSharedPreferences(HINTS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(WII_HINT_SHOWN, false)) return
        prefs.edit().putBoolean(WII_HINT_SHOWN, true).apply()
        val text = getString(R.string.wii_controller_hint_title) + ". " + getString(R.string.wii_controller_hint)
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show()
    }

    private companion object {
        /** The Controller button's size on a skin with no menu key, a touch target's. */
        const val WII_BUTTON_DP = 44
        const val WII_HINT_SHOWN = "wii_controller_hint"
        /** The pause hint waits for the game to be on screen (issue 924). */
        private const val PAUSE_HINT_DELAY_MS = 2500L
        private const val HINTS_PREFS = "game_hints"
        private const val PAUSE_HINT_SHOWN = "pause_combo_hint"
        /** AINPUT_EVENT_TYPE_KEY, as the engine passes it. */
        const val INPUT_KEY = 1
        const val SKIN_DEBOUNCE_MS = 300L
        /** Between two looks at the engine while the content comes up (issue 917): a loaded slot lands within it. */
        const val ENGINE_POLL_MS = 50L
        /** The splash never outlives this, even if the engine never answers. */
        const val SPLASH_MAX_MS = 30_000L
        /** How long the content is waited for (a PSP or GameCube core takes seconds; a refused game exits sooner). */
        const val CONTENT_UP_MAX_MS = 60_000L
        /** The game window's black (Theme.OpenEmux.Game) and the text over it. */
        const val SPLASH_BG = 0xFF0B0B0E.toInt()
        const val SPLASH_TEXT = 0xFFA3A3B2.toInt()
        const val REQUEST_EDIT_SKIN = 8270
        const val TAG = "OpenEmuxGame"
        const val SKIN_TAG = "OpenEmuxSkin"
        const val DEBUG_GAMEPAD = "com.openemux.mobile.DEBUG_GAMEPAD"
    }
}
