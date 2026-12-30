package com.openemux.mobile.launch

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import android.view.WindowManager
import androidx.core.content.res.ResourcesCompat
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.openemux.mobile.data.AchievementsStore
import com.openemux.mobile.data.BiosDef
import com.openemux.mobile.data.Cheats
import com.openemux.mobile.data.GraphicsExtras
import com.openemux.mobile.data.GraphicsSettings
import com.openemux.mobile.data.RetroArchUserLayer
import com.openemux.mobile.data.UserLayer
import com.openemux.mobile.data.UserLayerLaunch
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.ConsoleOptions
import com.openemux.mobile.data.WiiController
import com.openemux.mobile.data.WiiGames
import com.openemux.mobile.data.Covers
import com.openemux.mobile.data.Labels
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.ScreenLayouts
import com.openemux.mobile.data.PatchLaunch
import com.openemux.mobile.data.PointSandbox
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SaveCopyReason
import com.openemux.mobile.data.SaveHistory
import com.openemux.mobile.data.CardSession
import com.openemux.mobile.data.Dreamcast
import com.openemux.mobile.data.VmuCards
import com.openemux.mobile.data.SaveSlots
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.SkinStore
import com.openemux.mobile.data.SkinVariant
import com.openemux.mobile.data.StartingPoint
import com.openemux.mobile.data.batterySaves
import com.openemux.mobile.data.configKeys
import com.openemux.mobile.data.isPatch
import com.openemux.mobile.data.needsFullPath
import com.openemux.mobile.data.patchLaunch
import com.openemux.mobile.data.patchedContent
import com.openemux.mobile.game.GameActivity
import com.openemux.mobile.game.GameExtras
import com.openemux.mobile.game.Gamepads
import com.openemux.mobile.game.TouchControls
import com.openemux.mobile.game.TouchControlsStore
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.Netplay
import com.openemux.mobile.netplay.NetplayConfig
import com.openemux.mobile.netplay.NetplayEnd
import com.openemux.mobile.netplay.NetplayLaunch
import com.openemux.mobile.netplay.NetplayRole
import com.openemux.mobile.netplay.NetplaySkin
import com.openemux.mobile.netplay.Offer
import com.openemux.mobile.netplay.RomHashes
import com.openemux.mobile.share.CoreIdentities
import com.openemux.mobile.share.DeviceInfo
import com.openemux.mobile.share.HashCache
import com.openemux.mobile.ui.AppWindow
import com.openemux.mobile.ui.ControllerLayoutPref
import com.openemux.mobile.ui.Fold
import com.openemux.mobile.ui.PauseComboPref
import com.openemux.mobile.ui.gamepadSkin
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** Composes the cartridge art the way the desktop does: label under the frame. */
object CartArt {
    private const val CUSTOM_FRAMES_KEPT = 12
    /** The frame drawable per console and colour, looked up by name once (issue 918): a tile never asks the resources again. */
    private val frames = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun frameRes(context: Context, console: Console, color: String): Int {
        val name = console.frame?.name ?: return 0
        return frames.getOrPut("$name/$color") {
            val res = context.resources
            if (color != "default") {
                val id = res.getIdentifier("${name}_$color", "drawable", context.packageName)
                if (id != 0) return@getOrPut id
            }
            res.getIdentifier(name, "drawable", context.packageName)
        }
    }

    /** Free-colour shells made so far (issue 1146): a few, as a library shows the same colours over and over. */
    private val customFrames = android.util.LruCache<String, Bitmap>(CUSTOM_FRAMES_KEPT)

    /**
     * The console's shell in the free colour [hex], mixed from its black and white shells (the desktop's mix_shell);
     * null for a named colour, or a console without both shells. Off the main thread: it reads two images.
     */
    fun customFrame(context: Context, console: Console, hex: String): Bitmap? {
        val name = console.frame?.name ?: return null
        if (!com.openemux.mobile.data.CartColors.isCustom(hex)) return null
        val key = "$name/$hex"
        customFrames.get(key)?.let { return it }
        val plain = frameRes(context, console, "default")
        val blackRes = frameRes(context, console, "black")
        val whiteRes = frameRes(context, console, "white")
        if (plain == 0 || blackRes == plain || whiteRes == plain) return null
        val dark = (ResourcesCompat.getDrawable(context.resources, blackRes, null) as? BitmapDrawable)?.bitmap ?: return null
        val light = (ResourcesCompat.getDrawable(context.resources, whiteRes, null) as? BitmapDrawable)?.bitmap ?: return null
        if (dark.width != light.width || dark.height != light.height) return null
        val w = dark.width
        val h = dark.height
        val a = IntArray(w * h).also { dark.getPixels(it, 0, w, 0, 0, w, h) }
        val b = IntArray(w * h).also { light.getPixels(it, 0, w, 0, 0, w, h) }
        val k = com.openemux.mobile.data.CartColors.mixFactors(hex)
        for (i in a.indices) a[i] = com.openemux.mobile.data.CartColors.mix(a[i], b[i], k)
        val out = Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
        customFrames.put(key, out)
        return out
    }

    /** The shell to draw for [colorId]: a free colour's mix, else the named shell (the default one when unknown). */
    fun frameBitmap(context: Context, console: Console, colorId: String): Bitmap =
        customFrame(context, console, colorId)
            ?: (ResourcesCompat.getDrawable(context.resources, frameRes(context, console, colorId), null) as BitmapDrawable).bitmap

    fun loadLabel(file: File?): Bitmap? = file?.let { BitmapFactory.decodeFile(it.path) }

