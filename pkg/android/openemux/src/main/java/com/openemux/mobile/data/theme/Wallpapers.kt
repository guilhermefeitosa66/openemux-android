package com.openemux.mobile.data.theme

import com.openemux.mobile.data.SkinColorMath
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The person's own picture behind the library, on any theme (issue 1261, the desktop's issue 1235,
 * `core/wallpapers.py`). Where it is kept depends on whose theme it is:
 *
 * - **Built-in Light and Dark and the ready-made themes** are never changed. Their wallpaper is a copy in the
 *   wallpapers folder named after the theme id ([WallpaperStore]), with its transparency beside it, and the library
 *   draws it over the theme as it paints it, so switching away and back finds it again.
 * - **The person's own themes** take the picture into the theme itself ([withPicture]), the way the theme editor
 *   does, so the editor and the library never show two different pictures, and Share carries it.
 *
 * The transparency is the picture's *dim*: how much of the library's color is laid over it, 0–90 % in 5 % steps
 * (the theme format's own range for `library_image_dim`). A new wallpaper starts at [readableDim], the lowest dim at
 * which the theme's text still reads at WCAG AA over the picture's average color; the person may go below it, and
 * the settings then say the text may be hard to read. Pure: the pictures themselves go through a [ThemeImageCodec].
 */
object Wallpapers {
    /** The transparency slider's step and top, in percent. */
    const val DIM_STEP = 5
    const val DIM_MAX = 90

    /** WCAG AA for body text. */
    const val READABLE_CONTRAST = 4.5

    /** Whether [id]'s wallpaper is kept apart from the theme: built-in Light and Dark and the ready-made themes. */
    fun holdsOverride(id: String?): Boolean = id == ThemeSlots.LIGHT || id == ThemeSlots.DARK || ReadyThemes.isReadyId(id)

    /** Whether [id] is one of the person's own themes, which take the picture in. */
    fun isOwn(id: String?): Boolean = UserTheme.isCustomId(id)

    /** Whether the theme [id] can have a wallpaper at all. */
    fun usable(id: String?): Boolean = holdsOverride(id) || isOwn(id)

    /** [value] as a whole percent on the slider's steps, 0–90; [default] when it is not a number. */
    fun snapDim(value: Double, default: Int = 0): Int {
        if (value.isNaN()) return default
        val clamped = value.coerceIn(0.0, DIM_MAX.toDouble())
        return (clamped / DIM_STEP).roundToInt() * DIM_STEP
    }

    /** The base's own library dim, in percent: what a theme starts from. */
    fun baseDim(base: String): Int = ((ThemeKeys.BY_NAME.getValue("library_image_dim").default(base) as Double) * 100).roundToInt()

    /**
     * The library's color a theme of [base] with [values] lays over its picture: its own, else the page's when the
     * theme changed only that (as `ResolvedTheme` paints it), else the base's.
     */
    fun librarySurface(base: String, values: Map<String, Any>): Int {
        val key = if ("library_bg" !in values && "window_bg" in values) "window_bg" else "library_bg"
        return values[key] as? Int ?: ThemeKeys.BY_NAME.getValue("library_bg").default(base) as Int
    }

    /**
     * The lowest dim (percent) at which the theme's text reads over a picture of [average] color: the dimmed picture
     * is that color moved `dim` of the way to the library's, which is what the backdrop lays over it. The games'
     * names (`text_primary`) must reach WCAG AA; a picture nothing makes readable gets [DIM_MAX]; no average (the
     * picture could not be read), the base's own dim.
     */
    fun readableDim(base: String, values: Map<String, Any>, average: Int?): Int {
        if (average == null) return baseDim(base)
        val surface = librarySurface(base, values)
        val text = values["text_primary"] as? Int ?: ThemeKeys.BY_NAME.getValue("text_primary").default(base) as Int
        for (dim in 0..DIM_MAX step DIM_STEP) {
            val shown = SkinColorMath.mix(average or OPAQUE, surface or OPAQUE, dim / 100f)
            if (SkinColorMath.contrast(text, shown) >= READABLE_CONTRAST) return dim
        }
        return DIM_MAX
    }

    /** The base and values a built-in or a theme paints from: Light and Dark change nothing of their base. */
    fun paintOf(id: String, theme: UserTheme?): Pair<String, Map<String, Any>> = when {
        theme != null -> theme.base to theme.values
        id == ThemeSlots.DARK -> ThemeBase.DARK to emptyMap()
        else -> ThemeBase.LIGHT to emptyMap()
    }

    /** The person's own [theme]'s library dim, in percent. */
    fun themeDim(theme: UserTheme): Int = snapDim(theme.number("library_image_dim") * 100, baseDim(theme.base))

    /** [theme] with [path] (one of its images) as its library picture at [dim] percent, filling the area. */
    fun withPicture(theme: UserTheme, path: String, dim: Int, fit: String? = null): UserTheme {
        var t = theme.copy(values = theme.values + (ThemeKeys.LIBRARY_IMAGE to path)).with("library_image_dim", snapDim(dim.toDouble()) / 100.0)
        if (fit != null) t = t.with("library_image_fit", fit)
        return t
    }

    /** [theme] with its library picture at [dim] percent. */
    fun withDim(theme: UserTheme, dim: Int): UserTheme = theme.with("library_image_dim", snapDim(dim.toDouble()) / 100.0)

    /** [theme] with no library picture: what the reset button does on the person's own theme. */
    fun withoutPicture(theme: UserTheme): UserTheme = theme.without(ThemeKeys.LIBRARY_IMAGE).without("library_image_dim")

    /**
     * Takes [source] in as the library picture of the person's own [theme] in [store], its dim [dim] percent or, when
     * null, the picture's readable one ([averageOf] reads the staged copy's mean color). Null when [source] is not a
     * picture the codec reads; the theme is then left as it was.
     */
    fun intoTheme(
        store: ThemeStore, theme: UserTheme, source: File, staging: File, averageOf: (File) -> Int?, dim: Int? = null, fit: String? = null,
    ): UserTheme? {
        val (path, staged) = store.stage(ThemeKeys.LIBRARY_IMAGE, source, staging) ?: return null
        try {
            val start = dim ?: readableDim(theme.base, theme.values, averageOf(staged))
            return store.save(withPicture(theme, path, start, fit), mapOf(path to staged))
        } finally {
            staged.delete()
        }
    }

    private const val OPAQUE = 0xFF000000.toInt()
}

/**
 * The wallpapers of the themes that are never changed (issue 1261): `<root>/<id>.jpg` for built-in Light and Dark and
 * each ready-made theme, and each one's transparency in `<root>/dims`, one `id=percent` line each. Only an id
 * [Wallpapers.holdsOverride] accepts ever becomes a file name, so nothing read back can point outside [root].
 */
class WallpaperStore(val root: File, private val codec: ThemeImageCodec) {
    /** A wallpaper as it is stored: the picture, its transparency in percent and when it was written. */
    data class Wallpaper(val file: File, val dim: Int, val stamp: Long)

    fun file(id: String): File {
        require(Wallpapers.holdsOverride(id)) { "no wallpaper for $id" }
        return File(root, "$id.jpg")
    }

    private val dimsFile get() = File(root, "dims")

    private fun dims(): Map<String, Int> = try {
        if (!dimsFile.isFile) emptyMap() else dimsFile.readLines().mapNotNull { line ->
            val id = line.substringBefore('=', "").trim()
            val dim = line.substringAfter('=', "").trim().toDoubleOrNull()
            if (Wallpapers.holdsOverride(id) && dim != null) id to Wallpapers.snapDim(dim) else null
        }.toMap()
    } catch (e: IOException) {
        emptyMap()
    }

    private fun writeDims(dims: Map<String, Int>) {
        root.mkdirs()
        val temp = File(root, ".dims.tmp")
        temp.writeText(dims.entries.sortedBy { it.key }.joinToString("") { "${it.key}=${it.value}\n" })
        if (!temp.renameTo(dimsFile)) {
            temp.delete()
            throw IOException("cannot replace $dimsFile")
        }
    }

    /** [id]'s wallpaper, or null: an entry only counts while its picture is there. */
    fun get(id: String?): Wallpaper? {
        if (id == null || !Wallpapers.holdsOverride(id)) return null
        val file = file(id)
        if (!file.isFile) return null
        val base = if (id == ThemeSlots.LIGHT) ThemeBase.LIGHT else ThemeBase.DARK
        return Wallpaper(file, dims()[id] ?: Wallpapers.baseDim(base), file.lastModified())
    }

    /**
     * Copies [source] in as [id]'s wallpaper at [dim] percent; false (nothing changed) when it is not a picture the
     * codec reads. The old picture is replaced only once the new one is written.
     */
    fun put(id: String, source: File, dim: Int): Boolean {
        val target = file(id)
        root.mkdirs()
        val temp = File(root, ".$id.tmp.jpg")
        if (!codec.reencode(source, temp)) {
            temp.delete()
            return false
        }
        // A rename replaces the old picture in one step; only where it cannot is the old one removed first.
        if (!temp.renameTo(target) && !(target.delete() && temp.renameTo(target))) {
            temp.delete()
            throw IOException("cannot replace $target")
        }
        setDim(id, dim)
        return true
    }

    fun setDim(id: String, dim: Int) {
        require(Wallpapers.holdsOverride(id)) { "no wallpaper for $id" }
        writeDims(dims() + (id to Wallpapers.snapDim(dim.toDouble())))
    }

    /** Back to the theme's own picture: the copy and its transparency go. */
    fun clear(id: String) {
        file(id).delete()
        val rest = dims() - id
        if (dims().containsKey(id)) writeDims(rest)
    }
}

/** A picture's mean color, for the wallpaper's readable transparency (issue 1261). */
object WallpaperColor {
    /**
     * The mean of [pixels] (ARGB) as seen, each weighed by how opaque it is, as an opaque color; null when nothing in
     * it is opaque. A see-through picture is drawn over the library's color, so its clear parts say nothing.
     */
    fun average(pixels: IntArray): Int? {
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var weight = 0.0
        for (p in pixels) {
            val a = (p ushr 24) / 255.0
            if (a == 0.0) continue
            r += (p shr 16 and 0xFF) * a
            g += (p shr 8 and 0xFF) * a
            b += (p and 0xFF) * a
            weight += a
        }
        if (weight == 0.0) return null
        fun c(v: Double) = (v / weight).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }
}
