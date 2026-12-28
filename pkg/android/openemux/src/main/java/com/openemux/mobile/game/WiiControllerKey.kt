package com.openemux.mobile.game

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the Wii controller button sits over a game (issue 1519; moved by the maintainer's QA): right under the skin's
 * menu key, the menu key's own size, read from the skin's overlay config. The bundled Wii packages draw a Controller
 * key there (tools/skins/Skin.dc.html, controllerKey; their build keeps it clear of every control) and the button
 * only takes its touches; on any other overlay the button draws the key itself, under the menu key when that covers no
 * control and not the game, else beside it, and in the window's top right corner when the overlay has no menu key.
 */
object WiiControllerKey {
    /** A key's box as the overlay config gives it: its centre and half its size, in fractions of the window. */
    data class Key(val x: Float, val y: Float, val halfW: Float, val halfH: Float)

    /** A box in the window, in pixels. */
    data class Box(val left: Int, val top: Int, val width: Int, val height: Int)

    /**
     * The button's window [hit] (the key's box grown to a touch target's size around it), the [key] drawn inside it,
     * relative to [hit], and whether it is [under] the menu key.
     */
    data class Place(val hit: Box, val key: Box, val under: Boolean)

    /** The gap between the menu key and the button, in the menu key's heights: the engine's CONTROLLER_GAP. */
    const val GAP = 0.25f

    /**
     * The file a skin's folder holds when its package drew the Controller key under the menu key (launch/GameSkin.kt):
     * the names of the overlays that have it, one a line (not the tabletop or gamepad pages added after the package).
     */
    const val DRAWN_MARK = "wii_controller_key"

    private const val MENU = "menu_toggle"

    /** A desc that takes no touch: an image (a panel, a stick's arrow, a D-pad's base) or the anchor key's. */
    private const val NOTHING = "nul"

    /**
     * The menu key of the overlay named [overlay] in [cfg] (OverlayWriter's lines: `overlayN_name`, then
     * `overlayN_descM = "bind,x,y,shape,halfW,halfH"`), or null when that overlay has none or is not there.
     */
    fun menuKey(cfg: String, overlay: String?): Key? = descs(cfg, overlay).firstOrNull { it.bind == MENU }?.key

    /**
     * The controls of the overlay named [overlay] in [cfg] but its menu key, as they are touched: what the button must
     * not cover. Images that take no touch and a button's pressed look (`_lit_by = "press"`) are left out.
     */
    fun otherKeys(cfg: String, overlay: String?): List<Key> =
        descs(cfg, overlay).filter { it.bind != MENU && it.bind != NOTHING && !it.press }.map { it.key }

    /**
     * Where the overlay named [overlay] in [cfg] draws the game (`overlayN_viewport`, GL's x, y from the bottom, width
     * and height), as a [Key]; null when it says nothing.
     */
    fun picture(cfg: String, overlay: String?): Key? {
        val index = index(cfg, overlay) ?: return null
        val m = Regex("""^overlay${index}_viewport = "([^"]*)"$""", RegexOption.MULTILINE).find(cfg) ?: return null
        val p = m.groupValues[1].split(',').map { it.trim().toFloatOrNull() ?: return null }
        if (p.size != 4) return null
        return Key(p[0] + p[2] / 2, 1f - p[1] - p[3] / 2, p[2] / 2, p[3] / 2)
    }

    /** The overlays a skin folder's [mark] ([DRAWN_MARK]'s text) says have the Controller key drawn. */
    fun drawnOverlays(mark: String?): Set<String> = mark?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    private data class Desc(val bind: String, val key: Key, val press: Boolean)

    private fun index(cfg: String, overlay: String?): String? =
        Regex("""^overlay(\d+)_name = "(.*)"$""", RegexOption.MULTILINE).findAll(cfg)
            .firstOrNull { overlay == null || it.groupValues[2] == overlay }?.groupValues?.get(1)

    private fun descs(cfg: String, overlay: String?): List<Desc> {
        val index = index(cfg, overlay) ?: return emptyList()
        val pressed = Regex("""^overlay${index}_desc(\d+)_lit_by = "press"$""", RegexOption.MULTILINE).findAll(cfg)
            .map { it.groupValues[1] }.toSet()
        return Regex("""^overlay${index}_desc(\d+) = "([^,"]*),([^"]*)"$""", RegexOption.MULTILINE).findAll(cfg).mapNotNull { m ->
            val parts = m.groupValues[3].split(',')
            if (parts.size < 5) return@mapNotNull null
            val x = parts[0].trim().toFloatOrNull() ?: return@mapNotNull null
            val y = parts[1].trim().toFloatOrNull() ?: return@mapNotNull null
            val hw = parts[3].trim().toFloatOrNull() ?: return@mapNotNull null
            val hh = parts[4].trim().toFloatOrNull() ?: return@mapNotNull null
            Desc(m.groupValues[2], Key(x, y, hw, hh), m.groupValues[1] in pressed)
        }.toList()
    }

    /**
     * The button's place in a window [w] by [h] pixels for the menu key [key] (null: none). [drawn]: the skin drew the
     * Controller key under it, and the button goes there. Otherwise under it unless that leaves the window, covers one
     * of [others] or the game's [picture]; then beside it, on its left or, off the window there, its right. With no menu
     * key, a [min]-pixel square [gap] pixels from the window's top right corner. The touches are taken over [min]
     * pixels at least each way, around the key.
     */
    fun place(key: Key?, others: List<Key>, picture: Key?, w: Int, h: Int, min: Int, gap: Int, drawn: Boolean): Place {
        if (key == null) {
            val box = Box(max(0, w - gap - min), gap, min, min)
            return Place(box, Box(0, 0, min, min), under = false)
        }
        val kw = 2 * key.halfW * w
        val kh = 2 * key.halfH * h
        val left = key.x * w - kw / 2
        val top = key.y * h - kh / 2
        val below = Rect(left, top + kh + GAP * kh, kw, kh)
        fun covers(o: Key) = below.overlaps(Rect((o.x - o.halfW) * w, (o.y - o.halfH) * h, 2 * o.halfW * w, 2 * o.halfH * h))
        val fits = drawn || (below.top + below.height <= h + EPS && others.none(::covers) && picture?.let(::covers) != true)
        val at = when {
            fits -> below
            left - kw - GAP * kh >= 0 -> Rect(left - kw - GAP * kh, top, kw, kh)
            else -> Rect(left + kw + GAP * kh, top, kw, kh)
        }
        val width = kw.roundToInt()
        val height = kh.roundToInt()
        val x = at.left.roundToInt().coerceIn(0, max(0, w - width))
        val y = at.top.roundToInt().coerceIn(0, max(0, h - height))
        // The touch target around the key, kept inside the window.
        val hw = max(width, min).coerceAtMost(max(width, w))
        val hh = max(height, min).coerceAtMost(max(height, h))
        val hx = (x - (hw - width) / 2).coerceIn(0, max(0, w - hw))
        val hy = (y - (hh - height) / 2).coerceIn(0, max(0, h - hh))
        return Place(Box(hx, hy, hw, hh), Box(x - hx, y - hy, width, height), under = fits)
    }

    private data class Rect(val left: Float, val top: Float, val width: Float, val height: Float) {
        /** Edges that meet do not overlap: half a pixel of rounding is let through. */
        fun overlaps(o: Rect): Boolean =
            left < o.left + o.width - EPS && o.left < left + width - EPS && top < o.top + o.height - EPS && o.top < top + height - EPS
    }

    private const val EPS = 0.5f
}
