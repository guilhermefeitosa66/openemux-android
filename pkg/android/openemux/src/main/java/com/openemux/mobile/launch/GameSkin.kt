package com.openemux.mobile.launch

import android.content.Context
import android.util.Log
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.ScreenLayouts
import com.openemux.mobile.data.ScreenLayout
import com.openemux.mobile.data.SkinFormat
import com.openemux.mobile.data.SkinPackage
import com.openemux.mobile.data.SkinStore
import com.openemux.mobile.data.SkinVariant
import com.openemux.mobile.data.WiiController
import com.openemux.mobile.game.WiiControllerKey
import com.openemux.mobile.ui.Fold
import java.io.File

/**
 * Picks and draws a game's skin, the same way at launch and when the game's
 * window changes size: the player's skin picked for the console in
 * files/skins/<console> (a folder in OpenEmux's own format or a package in the
 * iOS emulators' format, issue 782), else the
 * package the app ships for the console, then the drawn skin when there is
 * none or it fails. A user's folder that cannot be drawn for the window's form
 * falls back to the shipped package. A shipped package is in OpenEmux's own
 * format (a .zip, issues 770 to 808), drawn like a user's folder; a user's
 * package may also be in the iOS emulators' format.
 */
object GameSkin {
    /**
     * [packaged]: a skin package was used (a .deltaskin/.manicskin, or one in OpenEmux's own format); [ndsLayouts] the saved NDS
     * layouts when the skin has one page per layout (the drawn skin, or a
     * package with the art for each), else null: a package draws the two
     * screens one over the other.
     */
    class Drawn(val file: File, val packaged: Boolean, val ndsLayouts: Pair<ScreenLayout, ScreenLayout>?)

    /**
     * [density] makes one tablet decision for both skins, from the window they are drawn
     * for (a package's iPad art, the drawn tablet shape); [first] is the overlay RetroArch opens on.
     * [fold], the one the window has now, adds the drawn tabletop overlays when it runs across the long side.
     * [gamepad]: the gamepad layout is wanted (a gamepad connected, or picked, issue 865): the skin opens on it.
     * [variant]: which of the app's packages the console plays with (its own colors, Dark or one of its official colors).
     * [custom]: the player's skin picked for the console ([SkinStore.ref]); null, or one no longer there, plays [variant].
     * [controllerPack]: the Wii controller's package a Wii game plays [console]'s skin with (the GameCube controller's,
     * WII_GAMECUBE), passed on by the Wii's call.
     *
     * A bundled Wii controller's package draws the Controller key under its menu key (issue 1519): the folder then holds
     * [WiiControllerKey.DRAWN_MARK] naming the package's own overlays, and on those the game's Controller button sits
     * on that key without drawing its own (the tabletop and gamepad pages drawn after the package have no such key).
     */
    fun render(
        context: Context, base: File, console: Console, size: SkinSize, outDir: File,
        density: Float, hardcore: Boolean, coreId: String?, first: String? = null, fold: Fold? = null,
        gamepad: Boolean = false, variant: SkinVariant = SkinVariant.CONSOLE, custom: String? = null,
        controllerPack: String? = null,
    ): Drawn {
        // A Wii game plays each of its controllers with a skin of its own (issue 1519): the GameCube controller with the
        // GameCube's, each Wii Remote with its package; [coreId] names the device (WiiController.skinCore).
        val wii = if (console == Console.WII) WiiController.deviceOf(coreId) else null
        if (wii != null && WiiController.skinConsole(wii) != console) {
            return render(
                context, base, WiiController.skinConsole(wii), size, outDir, density, hardcore, coreId, first, fold, gamepad, variant,
                custom = null, controllerPack = WiiController.skinPackage(wii),
            )
        }
        val pack = controllerPack ?: wii?.let(WiiController::skinPackage)
        val tablet = SkinGeometry.tablet(size.short, size.long, density)
        // A two-screen console's layouts (the DS's, the 3DS's, issue 1391); the tabletop page only the DS has.
        val screens = ScreenLayouts.of(console)
        val ndsTabletop = screens?.takeIf { it.tabletop }?.loadTabletop(context.filesDir)
        val ndsLayouts = screens?.load(context.filesDir)
        // A package's page per layout only on the core the activity sets to the page shown (DeSmuME, Azahar): melonDS
        // keeps the screens one over the other, which the package's own art draws.
        val packageNds = ndsLayouts?.takeIf { screens.switchedBy(coreId) }
        val importer = ImportedSkinRenderer()
        // Whether a skin in OpenEmux's own format drew one page per NDS screen layout.
        var ownNds = false
        val user = SkinStore(base).file(console, custom)
        val ownFormat = user != null && ImportedSkinRenderer.isOpenEmuxSkin(user)
        // A skin in OpenEmux's own format ([name]: its folder or zip), or null, logged, when it cannot be drawn here.
        fun ownFormatSkin(name: String, next: String, read: () -> SkinPackage) =
            runCatching { openEmux(context, read(), name, console, size, outDir, tablet, hardcore, first, fold, coreId, packageNds) { ownNds = it } }
                .onFailure { e -> Log.e(OWN_TAG, "$name not drawn: falling back to the $next skin", e) }.getOrNull()
        // The user's skin in OpenEmux's own format; one that cannot be drawn here leaves the bundled package next.
        val own = user?.takeIf { ownFormat }?.let { dir -> ownFormatSkin(dir.name, "bundled") { SkinFormat.readFolder(dir) } }
        val bundled = if (own == null && (user == null || ownFormat)) {
            ImportedSkinRenderer.bundled(context, console, variant, pack) ?: pack?.let { ImportedSkinRenderer.bundled(context, console, variant) }
        } else null
        // The controller's own package names its buttons as the controller does; the Wii's, the Nunchuk's, moved for it.
        val packCore = if (wii != null && pack != null && bundled?.name?.substringBeforeLast('.') == pack) WiiController.packageCore(wii) else coreId
        // The shipped package, in OpenEmux's own format as every one is (issue 808); one that cannot be drawn here leaves
        // the drawn skin next.
        val shipped = bundled?.takeIf { ImportedSkinRenderer.isOpenEmuxPackage(it) }?.let { zip ->
            runCatching { openEmux(context, SkinFormat.readZip(zip), zip.name, console, size, outDir, tablet, hardcore, first, fold, packCore, packageNds) { ownNds = it } }
                .onFailure { e -> Log.e(OWN_TAG, "${zip.name} not drawn: falling back to the drawn skin", e) }.getOrNull()
        }
        markControllerKey(outDir, shipped?.takeIf { pack != null && bundled?.name?.substringBeforeLast('.') == pack })
        // The user's Delta/Manic package, drawn by the importer.
        val pkg = user?.takeIf { !ownFormat }
        val packaged = own ?: shipped ?: pkg?.let {
            runCatching {
                // The page in [first]'s orientation (and NDS layout, when the package draws one page per layout) opens.
                importer.render(it, console, size.short, size.long, outDir, density, size.cutout, tablet, hardcore, first, packageNds)
            }.onFailure { e -> Log.e("ImportedSkin", "falling back to the built-in skin", e) }.getOrNull()
        }
        if (packaged != null) {
            val pages = packageNds?.takeIf { importer.wroteNdsLayouts || ownNds }
            // A package skin has no gamepad layout nor tabletop art: the drawn skin's go after its own.
            val file = runCatching {
                SkinRenderer(context).render(
                    console, size, outDir, pages, hardcore = hardcore, coreId = coreId, density = density,
                    fold = fold, ndsTabletop = ndsTabletop, under = packaged, gamepad = gamepad,
                )
            }.onFailure { e -> Log.e("ImportedSkin", "no gamepad or tabletop overlays", e) }.getOrDefault(packaged)
            return Drawn(file, true, pages)
        }
        val file = SkinRenderer(context).render(
            console, size, outDir, ndsLayouts, hardcore, coreId, density, first, fold, ndsTabletop.takeIf { ndsLayouts != null },
            gamepad = gamepad,
        )
        return Drawn(file, false, ndsLayouts)
    }

