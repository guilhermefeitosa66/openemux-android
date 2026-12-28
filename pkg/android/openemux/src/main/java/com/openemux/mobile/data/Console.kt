package com.openemux.mobile.data

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.res.stringResource
import com.retroarch.R

/** Where a core is downloaded from. */
enum class CoreSource {
    /** The libretro buildbot: every core a console offers by default. */
    BUILDBOT,

    /**
     * OpenEmux's own builds (guilhermefeitosa66/openemux-cores), checked against the release's SHA-256
     * ([ExtraCores]); downloaded only when chosen, never by "Download all emulators" (issue 1030).
     */
    OPENEMUX_CORES,
}

data class CoreDef(
    val id: String,
    val name: String,
    @StringRes val description: Int,
    val recommended: Boolean = false,
    val source: CoreSource = CoreSource.BUILDBOT,
    /**
     * Downloaded only when the player asks for it, in the console's settings: never by the first run, "Download all"
     * or a launch. FinalBurn Neo (issue 1146, the desktop's issue 1142), whose license allows non-commercial use only.
     */
    val onRequest: Boolean = false,
    /**
     * The core's file on the buildbot and on the device when it is not `<id>_libretro_android.so`: Azahar's Android
     * build is published as `azahar_libretro.so` (issue 1391).
     */
    val file: String? = null,
) {
    val fileName: String get() = file ?: "${id}_libretro_android.so"

    /** The core's file name without the platform suffix, as its `.info` and openemux-cores' manifest name it. */
    val stem: String get() = "${id}_libretro"
}

/**
 * PokeDaisy's cores, built by openemux-cores: last in their consoles' lists, so never the default. An object of
 * its own, initialised on first use, so [Console] never waits on this file's other top-level values.
 */
object PokeDaisy {
    val GB = CoreDef("pokedaisy_gbc", "PokeDaisy (Game Boy, Game Boy Color)", R.string.data_core_pokedaisy_gb, source = CoreSource.OPENEMUX_CORES)
    val GBA = CoreDef("pokedaisy_gba", "PokeDaisy (Game Boy Advance)", R.string.data_core_pokedaisy_gba, source = CoreSource.OPENEMUX_CORES)
    val DS = CoreDef("pokedaisy_ds", "PokeDaisy (Nintendo DS)", R.string.data_core_pokedaisy_ds, source = CoreSource.OPENEMUX_CORES)
}

/** The attribution PokeDaisy's licence asks for (GPL 3.0 section 7(b)), shown in the licenses. */
const val POKEDAISY_ATTRIBUTION = "Based on PokeDaisy by Lidor Itzhari - https://github.com/lidor30/pokedaisy"
const val POKEDAISY_SOURCE = "https://github.com/lidor30/pokedaisy"

/** [title] is the shader's own name, shown as is; null for "none", whose name is translated. */
data class ShaderDef(val id: String, private val title: String?, val preset: String?) {
    @Composable
    fun name(): String = title ?: stringResource(R.string.data_shader_none)

    fun name(context: Context): String = title ?: context.getString(R.string.data_shader_none)
}

val SHADERS = listOf(
    ShaderDef("none", null, null),
    ShaderDef("dot", "Dot", "handheld/dot.glslp"),
    ShaderDef("sharp", "Sharp Bilinear", "interpolation/sharp-bilinear-simple.glslp"),
    ShaderDef("zfast", "zfast CRT", "crt/zfast-crt.glslp"),
    ShaderDef("geom", "CRT Geom", "crt/crt-geom.glslp"),
)

fun shaderById(id: String?): ShaderDef = SHADERS.firstOrNull { it.id == id } ?: SHADERS[0]

data class CartColor(val id: String, @StringRes val label: Int, val swatch: Color)

