package com.openemux.mobile.data

import androidx.annotation.StringRes
import com.openemux.mobile.launch.TABLETOP
import com.retroarch.R

/**
 * The controller skin of each console, as the design's skin boards draw it:
 * a layout family, the console's colors and its buttons. Positions are in
 * the design's 390-wide portrait frame; [com.openemux.mobile.launch.SkinRenderer]
 * maps them to the screen. A bind is a RetroArch overlay button or hotkey;
 * a shoulder or console key without one is not drawn yet. Labels are the hardware's own, in
 * English like SELECT and START, so they are not translated.
 */
enum class SkinFamily { AB, ABXY, SIX, ANALOG, DUAL }

class SkinColors(
    val body: Int,
    val strip: Int,
    val icon: Int,
    val ink: Int,
    val dpad: Int,
    val mark: Int,
    val hub: Int,
    val shoulder: Int,
    val shoulderInk: Int,
    val pill: Int,
    val menu: Int,
    val menuInk: Int,
    val stick: Int,
    val knob: Int,
)

class SkinButton(val label: String, val bind: String?, val bg: Int, val fg: Int)

/** A button's offset from its cluster's centre and its size; [h] differs for the GameCube's beans. */
class SkinSlot(val dx: Float, val dy: Float, val w: Float, val h: Float = w)

enum class SkinSide { LEFT, RIGHT }

/** CENTER for a lone cluster, UPPER and LOWER when a side holds two. */
enum class SkinRow { CENTER, UPPER, LOWER }

sealed class SkinCluster(val side: SkinSide, val row: SkinRow) {
    /** [binds] are up, down, left, right: the Virtual Boy's second pad binds other buttons. */
    class DPad(side: SkinSide, row: SkinRow, val size: Float, val binds: List<String> = listOf("up", "down", "left", "right")) :
        SkinCluster(side, row)
    class Stick(
        side: SkinSide, row: SkinRow, val size: Float, val bind: String,
        val color: Int? = null, val knob: Int? = null, val label: String = "",
    ) : SkinCluster(side, row)
    class Face(side: SkinSide, row: SkinRow, val slots: List<SkinSlot>, val buttons: List<SkinButton>) : SkinCluster(side, row)
}

/** [labelRes], when set, names an app concept (the keypad, the disk) and replaces [label]. */
class SkinKey(val label: String, val bind: String?, @StringRes val labelRes: Int? = null)

private val KEYPAD_KEY = SkinKey("", KEYPAD_BIND, R.string.data_skin_keypad)

/** The console key that opens [Skin.keypad] in place of the face buttons. */
const val KEYPAD_BIND = "keypad"

data class Skin(
    val name: String,
    val family: SkinFamily,
    val colors: SkinColors,
    val shouldersLeft: List<SkinKey>,
    val shouldersRight: List<SkinKey>,
    val clusters: List<SkinCluster>,
    val pills: List<SkinKey>,
    /** The controller's keypad, row by row, for the consoles whose games need it. */
    val keypad: List<List<SkinKey>> = emptyList(),
)

private object Slots {
    val ONE = listOf(SkinSlot(0f, 0f, 88f))
    val TWO = listOf(SkinSlot(-40f, 34f, 72f), SkinSlot(36f, -28f, 72f))
    val COL3 = listOf(SkinSlot(-34f, -60f, 54f), SkinSlot(34f, -10f, 54f), SkinSlot(-34f, 40f, 54f))
    val ROW4 = listOf(SkinSlot(-72f, 0f, 42f), SkinSlot(-24f, 0f, 42f), SkinSlot(24f, 0f, 42f), SkinSlot(72f, 0f, 42f))
    val DIAMOND = listOf(SkinSlot(0f, -56f, 54f), SkinSlot(56f, 0f, 54f), SkinSlot(0f, 56f, 54f), SkinSlot(-56f, 0f, 54f))
    val SIX = listOf(
        SkinSlot(-62f, 50f, 54f), SkinSlot(0f, 30f, 54f), SkinSlot(62f, 10f, 54f),
        SkinSlot(-62f, -20f, 44f), SkinSlot(0f, -40f, 44f), SkinSlot(62f, -60f, 44f),
    )
    val N64_AB = listOf(SkinSlot(-70f, 8f, 50f), SkinSlot(-10f, 44f, 62f))
    val C_DIAMOND = listOf(SkinSlot(0f, -36f, 32f), SkinSlot(36f, 0f, 32f), SkinSlot(0f, 36f, 32f), SkinSlot(-36f, 0f, 32f))
    val GC = listOf(SkinSlot(0f, 0f, 76f), SkinSlot(-64f, 40f, 42f), SkinSlot(64f, -12f, 42f, 60f), SkinSlot(-12f, -64f, 60f, 42f))
    // The Pokémon Mini: B and A on the diagonal, the smaller C above A (issue 1512).
    val MINI = listOf(SkinSlot(-44f, 40f, 64f), SkinSlot(28f, -2f, 64f), SkinSlot(50f, -64f, 46f))
}

private fun c(v: Long) = v.toInt()

private val DARK = SkinColors(
    body = c(0xFF0B0B0E), strip = c(0xFF15151B), icon = c(0xFF8C8C9A), ink = c(0xFF8C8C9A),
    dpad = c(0xFF1F1F26), mark = c(0xFF6E6E7C), hub = c(0xFF17171C), shoulder = c(0xFF1F1F26), shoulderInk = c(0xFFA3A3B2),
    pill = c(0xFF1F1F26), menu = c(0xFF1F1F26), menuInk = c(0xFFF3F3F6), stick = c(0xFF1F1F26), knob = c(0xFF2E2E38),
)

/** The design's light-bodied consoles start from these instead. */
private val LIGHT = SkinColors(
    body = DARK.body, strip = c(0xFF2A2A30), icon = c(0xFFB4B4C0), ink = c(0xFF3A3A44),
    dpad = c(0xFF2C2C34), mark = c(0xFF8C8C96), hub = c(0xFF1E1E24), shoulder = c(0xFF8E8C98), shoulderInk = c(0xFF1E1E24),
    pill = c(0xFF6E6C78), menu = c(0xFF2C2C34), menuInk = c(0xFFF3F3F6), stick = c(0xFF3A3A42), knob = c(0xFF55555F),
)

