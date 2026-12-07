package com.openemux.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Any cartridge colour (issue 1146, the desktop's issue 983): besides the named shells of [CART_COLORS], a colour
 * picked freely is stored as its own lowercase hex, `#rrggbb`, in the same places (a game's or a console's color).
 * No named id starts with `#`, so the two never mix. The shell in a free colour is made at run time from the black
 * and the white shells ([mix]), as the desktop's `cartridge_render.mix_shell`. The palettes are the desktop's and the
 * skin editor's, same ids and hex values.
 */
object CartColors {
    private val CUSTOM = Regex("^#[0-9a-f]{6}$")
    private val INPUT = Regex("^#?([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$")

    /** How many applied free colours are kept, most recent first (the desktop's SAVED_COLORS_MAX). */
    const val SAVED_MAX = 8

    /** The named shells' palette id, then the presets, by id, as the desktop's `PRESET_PALETTES`. */
    const val SHELL = "shell"
    const val SAVED = "saved"
    val PRESETS: List<Pair<String, List<String>>> = listOf(
        "basic" to listOf("#F472B6", "#EF4444", "#F97316", "#FACC15", "#22C55E", "#3B82F6", "#8B5CF6"),
        "dracula" to listOf("#282A36", "#44475A", "#BD93F9", "#FF79C6", "#8BE9FD", "#50FA7B", "#FFB86C"),
        "pastel" to listOf("#FBCFE8", "#FECACA", "#FED7AA", "#FEF08A", "#BBF7D0", "#BFDBFE", "#DDD6FE"),
        "nord" to listOf("#2E3440", "#4C566A", "#88C0D0", "#81A1C1", "#A3BE8C", "#EBCB8B", "#BF616A"),
        "gruvbox" to listOf("#282828", "#504945", "#CC241D", "#D79921", "#98971A", "#458588", "#B16286"),
        "neon" to listOf("#0D0221", "#FF2A6D", "#05D9E8", "#D1F7FF", "#F9C80E", "#7B2FF7", "#01FF89"),
        "earth" to listOf("#3E2C23", "#6B4F3A", "#A47148", "#D4A373", "#E9EDC9", "#CCD5AE", "#606C38"),
        "green-screen" to listOf("#0F380F", "#306230", "#8BAC0F", "#9BBC0F"),
    ).map { (id, colors) -> id to colors.map { it.lowercase() } }

    /** True for a freely picked colour, `#rrggbb`. */
    fun isCustom(id: String?): Boolean = CUSTOM.matches(id.orEmpty().trim().lowercase())

    /** A typed colour as a stored id (`#rrggbb`), or null: with or without `#`, either case, the 3-digit shorthand. */
    fun parseHex(text: String?): String? {
        val digits = INPUT.matchEntire(text.orEmpty().trim())?.groupValues?.get(1)?.lowercase() ?: return null
        return "#" + if (digits.length == 3) digits.map { "$it$it" }.joinToString("") else digits
    }

    /** Whether [id] can be stored as a game's or console's colour: a named shell, or a well-formed free colour. */
    fun storable(id: String?): Boolean = id != null && (CART_COLORS.any { it.id == id } || isCustom(id))

    /** [id] as Share nearby sends it (the desktop takes both): a named shell other than default, or a free colour. */
    fun shareable(id: String?): String? = id?.takeIf { it != "default" && storable(it) }

    /** The colour's 0xAARRGGBB, for its swatch. */
    fun argb(id: String?): Long {
        if (isCustom(id)) return 0xFF000000L or id!!.trim().drop(1).toLong(16)
        val c = cartColorById(id).swatch
        return argbOf(c.red, c.green, c.blue)
    }

    private fun argbOf(r: Float, g: Float, b: Float): Long =
        0xFF000000L or ((r * 255 + 0.5f).toLong() shl 16) or ((g * 255 + 0.5f).toLong() shl 8) or (b * 255 + 0.5f).toLong()

    private fun rgb(argb: Long) = intArrayOf(((argb shr 16) and 0xFF).toInt(), ((argb shr 8) and 0xFF).toInt(), (argb and 0xFF).toInt())

    /** Per channel, how far from the black shell's swatch toward the white one's [hex] sits (below 0 or above 1 allowed). */
    fun mixFactors(hex: String): FloatArray {
        val target = rgb(argb(hex))
        val floor = rgb(argb("black"))
        val ceiling = rgb(argb("white"))
        return FloatArray(3) { (target[it] - floor[it]).toFloat() / (ceiling[it] - floor[it]) }
    }

    /**
     * The pixel [dark] (black shell) and [light] (white shell), both 0xAARRGGBB, repainted with [k] from [mixFactors]:
     * each channel `x + k (y − x)`, clamped. The alpha is the black shell's.
     */
    fun mix(dark: Int, light: Int, k: FloatArray): Int {
        var out = dark and 0xFF000000.toInt()
        for (c in 0..2) {
            val shift = 16 - 8 * c
            val x = (dark shr shift) and 0xFF
            val y = (light shr shift) and 0xFF
            val v = Math.round(x + k[c] * (y - x)).coerceIn(0, 255)
            out = out or (v shl shift)
        }
        return out
    }

    /** The palette's colours: the named shells, the saved free colours, or a preset; empty for an unknown id. */
    fun palette(id: String, saved: List<String>): List<String> = when (id) {
        SHELL -> CART_COLORS.filter { it.id != "default" }.map { it.id }
        SAVED -> saved
        else -> PRESETS.firstOrNull { it.first == id }?.second.orEmpty()
    }

    /** [saved] with [id] first, when it is a free colour; at most [SAVED_MAX]. */
    fun remember(saved: List<String>, id: String): List<String> =
        if (!isCustom(id)) saved else (listOf(id) + saved.filter { it != id }).take(SAVED_MAX)
}

/** The free colours applied so far, most recent first, in `cart_colors.json` (as the desktop's `saved_colors`). */
class SavedCartColors(private val file: File) {
    fun load(): List<String> = runCatching {
        val array = JSONObject(file.readText()).optJSONArray("saved_colors") ?: JSONArray()
        (0 until array.length()).mapNotNull { array.optString(it).takeIf(CartColors::isCustom) }.distinct().take(CartColors.SAVED_MAX)
    }.getOrDefault(emptyList())

    fun add(id: String): List<String> {
        val next = CartColors.remember(load(), id)
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject().put("saved_colors", JSONArray(next)).toString())
            tmp.renameTo(file)
        }
        return next
    }
}