/** Same ids and swatches as the desktop's cartridge_colors.py. */
val CART_COLORS = listOf(
    CartColor("default", R.string.data_color_default, Color(0xFF3A3A40)),
    CartColor("black", R.string.data_color_black, Color(0xFF26262A)),
    CartColor("white", R.string.data_color_white, Color(0xFFE8E4DA)),
    CartColor("red", R.string.data_color_red, Color(0xFFB23A34)),
    CartColor("orange", R.string.data_color_orange, Color(0xFFCC7A29)),
    CartColor("yellow", R.string.data_color_yellow, Color(0xFFD9A81F)),
    CartColor("green", R.string.data_color_green, Color(0xFF3F8C5B)),
    CartColor("teal", R.string.data_color_teal, Color(0xFF2C8A8A)),
    CartColor("blue", R.string.data_color_blue, Color(0xFF3167B0)),
    CartColor("purple", R.string.data_color_purple, Color(0xFF7A4FA3)),
    CartColor("pink", R.string.data_color_pink, Color(0xFFBE5289)),
    CartColor("gold", R.string.data_color_gold, Color(0xFFC6A02E)),
    CartColor("clear", R.string.data_color_clear, Color(0xFFB9C0C7)),
)

fun cartColorById(id: String?): CartColor = CART_COLORS.firstOrNull { it.id == id } ?: CART_COLORS[0]