    /** A box-shaped card with the title, for a console with no frame and no box art. */
    fun titleCard(context: Context, title: String): Bitmap {
        val out = Bitmap.createBitmap(360, 500, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 36, 44) }
        c.drawRoundRect(RectF(0f, 0f, 360f, 500f), 24f, 24f, p)
        p.color = Color.rgb(163, 163, 178)
        p.typeface = ResourcesCompat.getFont(context, R.font.grotesk_bold) ?: Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        p.textSize = 34f
        c.drawText(title.take(22), 180f, 250f, p)
        return out
    }

    fun compose(context: Context, console: Console, colorId: String, label: Bitmap?, title: String): Bitmap {
        val frame = frameBitmap(context, console, colorId)
        val out = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val l = console.frame!!.label
        val dst = RectF(l.left * frame.width, l.top * frame.height, (l.left + l.width) * frame.width, (l.top + l.height) * frame.height)
        if (label != null) {
            // Crop-to-fill, centred, like the desktop compositor.
            val target = dst.width() / dst.height()
            val srcW: Int
            val srcH: Int
            if (label.width.toFloat() / label.height > target) {
                srcH = label.height; srcW = (label.height * target).toInt()
            } else {
                srcW = label.width; srcH = (label.width / target).toInt()
            }
            val sx = (label.width - srcW) / 2
            val sy = (label.height - srcH) / 2
            c.drawBitmap(label, Rect(sx, sy, sx + srcW, sy + srcH), dst, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(222, 219, 212) }
            c.drawRect(dst, p)
            p.color = Color.rgb(40, 40, 46)
            p.typeface = ResourcesCompat.getFont(context, R.font.grotesk_bold) ?: Typeface.DEFAULT_BOLD
            p.textAlign = Paint.Align.CENTER
            p.textSize = dst.height() * 0.16f
            val words = title.split(" ")
            val lines = mutableListOf<String>()
            var line = ""
            for (w in words) {
                val next = if (line.isEmpty()) w else "$line $w"
                if (p.measureText(next) > dst.width() * 0.86f && line.isNotEmpty()) { lines += line; line = w } else line = next
            }
            if (line.isNotEmpty()) lines += line
            val shown = lines.take(3)
            val lh = p.textSize * 1.15f
            var y = dst.centerY() - lh * (shown.size - 1) / 2f - (p.ascent() + p.descent()) / 2f
            for (s in shown) { c.drawText(s, dst.centerX(), y, p); y += lh }
        }
        c.drawBitmap(frame, 0f, 0f, null)
        return out
    }
}

