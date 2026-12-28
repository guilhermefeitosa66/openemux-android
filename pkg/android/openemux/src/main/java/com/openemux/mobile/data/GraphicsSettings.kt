package com.openemux.mobile.data

import androidx.annotation.StringRes
import com.retroarch.R

/**
 * What a graphics setting is, in the player's words (issue 1531): every console names it the same way, whatever key its
 * core gives it. The order here is the order the settings are listed in.
 */
enum class GraphicsKind(@StringRes val label: Int, @StringRes val description: Int) {
    RESOLUTION(R.string.graphics_resolution, R.string.graphics_resolution_desc),
    TEXTURE_FILTER(R.string.graphics_texture_filter, R.string.graphics_texture_filter_desc),
    TEXTURE_UPSCALING(R.string.graphics_texture_upscaling, R.string.graphics_texture_upscaling_desc),
    ANISOTROPIC(R.string.graphics_anisotropic, R.string.graphics_anisotropic_desc),
    EDGE_SMOOTHING(R.string.graphics_edge_smoothing, R.string.graphics_edge_smoothing_desc),
    SMOOTH_3D(R.string.graphics_smooth_3d, R.string.graphics_smooth_3d_desc),
    BLENDING(R.string.graphics_blending, R.string.graphics_blending_desc),
    SHADER_COMPILATION(R.string.graphics_shader_compilation, R.string.graphics_shader_compilation_desc),
    WIDESCREEN(R.string.graphics_widescreen, R.string.graphics_widescreen_desc),
    FRAMESKIP(R.string.graphics_frameskip, R.string.graphics_frameskip_desc),
}

/**
 * One value of a graphics setting: [value] in the core's own spelling, and how it is shown: [label], formatted with
 * [arg] when it takes one (a [label] of 0 shows [arg] as it is: a filter's own name, such as xBRZ). A resolution has
 * its [scale] over the console's picture, and [screen] the screen it is good for ("1080p").
 */
data class GraphicsChoice(
    val value: String,
    @StringRes val label: Int,
    val arg: String? = null,
    val scale: Float? = null,
    val screen: String? = null,
)

/**
 * A graphics setting of one core (issue 1531): its [key] and the [choices] we offer, every one read from the core's
 * Android (arm64-v8a) build of 2026-12-28 (`nightly/android/latest`). [default] is the value the core starts with, when
 * the build says it; a setting left at Default writes nothing, so the core's own default applies. [live]: the core
 * applies it while the game runs; the others need a restart. [costly]: higher values cost speed. [armOnly]: the core
 * has it on ARM builds only (PCSX ReARMed's NEON renderer), so it is not offered on an x86 device.
 */
data class GraphicsSetting(
    val kind: GraphicsKind,
    val core: String,
    val key: String,
    val choices: List<GraphicsChoice>,
    val default: String? = null,
    val live: Boolean = false,
    val costly: Boolean = false,
    val armOnly: Boolean = false,
) {
    /** The choice whose value is [value], or null for one we do not offer. */
    fun choice(value: String?): GraphicsChoice? = choices.firstOrNull { it.value == value }
}

object GraphicsSettings {
    private fun res(value: String, scale: Float, screen: String? = null) =
        if (scale == 1f) GraphicsChoice(value, R.string.graphics_value_original, scale = 1f)
        else GraphicsChoice(value, R.string.graphics_value_times, times(scale), scale, screen)

    private fun times(scale: Float) = if (scale % 1f == 0f) scale.toInt().toString() else scale.toString()

    private val OFF_ON = listOf(GraphicsChoice("disabled", R.string.graphics_value_off), GraphicsChoice("enabled", R.string.graphics_value_on))

    private fun named(value: String, name: String = value) = GraphicsChoice(value, 0, name)

    private fun timesOf(value: String, n: String) = GraphicsChoice(value, R.string.graphics_value_times, n)

