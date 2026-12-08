package com.openemux.mobile.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import java.lang.ref.WeakReference

/**
 * The fade between themes (issue 1146, the desktop's issue 1128): just before a theme changes, a still of the screen
 * is laid over it; the new theme paints underneath, and the still fades out over [FADE_MS]. Picking a theme, and
 * System mode following the phone from light to dark, both go through [before]. Nothing happens when the phone's
 * animations are off, or when there is no screen to take a still of.
 */
object ThemeFade {
    const val FADE_MS = 280L

    private var activity: WeakReference<Activity>? = null

    /** The activity whose screen fades: the library's, while it is shown. */
    fun attach(activity: Activity) {
        this.activity = WeakReference(activity)
    }

    fun detach(activity: Activity) {
        if (this.activity?.get() === activity) this.activity = null
    }

    /** Whether a fade runs at all: the phone's animator scale is not off. */
    fun enabled(animatorsEnabled: Boolean, hasScreen: Boolean): Boolean = animatorsEnabled && hasScreen

    /**
     * A window of its own over the activity's, such as a bottom sheet (issue 1261): the Theme settings open in one on
     * a phone, and a still of the activity's window leaves it out, so the sheet jumped to the new theme while the
     * screen behind it faded. Each one takes a still of its own window and fades it out the same way ([themeFadeLayer]).
     */
    internal class Layer(val view: View) {
        var still by mutableStateOf<ImageBitmap?>(null)
        var fades by mutableIntStateOf(0)
    }

    private val layers = mutableSetOf<Layer>()

    internal fun register(layer: Layer) { layers += layer }
    internal fun unregister(layer: Layer) { layers -= layer }

    private fun stillOf(root: View): Bitmap? = runCatching {
        Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }.getOrNull()

    /** Takes the still and lays it over the screen; the next frames draw the new theme under it. */
    fun before() {
        val host = activity?.get() ?: return
        val root = host.window?.decorView as? ViewGroup ?: return
        if (!enabled(ValueAnimator.areAnimatorsEnabled(), root.width > 0 && root.height > 0)) return
        // The windows over the activity first: their stills are drawn in the same frame as the new theme.
        for (layer in layers.toList()) {
            val window = layer.view.rootView
            if (window.width <= 0 || window.height <= 0) continue
            stillOf(window)?.let { layer.still = it.asImageBitmap(); layer.fades++ }
        }
        val still = stillOf(root) ?: return
        val cover = ImageView(host).apply {
            setImageBitmap(still)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Two frames: one for Compose to recompose with the new theme, one for it to be drawn.
        cover.postOnAnimation {
            cover.postOnAnimation {
                cover.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
                    root.removeView(cover)
                    still.recycle()
                }.start()
            }
        }
    }
}

/**
 * Fades the window this sits in along with the screen when the theme changes (issue 1261): put on the root of a
 * window of its own, such as a bottom sheet. Its still is drawn over it at full strength in the first frame of the new
 * theme, then fades out over [ThemeFade.FADE_MS], as the activity's does.
 */
internal fun Modifier.themeFadeLayer(): Modifier = composed {
    val view = LocalView.current
    val layer = remember(view) { ThemeFade.Layer(view) }
    DisposableEffect(layer) {
        ThemeFade.register(layer)
        onDispose { ThemeFade.unregister(layer) }
    }
    // Full strength while no fade runs, so a new still covers the very first frame of the new theme.
    val alpha = remember { Animatable(1f) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(layer, layer.fades) {
        if (layer.still == null) return@LaunchedEffect
        alpha.snapTo(1f)
        // Two frames, as for the activity: one to recompose with the new theme, one to draw it.
        withFrameNanos {}
        withFrameNanos {}
        alpha.animateTo(0f, tween(ThemeFade.FADE_MS.toInt()))
        layer.still = null
        alpha.snapTo(1f)
    }
    onGloballyPositioned { origin = it.positionInWindow() }.drawWithContent {
        drawContent()
        // The still is of the whole window: placed so its pixels land where they were taken.
        layer.still?.let { drawImage(it, topLeft = Offset(-origin.x, -origin.y), alpha = alpha.value) }
    }
}