private fun SkinColors.with(
    body: Long? = null, strip: Long? = null, icon: Long? = null, ink: Long? = null, dpad: Long? = null, mark: Long? = null,
    hub: Long? = null, shoulder: Long? = null, shoulderInk: Long? = null, pill: Long? = null, menu: Long? = null,
    menuInk: Long? = null, stick: Long? = null, knob: Long? = null,
) = SkinColors(
    body?.let(::c) ?: this.body, strip?.let(::c) ?: this.strip, icon?.let(::c) ?: this.icon, ink?.let(::c) ?: this.ink,
    dpad?.let(::c) ?: this.dpad, mark?.let(::c) ?: this.mark, hub?.let(::c) ?: this.hub,
    shoulder?.let(::c) ?: this.shoulder, shoulderInk?.let(::c) ?: this.shoulderInk, pill?.let(::c) ?: this.pill,
    menu?.let(::c) ?: this.menu, menuInk?.let(::c) ?: this.menuInk, stick?.let(::c) ?: this.stick, knob?.let(::c) ?: this.knob,
)

/** Buttons in slot order: labels with their binds, one background or one per button. */
private fun buttons(labels: List<Pair<String, String?>>, bg: List<Long>, fg: List<Long> = listOf(0xFFFFFFFF)) =
    labels.mapIndexed { i, (l, bind) -> SkinButton(l, bind, c(bg[i % bg.size]), c(fg[i % fg.size])) }

/** The usual side by side: D-pad (or stick) on the left, the face buttons on the right. */
private fun standard(slots: List<SkinSlot>, face: List<SkinButton>, stick: Boolean = false) = listOf(
    if (stick) SkinCluster.Stick(SkinSide.LEFT, SkinRow.CENTER, 130f, "analog_left")
    else SkinCluster.DPad(SkinSide.LEFT, SkinRow.CENTER, 150f),
    SkinCluster.Face(SkinSide.RIGHT, SkinRow.CENTER, slots, face),
)

private fun keys(vararg k: Pair<String, String?>) = k.map { (l, b) -> SkinKey(l, b) }

/** A 12-key pad typed on the keyboard (retrok_num0-9), with [left] and [right] beside the 0. */
private fun keypad12(left: String, right: String, leftLabel: String = "*", rightLabel: String = "#") =
    (0 until 3).map { r -> (1..3).map { SkinKey("${r * 3 + it}", "retrok_num${r * 3 + it}") } } +
        listOf(listOf(SkinKey(leftLabel, "retrok_$left"), SkinKey("0", "retrok_num0"), SkinKey(rightLabel, "retrok_$right")))

private val SELECT_START = keys("SELECT" to "select", "START" to "start")

// Two face buttons, left then right: the right one is the primary, RetroPad A.
private fun two(left: String, right: String) = listOf(left to "b", right to "a")

private fun skin(
    name: String, family: SkinFamily, colors: SkinColors, clusters: List<SkinCluster>,
    pills: List<SkinKey> = SELECT_START, left: List<SkinKey> = emptyList(), right: List<SkinKey> = emptyList(),
    keypad: List<List<SkinKey>> = emptyList(),
) = Skin(name, family, colors, left, right, clusters, pills, keypad)

// Genesis Plus GX and PicoDrive: A on Y, B on B, C on A, X on L, Y on X, Z on R, Mode on Select.
private val SIX_LABELS = listOf("A" to "y", "B" to "b", "C" to "a", "X" to "l", "Y" to "x", "Z" to "r")

// Beetle Saturn: A on B, B on A, C on R, X on Y, Y on X, Z on L; its L and R on L2 and R2.
// FinalBurn Neo: the bottom row (a Neo Geo's A and B, a fighter's kicks) on B A R, the top row on Y X L (SkinBinds).
private val ARCADE_LABELS = listOf("A" to "b", "B" to "a", "C" to "r", "X" to "y", "Y" to "x", "Z" to "l")

private val SATURN_LABELS = listOf("A" to "b", "B" to "a", "C" to "r", "X" to "y", "Y" to "x", "Z" to "l")
private val DIAMOND_LABELS = listOf("X" to "x", "A" to "a", "B" to "b", "Y" to "y")
private val PS_LABELS = listOf("△" to "x", "○" to "a", "✕" to "b", "□" to "y")
private val SHOULDER_L = keys("L" to "l")
private val SHOULDER_R = keys("R" to "r")

