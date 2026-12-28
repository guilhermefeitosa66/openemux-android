package com.openemux.mobile.game

/** An action tile of the pause sheet's main page. */
enum class PauseTile(
    /** A toggle lights up while it is on; every other tile is an action and never does (issue 862). */
    val toggle: Boolean = false,
) {
    FAST_FORWARD(toggle = true),
    SLOW_MOTION(toggle = true),
    SCREENSHOT,
    SHADER,
    /** The console's core has graphics settings (issue 1531): Resolution and the rest, for this game. */
    GRAPHICS,
    /** NDS only: the screens' layout. */
    SCREENS,
    AUDIO(toggle = true),
    /** Wii only: the controller the game plays with (issue 1519). */
    CONTROLLER,
    CHANGE_SKIN,
    EDIT_SKIN,
    /** The on-screen controls on or off, with or without a controller (issue 865). */
    TOUCH_CONTROLS(toggle = true),
    RETROARCH_MENU,
    /** Always the last one, in the muted Audio tile's red (issue 875): it ends the game, as the button it replaced did. */
    QUIT,
}

/**
 * The tiles the pause sheet shows, in reading order (issue 862): every action is a tile, the ones that were list rows
 * after the rest. Save states has no tile: "See all" under the slot slider opens that list (issue 867). [nds] adds the
 * screens' layout before Audio; [skin] (a game drawn with a skin) adds Change skin and Edit skin, which a half-open fold
 * ([tabletop]) never offers; [touch] (a skin with a gamepad layout) adds Touch controls before the RetroArch menu. Quit closes
 * the grid in every form (issue 875). A game together ([netplay], issue 1076) has no speed tiles, no Edit skin (the
 * editor leaves the game, which ends a session) and no RetroArch menu. A Wii game ([wii], issue 1519) adds its Controller
 * after Audio, out of a game together. A console whose core has graphics settings ([graphics], issue 1531) adds Graphics
 * after Shader, out of a game together.
 */
fun pauseTiles(
    nds: Boolean, skin: Boolean, tabletop: Boolean, touch: Boolean = false, netplay: Boolean = false, wii: Boolean = false,
    graphics: Boolean = false,
): List<PauseTile> = buildList {
    if (!netplay) {
        add(PauseTile.FAST_FORWARD)
        add(PauseTile.SLOW_MOTION)
    }
    add(PauseTile.SCREENSHOT)
    add(PauseTile.SHADER)
    if (graphics && !netplay) add(PauseTile.GRAPHICS)
    if (nds) add(PauseTile.SCREENS)
    add(PauseTile.AUDIO)
    if (wii && !netplay) add(PauseTile.CONTROLLER)
    if (skin && !tabletop) {
        add(PauseTile.CHANGE_SKIN)
        if (!netplay) add(PauseTile.EDIT_SKIN)
    }
    if (touch) add(PauseTile.TOUCH_CONTROLS)
    if (!netplay) add(PauseTile.RETROARCH_MENU)
    add(PauseTile.QUIT)
}

/**
 * The pause sheet's Touch controls tile (issue 865), offered with or without a controller: [on] while the on-screen
 * controls are shown; [onChange] turns them on or off.
 */
class TouchToggle(val on: Boolean, val onChange: (Boolean) -> Unit)
