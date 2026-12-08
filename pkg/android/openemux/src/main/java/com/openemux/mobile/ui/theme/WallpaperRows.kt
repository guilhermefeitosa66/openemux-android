package com.openemux.mobile.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openemux.mobile.data.ArtImages
import com.openemux.mobile.data.SkinImport
import com.openemux.mobile.data.theme.ReadyThemes
import com.openemux.mobile.data.theme.ThemeKeys
import com.openemux.mobile.data.theme.ThemeSlots
import com.openemux.mobile.data.theme.UserTheme
import com.openemux.mobile.data.theme.Wallpapers
import com.openemux.mobile.ui.ActiveTheme
import com.openemux.mobile.ui.BackgroundPref
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.SecondaryButton
import com.openemux.mobile.ui.ThemeFade
import com.openemux.mobile.ui.ThemePref
import com.openemux.mobile.ui.Type
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How long the Transparency slider must rest before the library is drawn again, as on the desktop. */
private const val TRANSPARENCY_DELAY_MS = 250L

/** The person's picture on the theme on screen, as the rows show it: the file, its transparency and its date. */
private data class Shown(val file: File, val dim: Int, val stamp: Long)

/**
 * Theme settings ▸ Background: the Wallpaper row and, while one is set, its Transparency (issue 1261, the desktop's
 * issue 1235, `ui/wallpaper_rows.py`). They act on the theme on screen ([ActiveTheme.shownId]): in System mode the
 * slot's theme the phone's mode shows, so each slot keeps its own. A built-in or ready-made theme keeps the picture
 * apart (`WallpaperStore`); the person's own theme takes it in (`Wallpapers.intoTheme`).
 */
@Composable
internal fun WallpaperRows() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = ActiveTheme.shownId
    if (!Wallpapers.usable(id)) return
    val themes = remember { ActiveTheme.store(context) }
    val walls = remember { ActiveTheme.wallpapers(context) }
    // Bumped after each change on disk, so the rows read it again.
    var version by remember { mutableIntStateOf(0) }
    val own = remember(id, version, ActiveTheme.resolved) { if (Wallpapers.isOwn(id)) themes.get(id) else null }
    val ready = remember(id) { if (ReadyThemes.isReadyId(id)) ActiveTheme.readyThemes(context).firstOrNull { it.id == id } else null }
    val shown: Shown? = remember(id, version, own, ActiveTheme.wallpaperStamp) {
        if (Wallpapers.holdsOverride(id)) walls.get(id)?.let { Shown(it.file, it.dim, it.stamp) }
        else own?.let { theme ->
            val path = theme.values[ThemeKeys.LIBRARY_IMAGE] as? String
            path?.let { themes.imageFile(theme.id, it) }?.takeIf { it.isFile }?.let { Shown(it, Wallpapers.themeDim(theme), it.lastModified()) }
        }
    }
    // Without a picture of the person's, the thumbnail shows the theme's own (a ready-made theme's).
    val thumbnail = shown?.file ?: ready?.let { r ->
        (r.values[ThemeKeys.LIBRARY_IMAGE] as? String)?.let { File(File(ActiveTheme.readyRoot(context), r.id), it) }?.takeIf { it.isFile }
    }
    val paint = Wallpapers.paintOf(id, own ?: ready)

    // The theme a Choose… was pressed for: the picture goes to it even if another is shown by the time it comes back.
    // Saveable: the picker can outlive the activity (issue 1261 review).
    var choosingFor by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = choosingFor
        choosingFor = null
        if (uri != null && target != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { choose(context, target, uri) }.getOrDefault(false) }
            if (!ok) Toast.makeText(context, R.string.theme_wallpaper_refused, Toast.LENGTH_LONG).show()
            else {
                // A picture chosen while pictures are off would seem to do nothing.
                if (!BackgroundPref.shown) BackgroundPref.setShown(context, true)
                ThemeFade.before()
                ThemePref.apply(context)
                version++
            }
        }
    }

    fun reset() {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    if (Wallpapers.holdsOverride(id)) walls.clear(id)
                    else themes.get(id)?.let { themes.save(Wallpapers.withoutPicture(it)) }
                }.isSuccess
            }
            if (!ok) Toast.makeText(context, R.string.theme_save_failed, Toast.LENGTH_LONG).show()
            ThemeFade.before()
            ThemePref.apply(context)
            version++
        }
    }

    val subtitle = when {
        ThemePref.value != ThemePref.SYSTEM -> stringResource(R.string.theme_wallpaper_for, themeName(context, id, own ?: ready))
        Oe.systemDark -> stringResource(R.string.theme_wallpaper_for_dark, themeName(context, id, own ?: ready))
        else -> stringResource(R.string.theme_wallpaper_for_light, themeName(context, id, own ?: ready))
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WallpaperThumbnail(thumbnail, shown?.stamp ?: 0L)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.theme_wallpaper), style = Type.Body)
            Text(subtitle, style = Type.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (shown != null) {
            IconAction(
                Icons.Undo, stringResource(if (Wallpapers.isOwn(id)) R.string.theme_wallpaper_remove else R.string.theme_wallpaper_reset), ::reset,
            )
        }
        SecondaryButton(stringResource(R.string.theme_wallpaper_choose), {
            choosingFor = id
            runCatching { pick.launch(arrayOf("image/*")) }.onFailure { choosingFor = null }
        }, compact = true)
    }
    if (shown != null) {
        HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
        TransparencyRow(id, shown, paint.first, paint.second, own) { version++ }
    }
}

