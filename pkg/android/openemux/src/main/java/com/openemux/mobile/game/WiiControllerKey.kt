package com.openemux.mobile.game

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the Wii controller button sits over a game (issue 1519; moved by the maintainer's QA): right under the skin's
 * menu key, the menu key's own size, read from the skin's overlay config. The bundled Wii packages draw a Controller
 * key there (tools/skins/Skin.dc.html, controllerKey) and keep the room free; on a skin of the player's own with a key
 * there, or no room, the button goes beside the menu key, and in the window's top right corner when the overlay shown
 * has no menu key.
 */
object WiiControllerKey {
    /** A key's box as the overlay config gives it: its centre and half its size, in fractions of the window. */
    data class Key(val x: Float, val y: Float, val halfW: Float, val halfH: Float)

    /** The button's box in the window, in pixels. */
    data class Place(val left: Int, val top: Int, val width: Int, val height: Int)

    /** The gap between the menu key and the button, in the menu key's heights: the engine's CONTROLLER_GAP. */
    const val GAP = 0.25f

    /**
     * The file a skin's folder holds when its package drew the Controller key under the menu key (launch/GameSkin.kt):
     * the button then only takes the touches, over the key's own picture.
     */
    const val DRAWN_MARK = "wii_controller_key"

    private const val MENU = "menu_toggle"

    /**
     * The menu key of the overlay named [overlay] in [cfg] (OverlayWriter's lines: `overlayN_name`, then
     * `overlayN_descM = "bind,x,y,shape,halfW,halfH"`), or null when that overlay has none or is not there.
     */
    fun menuKey(cfg: String, overlay: String?): Key? = descs(cfg, overlay).firstOrNull { it.first == MENU }?.second

    /** Every key of the overlay named [overlay] in [cfg] but its menu key: what the button must not cover. */
    fun otherKeys(cfg: String, overlay: String?): List<Key> = descs(cfg, overlay).filter { it.first != MENU }.map { it.second }

    private fun descs(cfg: String, overlay: String?): List<Pair<String, Key>> {
        val index = Regex("""^overlay(\d+)_name = "(.*)"$""", RegexOption.MULTILINE).findAll(cfg)
            .firstOrNull { overlay == null || it.groupValues[2] == overlay }?.groupValues?.get(1) ?: return emptyList()
        return Regex("""^overlay${index}_desc\d+ = "([^,"]*),([^"]*)"$""", RegexOption.MULTILINE).findAll(cfg).mapNotNull { m ->
            val parts = m.groupValues[2].split(',')
            if (parts.size < 5) return@mapNotNull null
            val x = parts[0].trim().toFloatOrNull() ?: return@mapNotNull null
            val y = parts[1].trim().toFloatOrNull() ?: return@mapNotNull null
            val hw = parts[3].trim().toFloatOrNull() ?: return@mapNotNull null
            val hh = parts[4].trim().toFloatOrNull() ?: return@mapNotNull null
            m.groupValues[1] to Key(x, y, hw, hh)
        }.toList()
    }

    /**
     * The button's place in a window [w] by [h] pixels for the menu key [key] (null: none): under it at its size, unless
     * that leaves the window or covers one of [others]; then beside it, on its left or, off the window there, its right.
     * With no menu key, a [min]-pixel square [gap] pixels from the window's top right corner.
     */
    fun place(key: Key?, others: List<Key>, w: Int, h: Int, min: Int, gap: Int): Place {
        if (key == null) return Place(max(0, w - gap - min), gap, min, min)
        val kw = 2 * key.halfW * w
        val kh = 2 * key.halfH * h
        val left = key.x * w - kw / 2
        val top = key.y * h - kh / 2
        val below = Rect(left, top + kh + GAP * kh, kw, kh)
        val fits = below.top + below.height <= h + EPS && others.none { o ->
            below.overlaps(Rect((o.x - o.halfW) * w, (o.y - o.halfH) * h, 2 * o.halfW * w, 2 * o.halfH * h))
        }
        val at = when {
            fits -> below
            left - kw - GAP * kh >= 0 -> Rect(left - kw - GAP * kh, top, kw, kh)
            else -> Rect(left + kw + GAP * kh, top, kw, kh)
        }
        val width = kw.roundToInt()
        val height = kh.roundToInt()
        return Place(
            at.left.roundToInt().coerceIn(0, max(0, w - width)),
            at.top.roundToInt().coerceIn(0, max(0, h - height)),
            width, height,
        )
    }

    private data class Rect(val left: Float, val top: Float, val width: Float, val height: Float) {
        /** Edges that meet do not overlap: half a pixel of rounding is let through. */
        fun overlaps(o: Rect): Boolean =
            left < o.left + o.width - EPS && o.left < left + width - EPS && top < o.top + o.height - EPS && o.top < top + height - EPS
    }

    private const val EPS = 0.5f
}
