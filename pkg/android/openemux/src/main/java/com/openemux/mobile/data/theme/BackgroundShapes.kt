package com.openemux.mobile.data.theme

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Sharp, uncropped backgrounds (issue 1146, the desktop's issue 1127). A ready-made theme's picture is rendered at
 * three shapes (tools/gen-ready-themes.py): `library.webp` for a phone in portrait, `library-landscape.webp` and
 * `library-square.webp` for a tablet or an unfolded foldable. The app draws the one whose shape is closest to the
 * area's, so what a cover fit crops away is a few percent at most, and the scene's pieces stay whole.
 */
object BackgroundShapes {
    /** File suffix and width / height of each rendered shape. */
    val SHAPES: List<Pair<String, Float>> = listOf("" to 1080f / 2340f, "-landscape" to 2340f / 1080f, "-square" to 1f)

    /** [path] with the shape's suffix before its extension: `images/library.webp` → `images/library-square.webp`. */
    fun variant(path: String, suffix: String): String {
        if (suffix.isEmpty()) return path
        val dot = path.lastIndexOf('.')
        return if (dot <= path.lastIndexOf('/')) path + suffix else path.substring(0, dot) + suffix + path.substring(dot)
    }

    /**
     * The picture to draw in a [width] x [height] area: the variant of [path] whose shape is closest (in log ratio),
     * among those [exists] finds; [path] itself when the area has no size yet or there are no variants.
     */
    fun pick(path: String, width: Float, height: Float, exists: (String) -> Boolean): String {
        if (width <= 0f || height <= 0f) return path
        val aspect = ln(width / height)
        return SHAPES.map { (suffix, ratio) -> variant(path, suffix) to abs(ln(ratio) - aspect) }
            .filter { (candidate, _) -> candidate == path || exists(candidate) }
            .minByOrNull { it.second }?.first ?: path
    }

    /**
     * The person's "Background picture" strength (0–100) folded into a theme's [dim] (0–1): the picture fades further
     * toward the area's color, never less than the theme's own dim. The desktop's `ui/theming.py:faded_dim`.
     */
    fun fadedDim(dim: Float, strength: Int): Float {
        val s = strength.coerceIn(0, 100)
        val percent = (dim.coerceIn(0f, 1f) * 100f).roundToInt()
        return (100 - (100 - percent) * s / 100f).roundToInt() / 100f
    }
}
