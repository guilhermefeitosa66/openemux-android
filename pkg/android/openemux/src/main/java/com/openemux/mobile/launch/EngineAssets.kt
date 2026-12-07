package com.openemux.mobile.launch

import java.io.File
import java.io.InputStream

/**
 * RetroArch's assets directory (issue 1107): the fonts and icons its glui menu and its notification widgets (the
 * achievement popup among them) draw with. Without them the engine falls back to a monospace system font or its
 * scaled-up 5x10 bitmap, and to blank icon slots.
 *
 * The icons ship in the APK under `retroarch/` (tools/fetch-retroarch-assets.sh, CC BY 4.0); the fonts are the app's
 * own Inter, written where the engine looks for its faces, so the menu and the popup read like the app.
 */
object EngineAssets {
    /** Where the engine looks for each face, under the assets directory, and which of the app's fonts goes there. */
    val FONTS: Map<String, Face> = linkedMapOf(
        "ozone/regular.ttf" to Face.REGULAR,
        "ozone/bold.ttf" to Face.BOLD,
        "glui/font.ttf" to Face.REGULAR,
    )

    /** The folder of the APK's assets that holds the engine's icons. */
    const val ASSET_ROOT = "retroarch"

    enum class Face { REGULAR, BOLD }

    /**
     * Installs the assets into [target], replacing what an older build left: [list] names the children of an APK
     * asset folder (empty for a file), [open] reads an APK asset and [font] one of the app's fonts.
     */
    fun install(target: File, list: (String) -> List<String>, open: (String) -> InputStream, font: (Face) -> InputStream) {
        target.deleteRecursively()
        copyTree(ASSET_ROOT, target, list, open)
        FONTS.forEach { (path, face) -> write(File(target, path)) { font(face) } }
    }

    /** Copies the APK asset [asset] (a file, or a folder and everything under it) to [target]. */
    fun copyTree(asset: String, target: File, list: (String) -> List<String>, open: (String) -> InputStream) {
        val children = list(asset)
        if (children.isEmpty()) {
            write(target) { open(asset) }
            return
        }
        target.mkdirs()
        children.forEach { copyTree("$asset/$it", File(target, it), list, open) }
    }

    private fun write(target: File, source: () -> InputStream) {
        target.parentFile?.mkdirs()
        source().use { input -> target.outputStream().use { input.copyTo(it) } }
    }
}