class GameLauncher(
    private val context: Context,
    private val library: Library,
    private val covers: Covers,
    private val labels: Labels,
    private val achievements: AchievementsStore,
    private val setup: Setup,
) {
    private val paths = library.paths
    /** The skins and the cartridge pictures drawn for launches before, so a launch like one before draws nothing (issue 917). */
    private val skinCache = SkinCache(File(paths.launch, "skins"))
    private val cartCache = CartCache(File(paths.launch, "carts"))

    private val _stage = MutableStateFlow<LaunchStage?>(null)
    /** What the launch under way is doing, for the overlay (issue 923); null between launches. */
    val stage: StateFlow<LaunchStage?> = _stage.asStateFlow()

    /** A session under way: the game it plays, and what its Dreamcast card store saw before it (issue 1260). */
    private class Session(val rom: Rom, val cards: CardSession?)

    @Volatile private var session: Session? = null

    /** The game being played, from its launch until the library is back from it: a receive leaves its saves alone. */
    val playing: Rom? get() = session?.rom

    /** The session is over: the card store's note of it, which [VmuCards.settle] reads. */
    @Synchronized
    fun endSession(): CardSession? = session?.cards.also { session = null }

    /** The first required BIOS [console] lacks, if any: asked before a launch (issue 923). Reads the disk. */
    fun missingBios(console: Console): BiosDef? = missingBios(console, paths.system)

    /**
     * How the session launched at [startedAt] ended, with the tail of the engine's log, or null when nothing needs
     * saying (issue 923): the markers the game activity leaves next to its config say whether the engine ever drew
     * and whether the player quit through the sheet, and the log what FinalBurn Neo said of the set (issue 1372).
     * Reads the disk.
     */
    fun sessionOutcome(startedAt: Long): SessionEnd? {
        val dir = File(paths.launch, "current")
        val log = File(dir, SessionMarks.LOG)
        return sessionEnd(
            started = File(dir, SessionMarks.STARTED).exists(), quit = File(dir, SessionMarks.QUIT).exists(),
            elapsedMs = System.currentTimeMillis() - startedAt, arcade = readArcadeSetProblem(log),
        ) {
            // The engine's file, else what it said to logcat (the app may read its own lines).
            logTail(log).ifBlank { logcatTail() }
        }
    }

    /** How the game together launched last ended, as its game screen marked it (issue 1076); null: no word needed. */
    fun netplayEnd(): EndReason? = NetplayEnd.read(File(paths.launch, "current"))

    /** Keeps what the player changed in RetroArch's menu in the session that just ended (issue 1567); safe to repeat. */
    fun captureUserLayer(): Boolean = library.userLayer.capture(File(paths.launch, "current"))

    /**
     * What a host offers the joiner (issue 1285): the game by its file, the core by its file and its .info. Read before
     * the game starts by a host over the internet (issue 1278), whose check runs in the app; throws when the file cannot
     * be read. Hashes the file the first time: call off the main thread.
     */
    fun offerFor(rom: Rom, core: CoreDef = library.effectiveCore(rom)): Offer {
        val identity = CoreIdentities(paths).identityOf(core)
        return Offer(
            rom.title, rom.console.id, RomHashes(HashCache.of(paths)).sha256(rom.file) ?: throw java.io.IOException("${rom.file.name} could not be read"),
            rom.file.length(), core.fileName, identity.corename, identity.version, NetplayConfig.nickname(DeviceInfo.read(context).name),
        )
    }

    private fun logcatTail(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-t", "400", "RetroArch:*", "OpenEmuxGame:*", "*:S").redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readLines().takeLast(40).joinToString("\n").also { p.waitFor() }
    }.getOrDefault("")

    /**
     * Shaders and the engine's own fonts and icons (issue 1107), copied out of the APK once per install; cores and
     * core info come from the setup.
     */
    private fun prepareEngine() {
        val stamp = File(paths.internal, "engine.stamp")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (stamp.exists() && stamp.readText() == version) return
        val list = { asset: String -> context.assets.list(asset).orEmpty().toList() }
        val open = { asset: String -> context.assets.open(asset) }
        EngineAssets.copyTree("shaders", paths.shaders, list, open)
        EngineAssets.install(paths.engineAssets, list, open, ::openFont)
        stamp.writeText(version)
    }

    /**
     * One of the app's fonts as bytes. A res/font file is stored as is, so openRawResource reads it, but lint only
     * expects raw ids there.
     */
    @SuppressLint("ResourceType")
    private fun openFont(face: EngineAssets.Face): InputStream =
        context.resources.openRawResource(if (face == EngineAssets.Face.BOLD) R.font.inter_bold else R.font.inter_regular)

    /** What the cartridge picture is composed from: a change in any of it is a new picture. */
    private fun cartKey(rom: Rom): String {
        val label = labels.found.value[rom.key]
        val art = if (!rom.console.usesLabels) "cover=${covers.urlFor(rom)}" else "label=${label?.path}:${label?.length()}:${label?.lastModified()}"
        return "rom=${rom.key}\ntitle=${rom.title}\ncolor=${library.effectiveColor(rom)}\n$art\napp=$appVersion"
    }

    /** The install time of this build: the bundled skins, the frames and the renderers change with it. */
    private val appVersion: Long by lazy { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }

    /**
     * Everything the skin drawing reads, one line each: the same text means the same skin (SkinCache). The player's
     * skin goes in with its files' sizes and times, the NDS layouts with the saved file, the app with its install time.
     */
    internal fun skinKey(
        console: Console, size: SkinSize, density: Float, hardcore: Boolean, coreId: String, first: String?, fold: Fold?,
        gamepad: Boolean, variant: SkinVariant, custom: String?,
    ): SkinCache.Key = SkinCache.Key(
        listOf(
            "console=${console.id}", "size=$size", "density=$density", "hardcore=$hardcore", "core=$coreId", "first=$first",
            "fold=$fold", "gamepad=$gamepad", "variant=${variant.id}",
            "custom=$custom:${SkinCache.signature(custom?.let { SkinStore(paths.base).file(console, it) })}",
            "nds=${ScreenLayouts.of(console)?.savedText(context.filesDir).orEmpty()}",
            "app=$appVersion",
        ).joinToString("\n"),
    )

    /**
     * A composed cartridge picture. [lasting] is false when it stands in for box art that is online and did not load
     * (no network, the source down): the next launch tries again rather than finding this one kept under the same key.
     */
    class CartPicture(val bitmap: Bitmap, val lasting: Boolean)

    suspend fun cartBitmap(rom: Rom): CartPicture {
        val frame = rom.console.frame
        if (frame == null || frame.cover) {
            val url = covers.urlFor(rom)
            val request = ImageRequest.Builder(context).data(url).allowHardware(false).build()
            val box = ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            val lasting = box != null || !isOnline(url)
            // No cartridge art for this console: the box art stands in, as on the desktop.
            if (frame == null) return CartPicture(box ?: withContext(Dispatchers.Default) { CartArt.titleCard(context, rom.title) }, lasting)
            // A game case (issue 1414): the box art behind its sleeve.
            return CartPicture(
                withContext(Dispatchers.Default) { CartArt.compose(context, rom.console, library.effectiveColor(rom), box, rom.title) },
                lasting,
            )
        }
        return withContext(Dispatchers.Default) {
            val label = CartArt.loadLabel(labels.found.value[rom.key])
            CartPicture(CartArt.compose(context, rom.console, library.effectiveColor(rom), label, rom.title), lasting = true)
        }
    }

    /** Starts the game from [from], in the library's own task, so it opens inside the app. */
    /**
     * Starts [rom]: resumed from its auto state when [resume], a numbered state [slot] loaded; with [netplay], to play
     * together (issue 1076): fresh, with no state, cheats or achievements, and the session's private settings. With
     * [point] (issue 1261), from that starting point in a sandbox that keeps the game's own saves as they are; with
     * [softcore], hardcore off for this launch only.
     */
    suspend fun launch(
        from: Activity, rom: Rom, resume: Boolean, slot: Int? = null, netplay: NetplayLaunch? = null,
        point: StartingPoint? = null, softcore: Boolean = false,
    ) {
        _stage.value = LaunchStage.Controls
        try {
            if (netplay == null) launchStaged(from, rom, resume, slot, null, point, softcore) else launchStaged(from, rom, false, null, netplay)
        } finally {
            _stage.value = null
        }
    }

    /**
     * How [rom] launches with [core] (issue 1175): plain, or a patch played on its base ROM; [PatchLaunch.MissingBase]
     * and [PatchLaunch.Unplayable] stop the launch, and the library says why. Reads files: off the main thread.
     */
    fun patchPlan(rom: Rom, core: CoreDef = library.effectiveCore(rom)): PatchLaunch {
        if (!rom.isPatch) return PatchLaunch.Unpatched
        val info = runCatching { File(paths.info, "${core.id}_libretro.info").readText() }.getOrDefault("")
        return patchLaunch(rom, library.patchBase(rom), needsFullPath(info))
    }

    /**
     * Whether the game that just quit asked to be started again, resumed where it was (issue 1531: a graphics setting
     * that applies only at start); taken once.
     */
    fun takeRelaunch(): Boolean = runCatching { File(File(paths.launch, "current"), GraphicsExtras.RELAUNCH).delete() }.getOrDefault(false)

    /** Where the last starting point played (issue 1261); the next launch wipes it. */
    private val pointSandbox get() = PointSandbox(File(File(paths.launch, "current"), "point"))

    /** Whether the starting point that just played saved in game: progress the sandbox kept and nobody will see. */
    fun pointProgressDiscarded(): Boolean = runCatching { pointSandbox.changed() }.getOrDefault(false)

    private suspend fun launchStaged(
        from: Activity, rom: Rom, resume: Boolean, slot: Int?, netplay: NetplayLaunch?,
        point: StartingPoint? = null, softcore: Boolean = false,
    ) {
        val started = SystemClock.uptimeMillis()
        // Player 2 plays with the host's core, the one the pre-flight check found the same here.
        val core = (netplay as? NetplayLaunch.Join)?.core ?: library.effectiveCore(rom)
        // The console's core comes down the first time one of its games is launched (issue 922), cancellable like the rest.
        if (!setup.coreInstalled(core)) {
            _stage.value = LaunchStage.Download(core.name, 0, 0)
            setup.ensureCore(core) { bytes, total -> _stage.value = LaunchStage.Download(core.name, bytes, total) }
            _stage.value = LaunchStage.Controls
        }
        // The picture kept from a launch of this game before, else composed and kept now.
        val cartKey = cartKey(rom)
        var cartKept = cartCache.lookup(cartKey)
        val cart = if (cartKept == null) {
            Trace.beginSection("OpenEmux cart")
            try { cartBitmap(rom) } finally { Trace.endSection() }
        } else null
        val cheevos = achievements.state.value
        // Hardcore refuses loading a state: start fresh rather than have the engine refuse it.
        // Never in a game together, which turns RetroAchievements off (NetplayConfig).
        val hardcore = cheevos.hardcoreActive && netplay == null && !softcore
        // The skin of a game together leaves the speed keys out, as hardcore's does: netplay cannot keep them in step.
        val skinHardcore = hardcore || netplay != null
        // The fold as the library's window saw it last: the skin draws the tabletop shape for it. Read, never waited
        // for (issue 917); a fold the window reports later redraws the skin in game.
        val fold = AppWindow.fold
        // What the Dreamcast card store saw before the launch (issue 1260): undone when the launch never starts.
        var cards: CardSession? = null
        // A session nothing ended (the library never saw the game come back) is settled before this one starts.
        endSession()?.let { stale -> withContext(Dispatchers.IO) { VmuCards(paths).settle(stale) } }
        try {
        val intent = withContext(Dispatchers.IO) {
            prepareEngine()
            // What a session the library never saw end changed in RetroArch's menu (issue 1567), before it is wiped.
            runCatching { library.userLayer.capture(File(paths.launch, "current")) }
            val dir = File(paths.launch, "current").apply { deleteRecursively(); mkdirs() }

            val writeCart = { f: File -> f.outputStream().use { cart!!.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; Unit }
            val cartFile = cartKept ?: if (cart!!.lasting) cartCache.keep(cartKey, writeCart) else File(dir, "cart.png").also(writeCart)

            // The largest window: right full screen; the game redraws it for split screen or free form.
            val metrics = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).maximumWindowMetrics
            val size = SkinSize.of(metrics)
            // A skin picked in game since the library last resumed is this console's now.
            runCatching { library.absorbSkinPicks() }
            // So is anchor mode turned on or off in game.
            runCatching { library.absorbAnchorPicks() }
            val anchor = library.anchor(rom.console)
            val skinVariant = library.skinVariant(rom.console)
            val customSkin = library.customSkin(rom.console)
            val density = context.resources.displayMetrics.density
            // The skin is drawn upright: the fold goes with it.
            val upright = SkinGeometry.portraitFold(fold, metrics.bounds.width(), metrics.bounds.height())
            val landscape = context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            // A gamepad opens the gamepad layout, unless the player brought the touch controls back for it (issue 865)
            // or the interface mode is Touch screen (issue 873); with none, the console's pick of it (issue 865).
            val pads = Gamepads.pads(Gamepads.devices())
            val gamepad = gamepadSkin(
                ControllerLayoutPref.read(context), pads.isNotEmpty(),
                TouchControlsStore.of(context.filesDir).forced(TouchControls.keys(pads)),
                rom.console.id in TouchControlsStore.consoles(context.filesDir),
            )
            // A package skin opens on its page for the orientation the game starts in (the NDS's saved layout there).
            val first = "landscape".takeIf { landscape }
            // The Wii Remote the game is played with (issue 1511): the Automatic controller reads the disc's game id, and
            // the skin's buttons press what their labels say on that remote.
            // A controller picked in game is the game's own from then on (issue 1519); Automatic reads the app's table.
            val options = library.consoleSettings(rom.console).options
            val wiiGameId = if (rom.console == Console.WII) wiiGameId(rom) else null
            val wiiChoice = if (rom.console == Console.WII) {
                WiiGames.load(context.assets)
                library.absorbWiiControllerPicks()
                library.wiiController(rom)
            } else null
            val skinCore = ConsoleOptions.wiiDevice(rom.console, core.id, options, wiiGameId, wiiChoice)
                ?.let { WiiController.skinCore(core.id, it) } ?: core.id
            if (wiiGameId != null || skinCore != core.id) Log.i(TAG, "launch: Wii game $wiiGameId on $skinCore (its own choice: $wiiChoice)")
            val key = skinKey(rom.console, size, density, skinHardcore, skinCore, first, upright, gamepad, skinVariant, customSkin)
            val kept = skinCache.lookup(key) { orientation, id -> ScreenLayouts.of(rom.console)?.find(orientation, id) }
            val drawn = kept ?: skinCache.render(key) { outDir ->
                Trace.beginSection("OpenEmux skin")
                try {
                    GameSkin.render(
                        context, paths.base, rom.console, size, outDir, density, skinHardcore, skinCore,
                        first = first, fold = upright, gamepad = gamepad, variant = skinVariant, custom = customSkin,
                    )
                } finally {
                    Trace.endSection()
                }
            }
            Log.i(TAG, "launch: skin ${if (kept != null) "kept" else "drawn"}, cartridge ${if (cartKept != null) "kept" else "composed"}, ${SystemClock.uptimeMillis() - started} ms so far")
            // Player 2's strip has no Load (issue 1076): a copy of the kept skin, the kept one left as it is.
            val skin = if (netplay?.role == NetplayRole.CLIENT) {
                NetplaySkin.copyWithoutLoad(drawn.file.parentFile!!, File(dir, "skin-netplay"), drawn.file)
            } else drawn.file
            val ndsLayouts = drawn.ndsLayouts

            // A shader picked in game since the library last resumed is this ROM's now.
            library.absorbShaderPicks()
            // So are graphics settings changed in game (issue 1531).
            runCatching { library.absorbGraphicsPicks() }
            // A game together plays the cores' defaults on both phones: a widescreen patch on one side only would desync.
            val graphics = if (netplay == null) library.graphicsValues(rom, core.id) else emptyMap()
            val shader = library.effectiveShader(rom)
            shader.preset?.let { preset ->
                File(dir, "global.glslp").writeText("#reference \"${File(paths.shaders, preset).absolutePath}\"\n")
            }

            // An imported GameCube IPL, put where Dolphin looks for it and booted through (issue 1174). Not in a game
            // together: the two phones would boot differently.
            val gcIpl = if (rom.console == Console.GC && core.id == GcIpl.CORE && netplay == null) {
                GcIpl.launchOptions(paths.system, log = { Log.i(TAG, "launch: $it") })
            } else ""
            val fixedOptions = "mgba_skip_bios = \"ON\"\n" +
                "mgba_use_bios = \"ON\"\n" +
                // The skins draw the 6-button pad; Genesis Plus GX gets it from its port device (buildConfig).
                "picodrive_input1 = \"6 button pad\"\n" +
                // The skin opens on the saved layout of the orientation the game starts in (the engine turns to the
                // landscape page at once), so the first frame is drawn right; the activity follows the overlay from there.
                (ndsLayouts?.let { ndsLaunchLayout(it, landscape).optionLines } ?: "") +
                // A package without layout pages draws the two screens one over the other (the DS's and the 3DS's).
                (ScreenLayouts.switched(rom.console, core.id)?.takeIf { drawn.packaged && ndsLayouts == null }?.stacked?.optionLines ?: "")
            // The Wii Remote points with the right stick on a gamepad, with a touch on the touch skin (issue 1511).
            val pointerOptions = ConsoleOptions.pointerLines(rom.console, core.id, gamepad, options, wiiGameId, wiiChoice)
            val appOptions = fixedOptions +
                // The console's own core options (issue 1146): Game Boy colors, Flycast's threaded rendering.
                ConsoleOptions.lines(rom.console, core.id, library.consoleSettings(rom.console).options) +
                // The graphics settings (issue 1531): the game's over the console's, nothing for one left at Default.
                GraphicsSettings.lines(core.id, graphics, emptyMap()) +
                pointerOptions +
                gcIpl
            // What the player changed in RetroArch's menu for this game (issue 1567) goes over the console's options,
            // never over the lines the app needs nor the pause sheet's Graphics page. Not in a game together: both
            // phones play the same settings.
            val layer = if (netplay == null) library.userLayer.get(rom.key) else UserLayer()
            val ownedOptions = RetroArchUserLayer.parse(fixedOptions + pointerOptions + gcIpl).keys +
                GraphicsSettings.of(core.id).map { it.key }
            File(dir, RetroArchUserLayer.CORE_OPTIONS).writeText(RetroArchUserLayer.applyCoreOptions(appOptions, layer.coreOptions, ownedOptions))

            listOf(paths.states(rom.console), paths.saves(rom.console), paths.system, paths.screenshots, paths.playtime)
                .forEach { it.mkdirs() }
            // A numbered state opened from the game's screen is its current slot from now on; the auto state leaves it (issue 857).
            // Not in hardcore, where the engine is not asked to load it (LOAD_SLOT below).
            if (slot != null && !hardcore && point == null) SaveSlots.setCurrent(paths.states(rom.console), rom.baseName, slot)
            // A starting point (issue 1261) plays in a sandbox: copies of the battery saves and the pinned state.
            val sandbox = point?.let { pointSandbox.also { box -> box.prepare(it, rom.baseName, batterySaves(paths.saves(rom.console), rom.baseName, rom.console)) } }
            // The controller combination that opens the pause sheet (issue 924).
            val pauseCombo = PauseComboPref.read(context)
            // The game's enabled cheats (issue 1043), filed where RetroArch looks for them on load; none in hardcore.
            val cheats = Cheats.launchKeys(
                library.cheats.get(rom.key), hardcore || netplay != null, dir, rom.file.nameWithoutExtension,
                listOf(CoreIdentities(paths).identityOf(core).corename, core.name),
            )
            if (cheats.isNotEmpty()) Log.i(TAG, "launch: cheats filed under ${cheats[Cheats.DATABASE_KEY]}")
            val config = File(dir, "retroarch.cfg")
            val port = (netplay as? NetplayLaunch.Join)?.address?.port ?: Netplay.PORT
            val session = netplay?.configKeys(port, DeviceInfo.read(context).name).orEmpty()
            val (appConfig, ownedConfig) = buildConfig(rom, core.id, resume && !hardcore, dir, skin, cheevos.configKeys(), hardcore, anchor, pauseCombo, cheats, session, pointKeys(sandbox, softcore), wiiGameId, wiiChoice)
            config.writeText(RetroArchUserLayer.format(RetroArchUserLayer.applyConfig(appConfig, layer.config, ownedConfig)))
            // What the session's end is compared with (issue 1567); a game together keeps nothing.
            if (netplay == null) {
                File(dir, RetroArchUserLayer.LAUNCH_RECORD).writeText(
                    UserLayerLaunch(rom.key, appConfig, RetroArchUserLayer.parse(appOptions), ownedConfig, ownedOptions).toJson(),
                )
            }
            // What the host offers the joiner (issue 1285): the game by its file, the core by its file and its .info.
            val offer = (netplay as? NetplayLaunch.Host)?.let { offerFor(rom, core) }

            // A save changed outside the app since its newest copy is kept first (issue 1175): whatever this session
            // does to it, the version before it is in the game's history.
            // Not for a starting point, which never touches the save.
            if (point == null) runCatching { SaveHistory(paths).snapshot(rom.console, rom.baseName, SaveCopyReason.BEFORE_PLAY) }
                .onFailure { Log.w(TAG, "save of ${rom.key} not kept in its history", it) }
            // A memory card of the game's own (issue 1260), the shared card's saves copied in before its first time.
            if (rom.console == Console.DC && core.id == Dreamcast.CORE) cards = VmuCards(paths).prepare(rom.baseName)
            // A patch plays its base ROM under the patch's name (issue 1175); every other game never picks one up.
            val plan = patchPlan(rom, core)
            if (plan == PatchLaunch.MissingBase || plan == PatchLaunch.Unplayable) throw PatchNotPlayable(rom, plan)
            val content = patchedContent(rom, plan, File(dir, "patched"))

            library.updateRom(rom.key) { it.copy(lastPlayed = System.currentTimeMillis()) }

            Intent(context, GameActivity::class.java).apply {
                putExtra("ROM", content.absolutePath)
                // The fork's patch extras: --ips/--bps/--ups/--xdelta with the patch, or --no-patch.
                if (plan is PatchLaunch.Soft) putExtra("PATCH", rom.file.absolutePath) else putExtra("NO_PATCH", "1")
                putExtra("LIBRETRO", File(paths.cores, core.fileName).absolutePath)
                putExtra("CONFIGFILE", config.absolutePath)
                putExtra("IME", "com.android.inputmethod.latin/.LatinIME")
                putExtra(GameExtras.TITLE, rom.title)
                putExtra(GameExtras.CONSOLE, rom.console.id)
                putExtra(GameExtras.CART, cartFile.absolutePath)
                putExtra(GameExtras.STATES_DIR, (sandbox?.states ?: paths.states(rom.console)).absolutePath)
                putExtra(GameExtras.POINTS_DIR, paths.startingPoints.absolutePath)
                putExtra(GameExtras.ROM_BASE, rom.baseName)
                putExtra(GameExtras.PLAYTIME, library.playtimeFile(rom).absolutePath)
                putExtra(GameExtras.SHADERS_DIR, paths.shaders.absolutePath)
                putExtra(GameExtras.SHADER, shader.id)
                putExtra(GameExtras.ROM_KEY, rom.key)
                putExtra(GameExtras.SHADER_PICKS, paths.shaderPicks.absolutePath)
                putExtra(GameExtras.SKIN_PICKS, paths.skinPicks.absolutePath)
                putExtra(GameExtras.ANCHOR, anchor)
                putExtra(GameExtras.ANCHOR_PICKS, paths.anchorPicks.absolutePath)
                putExtra(GameExtras.PAUSE_COMBO, pauseCombo)
                putExtra(GameExtras.SKIN_DIR, skin.parentFile!!.absolutePath)
                // The name the pause sheet, the splash and the netplay panel show, with its version (issue 1406).
                putExtra(GameExtras.CORE_NAME, setup.versions.label(core))
                putExtra(GameExtras.HARDCORE, hardcore)
                putExtra(GameExtras.LAUNCH_DIR, dir.absolutePath)
                putExtra(GameExtras.SKIN_SIZE, size.toString())
                putExtra(GameExtras.SKINS_BASE, paths.base.absolutePath)
                putExtra(GameExtras.CORE_ID, core.id)
                putExtra(GameExtras.SKIN_CORE, skinCore)
                // The Wii controller sheet in game (issue 1519): the game's id for Automatic and the choice it plays with.
                if (rom.console == Console.WII && core.id == WiiController.CORE) {
                    putExtra(GameExtras.WII_GAME_ID, wiiGameId)
                    putExtra(GameExtras.WII_CHOICE, ConsoleOptions.wiiChoice(options, wiiChoice))
                    putExtra(GameExtras.WII_PICKS, paths.wiiControllerPicks.absolutePath)
                }
                // The pause sheet's Graphics page (issue 1531): the game's own values, the console's under them, where
                // a change goes, and what *Find the best settings* and a restart may do in this session.
                if (netplay == null && GraphicsSettings.offered(rom.console, core.id)) {
                    putExtra(GameExtras.GRAPHICS, GraphicsExtras.encode(GraphicsSettings.values(core.id, emptyMap(), library.romOptions(rom))))
                    putExtra(GameExtras.GRAPHICS_CONSOLE, GraphicsExtras.encode(GraphicsSettings.values(core.id, library.consoleSettings(rom.console).options, emptyMap())))
                    putExtra(GameExtras.GRAPHICS_PICKS, paths.graphicsPicks.absolutePath)
                    putExtra(GameExtras.ACHIEVEMENTS, cheevos.tracking)
                    putExtra(GameExtras.RESUMABLE, !hardcore && point == null)
                }
                putExtra(GameExtras.SKIN_VARIANT, skinVariant.id)
                putExtra(GameExtras.SKIN_CUSTOM, customSkin)
                if (slot != null && !hardcore) putExtra(GameExtras.LOAD_SLOT, slot)
                if (sandbox != null && !hardcore) putExtra(GameExtras.LOAD_SLOT, 0)
                if (netplay != null) {
                    putExtra(GameExtras.NETPLAY_ROLE, netplay.role.id)
                    putExtra(GameExtras.NETPLAY_CODE, netplay.code)
                    putExtra(GameExtras.NETPLAY_PORT, port)
                    // The engine leaves at once when the game goes to the background (RetroActivityFuture): a peer
                    // stalled behind a paused phone would wait for nothing (GameActivity tells it first).
                    putExtra("QUITFOCUS", true)
                    when (netplay) {
                        is NetplayLaunch.Host -> {
                            putExtra(GameExtras.NETPLAY_ADDRESS, netplay.address)
                            putExtra(GameExtras.NETPLAY_INFO, offer!!.toJson().toString())
                            if (netplay.internet) {
                                putExtra(GameExtras.NETPLAY_INTERNET, true)
                                putExtra(GameExtras.NETPLAY_PEER, netplay.peer)
                            }
                        }
                        is NetplayLaunch.Join -> {
                            putExtra(GameExtras.NETPLAY_ADDRESS, netplay.address.host)
                            // The fork's join extra: the engine starts connected to the host (--connect).
                            putExtra("NETPLAY_CONNECT", netplay.address.connectArg())
                        }
                    }
                }
            }
        }
        // A launch cancelled from the overlay stops here: the engine is never started.
        currentCoroutineContext().ensureActive()
        _stage.value = LaunchStage.Core(core.name)
        from.startActivity(intent, ActivityOptions.makeCustomAnimation(from, R.anim.game_enter, R.anim.hold).toBundle())
        session = Session(rom, cards)
        } catch (e: Throwable) {
            VmuCards(paths).abandon(cards)
            throw e
        }
    }

    /** The game id of the Wii disc [rom] plays (its base ROM for a patch), or null when its header cannot tell it. */
    private fun wiiGameId(rom: Rom): String? {
        val disc = if (rom.isPatch) library.patchBase(rom)?.file else rom.file
        return disc?.let { f -> WiiController.gameId { f.inputStream() } }
    }

    private fun buildConfig(
        rom: Rom, coreId: String, resume: Boolean, dir: File, skin: File, cheevos: Map<String, String>, hardcore: Boolean, anchor: Boolean,
        pauseCombo: String, cheats: Map<String, String>, netplay: Map<String, String> = emptyMap(),
        point: Map<String, String> = emptyMap(), gameId: String? = null, wiiChoice: String? = null,
    ): Pair<Map<String, String>, Set<String>> {
        val settings = linkedMapOf(
            "video_driver" to "gl",
            "menu_driver" to "glui",
            "video_shader_enable" to "true",
            "video_shader_dir" to paths.shaders.absolutePath,
            // Fonts and icons of the glui menu and the notification widgets (issue 1107), installed by prepareEngine.
            "assets_directory" to paths.engineAssets.absolutePath,
            "rgui_config_directory" to dir.absolutePath,
            "video_smooth" to "false",
            "video_scale_integer" to "false",
            "video_viewport_bias_portrait_x" to "0.500000",
            "video_viewport_bias_portrait_y" to "0.000000",
            "video_notch_write_over_enable" to "false",
            "input_overlay_enable" to "true",
            // The skin's turbo toggle: once on, every held button repeats (engine opt-in).
            // Every session starts with it off, as the strip's "on" pill (skin.cfg _lit_by) shows.
            "input_turbo_locked" to "true",
            "input_turbo_mode" to "0",
            "input_turbo_enable" to "false",
            // The skin's anchor key (issue 841): the mode starts as the console's settings have it; the engine reports
            // each change (GameActivity.onToggleStates), which the console keeps.
            "input_overlay_anchor" to anchor.toString(),
            "input_overlay" to skin.absolutePath,
            "input_overlay_auto_rotate" to "true",
            "input_overlay_opacity" to "1.000000",
            "input_overlay_auto_scale" to "false",
            "input_overlay_hide_in_menu" to "true",
            // The skin switches to its gamepad layout instead (GameActivity): the app controls stay on screen.
            "input_overlay_hide_when_gamepad_connected" to "false",
            "input_overlay_show_inputs" to "0",
            // A controller pauses without a touch (issue 924): the engine's menu toggle opens the pause sheet.
            "input_menu_toggle_gamepad_combo" to PauseComboPref.engineCombo(pauseCombo),
            "libretro_directory" to paths.cores.absolutePath,
            "libretro_info_path" to paths.info.absolutePath,
            "system_directory" to paths.system.absolutePath,
            "savestate_directory" to paths.states(rom.console).absolutePath,
            "savefile_directory" to paths.saves(rom.console).absolutePath,
            "screenshot_directory" to paths.screenshots.absolutePath,
            "sort_savestates_enable" to "false",
            "sort_savefiles_enable" to "false",
            "sort_savestates_by_content_enable" to "false",
            "sort_savefiles_by_content_enable" to "false",
            "sort_screenshots_by_content_enable" to "false",
            "savestates_in_content_dir" to "false",
            "savefiles_in_content_dir" to "false",
            // A hardcore session starts fresh: saving on quit would overwrite the softcore auto state.
            "savestate_auto_save" to (!hardcore).toString(),
            "savestate_auto_load" to resume.toString(),
            "savestate_thumbnail_enable" to "true",
            // Save and Load on the strip and the controller act on the ROM's current slot, as the pause menu does (issue 857).
            "state_slot" to SaveSlots.current(paths.states(rom.console), rom.baseName).toString(),
            // RetroArch's runtime log would put back the slot the last session ended on over state_slot when the content
            // loads; the app keeps its own playtime, so the log is off and the ROM's current slot is the one the engine uses.
            "content_runtime_log" to "false",
            "content_runtime_log_aggregate" to "false",
            "global_core_options" to "true",
            "core_options_path" to File(dir, "core-options.cfg").absolutePath,
            // The engine's log next to the config, for a session that ends on its own (issue 923); the file needs verbosity on.
            "log_verbosity" to "true",
            "log_to_file" to "true",
            "log_to_file_timestamp" to "false",
            "log_dir" to dir.absolutePath,
            "frontend_log_level" to "1",
            "libretro_log_level" to "1",
            "network_cmd_enable" to "true",
            "network_cmd_port" to "55355",
            // Never saved back: the engine writes the session's end on its own, quietly (retroarch.ended.cfg, issue
            // 1567); saving this file would show "Config saved" over the game on every pause, and stops while a Quick
            // Menu override is active.
            "config_save_on_exit" to "false",
            // Every setting is written to the baseline and the end, so the comparison sees each one (issue 1567).
            "config_save_minimal" to "false",
            // Every game starts with sound: the pause sheet's Audio tile assumes it until the engine reports a change.
            "audio_mute_enable" to "false",
            // The app ships its own shaders, core info and engine assets; extracting the APK would also save the config with a toast.
            "bundle_assets_extract_enable" to "false",
            "confirm_quit" to "false",
            "auto_overrides_enable" to "false",
            "auto_remaps_enable" to "false",
            "menu_show_load_content_animation" to "false",
            // RetroArch's own menu, opened from the pause sheet for advanced settings: Close Content quits like the
            // sheet's Quit (auto save, back to the library) instead of leaving an empty menu with no game.
            "quit_on_close_content" to "1",
            // A core that asks to be shut down (FinalBurn Neo, once Start is pressed on its error screen for a set it
            // cannot run) ends the session like Quit (issue 1372). The engine's default loads its dummy core instead and
            // opens its own "No Core" menu, which has no way back to the app.
            "load_dummy_on_core_shutdown" to "false",
            // Entries that would load other content or cores, update, restart or switch config files: a session the app
            // does not manage. Quit RetroArch stays: it is the sheet's Quit in effect.
            "menu_show_load_core" to "false",
            "menu_show_load_content" to "false",
            "menu_show_load_disc" to "false",
            "menu_show_dump_disc" to "false",
            "menu_show_online_updater" to "false",
            "menu_show_core_updater" to "false",
            "menu_show_restart_retroarch" to "false",
            "menu_show_configurations" to "false",
            "content_show_history" to "false",
            "content_show_playlists" to "false",
            "content_show_favorites" to "false",
            "content_show_explore" to "false",
            "notification_show_autoconfig" to "false",
            "notification_show_remap_load" to "false",
            "notification_show_config_override_load" to "false",
            "notification_show_set_initial_disk" to "false",
            "notification_show_autoconfig_fails" to "false",
            "notification_show_cheats_applied" to "false",
            "notification_show_patch_applied" to "false",
            "notification_show_refresh_rate" to "false",
            "notification_show_netplay_extra" to "false",
            "notification_show_disk_control" to "false",
            "notification_show_screenshot" to "false",
            "notification_show_screenshot_flash" to "0",
            "notification_show_when_menu_is_alive" to "false",
            "notification_show_autoload_state" to "false",
            "notification_show_fast_forward" to "true",
            "video_font_enable" to "true",
            "fps_show" to "false",
            // rcheevos keeps its badge cache under the thumbnails directory.
            "thumbnails_directory" to File(paths.internal, "thumbnails").absolutePath,
        )
        settings.putAll(cheevos)
        settings.putAll(cheats)
        // A game together (issue 1076) overrides what it must: never announced, one player, no rewind or achievements.
        settings.putAll(netplay)
        // A starting point (issue 1261) plays in its sandbox, and softcore when the player chose it for this launch.
        settings.putAll(point)
        // Keys a launch sets for its own reasons stay the app's, whatever RetroArch's menu changed (issue 1567).
        val owned = (cheevos.keys + cheats.keys + netplay.keys + point.keys).toMutableSet()
        // RetroArch still fast-forwards in hardcore; the skin and the pause sheet leave it out, and so do the keys.
        // It refuses slow motion there already: its keys go too, so no binding even reaches it.
        if (hardcore) HARDCORE_UNBOUND_KEYS.forEach { settings[it] = "nul" }
        // The PS skin has both sticks: Beetle PSX and PCSX ReARMed read them as a DualShock.
        if (rom.console == Console.PS) settings["input_libretro_device_p1"] = "517"
        // Genesis Plus GX only gives a pad six buttons when the ROM header asks; the MD skins draw X, Y, Z and MODE
        // for every game, so pin its MD Joypad 6 Button. PicoDrive reads picodrive_input1 instead.
        if ((rom.console == Console.MD || rom.console == Console.MCD) && coreId == "genesis_plus_gx") {
            settings["input_libretro_device_p1"] = "513"
        }
        // atari800 only switches to its 5200 joystick when the frontend asks for that port device; the default joypad moves Fire 2 to B.
        if (rom.console == Console.A5200) settings["input_libretro_device_p1"] = "769"
        // A port device the console's settings pick: the Wii's controller, Wii Remote and Nunchuk by default (issue 1511).
        settings.putAll(ConsoleOptions.configKeys(rom.console, coreId, library.consoleSettings(rom.console).options, gameId, wiiChoice))
        if (hardcore) owned += HARDCORE_UNBOUND_KEYS
        return settings to owned
    }

    private companion object {
        const val TAG = "OpenEmuxLaunch"
    }
}

/**
 * The config keys a launch from a starting point adds (issue 1261): the engine pointed at [sandbox], and, with
 * [softcore], hardcore off for this launch (the setting itself is untouched). Empty for a plain launch.
 */
internal fun pointKeys(sandbox: PointSandbox?, softcore: Boolean): Map<String, String> =
    sandbox?.configKeys().orEmpty() + (if (softcore) mapOf("cheevos_hardcore_mode_enable" to "false") else emptyMap())

/** A patch entry that can't start (issue 1175): no base ROM, or a core this patch can't be applied for. */
class PatchNotPlayable(val rom: Rom, val plan: PatchLaunch) : Exception("${rom.file.name}: $plan")

/** Whether a cover [url] is fetched over the network, so failing to load it may be only for now (issue 1414). */
internal fun isOnline(url: String?): Boolean = url != null && (url.startsWith("https://") || url.startsWith("http://"))