/**
 * How much of the library's color lies over the picture, 0–90 %: saved once the slider rests (and when the screen
 * closes with a move still waiting), with a warning below the picture's readable value.
 */
@Composable
private fun TransparencyRow(id: String, shown: Shown, base: String, values: Map<String, Any>, own: UserTheme?, onSaved: () -> Unit) {
    val context = LocalContext.current
    var dim by remember(id, shown.dim) { mutableIntStateOf(shown.dim) }
    // The value still to save, and for which theme: kept apart from [dim] so leaving the screen can save it.
    val pending = remember(id) { mutableStateOf<Int?>(null) }
    val latestOwn by rememberUpdatedState(own)
    fun save(value: Int) {
        pending.value = null
        runCatching {
            if (Wallpapers.holdsOverride(id)) ActiveTheme.wallpapers(context).setDim(id, value)
            else (ActiveTheme.store(context).get(id) ?: latestOwn)?.let { ActiveTheme.store(context).save(Wallpapers.withDim(it, value)) }
        }.onFailure { Toast.makeText(context, R.string.theme_save_failed, Toast.LENGTH_LONG).show() }
        ThemePref.apply(context)
        onSaved()
    }
    LaunchedEffect(id, dim) {
        if (pending.value == null) return@LaunchedEffect
        delay(TRANSPARENCY_DELAY_MS)
        pending.value?.let(::save)
    }
    DisposableEffect(id) { onDispose { pending.value?.let(::save) } }

    val readable by produceState<Int?>(null, shown.file, shown.stamp, base, values) {
        value = withContext(Dispatchers.IO) { runCatching { Wallpapers.readableDim(base, values, averageColor(shown.file)) }.getOrNull() }
    }
    val low = readable?.let { dim < it } == true
    val label = stringResource(R.string.theme_wallpaper_transparency)
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Type.Body, modifier = Modifier.weight(1f))
            Text("$dim%", style = Type.Small)
        }
        ThemeSlider(dim.toDouble(), 0.0, Wallpapers.DIM_MAX.toDouble(), Wallpapers.DIM_STEP.toDouble(), label) {
            val next = Wallpapers.snapDim(it)
            if (next != dim) {
                dim = next
                pending.value = next
            }
        }
        if (low) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Warn, Oe.Warn, 16.dp)
                Text(stringResource(R.string.theme_wallpaper_transparency_warning), style = Type.Small.copy(color = Oe.WarnText))
            }
        } else {
            Text(stringResource(R.string.theme_wallpaper_transparency_desc), style = Type.Small)
        }
    }
}

/** The picture the theme on screen shows behind the library, small; an empty tile without one. */
@Composable
private fun WallpaperThumbnail(file: File?, stamp: Long) {
    val label = stringResource(R.string.theme_wallpaper_thumbnail)
    val bitmap by produceState<ImageBitmap?>(null, file, stamp) {
        value = file?.let { f -> withContext(Dispatchers.IO) { runCatching { thumbnailOf(f) }.getOrNull() } }
    }
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.size(56.dp).clip(shape).background(Oe.Surface2).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) Image(b, contentDescription = null, modifier = Modifier.size(56.dp), contentScale = ContentScale.Crop)
        else Icon(Icons.Image, Oe.Faint, 22.dp)
    }
}

/** [file] decoded at about the thumbnail's size, never the whole picture. */
private fun thumbnailOf(file: File): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 160) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

/** The theme [id]'s name as the theme list shows it. */
private fun themeName(context: Context, id: String, theme: UserTheme?): String = when {
    theme != null -> theme.name
    id == ThemeSlots.DARK -> context.getString(R.string.settings_theme_dark)
    else -> context.getString(R.string.settings_theme_light)
}

/**
 * Takes the picture at [uri] in as the wallpaper of [id]: a built-in or ready-made theme's copy at its readable
 * transparency, or the person's own theme's picture. False when it is not a picture the app can use.
 */
private fun choose(context: Context, id: String, uri: android.net.Uri): Boolean {
    val staging = File(context.cacheDir, "wallpaper-pick").apply { deleteRecursively(); mkdirs() }
    try {
        val raw = File(staging, "picked.tmp")
        val input = context.contentResolver.openInputStream(uri) ?: return false
        input.use { i -> raw.outputStream().use { SkinImport.copyLimited(i, it, ArtImages.MAX_IMPORT_BYTES.toLong()) } }
        if (Wallpapers.holdsOverride(id)) {
            val ready = if (ReadyThemes.isReadyId(id)) ActiveTheme.readyThemes(context).firstOrNull { it.id == id } else null
            val (base, values) = Wallpapers.paintOf(id, ready)
            val walls = ActiveTheme.wallpapers(context)
            if (!walls.put(id, raw, Wallpapers.baseDim(base))) return false
            walls.setDim(id, Wallpapers.readableDim(base, values, averageColor(walls.file(id))))
            return true
        }
        val store = ActiveTheme.store(context)
        // Read the theme again: a save made since Choose… was pressed (a Transparency move) must not be lost.
        val theme = store.get(id) ?: return false
        return Wallpapers.intoTheme(store, theme, raw, File(staging, "staged"), ::averageColor) != null
    } finally {
        staging.deleteRecursively()
    }
}
