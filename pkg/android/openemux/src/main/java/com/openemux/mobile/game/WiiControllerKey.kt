package com.openemux.mobile.game

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the Wii controller button sits over a game (issue 1519): beside the skin's menu key, read from the skin's
 * overlay config, at the menu key's own size (44 dp at least), on its left, or on its right when the left is off the
 * window; in the window's top right corner when the overlay shown has no menu key (a skin of the player's own).
 */
object WiiControllerKey {
    /** A key's box as the overlay config gives it: its centre and half its size, in fractions of the window. */
    data class Key(val x: Float, val y: Float, val halfW: Float, val halfH: Float)

    /** The button's box in the window, in pixels. */
    data class Place(val left: Int, val top: Int, val size: Int)

    private const val MENU = "menu_toggle"

    /**
     * The menu key of the overlay named [overlay] in [cfg] (OverlayWriter's lines: `overlayN_name`, then
     * `overlayN_descM = "bind,x,y,shape,halfW,halfH"`), or null when that overlay has none or is not there.
     */
    fun menuKey(cfg: String, overlay: String?): Key? {
        val index = Regex("""^overlay(\d+)_name = "(.*)"$""", RegexOption.MULTILINE).findAll(cfg)
            .firstOrNull { overlay == null || it.groupValues[2] == overlay }?.groupValues?.get(1) ?: return null
        val desc = Regex("""^overlay${index}_desc\d+ = "$MENU,([^"]*)"$""", RegexOption.MULTILINE).find(cfg) ?: return null
        val parts = desc.groupValues[1].split(',')
        if (parts.size < 5) return null
        val x = parts[0].trim().toFloatOrNull() ?: return null
        val y = parts[1].trim().toFloatOrNull() ?: return null
        val hw = parts[3].trim().toFloatOrNull() ?: return null
        val hh = parts[4].trim().toFloatOrNull() ?: return null
        return Key(x, y, hw, hh)
    }

    /**
     * The button's place in a window [w] by [h] pixels for the menu key [key] (null: none), [min] pixels at least
     * (44 dp), [gap] pixels from the key and from the window's edges.
     */
    fun place(key: Key?, w: Int, h: Int, min: Int, gap: Int): Place {
        if (key == null) return Place(max(0, w - gap - min), gap, min)
        val size = max(min, (2 * minOf(key.halfW * w, key.halfH * h)).roundToInt())
        val cx = key.x * w
        val cy = key.y * h
        val reach = key.halfW * w + gap + size / 2f
        val left = if (cx - reach - size / 2f >= 0) cx - reach else cx + reach
        return Place(
            (left - size / 2f).roundToInt().coerceIn(0, max(0, w - size)),
            (cy - size / 2f).roundToInt().coerceIn(0, max(0, h - size)),
            size,
        )
    }
}