/** Where the label goes inside the frame art, as fractions of the frame. */
data class LabelRect(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * The desktop app's cartridge art: drawable cart_<name>[_color], its aspect and label window. [cover]: the frame is a
 * game case whose clear sleeve shows the box art (the PlayStation 2's DVD case, issue 1414), so its window holds the
 * cover, not a ScreenScraper label: a disc's "label" is the printed face of the disc.
 */
data class CartFrame(val name: String, val aspect: Float, val label: LabelRect, val cover: Boolean = false)

private fun frame(name: String, w: Float, h: Float, x: Float, y: Float, lw: Float, lh: Float) =
    CartFrame(name, w / h, LabelRect(x / w, y / h, lw / w, lh / h))

/** A game case's frame ([CartFrame.cover]): its window shows the box art. */
private fun CartFrame.showingCover() = copy(cover = true)

private fun core(id: String, name: String, @StringRes description: Int) = CoreDef(id, name, description)

/**
 * Same systems, ids, extensions and core order as the desktop's systems.py.
 *
 * The declaration order is the order of every console list in the app (issue 1421, the desktop's issue 1420): grouped
 * by maker in the order players look for them most (Nintendo, Sega, Sony, Arcade, NEC, SNK, Bandai, Atari, then the
 * others), within a maker the home consoles in release order and then the handhelds in release order. A console added
 * later goes into its maker's group at its release position, never at the end. Only the player's own shelf order ([Library.orderedConsoles])
 * differs. Nothing stores [ordinal]: settings, backups, share and netplay all use [id].
 */
enum class Console(
    val id: String,
    val displayName: String,
    val short: String,
    val extensions: Set<String>,
    val artworkDir: String,
    /** Null for consoles shown as box art: discs, and the FDS. */
    val frame: CartFrame?,
    val shelfColor: Color,
    val gameAspect: Float,
    val cores: List<CoreDef>,
    val defaultShader: String,
    val faceButtons: Int,
    val screenScraperId: Int,
) {
    // Nintendo.
    FC(
        "FC", "Nintendo (NES)", "NES", setOf("nes"), "Nintendo_-_Nintendo_Entertainment_System",
        frame("cart_fc", 400f, 449f, 161.68942f, 0f, 186.61885f, 306.46255f),
        Color(0xFF7A2E2E), 4f / 3f,
        listOf(
            core("nestopia", "Nestopia", R.string.data_core_nestopia),
            core("fceumm", "FCEUmm", R.string.data_core_fceumm),
            core("mesen", "Mesen", R.string.data_core_max_accuracy),
        ),
        "geom", 2, 3,
    ),
    FDS(
        "FDS", "Famicom Disk System", "FDS", setOf("fds"), "Nintendo_-_Family_Computer_Disk_System", null,
        Color(0xFF8A3A3A), 4f / 3f,
        listOf(
            core("nestopia", "Nestopia", R.string.data_core_nestopia),
            core("fceumm", "FCEUmm", R.string.data_core_fceumm),
        ),
        "geom", 2, 106,
    ),
    SFC(
        "SFC", "Super Nintendo", "SNES", setOf("sfc", "smc"), "Nintendo_-_Super_Nintendo_Entertainment_System",
        frame("cart_sfc", 400f, 255f, 77.487701f, 1.9874543f, 247.88605f, 112.57095f),
        Color(0xFF4A4757), 4f / 3f,
        listOf(
            CoreDef("snes9x", "Snes9x", R.string.data_core_snes9x, recommended = true),
            CoreDef("bsnes", "bsnes", R.string.data_core_max_accuracy),
        ),
        "geom", 4, 4,
    ),
    N64(
        "N64", "Nintendo 64", "N64", setOf("n64", "z64", "v64"), "Nintendo_-_Nintendo_64",
        frame("cart_n64", 311f, 200f, 88.466187f, 23.273422f, 133.12051f, 153.34576f),
        Color(0xFF2E4A3A), 4f / 3f,
        listOf(
            core("mupen64plus_next_gles3", "Mupen64Plus-Next", R.string.data_core_mupen64plus),
            core("parallel_n64", "ParaLLEl N64", R.string.data_core_parallel_n64),
        ),
        "geom", 4, 14,
    ),
    GC(
        "GC", "Nintendo GameCube", "GC", setOf("iso", "gcm", "ciso", "rvz", "wia"), "Nintendo_-_GameCube", null,
        Color(0xFF4A3A7A), 4f / 3f, listOf(core("dolphin", "Dolphin", R.string.data_core_dolphin)), "geom", 4, 13,
    ),
    /**
     * Nintendo Wii on the GameCube's `dolphin` core (issue 1511), with no BIOS: Dolphin makes its own NAND. Its games
     * show as Wii keep cases with the box art behind the sleeve ([CartFrame.cover]); a disc image that could be either
     * console is told apart by its header ([DiscHeader]).
     */
    WII(
        "WII", "Nintendo Wii", "Wii", setOf("wbfs", "iso", "rvz", "wia", "ciso"), "Nintendo_-_Wii",
        frame("cart_wii", 142f, 200f, 8.4f, 8f, 130.6f, 184f).showingCover(),
        Color(0xFF3E6F8C), 4f / 3f, listOf(core("dolphin", "Dolphin", R.string.data_core_dolphin)), "none", 4, 16,
    ),
    GB(
        "GB", "Game Boy", "GB", setOf("gb"), "Nintendo_-_Game_Boy",
        frame("cart_gb", 177f, 200f, 24.137932f, 59.874607f, 128f, 110f),
        Color(0xFF4F5A3A), 10f / 9f,
        listOf(
            core("gambatte", "Gambatte", R.string.data_core_gambatte),
            core("mgba", "mGBA", R.string.data_core_mgba_gb),
            PokeDaisy.GB,
        ),
        "dot", 2, 9,
    ),
    VB(
        "VB", "Virtual Boy", "VB", setOf("vb", "vboy", "bin"), "Nintendo_-_Virtual_Boy",
        frame("cart_vb", 400f, 383f, 61.333f, 38.667f, 274.667f, 218.667f),
        Color(0xFF6B2626), 384f / 224f, listOf(core("mednafen_vb", "Beetle VB", R.string.data_core_beetle_vb)), "dot", 2, 11,
    ),
    GBC(
        "GBC", "Game Boy Color", "GBC", setOf("gbc"), "Nintendo_-_Game_Boy_Color",
        frame("cart_gbc", 177f, 200f, 24.137932f, 59.874607f, 128f, 110f),
        Color(0xFF5A3A6B), 10f / 9f,
        listOf(
            core("gambatte", "Gambatte", R.string.data_core_gambatte),
            core("mgba", "mGBA", R.string.data_core_mgba_gbc),
            PokeDaisy.GB,
        ),
        "dot", 2, 10,
    ),
    GBA(
        "GBA", "Game Boy Advance", "GBA", setOf("gba"), "Nintendo_-_Game_Boy_Advance",
        frame("cart_gba", 400f, 230f, 52.448154f, 51.132984f, 295.69769f, 152.55803f),
        Color(0xFF3B3486), 3f / 2f,
        listOf(
            CoreDef("mgba", "mGBA", R.string.data_core_mgba, recommended = true),
            CoreDef("gpsp", "gpSP", R.string.data_core_gpsp),
            PokeDaisy.GBA,
        ),
        "dot", 2, 12,
    ),
    // Pokémon Mini (issue 1512): PokeMini, with the free BIOS it has built in (bios.min is optional). Its 96 x 64 LCD.
    POKEMINI(
        "POKEMINI", "Pokémon Mini", "MINI", setOf("min"), "Nintendo_-_Pokemon_Mini",
        frame("cart_pokemini", 180f, 200f, 19f, 17f, 142f, 132f),
        Color(0xFF2F4F86), 3f / 2f, listOf(core("pokemini", "PokeMini", R.string.data_core_pokemini)), "dot", 3, 211,
    ),
    NDS(
        "NDS", "Nintendo DS", "NDS", setOf("nds"), "Nintendo_-_Nintendo_DS",
        frame("cart_nds", 190f, 200f, 23.435738f, 14.144199f, 143.3605f, 158.74608f),
        Color(0xFF4A4A52), 2f / 3f,
        listOf(
            core("desmume", "DeSmuME", R.string.data_core_desmume),
            core("melonds", "melonDS", R.string.data_core_melonds),
            PokeDaisy.DS,
        ),
        "sharp", 4, 15,
    ),
    // Nintendo 3DS (issue 1391): Azahar, Citra's maintained successor, on decrypted dumps only. Its default picture is
    // the two screens one over the other, 400 x 480.
    N3DS(
        "N3DS", "Nintendo 3DS", "3DS", setOf("3ds", "cci", "cxi", "3dsx", "zcci", "zcxi", "z3dsx"), "Nintendo_-_Nintendo_3DS",
        frame("cart_n3ds", 196f, 200f, 21.9f, 20.9f, 142.4f, 157.5f),
        Color(0xFF3A5A8A), 5f / 6f,
        listOf(CoreDef("azahar", "Azahar", R.string.data_core_azahar, file = "azahar_libretro.so")),
        "sharp", 4, 17,
    ),
    // Sega.
    SG1000(
        "SG1000", "SG-1000", "SG-1000", setOf("sg", "bin"), "Sega_-_SG-1000",
        frame("cart_sg1000", 400f, 461f, 38.667f, 6.667f, 324.667f, 261.333f),
        Color(0xFF6B2E2E), 4f / 3f, listOf(core("genesis_plus_gx", "Genesis Plus GX", R.string.data_core_genesis_plus_gx)), "geom", 2, 109,
    ),
    SMS(
        "SMS", "Sega Master System", "SMS", setOf("sms", "bin"), "Sega_-_Master_System_-_Mark_III",
        frame("cart_sms", 295f, 200f, 8.6735439f, 6.7110262f, 276.76068f, 41.951309f),
        Color(0xFF2E4A6B), 4f / 3f,
        listOf(
            core("genesis_plus_gx", "Genesis Plus GX", R.string.data_core_genesis_plus_gx),
            core("gearsystem", "Gearsystem", R.string.data_core_gearsystem),
        ),
        "geom", 2, 2,
    ),
    MD(
        "MD", "Mega Drive", "MD", setOf("md", "gen", "bin", "smd"), "Sega_-_Mega_Drive_-_Genesis",
        frame("cart_md", 295f, 200f, 46.116512f, 4.5005116f, 202.53333f, 166.38126f),
        Color(0xFF26262E), 4f / 3f,
        listOf(
            core("genesis_plus_gx", "Genesis Plus GX", R.string.data_core_accurate_compatible),
            core("picodrive", "PicoDrive", R.string.data_core_lighter),
        ),
        "geom", 4, 1,
    ),
    MCD(
        "MCD", "Mega CD", "SEGA CD", setOf("cue", "chd", "iso"), "Sega_-_Mega-CD_-_Sega_CD", null,
        Color(0xFF2E3A5A), 4f / 3f,
        listOf(
            core("genesis_plus_gx", "Genesis Plus GX", R.string.data_core_genesis_plus_gx),
            core("picodrive", "PicoDrive", R.string.data_core_lighter),
        ),
        "geom", 4, 20,
    ),
    S32X(
        "S32X", "Sega 32X", "32X", setOf("32x", "bin", "md"), "Sega_-_32X",
        frame("cart_s32x", 400f, 263f, 70.000f, 34.667f, 254.667f, 150.667f),
        Color(0xFF5A2E3A), 4f / 3f, listOf(core("picodrive", "PicoDrive", R.string.data_core_picodrive)), "geom", 4, 19,
    ),
    SATURN(
        "SATURN", "Sega Saturn", "SATURN", setOf("cue", "chd", "iso"), "Sega_-_Saturn", null,
        Color(0xFF3A3A4A), 4f / 3f, listOf(core("mednafen_saturn", "Beetle Saturn", R.string.data_core_beetle_saturn)), "geom", 4, 22,
    ),
    /**
     * Sega Dreamcast with Flycast (issue 1146, the desktop's issue 1141): `.gdi` and `.cue` games are a sheet plus its
     * tracks, which follow it; Flycast boots most games with its own BIOS, `dc_boot.bin` is optional.
     */
    DC(
        "DC", "Sega Dreamcast", "DC", setOf("chd", "gdi", "cdi", "cue", "m3u"), "Sega_-_Dreamcast", null,
        Color(0xFF3F4F66), 4f / 3f, listOf(core("flycast", "Flycast", R.string.data_core_flycast)), "none", 4, 23,
    ),
    GG(
        "GG", "Game Gear", "GG", setOf("gg"), "Sega_-_Game_Gear",
        frame("cart_gg", 400f, 403f, 45.333f, 81.333f, 312.667f, 226.667f),
        Color(0xFF2E2E36), 10f / 9f,
        listOf(
            core("genesis_plus_gx", "Genesis Plus GX", R.string.data_core_genesis_plus_gx),
            core("gearsystem", "Gearsystem", R.string.data_core_gearsystem),
        ),
        "dot", 2, 21,
    ),
    // Sony.
    PS(
        "PS", "Sony PlayStation", "PS1", setOf("cue", "chd", "pbp", "iso", "bin"), "Sony_-_PlayStation", null,
        Color(0xFF4A4A5A), 4f / 3f,
        listOf(
            core("mednafen_psx", "Beetle PSX", R.string.data_core_accurate),
            core("pcsx_rearmed", "PCSX ReARMed", R.string.data_core_pcsx_rearmed),
            // Beetle PSX's hardware renderer (issue 1531): the only PlayStation core with a Resolution, offered from a
            // game's Graphics page; never the default, as states of one Beetle do not load in the other.
            core("mednafen_psx_hw", "Beetle PSX HW", R.string.data_core_beetle_psx_hw),
        ),
        "geom", 4, 57,
    ),
    /**
     * PlayStation 2 on LRPS2, the `pcsx2` core (issue 1414): a BIOS of the player's own in `system/pcsx2/bios/`, any
     * file name ([KNOWN_BIOS]). Its games show as DVD cases with the cover behind the sleeve ([CartFrame.cover]).
     */
    PS2(
        "PS2", "PlayStation 2", "PS2", setOf("iso", "chd", "cso", "cue", "bin", "m3u"), "Sony_-_PlayStation_2",
        frame("cart_ps2", 142f, 200f, 8.4f, 8f, 130.6f, 184f).showingCover(),
        Color(0xFF2B3046), 4f / 3f, listOf(core("pcsx2", "PCSX2", R.string.data_core_pcsx2)), "none", 4, 58,
    ),
    PSP(
        "PSP", "Sony PSP", "PSP", setOf("iso", "cso", "pbp"), "Sony_-_PlayStation_Portable", null,
        Color(0xFF26262E), 480f / 272f, listOf(core("ppsspp", "PPSSPP", R.string.data_core_ppsspp)), "sharp", 4, 61,
    ),
    // Arcade.
    /**
     * Arcade games, played with FinalBurn Neo (issue 1146, the desktop's issue 1142). The zip is the game: FinalBurn
     * Neo opens it by its exact name, so it is never extracted, renamed or rewritten ([keepsFiles]). Its titles come
     * from [ArcadeNames]; its BIOS sets stay out of the library. The core is downloaded only on the player's choice.
     */
    ARCADE(
        "ARCADE", "Arcade", "ARCADE", setOf("zip", "7z"), "FBNeo_-_Arcade_Games", null,
        Color(0xFF6B2E4F), 4f / 3f,
        listOf(CoreDef("fbneo", "FinalBurn Neo", R.string.data_core_fbneo, onRequest = true)),
        "geom", 4, 75,
    ),
    // NEC.
    PCE(
        "PCE", "PC Engine", "PCE", setOf("pce", "sgx", "bin"), "NEC_-_PC_Engine_-_TurboGrafx_16",
        frame("cart_pce", 400f, 506f, 52.321f, 175.527f, 295.359f, 286.920f),
        Color(0xFF5A5A62), 4f / 3f, listOf(core("mednafen_pce_fast", "Beetle PCE Fast", R.string.data_core_beetle_pce_fast)), "geom", 2, 31,
    ),
    PCECD(
        "PCECD", "PC Engine CD", "PCE CD", setOf("cue", "chd", "iso"), "NEC_-_PC_Engine_CD_-_TurboGrafx-CD", null,
        Color(0xFF4A4A6B), 4f / 3f,
        listOf(
            core("mednafen_supergrafx", "Beetle SuperGrafx", R.string.data_core_beetle_supergrafx),
            core("mednafen_pce_fast", "Beetle PCE Fast", R.string.data_core_lighter),
        ),
        "geom", 2, 114,
    ),
    // SNK.
    NGP(
        "NGP", "NeoGeo Pocket", "NGP", setOf("ngp", "ngc"), "SNK_-_Neo_Geo_Pocket",
        frame("cart_ngp", 400f, 400f, 42.667f, 103.333f, 315.333f, 171.333f),
        Color(0xFF3A4E6B), 160f / 152f, listOf(core("mednafen_ngp", "Beetle NeoPop", R.string.data_core_beetle_ngp)), "dot", 2, 25,
    ),
    // Bandai.
    WS(
        "WS", "WonderSwan", "WS", setOf("ws", "wsc"), "Bandai_-_WonderSwan",
        frame("cart_ws", 400f, 241f, 14.667f, 32.000f, 370.667f, 136.000f),
        Color(0xFF3A4A4A), 224f / 144f, listOf(core("mednafen_wswan", "Beetle WonderSwan", R.string.data_core_beetle_wswan)), "dot", 4, 45,
    ),
    // Atari.
    A2600(
        "A2600", "Atari 2600", "2600", setOf("a26", "bin", "rom"), "Atari_-_2600",
        frame("cart_a2600", 400f, 476f, 40.000f, 40.645f, 320.000f, 400.000f),
        Color(0xFF6B4A2E), 4f / 3f, listOf(core("stella", "Stella", R.string.data_core_stella)), "geom", 2, 26,
    ),
    A5200(
        "A5200", "Atari 5200", "5200", setOf("a52", "bin", "rom"), "Atari_-_5200",
        frame("cart_a5200", 400f, 368f, 54.667f, 42.667f, 287.333f, 231.333f),
        Color(0xFF5A4A3E), 4f / 3f, listOf(core("atari800", "Atari800", R.string.data_core_atari800)), "geom", 2, 40,
    ),
    A7800(
        "A7800", "Atari 7800", "7800", setOf("a78", "bin"), "Atari_-_7800",
        frame("cart_a7800", 400f, 476f, 40.000f, 40.645f, 320.000f, 400.000f),
        Color(0xFF4E4A58), 4f / 3f, listOf(core("prosystem", "ProSystem", R.string.data_core_prosystem)), "geom", 2, 41,
    ),
    LYNX(
        "LYNX", "Atari Lynx", "LYNX", setOf("lnx"), "Atari_-_Lynx",
        frame("cart_lynx", 400f, 417f, 10.417f, 90.278f, 379.861f, 260.417f),
        Color(0xFF3E4A5E), 160f / 102f, listOf(core("mednafen_lynx", "Beetle Lynx", R.string.data_core_beetle_lynx)), "dot", 2, 28,
    ),
    // Others, in release order.
    O2(
        "O2", "Odyssey²", "O2", setOf("bin", "rom"), "Magnavox_-_Odyssey2",
        frame("cart_o2", 400f, 603f, 34.483f, 168.103f, 327.586f, 331.897f),
        Color(0xFF3A3A3A), 4f / 3f, listOf(core("o2em", "O2EM", R.string.data_core_o2em)), "geom", 2, 104,
    ),
    INTV(
        "INTV", "Intellivision", "INTV", setOf("int", "bin", "rom"), "Mattel_-_Intellivision",
        frame("cart_intv", 400f, 494f, 30.000f, 392.667f, 339.333f, 76.667f),
        Color(0xFF5E4A2E), 4f / 3f, listOf(core("freeintv", "FreeIntv", R.string.data_core_freeintv)), "geom", 2, 115,
    ),
    CV(
        "CV", "ColecoVision", "COLECO", setOf("col", "rom", "bin"), "Coleco_-_ColecoVision",
        frame("cart_cv", 400f, 461f, 47.333f, 22.000f, 301.333f, 309.333f),
        Color(0xFF2E3E5A), 4f / 3f,
        listOf(
            core("bluemsx", "blueMSX", R.string.data_core_bluemsx),
            core("gearcoleco", "Gearcoleco", R.string.data_core_gearcoleco),
        ),
        "geom", 2, 48,
    ),
    VECTREX(
        "VECTREX", "Vectrex", "VECTREX", setOf("vec", "bin"), "GCE_-_Vectrex",
        frame("cart_vectrex", 400f, 391f, 26.000f, 176.667f, 348.000f, 186.000f),
        Color(0xFF2E2E2E), 4f / 5f, listOf(core("vecx", "vecx", R.string.data_core_vecx)), "none", 4, 102,
    );

    /**
     * Whether the console's game files must stay exactly as they are: not extracted, renamed or rewritten, because
     * the core finds them by name (Arcade's ROM sets).
     */
    val keepsFiles: Boolean get() = this == ARCADE

    /**
     * Whether the console's games show a ScreenScraper label: a cartridge frame whose window is for one. A game case
     * ([CartFrame.cover]) and a console with no frame show the box art instead.
     */
    val usesLabels: Boolean get() = frame != null && !frame.cover

    fun core(id: String?): CoreDef = cores.firstOrNull { it.id == id } ?: cores[0]

    /**
     * The shelf card's background and text. Dark: [shelfColor] under white.
     * Light: a pastel of the same hue under ink of that hue (contrast over 7:1);
     * near-gray colors stay near gray.
     */
    fun shelf(dark: Boolean): Pair<Color, Color> {
        if (dark) return shelfColor to Color.White
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(shelfColor.toArgb(), hsl)
        val gray = hsl[1] < 0.1f
        val back = if (gray) hsl[1] * 1.2f else (hsl[1] * 1.6f).coerceIn(0.28f, 1f)
        val ink = if (gray) hsl[1] * 1.2f else (hsl[1] * 1.3f).coerceIn(0.35f, 1f)
        return Color(ColorUtils.HSLToColor(floatArrayOf(hsl[0], back, 0.84f))) to Color(ColorUtils.HSLToColor(floatArrayOf(hsl[0], ink, 0.22f)))
    }

    /** OpenEmu's pixel-art icon, the desktop's (console_icons.py); null shows the abbreviation chip. */
    @get:DrawableRes
    val icon: Int? get() = ICONS[id]

    /** "GBA - Game Boy Advance", for lists that name every console. */
    val fullName: String get() = "$short - $displayName"

    companion object {
        fun byId(id: String?): Console? = entries.firstOrNull { it.id == id }

        /** Every console that takes this extension, most likely first (rom_importer.py). */
        fun forExtension(ext: String): List<Console> {
            val e = ext.lowercase()
            val all = entries.filter { e in it.extensions }
            val preferred = PREFERRED_BY_EXTENSION[e].orEmpty().mapNotNull { byId(it) }.filter { it in all }
            return preferred + (all - preferred.toSet())
        }

        private val ICONS = mapOf(
            "A2600" to R.drawable.console_a2600,
            "A5200" to R.drawable.console_a5200,
            "A7800" to R.drawable.console_a7800,
            "LYNX" to R.drawable.console_lynx,
            "CV" to R.drawable.console_cv,
            "FDS" to R.drawable.console_fds,
            "FC" to R.drawable.console_fds,
            "GB" to R.drawable.console_gb,
            "GBC" to R.drawable.console_gbc,
            "GBA" to R.drawable.console_gba,
            // Drawn in OpenEmu's style by tools/gen-console-pokemini.py (issue 1512).
            "POKEMINI" to R.drawable.console_pokemini,
            "GG" to R.drawable.console_gg,
            "INTV" to R.drawable.console_intv,
            "NGP" to R.drawable.console_ngp,
            "N64" to R.drawable.console_n64,
            "NDS" to R.drawable.console_nds,
            // Drawn in OpenEmu's style by tools/gen-console-n3ds.py (issue 1391).
            "N3DS" to R.drawable.console_n3ds,
            "GC" to R.drawable.console_gc,
            // Drawn in OpenEmu's style by tools/gen-console-wii.py (issue 1511).
            "WII" to R.drawable.console_wii,
            "O2" to R.drawable.console_o2,
            "SG1000" to R.drawable.console_sg1000,
            "S32X" to R.drawable.console_s32x,
            "MCD" to R.drawable.console_mcd,
            "MD" to R.drawable.console_md,
            "SMS" to R.drawable.console_sms,
            "SATURN" to R.drawable.console_saturn,
            "PS" to R.drawable.console_ps,
            // Drawn in OpenEmu's style by tools/gen-console-ps2.py (issue 1414).
            "PS2" to R.drawable.console_ps2,
            "PSP" to R.drawable.console_psp,
            "SFC" to R.drawable.console_sfc,
            "PCE" to R.drawable.console_pce,
            "PCECD" to R.drawable.console_pcecd,
            "VECTREX" to R.drawable.console_vectrex,
            "VB" to R.drawable.console_vb,
            "WS" to R.drawable.console_ws,
            // OpenEmu has no Dreamcast icon and only a 16-px arcade one: both drawn
            // in its style by tools/gen-console-dc-arcade.py.
            "DC" to R.drawable.console_dc,
            "ARCADE" to R.drawable.console_arcade,
        )

        private val PREFERRED_BY_EXTENSION = mapOf(
            "bin" to listOf("MD", "PS", "PS2", "A2600", "SMS", "PCE"),
            "rom" to listOf("A2600", "CV", "INTV", "O2"),
            "iso" to listOf("PS", "PS2", "PSP", "GC", "WII", "SATURN", "MCD", "PCECD"),
            // Dolphin's compressed images, GameCube or Wii: the header tells them apart on import (issue 1511).
            "rvz" to listOf("GC", "WII"),
            "wia" to listOf("GC", "WII"),
            "ciso" to listOf("GC", "WII"),
            "chd" to listOf("PS", "PS2", "SATURN", "MCD", "PCECD", "DC"),
            "cue" to listOf("PS", "PS2", "SATURN", "MCD", "PCECD", "DC"),
            "cso" to listOf("PSP", "PS2"),
            "m3u" to listOf("DC", "PS2"),
            "pbp" to listOf("PS", "PSP"),
            "md" to listOf("MD", "S32X"),
        )
    }
}