/** The design's skin boards (SkinKit), console by console. */
val Console.skin: Skin
    get() = when (this) {
        Console.A2600 -> skin(
            "ATARI 2600", SkinFamily.AB,
            DARK.with(body = 0xFF2A1E15, strip = 0xFF1C140E, ink = 0xFFC9A27A, dpad = 0xFF111113, mark = 0xFF5A4A3C, menu = 0xFF1C140E, pill = 0xFF3A2A1E),
            standard(Slots.ONE, buttons(listOf("FIRE" to "b"), listOf(0xFFC8322B))),
            // Stella's Reset switch is on Start.
            keys("SELECT" to "select", "RESET" to "start"),
        )
        Console.A5200 -> skin(
            "ATARI 5200", SkinFamily.AB,
            DARK.with(body = 0xFF17171A, strip = 0xFF101012, ink = 0xFFA9A9B4, pill = 0xFF2A2A30),
            // atari800: Fire 1 is B, Fire 2 is A.
            standard(Slots.TWO, buttons(listOf("2" to "a", "1" to "b"), listOf(0xFFD2502C)), stick = true),
            keys("START" to "start", "PAUSE" to "select") + KEYPAD_KEY,
            keypad = keypad12("asterisk", "hash"),
        )
        Console.A7800 -> skin(
            "ATARI 7800", SkinFamily.AB,
            DARK.with(body = 0xFF1C1C21, strip = 0xFF121216, ink = 0xFFB4B4C0, pill = 0xFF2E2E35),
            // The ProLine's left button is 1, the one 2600 games read. prosystem: 1 is B, 2 is A, the console's Reset is X.
            standard(Slots.TWO, buttons(two("1", "2"), listOf(0xFFB8343A))),
            keys("SELECT" to "select", "PAUSE" to "start", "RESET" to "x"),
        )
        Console.LYNX -> skin(
            "LYNX", SkinFamily.AB,
            DARK.with(body = 0xFF1A1A1E, strip = 0xFF111114, ink = 0xFFA9A9B4),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFF3E3E48), listOf(0xFFE8E8EE))),
            // Beetle Lynx has Option 1 on R and Option 2 on L.
            keys("OPTION 1" to "r", "OPTION 2" to "l", "PAUSE" to "start"),
        )
        Console.CV -> skin(
            "COLECOVISION", SkinFamily.AB,
            DARK.with(body = 0xFF111113, strip = 0xFF0B0B0D, ink = 0xFFB4B4C0, pill = 0xFF2A2A30),
            // blueMSX: left fire on A, right fire on B; the keypad on the other buttons, 9 and 0 on the right stick.
            standard(Slots.TWO, buttons(listOf("L" to "a", "R" to "b"), listOf(0xFFD9632B))),
            listOf(KEYPAD_KEY),
            keypad = listOf(
                keys("1" to "x", "2" to "y", "3" to "r"),
                keys("4" to "l", "5" to "r2", "6" to "l2"),
                keys("7" to "r3", "8" to "l3", "9" to "r_x_minus"),
                keys("*" to "select", "0" to "r_x_plus", "#" to "start"),
            ),
        )
        Console.FDS -> skin(
            "FAMICOM DISK SYSTEM", SkinFamily.AB,
            DARK.with(
                body = 0xFF6E1A1F, strip = 0xFF4A1014, icon = 0xFFD8B9A8, ink = 0xFFE9E2D4, dpad = 0xFF1A1416, mark = 0xFF6E5A50,
                shoulder = 0xFF4A1014, pill = 0xFF4A1014, menu = 0xFF4A1014,
            ),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFFE9E2D4), listOf(0xFF6E1A1F))),
            // Nestopia turns the disk over on L.
            SELECT_START + SkinKey("", "l", R.string.data_skin_disk),
        )
        Console.FC -> skin(
            "NES · FAMICOM", SkinFamily.AB,
            DARK.with(body = 0xFF1E1E22, strip = 0xFF141417, ink = 0xFFB9B9C2, dpad = 0xFF0E0E10, pill = 0xFF2E2E33),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFFC8262B))),
        )
        Console.GB -> skin(
            "GAME BOY", SkinFamily.AB,
            LIGHT.with(body = 0xFFC7C3BD, ink = 0xFF2C2A6B, dpad = 0xFF26262B, mark = 0xFF6E6E78, pill = 0xFF8F8B86, menu = 0xFF8F8B86, menuInk = 0xFF1E1E24),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFF9B2257), listOf(0xFFF3E8EE))),
        )
        // The Pokémon Mini in Blue, its launch colour (issue 1512). PokeMini reads C from R, the shock sensor from L and
        // Power from Select (its libretro input descriptors).
        Console.POKEMINI -> skin(
            "POKÉMON MINI", SkinFamily.AB,
            DARK.with(body = 0xFF3E6FB8, strip = 0xFF2A4F8A, icon = 0xFFC2D4F0, ink = 0xFFDCE6F7, dpad = 0xFF1E2A40, pill = 0xFF2B3346, menu = 0xFF2A4F8A),
            standard(Slots.MINI, buttons(listOf("B" to "b", "A" to "a", "C" to "r"), listOf(0xFF27324A), listOf(0xFFE8EEF8))),
            keys("POWER" to "select", "SHAKE" to "l"),
        )
        Console.GBC -> skin(
            "GAME BOY COLOR", SkinFamily.AB,
            DARK.with(body = 0xFF5B3592, strip = 0xFF3A2160, icon = 0xFFBBA7DE, ink = 0xFFD7C6F2, dpad = 0xFF1F1A2A, pill = 0xFF3A2160, menu = 0xFF3A2160),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFF2A2236), listOf(0xFFE8E0F5))),
        )
        Console.GBA -> skin(
            "GAME BOY ADVANCE", SkinFamily.ABXY,
            // Indigo, the launch color, with the original's light gray buttons.
            DARK.with(
                body = 0xFF4F4296, strip = 0xFF2E2762, icon = 0xFFB9B2E6, ink = 0xFFD6D0F2, dpad = 0xFFB9B9C4, mark = 0xFF6E6E80,
                hub = 0xFFA5A5B2, shoulder = 0xFFB9B9C4, shoulderInk = 0xFF2E2A55, pill = 0xFFB9B9C4, menu = 0xFF2E2762,
            ),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFFC4C4CE), listOf(0xFF2E2A55))),
            left = SHOULDER_L, right = SHOULDER_R,
        )
        Console.GG -> skin(
            "GAME GEAR", SkinFamily.AB,
            DARK.with(body = 0xFF18181B, ink = 0xFF9A9AA6, pill = 0xFF2F6FD6),
            standard(Slots.TWO, buttons(two("1", "2"), listOf(0xFF2E2E36), listOf(0xFFE8E8EE))),
            keys("START" to "start"),
        )
        Console.INTV -> skin(
            "INTELLIVISION", SkinFamily.AB,
            DARK.with(body = 0xFF2F2318, strip = 0xFF1F170F, icon = 0xFFB39466, ink = 0xFFD2B36A, dpad = 0xFF1A130C, mark = 0xFF7A6040, pill = 0xFF4A3824, menu = 0xFF1F170F),
            // FreeIntv: top button Y, lower left A, lower right B; the keypad from the keyboard.
            standard(Slots.COL3, buttons(listOf("1" to "y", "2" to "b", "3" to "a"), listOf(0xFFC9A24A), listOf(0xFF2F2318))),
            listOf(KEYPAD_KEY),
            keypad = keypad12("leftbracket", "rightbracket", "CLR", "ENT"),
        )
        Console.NGP -> skin(
            "NEO GEO POCKET", SkinFamily.AB,
            DARK.with(body = 0xFF2C3445, strip = 0xFF1C2230, icon = 0xFF9AA6BE, ink = 0xFFB8C2D6, dpad = 0xFF151A24, pill = 0xFF1C2230, menu = 0xFF1C2230),
            // The Neo Geo Pocket has A on the left; Beetle NGP reads it from B.
            standard(Slots.TWO, buttons(two("A", "B"), listOf(0xFFE6E8EE), listOf(0xFF2C3445))),
            keys("OPTION" to "start"),
        )
        Console.N64 -> skin(
            "NINTENDO 64", SkinFamily.ANALOG,
            DARK.with(
                body = 0xFF3C3C44, strip = 0xFF26262C, ink = 0xFFB4B4C0, dpad = 0xFF26262C, shoulder = 0xFF55555F, shoulderInk = 0xFFE8E8EE,
                stick = 0xFF26262C, knob = 0xFF4A4A55, pill = 0xFFC8312D, menu = 0xFF26262C,
            ),
            listOf(
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.UPPER, 100f),
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.LOWER, 112f, "analog_left"),
                // Mupen64Plus-Next reads the C buttons from the right stick.
                SkinCluster.Face(
                    SkinSide.RIGHT, SkinRow.UPPER, Slots.C_DIAMOND,
                    buttons(
                        listOf("C▲" to "r_y_minus", "C▶" to "r_x_plus", "C▼" to "r_y_plus", "C◀" to "r_x_minus"),
                        listOf(0xFFE8C22A), listOf(0xFF3C3C44),
                    ),
                ),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.LOWER, Slots.N64_AB, buttons(listOf("B" to "y", "A" to "b"), listOf(0xFF2E9E55, 0xFF2F5FD0))),
            ),
            keys("START" to "start"), left = keys("L" to "l", "Z" to "l2"), right = SHOULDER_R,
        )
        Console.NDS -> skin(
            "NINTENDO DS", SkinFamily.DUAL,
            DARK.with(body = 0xFF2A2B31, strip = 0xFF1C1D22, ink = 0xFFA9AAB6, dpad = 0xFF17171B, shoulder = 0xFF3A3B44, shoulderInk = 0xFFD8D8E0, pill = 0xFF3A3B44, menu = 0xFF1C1D22),
            standard(Slots.DIAMOND, buttons(DIAMOND_LABELS, listOf(0xFF41424C), listOf(0xFFE8E8EE))),
            left = SHOULDER_L, right = SHOULDER_R,
        )
        // Nintendo 3DS (issue 1391): the Circle Pad over the D-pad, the diamond over the New 3DS's C-stick, and ZL/ZR
        // inside L/R. Azahar takes ZL and ZR on L2 and R2, the C-stick on the right stick.
        Console.N3DS -> skin(
            "NINTENDO 3DS", SkinFamily.DUAL,
            DARK.with(
                body = 0xFF1E3550, strip = 0xFF152539, ink = 0xFFA9C2DE, dpad = 0xFF15171B, shoulder = 0xFF2B4766,
                shoulderInk = 0xFFD8E4F0, stick = 0xFF15171B, knob = 0xFF3A3D45, pill = 0xFF2B4766, menu = 0xFF152539,
            ),
            listOf(
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.UPPER, 112f, "analog_left"),
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.LOWER, 84f),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.UPPER, Slots.DIAMOND, buttons(DIAMOND_LABELS, listOf(0xFF2B2E36), listOf(0xFFE8E8EE))),
                SkinCluster.Stick(SkinSide.RIGHT, SkinRow.LOWER, 64f, "analog_right", label = "C"),
            ),
            left = keys("L" to "l", "ZL" to "l2"), right = keys("ZR" to "r2", "R" to "r"),
        )
        Console.GC -> skin(
            "GAMECUBE", SkinFamily.ANALOG,
            DARK.with(
                body = 0xFF3B2F7A, strip = 0xFF261E52, icon = 0xFFA9A0D8, ink = 0xFFC9C1F0, dpad = 0xFF9A98A8, mark = 0xFF3B2F7A, hub = 0xFF8A88A0,
                shoulder = 0xFF8E8AA6, shoulderInk = 0xFF1E1A3A, stick = 0xFF9A98A8, knob = 0xFFB9B7C6, pill = 0xFF261E52, menu = 0xFF261E52,
            ),
            listOf(
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.UPPER, 112f, "analog_left"),
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.LOWER, 84f),
                SkinCluster.Face(
                    SkinSide.RIGHT, SkinRow.UPPER, Slots.GC,
                    buttons(
                        listOf("A" to "a", "B" to "b", "X" to "x", "Y" to "y"),
                        listOf(0xFF2FAE6A, 0xFFD43C3C, 0xFFCFCFD8, 0xFFCFCFD8), listOf(0xFFFFFFFF, 0xFFFFFFFF, 0xFF3B2F7A, 0xFF3B2F7A),
                    ),
                ),
                SkinCluster.Stick(SkinSide.RIGHT, SkinRow.LOWER, 72f, "analog_right", c(0xFFC9A51F), c(0xFFE8C22A), "C"),
            ),
            keys("START" to "start"), left = keys("L" to "l2"), right = keys("Z" to "r", "R" to "r2"),
        )
        // The Wii Remote with its Nunchuk (issue 1511), in the Wii's white: the Nunchuk's stick over the Remote's D-pad,
        // and the six buttons on the Mega Drive's six places, by the maintainer's QA: A, 1 and 2 on the large row (run
        // left of jump, as on the remote held on its side), B, C and Z on the small one. The Wii has no shoulder
        // buttons, so the shake key sits with −, HOME and + in the middle. Bound for dolphin's Nunchuk (C on X, Z on Y,
        // − on L, + on R, 1 on Start, 2 on Select, HOME on R3, a shake on R2, SkinBinds); the other remotes move the
        // binds (forCore, WiiController.skinCore), never the labels.
        Console.WII -> skin(
            "Wii", SkinFamily.ANALOG,
            LIGHT.with(
                body = 0xFFECEDEF, strip = 0xFFD9DADD, icon = 0xFF8C9098, ink = 0xFF4A4E58, dpad = 0xFF2E3138, mark = 0xFF8C9098,
                hub = 0xFF22252B, shoulder = 0xFFD3D5DA, shoulderInk = 0xFF2E3138, pill = 0xFFD3D5DA, stick = 0xFF2E3138,
                knob = 0xFF4A4E58, menu = 0xFF8C9098, menuInk = 0xFFFFFFFF,
            ),
            listOf(
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.UPPER, 112f, "analog_left"),
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.LOWER, 84f),
                SkinCluster.Face(
                    SkinSide.RIGHT, SkinRow.CENTER, Slots.SIX,
                    buttons(
                        listOf("A" to "a", "1" to "start", "2" to "select", "B" to "b", "C" to "x", "Z" to "y"),
                        listOf(0xFFD3D5DA), listOf(0xFF2E3138),
                    ),
                ),
            ),
            keys("−" to "l", "HOME" to "r3", "+" to "r", "SHAKE" to "r2"),
        )
        Console.O2 -> skin(
            "ODYSSEY²", SkinFamily.AB,
            DARK.with(body = 0xFF1A1A1A, strip = 0xFF111111, ink = 0xFFB0B0B0, pill = 0xFF2A2A2A),
            standard(Slots.ONE, buttons(listOf("ACTION" to "b"), listOf(0xFFD2382C))),
            listOf(KEYPAD_KEY),
            // O2EM's Clear and Enter are End and Return.
            keypad = keypad12("end", "enter", "CLR", "ENT"),
        )
        Console.SG1000 -> skin(
            "SG-1000", SkinFamily.AB,
            DARK.with(body = 0xFF232327, strip = 0xFF17171A, ink = 0xFFB4B4C0, pill = 0xFF2E2E33),
            standard(Slots.TWO, buttons(two("1", "2"), listOf(0xFFC73A35))),
            keys("PAUSE" to "start"),
        )
        Console.S32X -> skin(
            "32X", SkinFamily.SIX,
            DARK.with(body = 0xFF17171A, strip = 0xFF101012, ink = 0xFFE06A5A, pill = 0xFF2A2A30),
            standard(Slots.SIX, buttons(SIX_LABELS, listOf(0xFF34343B, 0xFF34343B, 0xFF34343B, 0xFF2A2A30, 0xFF2A2A30, 0xFF2A2A30), listOf(0xFFE0473A))),
            keys("MODE" to "select", "START" to "start"),
        )
        Console.MCD -> skin(
            "MEGA-CD · SEGA CD", SkinFamily.SIX,
            DARK.with(body = 0xFF1D1F25, strip = 0xFF14161B, ink = 0xFF7FA8D9, pill = 0xFF30333B),
            standard(Slots.SIX, buttons(SIX_LABELS, listOf(0xFF30333B), listOf(0xFF7FB0E8))),
            keys("MODE" to "select", "START" to "start"),
        )
        Console.MD -> skin(
            "MEGA DRIVE · GENESIS", SkinFamily.SIX,
            DARK.with(body = 0xFF141416, strip = 0xFF0E0E10, ink = 0xFFB9B9C2, pill = 0xFF2C2C30),
            standard(Slots.SIX, buttons(SIX_LABELS, listOf(0xFF2C2C30), listOf(0xFFE1404A))),
            keys("MODE" to "select", "START" to "start"),
        )
        Console.SMS -> skin(
            "MASTER SYSTEM", SkinFamily.AB,
            DARK.with(body = 0xFF1B1B1E, strip = 0xFF121214, ink = 0xFFD04A44, pill = 0xFFC0322D),
            standard(Slots.TWO, buttons(two("1", "2"), listOf(0xFF2C2C30))),
            keys("PAUSE" to "start"),
        )
        Console.SATURN -> skin(
            "SEGA SATURN", SkinFamily.SIX,
            LIGHT.with(body = 0xFFAFAFBA, ink = 0xFF2E2E38, dpad = 0xFF3A3A44, pill = 0xFF6E6E78),
            standard(Slots.SIX, buttons(SATURN_LABELS, listOf(0xFF4B4B55, 0xFF4B4B55, 0xFF4B4B55, 0xFF5E5E68, 0xFF5E5E68, 0xFF5E5E68), listOf(0xFFF3F3F6))),
            keys("START" to "start"), left = keys("L" to "l2"), right = keys("R" to "r2"),
        )
        // Flycast: A on B, B on A, X on Y, Y on X; the triggers on L2 and R2 (issue 1146).
        Console.DC -> skin(
            "DREAMCAST", SkinFamily.ANALOG,
            LIGHT.with(body = 0xFFE4E4E8, ink = 0xFF3A3A44, dpad = 0xFF4A4A55, mark = 0xFF6E6E78, shoulder = 0xFFBDBDC4, shoulderInk = 0xFF26262C, pill = 0xFF7A7A84),
            listOf(
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.UPPER, 96f, "analog_left"),
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.LOWER, 120f),
                SkinCluster.Face(
                    SkinSide.RIGHT, SkinRow.CENTER, Slots.DIAMOND,
                    buttons(listOf("Y" to "x", "B" to "a", "A" to "b", "X" to "y"), listOf(0xFF3FA55B, 0xFF3B6FD0, 0xFFD43A3A, 0xFFE0B020)),
                ),
            ),
            keys("START" to "start"), left = keys("L" to "l2"), right = keys("R" to "r2"),
        )
        Console.PS -> skin(
            "PLAYSTATION", SkinFamily.ANALOG,
            LIGHT.with(body = 0xFFBDBDC4, ink = 0xFF3A3A44, dpad = 0xFF8E8E98, mark = 0xFF4A4A55, hub = 0xFF7A7A84, shoulder = 0xFF9A9AA4, shoulderInk = 0xFF26262C, pill = 0xFF7A7A84),
            listOf(
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.UPPER, 120f),
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.LOWER, 96f, "analog_left"),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.UPPER, Slots.DIAMOND, buttons(PS_LABELS, listOf(0xFF3B3B44), listOf(0xFF3FBF8F, 0xFFE8525A, 0xFF7C9BEA, 0xFFD77FC2))),
                SkinCluster.Stick(SkinSide.RIGHT, SkinRow.LOWER, 96f, "analog_right"),
            ),
            left = keys("L2" to "l2", "L1" to "l"), right = keys("R1" to "r", "R2" to "r2"),
        )
        // The DualShock 2 in the PS2's black (issue 1414): the PS1 pad's board, and L3/R3 as keys, since a stick on glass
        // cannot be pressed in.
        Console.PS2 -> skin(
            "PLAYSTATION 2", SkinFamily.ANALOG,
            DARK.with(
                body = 0xFF1A1B20, strip = 0xFF111216, ink = 0xFF9DA0AC, dpad = 0xFF2A2B31, mark = 0xFF6A6C76, hub = 0xFF111216,
                shoulder = 0xFF2A2B31, shoulderInk = 0xFFB8BAC4, stick = 0xFF2A2B31, knob = 0xFF3A3B42, pill = 0xFF2A2B31,
            ),
            listOf(
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.UPPER, 120f),
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.LOWER, 96f, "analog_left"),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.UPPER, Slots.DIAMOND, buttons(PS_LABELS, listOf(0xFF2A2B31), listOf(0xFF3FBF8F, 0xFFE8525A, 0xFF7C9BEA, 0xFFD77FC2))),
                SkinCluster.Stick(SkinSide.RIGHT, SkinRow.LOWER, 96f, "analog_right"),
            ),
            keys("L3" to "l3", "SELECT" to "select", "START" to "start", "R3" to "r3"),
            left = keys("L2" to "l2", "L1" to "l"), right = keys("R1" to "r", "R2" to "r2"),
        )
        Console.PSP -> skin(
            "PSP", SkinFamily.ANALOG,
            DARK.with(body = 0xFF16161A, strip = 0xFF0F0F12, ink = 0xFF8C8C9A, dpad = 0xFF2A2A30, shoulder = 0xFF2A2A30, stick = 0xFF2A2A30, knob = 0xFF3A3A42, pill = 0xFF2A2A30),
            listOf(
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.UPPER, 120f),
                SkinCluster.Stick(SkinSide.LEFT, SkinRow.LOWER, 96f, "analog_left"),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.UPPER, Slots.DIAMOND, buttons(PS_LABELS, listOf(0xFF2A2A30), listOf(0xFFC8C8D0))),
            ),
            left = SHOULDER_L, right = SHOULDER_R,
        )
        Console.SFC -> skin(
            "SUPER NINTENDO · SUPER FAMICOM", SkinFamily.ABXY,
            LIGHT.with(body = 0xFFC9C7CF, ink = 0xFF4A4856, shoulder = 0xFF9E9CA8, shoulderInk = 0xFF2A2832, pill = 0xFF6C6A76),
            standard(
                Slots.DIAMOND,
                buttons(DIAMOND_LABELS, listOf(0xFF3D63C9, 0xFFD63C3C, 0xFFE6B422, 0xFF2F9E57), listOf(0xFFFFFFFF, 0xFFFFFFFF, 0xFF3A2E00, 0xFFFFFFFF)),
            ),
            left = SHOULDER_L, right = SHOULDER_R,
        )
        Console.PCE -> skin(
            "PC ENGINE · TURBOGRAFX-16", SkinFamily.AB,
            LIGHT.with(body = 0xFFE6E4DF, ink = 0xFF4A4A50, dpad = 0xFF26262A, pill = 0xFF55555B),
            standard(Slots.TWO, buttons(two("II", "I"), listOf(0xFF26262A), listOf(0xFFF3F3F6))),
            keys("SELECT" to "select", "RUN" to "start"),
        )
        Console.PCECD -> skin(
            "PC ENGINE CD", SkinFamily.AB,
            DARK.with(body = 0xFF24252B, strip = 0xFF17181C, ink = 0xFFE2702B, dpad = 0xFF141418, pill = 0xFF3A3B44),
            standard(Slots.TWO, buttons(two("II", "I"), listOf(0xFF3A3B44), listOf(0xFFF2944F))),
            keys("SELECT" to "select", "RUN" to "start"),
        )
        Console.VECTREX -> skin(
            "VECTREX", SkinFamily.AB,
            DARK.with(body = 0xFF121214, strip = 0xFF0B0B0D, ink = 0xFF9A9AA6),
            standard(Slots.ROW4, buttons(listOf("1" to "a", "2" to "b", "3" to "x", "4" to "y"), listOf(0xFF3A3A42), listOf(0xFFE8E8EE))),
            emptyList(),
        )
        Console.VB -> skin(
            "VIRTUAL BOY", SkinFamily.AB,
            DARK.with(
                body = 0xFF141414, strip = 0xFF0C0C0C, icon = 0xFFA33A3A, ink = 0xFFD42A2A, dpad = 0xFF262626, mark = 0xFF7A1A1A,
                shoulder = 0xFF262626, shoulderInk = 0xFFE83A3A, pill = 0xFF262626, menu = 0xFF262626, menuInk = 0xFFE83A3A,
            ),
            listOf(
                SkinCluster.DPad(SkinSide.LEFT, SkinRow.CENTER, 150f),
                // Beetle VB's right pad: up L2, down L3, left R2, right R3.
                SkinCluster.DPad(SkinSide.RIGHT, SkinRow.UPPER, 110f, listOf("l2", "l3", "r2", "r3")),
                SkinCluster.Face(SkinSide.RIGHT, SkinRow.LOWER, Slots.TWO, buttons(two("B", "A"), listOf(0xFF2A2A2A), listOf(0xFFE83A3A))),
            ),
            left = SHOULDER_L, right = SHOULDER_R,
        )
        Console.WS -> skin(
            "WONDERSWAN", SkinFamily.AB,
            LIGHT.with(body = 0xFFD8D9DF, ink = 0xFF4A4A58, pill = 0xFF6E6E7A),
            standard(Slots.TWO, buttons(two("B", "A"), listOf(0xFF4A4A55), listOf(0xFFF3F3F6))),
            keys("START" to "start"),
        )
        Console.ARCADE -> skin(
            "ARCADE", SkinFamily.SIX,
            DARK.with(body = 0xFF161619, strip = 0xFF0F0F12, ink = 0xFFC9C9D2, pill = 0xFF2C2C32),
            standard(Slots.SIX, buttons(ARCADE_LABELS, listOf(0xFFD43A3A, 0xFFE0B020, 0xFF3FA55B, 0xFF3B6FD0, 0xFF8E4FC2, 0xFFE0702A))),
            keys("COIN" to "select", "START" to "start"),
        )
    }

