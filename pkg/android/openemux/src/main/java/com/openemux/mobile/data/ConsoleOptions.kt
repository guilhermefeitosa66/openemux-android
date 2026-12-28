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
    /**
     * The value goes into RetroArch's launch config under [key] ([ConsoleOptions.configKeys]), not into the core
     * options file: a port's controller type (issue 1511).
     */
    val config: Boolean = false,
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

    /**
     * The Wii's controller (issue 1511): the port device `dolphin` gives player 1 ([WiiController]). Automatic by
     * default, which gives each game the simplest controller it takes ([WiiGames], issue 1519) and the games it does not
     * list the Wii Remote and Nunchuk; the touch skin's buttons press what their labels say on each of them. A game's own
     * choice, made in game, comes first (RomMeta.wiiController).
     */
    val WII_CONTROLLER = ConsoleOption(
        "input_libretro_device_p1", Console.WII, "dolphin", R.string.console_option_wii_controller, R.string.console_option_wii_controller_desc,
        listOf(
            WiiController.AUTO to R.string.console_option_wii_auto,
            WiiController.NUNCHUK to R.string.console_option_wii_nunchuk,
            WiiController.SIDEWAYS to R.string.console_option_wii_sideways,
            WiiController.REMOTE to R.string.console_option_wii_remote,
            WiiController.CLASSIC to R.string.console_option_wii_classic,
            WiiController.GAMECUBE to R.string.console_option_wii_gamecube,
        ),
        WiiController.AUTO,
        config = true,
    )

    val ALL = listOf(GB_COLORS, DC_THREADED, WII_CONTROLLER)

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
        // PokeMini (issue 1512): its default 4x picture carries its own dot-matrix grid, and the console's "dot" shader
        // would lay a second one over it. At 1x the core sends the 96 x 64 LCD as it is and turns its filter off, so
        // the shader draws the grid, as on the Game Boy.
        (Console.POKEMINI to "pokemini") to mapOf("pokemini_video_scale" to "1x"),
    )

    /** The core options file's lines for a game of [console] played with [core], from the console's saved [values]. */
    fun lines(console: Console, core: String, values: Map<String, String>): String =
        of(console).filter { it.core == core && !it.config }.joinToString("") { "${it.key} = \"${it.valid(values[it.key])}\"\n" } +
            FIXED[console to core].orEmpty().entries.joinToString("") { (key, value) -> "$key = \"$value\"\n" }

    /**
     * The launch config's keys for a game of [console] played with [core] ([ConsoleOption.config]), from [values]; the
     * Wii's controller resolved for the game whose id is [gameId] and whose own choice is [choice] ([wiiDevice]).
     */
    fun configKeys(console: Console, core: String, values: Map<String, String>, gameId: String? = null, choice: String? = null): Map<String, String> =
        of(console).filter { it.core == core && it.config }.associate { it.key to resolve(it, values, gameId, choice) }

    /**
     * The device [console]'s player 1 holds on [core] for the game whose id is [gameId]: the game's own [choice] (made in
     * game, issue 1519) when it is a device, else the Controller option in [values], Automatic resolved for the game
     * ([WiiController.device]); null for any other console or core.
     */
    fun wiiDevice(console: Console, core: String, values: Map<String, String>, gameId: String?, choice: String? = null): String? =
        if (console == Console.WII && core == WiiController.CORE) resolve(WII_CONTROLLER, values, gameId, choice) else null

    /** The Controller [choice] a Wii game plays with: its own when it has one (a device or Automatic), else the console's. */
    fun wiiChoice(values: Map<String, String>, choice: String?): String =
        choice?.takeIf { it == WiiController.AUTO || it in WiiController.DEVICES } ?: WII_CONTROLLER.valid(values[WII_CONTROLLER.key])

    private fun resolve(option: ConsoleOption, values: Map<String, String>, gameId: String?, choice: String?): String =
        if (option === WII_CONTROLLER) WiiController.device(wiiChoice(values, choice), gameId) else option.valid(values[option.key])

    /**
     * How the Wii Remote points (issue 1511): `dolphin_ir_mode` takes the right stick or the pointer, never both
     * (Input.cpp), so it follows the controls at launch. With the [gamepad] layout the right stick, absolute (the
     * core's "1"); on the touch skin the pointer (its "2"), which RetroArch's overlay pointer fills with the touches
     * that miss a control, as for the DS's touch screen. The right stick points only while player 1 holds a Wii
     * Remote ([values], the Controller option): a Classic Controller's right stick is its own, so it keeps the pointer.
     * Empty for any other console or core.
     */
    fun pointerLines(
        console: Console, core: String, gamepad: Boolean, values: Map<String, String> = emptyMap(), gameId: String? = null, choice: String? = null,
    ): String {
        val device = wiiDevice(console, core, values, gameId, choice) ?: return ""
        return "dolphin_ir_mode = \"${pointerMode(gamepad, device)}\"\n"
    }

    /** `dolphin_ir_mode` for [device] ([pointerLines]): the right stick ("1") on a gamepad holding a Wii Remote, else the pointer ("2"). */
    fun pointerMode(gamepad: Boolean, device: String): String = if (gamepad && device in WiiController.REMOTES) "1" else "2"
}
