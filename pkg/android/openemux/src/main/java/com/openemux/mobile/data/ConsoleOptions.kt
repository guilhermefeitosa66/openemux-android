package com.openemux.mobile.data

import androidx.annotation.StringRes
import com.retroarch.R

/**
 * Core options a console's settings offer (issue 1146): the desktop's per-console core options for the same
 * consoles. Each applies only while the console plays with [core]; the value is written to the core options file
 * at launch ([lines]), and nothing is written while the setting is at its default but the default itself.
 */
data class ConsoleOption(
    val key: String,
    val console: Console,
    val core: String,
    @StringRes val label: Int,
    @StringRes val description: Int,
    /** The core's value and the name shown for it, in the order shown. */
    val choices: List<Pair<String, Int>>,
    val default: String,
) {
    fun valid(value: String?): String = value?.takeIf { v -> choices.any { it.first == v } } ?: default
}

object ConsoleOptions {
    /**
     * Game Boy colors (the desktop's issue 1134): original Game Boy games in color with Gambatte's colorization. The
     * internal and custom palettes are left out, as on the desktop: they need a second setting.
     */
    val GB_COLORS = ConsoleOption(
        "gambatte_gb_colorization", Console.GB, "gambatte", R.string.console_option_gb_colors, R.string.console_option_gb_colors_desc,
        listOf(
            "disabled" to R.string.console_option_gb_colors_off,
            "auto" to R.string.console_option_gb_colors_auto,
            "GBC" to R.string.console_option_gb_colors_gbc,
            "SGB" to R.string.console_option_gb_colors_sgb,
        ),
        "disabled",
    )

    /**
     * Flycast's threaded rendering (the desktop's issue 1141): on by default, as Flycast ships it, for speed; off makes
     * save states more reliable, as RetroAchievements' notes advise.
     */
    val DC_THREADED = ConsoleOption(
        "reicast_threaded_rendering", Console.DC, "flycast", R.string.console_option_dc_threaded, R.string.console_option_dc_threaded_desc,
        listOf("enabled" to R.string.console_option_on, "disabled" to R.string.console_option_off),
        "enabled",
    )

    val ALL = listOf(GB_COLORS, DC_THREADED)

    /** The options [console]'s settings show. */
    fun of(console: Console): List<ConsoleOption> = ALL.filter { it.console == console }

    /**
     * Options a feature needs, not a preference: written for every launch of the console on that core, whatever its
     * settings say. One Dreamcast memory card per game (issue 1260, [VmuCards]).
     */
    val FIXED: Map<Pair<Console, String>, Map<String, String>> = mapOf(
        (Console.DC to Dreamcast.CORE) to mapOf(Dreamcast.OPTION to Dreamcast.VALUE),
        // Azahar (issue 1391): the right stick is the New 3DS's C-stick alone, so R3 is free to step the screen
        // layout as on the DS (its default also drives a touch pointer with it, R3 touching); and the GL driver
        // every other console plays on, where Auto would ask RetroArch for Vulkan under the skin.
        (Console.N3DS to "azahar") to mapOf("citra_analog_function" to "c_stick", "citra_graphics_api" to "OpenGL"),
        // pcsx2 (issue 1414): its "Auto" renderer follows the context RetroArch prefers, and Vulkan or paraLLEl-GS would
        // take the picture off the GL driver every other console plays on (overlays, shaders, screenshots).
        (Console.PS2 to "pcsx2") to mapOf("pcsx2_renderer" to "OpenGL"),
    )

    /** The core options file's lines for a game of [console] played with [core], from the console's saved [values]. */
    fun lines(console: Console, core: String, values: Map<String, String>): String =
        of(console).filter { it.core == core }.joinToString("") { "${it.key} = \"${it.valid(values[it.key])}\"\n" } +
            FIXED[console to core].orEmpty().entries.joinToString("") { (key, value) -> "$key = \"$value\"\n" }
}