// Gearcoleco against blueMSX, whose binds the ColecoVision skin carries (platforms/libretro/libretro.cpp, keymap and
// input descriptors): the fires and keypad pairs swap, * and # swap, 9 and 0 are read from the left stick in either direction.
private val GEARCOLECO_BINDS = mapOf(
    "a" to "b", "b" to "a", "x" to "y", "y" to "x", "l" to "r", "r" to "l",
    "l2" to "r2", "r2" to "l2", "l3" to "r3", "r3" to "l3", "select" to "start", "start" to "select",
    "r_x_minus" to "l_y_minus", "r_x_plus" to "l_x_plus",
)

// dolphin's Wii Remote held otherwise than with its Nunchuk (issue 1511, Input.cpp, WiiController): the Wii skin is
// written for the Nunchuk (A on A, B on B, 1 on Start, 2 on Select, − on L, + on R, C on X, Z on Y), so each of its
// buttons is moved to where the device reads that button, and C and Z press nothing on a remote with no Nunchuk.
private val WII_REMOTE_BINDS = mapOf("start" to "x", "select" to "y", "l" to "select", "r" to "start", "x" to null, "y" to null)
private val WII_SIDEWAYS_BINDS = mapOf(
    "a" to "x", "b" to "y", "start" to "b", "select" to "a", "l" to "select", "r" to "start", "x" to null, "y" to null,
)
// The Classic Controller has an A, a B, a − and a + of its own; its X, Y and triggers are a gamepad's, not the skin's.
private val WII_CLASSIC_BINDS = mapOf("start" to null, "select" to null, "l" to "select", "r" to "start", "x" to null, "y" to null)

