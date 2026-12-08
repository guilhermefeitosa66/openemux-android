package com.openemux.mobile.ui

import android.content.Context
import android.util.Log
import androidx.compose.foundation.border
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openemux.mobile.data.theme.OeToken
import com.openemux.mobile.data.theme.ReadyThemes
import com.openemux.mobile.data.theme.ResolvedTheme
import com.openemux.mobile.data.theme.ThemeFit
import com.openemux.mobile.data.theme.ThemeImage
import com.openemux.mobile.data.theme.ThemeSlots
import com.openemux.mobile.data.theme.ThemeStore
import com.openemux.mobile.data.theme.UserTheme
import com.openemux.mobile.data.theme.WallpaperStore
import com.openemux.mobile.data.theme.Wallpapers
import com.openemux.mobile.ui.theme.AndroidThemeCodec
import java.io.File

/**
 * The user theme the app paints with (issue 1018), or null for System, Light and Dark. [Oe], [Type], the shapes
 * and the sizes read [resolved], so picking or saving a theme recomposes the app without a restart.
 */
object ActiveTheme {
    var resolved: ResolvedTheme? by mutableStateOf(null)
        private set

    /** The pictures' folder of the active theme, for the backgrounds. */
    var folder: File? = null
        private set

    /**
     * The id of the theme on screen: a user or ready-made theme's, or `light` / `dark` for the built-in look (System
     * mode's slot included). The wallpaper settings act on it (issue 1261).
     */
    var shownId: String by mutableStateOf(ThemeSlots.DARK)
        private set

    /**
     * The person's wallpaper over a built-in or ready-made theme (issue 1261), drawn behind the library in place of
     * the theme's own picture; null without one (a user theme keeps its picture in the theme itself).
     */
    var wallpaper: ThemeImage? by mutableStateOf(null)
        private set

    /** The wallpapers' folder, for [wallpaper]'s path. */
    var wallpaperFolder: File? = null
        private set

    /** When [wallpaper]'s picture was written: a new one under the same name is drawn again. */
    var wallpaperStamp: Long by mutableStateOf(0L)
        private set

    fun wallpapers(context: Context): WallpaperStore = WallpaperStore(File(context.filesDir, "wallpapers"), AndroidThemeCodec)

    fun store(context: Context): ThemeStore =
        ThemeStore(File(context.filesDir, "themes"), AndroidThemeCodec) { Log.i("OpenEmuxTheme", it) }

    /** Where the ready-made themes are copied from the APK, as plain files. */
    fun readyRoot(context: Context) = File(context.filesDir, "ready-themes")

    /** The ready-made themes, copied out of the APK once per installed version and read once per process. */
    fun readyThemes(context: Context): List<UserTheme> {
        readyCache?.let { return it }
        installReady(context)
        return ReadyThemes.all(readyRoot(context)).also { if (it.isNotEmpty()) readyCache = it }
    }

    private var readyCache: List<UserTheme>? = null
    private var readyInstalled = false

    private fun installReady(context: Context) {
        if (readyInstalled) return
        val stamp = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString() }.getOrDefault("0")
        runCatching {
            ReadyThemes.install(readyRoot(context), stamp, { context.assets.list("themes/$it")?.toList().orEmpty() }) { context.assets.open("themes/$it") }
            readyInstalled = true
        }.onFailure { Log.w("OpenEmuxTheme", "ready-made themes not installed: $it") }
    }

    /**
     * Reads [id] from disk and paints with it; a built-in id, or a theme that is gone, paints the app's own look. With
     * [base] (System mode's slots, issue 1146) a theme of the other base paints the built-in instead.
     */
    fun load(context: Context, id: String, base: String? = null) {
        if (ReadyThemes.isReadyId(id)) {
            val theme = ThemeSlots.resolve(readyThemes(context).firstOrNull { it.id == id }, base) { it.base }
            apply(theme, theme?.let { File(readyRoot(context), it.id) })
        } else {
            val theme = ThemeSlots.resolve(if (UserTheme.isCustomId(id)) store(context).get(id) else null, base) { it.base }
            apply(theme, theme?.let { File(File(context.filesDir, "themes"), it.id) })
        }
        loadWallpaper(context, shownOf(id, resolved?.id, base, Oe.systemDark))
    }

    /** Reads the wallpaper of the theme [id] shows, if it keeps one apart (issue 1261). */
    private fun loadWallpaper(context: Context, id: String) {
        shownId = id
        val store = wallpapers(context)
        val found = runCatching { store.get(id) }.getOrNull()
        wallpaperFolder = store.root
        wallpaperStamp = found?.stamp ?: 0L
        wallpaper = found?.let { ThemeImage(it.file.name, ThemeFit.COVER, it.dim / 100f, 0f) }
    }

    fun apply(theme: UserTheme?, folder: File?) {
        this.folder = folder
        resolved = theme?.let(ResolvedTheme::resolve)
    }

    fun color(token: OeToken): Color? = resolved?.color(token)?.let { Color(it) }

    /**
     * The theme on screen for the choice [id]: [painted] (the theme that was read) when there is one, else the
     * built-in look painted instead: [id] itself for Light and Dark, the slot's [base] for a theme of the wrong one, and
     * the phone's mode for a theme that is gone.
     */
    fun shownOf(id: String, painted: String?, base: String?, systemDark: Boolean): String = when {
        painted != null -> painted
        id == ThemeSlots.LIGHT || id == ThemeSlots.DARK -> id
        base != null -> base
        systemDark -> ThemeSlots.DARK
        else -> ThemeSlots.LIGHT
    }
}

/** [this] corner (or any size drawn in proportion to a card's) as the theme's corner radius scales it. */
val Dp.themed: Dp get() = this * (ActiveTheme.resolved?.cornerScale ?: 1f)

/** A row's height or a screen's padding as the theme's density scales it, never under the touch minimum when it was over. */
val Dp.dense: Dp get() {
    val scaled = this * (ActiveTheme.resolved?.density ?: 1f)
    return if (this >= MinTouchTarget) maxOf(scaled, MinTouchTarget) else scaled
}

/** The theme's border and shadow around a surface of [shape]: nothing when the theme has neither (the app's own look). */
fun Modifier.themedEdge(shape: Shape): Modifier {
    val theme = ActiveTheme.resolved ?: return this
    var m = this
    if (theme.shadowStrength > 0f) {
        val shadow = Color(theme.shadowColor)
        m = m.shadow((12 * theme.shadowStrength).dp, shape, clip = false, ambientColor = shadow, spotColor = shadow)
    }
    val border = theme.borderColor
    if (theme.borderWidth > 0f && border != null) m = m.border(theme.borderWidth.dp, Color(border), shape)
    return m
}