    private const val OWN_TAG = "OpenEmuxSkin"

    /**
     * [outDir] names the overlays of [drawn], the config of a package that drew the Wii's Controller key, in
     * [WiiControllerKey.DRAWN_MARK]; with none, the mark goes.
     */
    internal fun markControllerKey(outDir: File, drawn: File?) {
        val mark = File(outDir, WiiControllerKey.DRAWN_MARK)
        val names = drawn?.let { cfg ->
            runCatching { OVERLAY_NAME.findAll(cfg.readText()).map { it.groupValues[1] }.toList() }.getOrNull()
        }
        if (names.isNullOrEmpty()) mark.delete() else mark.writeText(names.joinToString("\n", postfix = "\n"))
    }

    private val OVERLAY_NAME = Regex("""^overlay\d+_name = "(.*)"$""", RegexOption.MULTILINE)

    /**
     * The skin [pkg] in OpenEmux's own format ([name]: its folder or zip) drawn for the window's form (the [fold]'s inner
     * screen, a [tablet] or a phone), or null, logged, when it has no layout for that form in either orientation.
     * [ndsLayouts] draws its screen-layout pages when it has them; [wroteNds] hears whether it did.
     */
    private fun openEmux(
        context: Context, pkg: SkinPackage, name: String, console: Console, size: SkinSize, outDir: File, tablet: Boolean,
        hardcore: Boolean, first: String?, fold: Fold?, coreId: String?,
        ndsLayouts: Pair<ScreenLayout, ScreenLayout>?, wroteNds: (Boolean) -> Unit,
    ): File? {
        return when (val choice = chooseLayouts(pkg.skin, skinForm(tablet, fold))) {
            is LayoutChoice.Missing -> {
                Log.i(OWN_TAG, "$name has no ${choice.layout.id} layout: falling back")
                null
            }
            is LayoutChoice.Use -> OpenEmuxSkinRenderer(context).let { renderer ->
                renderer.render(pkg, choice, console, size.short, size.long, outDir, size.cutout, hardcore, first, coreId, ndsLayouts, tablet)
                    .also { wroteNds(renderer.wroteNdsLayouts) }
            }
        }
    }
}