/**
 * Binds a core reads differently from the core the console's skin is written for, by core id (or a device of it,
 * WiiController.skinCore). A null bind presses nothing.
 */
private val CORE_BINDS: Map<String, Map<String, String?>> = mapOf(
    "gearcoleco" to GEARCOLECO_BINDS,
    "dolphin:remote" to WII_REMOTE_BINDS,
    "dolphin:sideways" to WII_SIDEWAYS_BINDS,
    "dolphin:classic" to WII_CLASSIC_BINDS,
)

/** [bind] as [coreId] reads it, null for one it leaves unpressed: the same bind for a core with no entry, or none at all. */
fun coreButton(coreId: String?, bind: String): String? {
    val binds = CORE_BINDS[coreId] ?: return bind
    return if (bind in binds) binds[bind] else bind
}

/** [bind] as [coreId] reads it, for a D-pad direction, which every core with an entry presses. */
fun coreBind(coreId: String?, bind: String): String = coreButton(coreId, bind) ?: bind

/**
 * The skin with its binds as [coreId] reads them; the drawing stays the console's.
 * A core with no entry, or none at all, gets the skin as it is.
 */
fun Skin.forCore(coreId: String?): Skin {
    if (CORE_BINDS[coreId] == null) return this
    fun b(bind: String?) = bind?.let { coreButton(coreId, it) }
    fun k(key: SkinKey) = SkinKey(key.label, b(key.bind), key.labelRes)
    val clusters = clusters.map { cl ->
        when (cl) {
            is SkinCluster.DPad -> SkinCluster.DPad(cl.side, cl.row, cl.size, cl.binds.map { coreBind(coreId, it) })
            is SkinCluster.Stick -> cl
            is SkinCluster.Face -> SkinCluster.Face(cl.side, cl.row, cl.slots, cl.buttons.map { SkinButton(it.label, b(it.bind), it.bg, it.fg) })
        }
    }
    return copy(
        shouldersLeft = shouldersLeft.map(::k), shouldersRight = shouldersRight.map(::k), clusters = clusters,
        pills = pills.map(::k), keypad = keypad.map { it.map(::k) },
    )
}

