package com.openemux.mobile.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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

    /** Takes the still and lays it over the screen; the next frames draw the new theme under it. */
    fun before() {
        val host = activity?.get() ?: return
        val root = host.window?.decorView as? ViewGroup ?: return
        if (!enabled(ValueAnimator.areAnimatorsEnabled(), root.width > 0 && root.height > 0)) return
        val still = runCatching {
            Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        }.getOrNull() ?: return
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