    /** Dolphin (GameCube, Wii): the core's own labels name the screen each scale is for. */
    private val DOLPHIN = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "dolphin", "dolphin_efb_scale",
            listOf(res("1", 1f), res("2", 2f, "720p"), res("3", 3f, "1080p"), res("4", 4f, "1440p"), res("5", 5f), res("6", 6f, "4K")),
            default = "1", live = true, costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.ANISOTROPIC, "dolphin", "dolphin_max_anisotropy",
            listOf(GraphicsChoice("0", R.string.graphics_value_off), timesOf("1", "2"), timesOf("2", "4"), timesOf("3", "8"), timesOf("4", "16")),
            default = "0", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.SHADER_COMPILATION, "dolphin", "dolphin_shader_compilation_mode",
            listOf(
                GraphicsChoice("0", R.string.graphics_value_shaders_wait),
                GraphicsChoice("1", R.string.graphics_value_shaders_uber),
                GraphicsChoice("2", R.string.graphics_value_shaders_uber_async),
                GraphicsChoice("3", R.string.graphics_value_shaders_skip),
            ),
            default = "0",
        ),
        GraphicsSetting(GraphicsKind.WIDESCREEN, "dolphin", "dolphin_widescreen_hack", OFF_ON, default = "disabled"),
    )

    /** Azahar (3DS): its factor multiplies the top screen's 400 x 240. */
    private val AZAHAR = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "azahar", "citra_resolution_factor",
            listOf(res("1", 1f), res("2", 2f), res("3", 3f, "720p"), res("4", 4f), res("5", 5f, "1080p"), res("6", 6f, "1440p")),
            default = "1", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.TEXTURE_UPSCALING, "azahar", "citra_texture_filter",
            listOf(GraphicsChoice("none", R.string.graphics_value_off)) + listOf("Anime4K", "Bicubic", "ScaleForce", "xBRZ", "MMPX").map { named(it) },
            default = "none", costly = true,
        ),
    )

    /** PCSX2 (PS2): resolution and widescreen marked "(Restart)" by the core itself. */
    private val PCSX2 = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "pcsx2", "pcsx2_upscale_multiplier",
            listOf(res("1x (Native)", 1f), res("2x", 2f, "720p"), res("4x", 4f, "1440p"), res("8x", 8f, "4K")),
            default = "1x (Native)", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.ANISOTROPIC, "pcsx2", "pcsx2_anisotropic_filtering",
            listOf(GraphicsChoice("disabled", R.string.graphics_value_off)) + listOf("2", "4", "8", "16").map { timesOf("${it}x", it) },
            default = "disabled", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.BLENDING, "pcsx2", "pcsx2_blending_accuracy",
            listOf(
                GraphicsChoice("Minimum", R.string.graphics_value_blending_minimum),
                GraphicsChoice("Basic", R.string.graphics_value_blending_basic),
                GraphicsChoice("Medium", R.string.graphics_value_blending_medium),
                GraphicsChoice("High", R.string.graphics_value_blending_high),
                GraphicsChoice("Full", R.string.graphics_value_blending_full),
                GraphicsChoice("Maximum", R.string.graphics_value_blending_maximum),
            ),
            default = "Basic", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.WIDESCREEN, "pcsx2", "pcsx2_widescreen_hint",
            listOf(GraphicsChoice("disabled", R.string.graphics_value_off), GraphicsChoice("enabled (16:9)", R.string.graphics_value_on)),
            default = "disabled",
        ),
    )

    /** PPSSPP (PSP): 480 x 272 times the scale. */
    private val PPSSPP = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "ppsspp", "ppsspp_internal_resolution",
            listOf(
                res("480x272", 1f), res("960x544", 2f), res("1440x816", 3f, "720p"), res("1920x1088", 4f, "1080p"),
                res("2400x1360", 5f), res("2880x1632", 6f, "1440p"), res("3840x2176", 8f, "4K"),
            ),
            default = "480x272", live = true, costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.TEXTURE_FILTER, "ppsspp", "ppsspp_texture_filtering",
            listOf(
                GraphicsChoice("Auto", R.string.graphics_value_auto),
                GraphicsChoice("Nearest", R.string.graphics_value_sharp),
                GraphicsChoice("Linear", R.string.graphics_value_smooth),
                GraphicsChoice("Auto max quality", R.string.graphics_value_auto_best),
            ),
            default = "Auto",
        ),
        GraphicsSetting(
            GraphicsKind.TEXTURE_UPSCALING, "ppsspp", "ppsspp_texture_shader",
            listOf(GraphicsChoice("disabled", R.string.graphics_value_off), named("2xBRZ"), named("4xBRZ"), named("MMPX")),
            default = "disabled", costly = true,
        ),
        GraphicsSetting(GraphicsKind.FRAMESKIP, "ppsspp", "ppsspp_auto_frameskip", OFF_ON, default = "disabled"),
    )

    /** Flycast (Dreamcast): the console draws 640 x 480. */
    private val FLYCAST = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "flycast", "reicast_internal_resolution",
            listOf(res("640x480", 1f), res("1280x960", 2f, "720p"), res("1920x1440", 3f, "1080p"), res("2560x1920", 4f, "1440p"), res("3840x2880", 6f, "4K")),
            default = "640x480", live = true, costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.ANISOTROPIC, "flycast", "reicast_anisotropic_filtering",
            listOf(GraphicsChoice("off", R.string.graphics_value_off)) + listOf("2", "4", "8", "16").map { timesOf(it, it) },
            default = "4", costly = true,
        ),
        GraphicsSetting(GraphicsKind.WIDESCREEN, "flycast", "reicast_widescreen_hack", OFF_ON, default = "disabled"),
    )

    /** Mupen64Plus-Next (N64): its 4:3 size; the console draws 320 x 240, and the core starts at twice that. */
    private val MUPEN = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "mupen64plus_next_gles3", "mupen64plus-43screensize",
            listOf(
                res("320x240", 1f), res("640x480", 2f), res("960x720", 3f, "720p"), res("1280x960", 4f),
                res("1440x1080", 4.5f, "1080p"), res("1920x1440", 6f, "1440p"), res("2880x2160", 9f, "4K"),
            ),
            default = "640x480", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.EDGE_SMOOTHING, "mupen64plus_next_gles3", "mupen64plus-MultiSampling",
            listOf(GraphicsChoice("0", R.string.graphics_value_off)) + listOf("2", "4", "8", "16").map { timesOf(it, it) },
            default = "0", costly = true,
        ),
    )

    /** ParaLLEl N64: its list is built at run time, so no default is read; these sizes are all in the build. */
    private val PARALLEL = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "parallel_n64", "parallel-n64-screensize",
            listOf(res("320x240", 1f), res("640x480", 2f), res("960x720", 3f, "720p"), res("1280x960", 4f)),
            costly = true,
        ),
    )

    /** Beetle PSX HW (PlayStation): the console draws about 320 x 240. */
    private val BEETLE_HW = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "mednafen_psx_hw", "beetle_psx_hw_internal_resolution",
            listOf(res("1x(native)", 1f), res("2x", 2f), res("4x", 4f, "1080p"), res("8x", 8f, "4K")),
            default = "1x(native)", live = true, costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.TEXTURE_FILTER, "mednafen_psx_hw", "beetle_psx_hw_filter",
            listOf(
                GraphicsChoice("nearest", R.string.graphics_value_sharp),
                GraphicsChoice("bilinear", R.string.graphics_value_smooth),
                GraphicsChoice("3-point", R.string.graphics_value_three_point),
                named("SABR"), named("xBR"), named("JINC2"),
            ),
            default = "nearest",
        ),
        GraphicsSetting(
            GraphicsKind.SMOOTH_3D, "mednafen_psx_hw", "beetle_psx_hw_pgxp_mode",
            listOf(GraphicsChoice("disabled", R.string.graphics_value_off), GraphicsChoice("memory only", R.string.graphics_value_on)),
            default = "disabled", costly = true,
        ),
        GraphicsSetting(
            GraphicsKind.WIDESCREEN, "mednafen_psx_hw", "beetle_psx_hw_widescreen_hint",
            listOf(GraphicsChoice("disabled", R.string.graphics_value_off), GraphicsChoice("enabled (16:9)", R.string.graphics_value_on)),
            default = "disabled",
        ),
    )

    /** PCSX ReARMed (PlayStation): its NEON renderer draws at twice the size, on ARM builds only. */
    private val REARMED = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "pcsx_rearmed", "pcsx_rearmed_neon_enhancement_enable",
            listOf(res("disabled", 1f), res("enabled", 2f)),
            default = "disabled", live = true, costly = true, armOnly = true,
        ),
    )

    /** DeSmuME (DS): 256 x 192 times the scale, each screen. */
    private val DESMUME = listOf(
        GraphicsSetting(
            GraphicsKind.RESOLUTION, "desmume", "desmume_internal_resolution",
            listOf(res("256x192", 1f), res("512x384", 2f), res("768x576", 3f), res("1024x768", 4f, "720p"), res("1280x960", 5f), res("1536x1152", 6f, "1080p")),
            default = "256x192", live = true, costly = true,
        ),
    )

    val ALL: List<GraphicsSetting> = DOLPHIN + AZAHAR + PCSX2 + PPSSPP + FLYCAST + MUPEN + PARALLEL + BEETLE_HW + REARMED + DESMUME

    /**
     * The PlayStation core with a Resolution, offered to a game on the software one (Beetle PSX), never switched to on
     * its own: states of one do not load in the other.
     */
    const val PS_HW_CORE = "mednafen_psx_hw"

    /** Whether the device runs ARM code, which [GraphicsSetting.armOnly] settings need. */
    var arm: Boolean = android.os.Build.SUPPORTED_ABIS.orEmpty().any { it.startsWith("arm") }

    /** The settings [core] offers on this device, in [GraphicsKind] order. */
    fun of(core: String): List<GraphicsSetting> =
        ALL.filter { it.core == core && (arm || !it.armOnly) }.sortedBy { it.kind.ordinal }

    /** The [core]'s setting of [kind], if it has one. */
    fun find(core: String, kind: GraphicsKind): GraphicsSetting? = of(core).firstOrNull { it.kind == kind }

    /** Whether [console] has graphics settings with [core], or could have with the PlayStation's hardware core. */
    fun offered(console: Console, core: String): Boolean = of(core).isNotEmpty() || psHardwareOffer(console, core)

    /** Whether [console] on [core] is the PlayStation on its software core, which offers the hardware one. */
    fun psHardwareOffer(console: Console, core: String): Boolean = console == Console.PS && core == "mednafen_psx"

    /**
     * The values a game of [console] plays [core] with: the console's, with the game's own over them. Only keys of
     * [core]'s settings, and only values we offer: anything else (another core's key, a value a newer build wrote) is
     * left out, so it is never written.
     */
    fun values(core: String, console: Map<String, String>, game: Map<String, String>): Map<String, String> =
        of(core).mapNotNull { s -> (game[s.key] ?: console[s.key])?.takeIf { s.choice(it) != null }?.let { s.key to it } }.toMap()

    /** The core options file's lines for those [values]: nothing for a setting left at Default. */
    fun lines(core: String, console: Map<String, String>, game: Map<String, String>): String =
        values(core, console, game).entries.joinToString("") { (key, value) -> "$key = \"$value\"\n" }

    /** [values] without [core]'s keys: what a reset of a game's (or a console's) graphics leaves. */
    fun cleared(core: String, values: Map<String, String>): Map<String, String> {
        val keys = of(core).map { it.key }.toSet()
        return values.filterKeys { it !in keys }
    }

    /**
     * The resolutions *Find the best settings* tries for [core], lowest first: from the console's own up to the first
     * that fills a screen [screenHeight] pixels tall ([GraphicsChoice.screen] read as its height), at most [max], with
     * none left out between them: the test stops at the first that falls short, so a gap would never try one that holds.
     * Empty when the core's Resolution does not apply while the game runs: every candidate would need a restart.
     */
    fun candidates(core: String, screenHeight: Int, max: Int = 4): List<GraphicsChoice> {
        val resolution = find(core, GraphicsKind.RESOLUTION)?.takeIf { it.live } ?: return emptyList()
        val ordered = resolution.choices.filter { it.scale != null }.sortedBy { it.scale }
        val enough = ordered.indexOfFirst { (screenLines(it.screen) ?: 0) >= screenHeight }
        val upTo = if (enough < 0) ordered else ordered.take(enough + 1)
        return upTo.take(max)
    }

    /** The height of a [GraphicsChoice.screen] name. */
    fun screenLines(screen: String?): Int? = when (screen) {
        "720p" -> 720
        "1080p" -> 1080
        "1440p" -> 1440
        "4K" -> 2160
        else -> null
    }
}

/** How graphics values travel to the game in its intent (issue 1531), and the marker a restart leaves for the library. */
object GraphicsExtras {
    /** The file a game asking to be started again leaves in its launch folder ([com.openemux.mobile.launch.GameLauncher.takeRelaunch]). */
    const val RELAUNCH = "relaunch"

    fun encode(values: Map<String, String>): String = org.json.JSONObject(values as Map<*, *>).toString()

    fun decode(text: String?): Map<String, String> = runCatching {
        val json = org.json.JSONObject(text!!)
        json.keys().asSequence().associateWith { json.getString(it) }
    }.getOrDefault(emptyMap())
}