/**
 * A two-screen console's screen layout: its id in overlay names, the core options that show it, the picture's aspect
 * and its name. [console] is the console whose layouts it is one of ([ScreenLayouts.of]).
 */
class ScreenLayout(
    val id: String,
    val options: List<Pair<String, String>>,
    val aspect: Float,
    @StringRes val label: Int,
    val console: Console = Console.NDS,
) {
    /** The `SET_CORE_OPTION` commands that switch the core to this layout. */
    val commands: List<String> get() = options.map { (key, value) -> "SET_CORE_OPTION $key $value" }

    /** The core options file's lines for it. */
    val optionLines: String get() = options.joinToString("") { (key, value) -> "$key = \"$value\"\n" }
}

/** DeSmuME's layout option. */
private fun desmume(value: String) = listOf("desmume_screens_layout" to value)

private val NDS_TOP = ScreenLayout("top", desmume("top only"), 256f / 192f, R.string.game_screens_top)
private val NDS_BOTTOM = ScreenLayout("bottom", desmume("bottom only"), 256f / 192f, R.string.game_screens_bottom)

private val NDS_STACKED = ScreenLayout("stacked", desmume("top/bottom"), 256f / 384f, R.string.game_screens_stacked)
private val NDS_SIDE = ScreenLayout("side", desmume("left/right"), 512f / 192f, R.string.game_screens_side)

