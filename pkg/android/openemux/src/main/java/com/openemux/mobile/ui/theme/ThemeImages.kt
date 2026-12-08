package com.openemux.mobile.ui.theme

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.openemux.mobile.data.ArtImages
import com.openemux.mobile.data.theme.BackgroundShapes
import com.openemux.mobile.data.theme.ThemeBlur
import com.openemux.mobile.data.theme.ThemeFit
import com.openemux.mobile.data.theme.ThemeImage
import com.openemux.mobile.data.theme.ThemeImageCodec
import com.openemux.mobile.ui.BackgroundPref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Pictures picked for a theme become its own JPEG copy, no larger than [ArtImages.MAX_SIDE] (issue 1018). */
object AndroidThemeCodec : ThemeImageCodec {
    override fun reencode(input: File, output: File): Boolean {
        if (!input.isFile || input.length() > ArtImages.MAX_IMPORT_BYTES) return false
        val decoded = ArtImages.decode(input) ?: return false
        // JPEG has no alpha: a transparent picture goes onto white first, not onto black.
        val bitmap = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(decoded, 0f, 0f, null) }
        decoded.recycle()
        return try {
            output.parentFile?.mkdirs()
            FileOutputStream(output).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        } finally {
            bitmap.recycle()
        }
    }
}

/**
 * The mean color of the picture in [file], opaque, or null when it cannot be read: what the wallpaper's readable
 * transparency is measured against (issue 1261). Decoded small, off the main thread.
 */
fun averageColor(file: File): Int? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 64) sample *= 2
    val small = android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    return try {
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        com.openemux.mobile.data.theme.WallpaperColor.average(pixels)
    } finally {
        small.recycle()
    }
}

/** Decoded and blurred pictures, by file, its date and the blur: made once, off the main thread. */
private val prepared = LruCache<String, ImageBitmap>(4)

private fun prepare(file: File, blur: Float): ImageBitmap? {
    val key = "${file.path}|${file.lastModified()}|$blur"
    prepared.get(key)?.let { return it }
    val decoded = ArtImages.decode(file) ?: return null
    val bitmap = if (blur <= 0f) decoded else {
        val side = maxOf(decoded.width, decoded.height)
        val scale = minOf(1f, ThemeBlur.WORK_SIDE.toFloat() / side)
        val small = Bitmap.createScaledBitmap(decoded, maxOf(1, (decoded.width * scale).toInt()), maxOf(1, (decoded.height * scale).toInt()), true)
        if (small !== decoded) decoded.recycle()
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        // The blur is in dp of the screen; on a phone the picture spans about 400 dp across.
        val radius = ThemeBlur.workRadius(blur, 1f, maxOf(small.width, small.height), 400f)
        val out = Bitmap.createBitmap(ThemeBlur.blur(pixels, small.width, small.height, radius), small.width, small.height, Bitmap.Config.ARGB_8888)
        small.recycle()
        out
    }
    return bitmap.asImageBitmap().also { prepared.put(key, it) }
}

/**
 * [image] of the theme in [folder] behind [content], dimmed toward [dimTo] so text on it stays readable. Nothing when
 * the theme has no picture there, it cannot be read, or the person turned "Background picture" off (issue 1146).
 * A ready-made theme's picture comes in three shapes: the one closest to this area's is drawn
 * ([BackgroundShapes.pick]), so it stays sharp and whole in portrait, landscape and on a tablet. [preview] draws it
 * as the theme has it, whatever the person's setting (the editor's and the picker's previews). [stamp] changes when a
 * picture is replaced under the same name (a new wallpaper, issue 1261), so it is read again.
 */
@Composable
fun ThemeBackdrop(
    image: ThemeImage?, folder: File?, dimTo: Color, modifier: Modifier = Modifier, preview: Boolean = false,
    stamp: Long = 0L, content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        val shown = preview || BackgroundPref.visible
        val w = constraints.maxWidth.takeIf { constraints.hasBoundedWidth }?.toFloat() ?: 0f
        val h = constraints.maxHeight.takeIf { constraints.hasBoundedHeight }?.toFloat() ?: 0f
        // The shape is what matters, not the size: rounded so a few pixels of change never pick again.
        val shape = if (w > 0f && h > 0f) Math.round(w / h * 20f) else 0
        val file = remember(image?.path, folder, shape, shown, stamp) {
            if (image != null && folder != null && shown) {
                val path = if (image.fit == ThemeFit.TILE) image.path else BackgroundShapes.pick(image.path, w, h) { File(folder, it).isFile }
                File(folder, path)
            } else null
        }
        val bitmap by produceState<ImageBitmap?>(null, file, image?.blur, stamp) {
            value = file?.let { f -> withContext(Dispatchers.IO) { runCatching { prepare(f, image!!.blur) }.getOrNull() } }
        }
        val b = bitmap
        if (image != null && b != null && shown) {
            when (image.fit) {
                ThemeFit.TILE -> {
                    val brush = remember(b) { ShaderBrush(ImageShader(b, TileMode.Repeated, TileMode.Repeated)) }
                    Box(Modifier.fillMaxSize().drawBehind { drawRect(brush) })
                }
                else -> Image(
                    b, contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = if (image.fit == ThemeFit.CONTAIN) ContentScale.Fit else ContentScale.Crop,
                )
            }
            val dim = if (preview) image.dim else BackgroundShapes.fadedDim(image.dim, BackgroundPref.strength)
            Box(Modifier.fillMaxSize().drawBehind { drawRect(dimTo.copy(alpha = dim)) })
        }
        content()
    }
}