// Half open with the fold across: the stacked layout with a gap over the fold, one screen per half. It is what one
// above the other is on a fold, so tabletop lists it instead.
private val NDS_HALVES = ScreenLayout("halves", desmume("top/bottom"), 256f / 384f, R.string.game_screens_halves)

/**
 * Every NDS layout each orientation offers, in the pause menu's order: all of them, whatever the orientation (the quick
 * key steps through [NdsLayouts.cycle] instead).
 */
val NDS_LAYOUTS = mapOf(
    "portrait" to listOf(NDS_TOP, NDS_BOTTOM, NDS_STACKED, NDS_SIDE),
    "landscape" to listOf(NDS_TOP, NDS_BOTTOM, NDS_STACKED, NDS_SIDE),
    "portrait-tabletop" to listOf(NDS_TOP, NDS_BOTTOM, NDS_HALVES, NDS_SIDE),
)

/** The layout each orientation opens in when nothing is saved: the two screens, one over the other. */
private val NDS_DEFAULT = mapOf("portrait" to NDS_STACKED, "landscape" to NDS_STACKED, "portrait-tabletop" to NDS_HALVES)

/** The screen gaps DeSmuME takes (desmume_screens_gap), in core pixels: one per half puts the fold in the gap. */
val NDS_SCREEN_GAPS = (0..100).toList()

/** Azahar's layout options (issue 1391): its layout, and which screen a single-screen layout shows. */
private fun azahar(layout: String, screen: String = "Top") = listOf("citra_layout_option" to layout, "citra_swap_screen" to screen)

// Azahar's pictures: the top screen is 400 x 240, the bottom one 320 x 240. One over the other it draws them with
// no gap, the bottom one centred under the top (400 x 480); side by side, the top one on the left (720 x 240).
private val N3DS_TOP = ScreenLayout("top", azahar("single_screen"), 400f / 240f, R.string.game_screens_top, Console.N3DS)
private val N3DS_BOTTOM = ScreenLayout("bottom", azahar("single_screen", "Bottom"), 320f / 240f, R.string.game_screens_bottom, Console.N3DS)
private val N3DS_STACKED = ScreenLayout("stacked", azahar("default"), 400f / 480f, R.string.game_screens_stacked, Console.N3DS)
private val N3DS_SIDE = ScreenLayout("side", azahar("side_by_side"), 720f / 240f, R.string.game_screens_side, Console.N3DS)

/**
 * A two-screen console's layouts on the core that switches them: every layout each orientation offers ([layouts], in
 * the pause menu's order), the one each opens in ([defaults]), and the file under the app's files that remembers the
 * player's ([fileName]: "portrait=id", "landscape=id" and, with a tabletop page, "portrait-tabletop=id" lines; a
 * file from before tabletop has no third and opens it on its default). [cores]: the cores, by a part of their id,
 * that take the layouts' options; on another (melonDS) the skin draws the screens one over the other.
 */
open class ScreenLayouts(
    val console: Console,
    private val fileName: String,
    private val layouts: Map<String, List<ScreenLayout>>,
    private val defaults: Map<String, ScreenLayout>,
    private val cores: List<String>,
) {
    private fun file(filesDir: java.io.File) = java.io.File(filesDir, fileName)

    private fun saved(filesDir: java.io.File) = runCatching { file(filesDir).readLines() }.getOrDefault(emptyList())
        .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    /** A saved layout the orientation no longer has falls back to its default. */
    private fun pick(saved: Map<String, String>, orientation: String) = find(orientation, saved[orientation]) ?: default(orientation)

    /** Whether the core [coreId] switches these layouts. */
    fun switchedBy(coreId: String?): Boolean = cores.any { it in coreId.orEmpty() }

    /** Whether the half-open fold has a page of its own (the DS's, which puts the fold in the gap between the screens). */
    val tabletop: Boolean get() = TABLETOP in layouts

    /** The layout that shows both screens one over the other, which a skin without layout pages draws. */
    val stacked: ScreenLayout get() = default("portrait")

    /** The layout [orientation] opens in when nothing is saved for it. */
    fun default(orientation: String): ScreenLayout = defaults.getValue(orientation)

    fun load(filesDir: java.io.File): Pair<ScreenLayout, ScreenLayout> {
        val saved = saved(filesDir)
        return pick(saved, "portrait") to pick(saved, "landscape")
    }

    /** The layout the tabletop posture opens in. */
    fun loadTabletop(filesDir: java.io.File): ScreenLayout = pick(saved(filesDir), TABLETOP)

    /** The saved file as it is, "" for none: a skin cache key carries it (issue 917). */
    fun savedText(filesDir: java.io.File): String = runCatching { file(filesDir).readText() }.getOrDefault("")

    fun save(filesDir: java.io.File, orientation: String, layout: ScreenLayout) {
        val saved = saved(filesDir)
        val text = layouts.keys.joinToString("") { o -> "$o=${if (o == orientation) layout.id else pick(saved, o).id}\n" }
        runCatching { file(filesDir).writeText(text) }
    }

    /**
     * The layouts the quick key steps through in [orientation], the ones that fit right now: side by side only where
     * it has room, in landscape with a [gamepad] (no virtual buttons beside the picture) or on a [tablet], whose side
     * columns leave it as much room as one above the other. The full list is the pause menu's.
     */
    fun cycle(orientation: String, gamepad: Boolean, tablet: Boolean): List<ScreenLayout> =
        of(orientation).filter { it.id != SIDE || (orientation == "landscape" && (gamepad || tablet)) }

    /** The layout after [current] in [cycle]; the cycle's first when [current] is not in it (picked from the list). */
    fun step(cycle: List<ScreenLayout>, current: String?): ScreenLayout =
        cycle[(cycle.indexOfFirst { it.id == current } + 1) % cycle.size]

    /** The layout after [current] in [orientation]'s quick cycle. */
    fun next(orientation: String, current: String?, gamepad: Boolean = false, tablet: Boolean = false): ScreenLayout =
        step(cycle(orientation, gamepad, tablet), current)

    /** The layouts [orientation] offers, in the menu's order; none for an orientation the console has no layouts for. */
    fun of(orientation: String): List<ScreenLayout> = layouts[orientation].orEmpty()

    /** [orientation]'s layout called [id], or null when it has none by that id. */
    fun find(orientation: String, id: String?): ScreenLayout? = of(orientation).firstOrNull { it.id == id }

    /** The orientation whose layouts apply: the tabletop overlay when it is shown (and the console has one), else the window's. */
    fun orientation(tabletopShown: Boolean, landscape: Boolean): String = when {
        tabletopShown && tabletop -> TABLETOP
        landscape -> "landscape"
        else -> "portrait"
    }

    /**
     * Whether an overlay switch is the player's (the skin's screens key) and its layout worth naming: the
     * orientation did not change ([sameOrientation]) and the layout did. Turning the device, which lands on the
     * remembered layout, a posture or gamepad switch and the hide key keep the layout and name nothing.
     */
    fun announce(sameOrientation: Boolean, previous: String?, shown: String): Boolean =
        sameOrientation && previous != null && previous != shown

    /**
     * Whether an overlay switch that reached the engine is one the app has since superseded: it [asked] for a newer
     * layout of the same orientation, which lands next. Such a switch changes nothing and names nothing.
     */
    fun superseded(asked: NdsShown?, orientation: String, shown: String): Boolean =
        asked != null && asked.orientation == orientation && asked.layout != shown

    companion object {
        private const val SIDE = "side"

        /** The two-screen layouts of [console], or null for a console with one screen. */
        fun of(console: Console?): ScreenLayouts? = when (console) {
            Console.NDS -> NdsLayouts
            Console.N3DS -> N3dsLayouts
            else -> null
        }

        /** The two-screen layouts of [console] when [coreId] switches them, else null. */
        fun switched(console: Console?, coreId: String?): ScreenLayouts? = of(console)?.takeIf { it.switchedBy(coreId) }
    }
}

/** The DS's layouts on DeSmuME, remembered in `nds-layout`; its tabletop page puts the fold between the screens. */
object NdsLayouts : ScreenLayouts(Console.NDS, "nds-layout", NDS_LAYOUTS, NDS_DEFAULT, listOf("desmume"))

/**
 * The 3DS's layouts on Azahar (issue 1391), remembered in `n3ds-layout`. No tabletop page: Azahar has no gap between
 * its screens to put the fold in.
 */
object N3dsLayouts : ScreenLayouts(
    Console.N3DS, "n3ds-layout",
    mapOf(
        "portrait" to listOf(N3DS_TOP, N3DS_BOTTOM, N3DS_STACKED, N3DS_SIDE),
        "landscape" to listOf(N3DS_TOP, N3DS_BOTTOM, N3DS_STACKED, N3DS_SIDE),
    ),
    mapOf("portrait" to N3DS_STACKED, "landscape" to N3DS_STACKED),
    listOf("azahar"),
)

/** Whether [this] console has two screens. */
val Console.twoScreens: Boolean get() = ScreenLayouts.of(this) != null

/** The NDS screens the activity shows: the [orientation] in use and its [layout]'s id. */
data class NdsShown(val orientation: String, val layout: String)
