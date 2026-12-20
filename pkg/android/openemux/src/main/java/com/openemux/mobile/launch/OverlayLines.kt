package com.openemux.mobile.launch

import java.util.Locale

/**
 * The descriptor lines [SkinRenderer] and [ImportedSkinRenderer] write the
 * same way, so a change to how a control behaves reaches both kinds of skin.
 */
internal object OverlayLines {

    /** How far the D-pad's circle travels from the centre, over the D-pad's half-size (44 of its 120 units). */
    const val DPAD_TRAVEL = 44f / 60f

    /** How many times its start zone a held control follows its finger over: the whole screen, wherever the control is. */
    const val WHOLE_SCREEN = 20f

    /**
     * An eight-way D-pad area's keys: it is touched [reach] times its half-size on each side of its centre
     * (left, top, right, bottom, as [OverlayDesc.reach]), steers by the thumb's angle to that centre with a dead zone in the middle, and
     * once held follows that finger over the whole screen, ahead of every other control. Binds other than the
     * engine's defaults are named.
     */
    fun dpad(cfg: StringBuilder, key: String, binds: List<String>, reach: FloatArray) {
        reach(cfg, key, "x", "left", "right", reach[0], reach[2])
        reach(cfg, key, "y", "up", "down", reach[1], reach[3])
        cfg.append("${key}_range_mod = $WHOLE_SCREEN\n")
        cfg.append("${key}_range_mod_exclusive = true\n")
        cfg.append("${key}_dead_zone = 0.25\n")
        listOf("up", "down", "left", "right").zip(binds).forEach { (dir, bind) ->
            if (bind != dir) cfg.append("${key}_$dir = \"$bind\"\n")
        }
    }

    /**
     * A stick's touch zone: it starts [reach] times its range on each side of its centre (left, top, right, bottom,
     * as [TouchZones.reach]), over a rectangle, so a neighbour on one side does not take the other side's reach with
     * it. Once held, the zone grows [held] times and wins over the controls around it: drifting past the rim keeps
     * steering.
     */
    fun stickZone(cfg: StringBuilder, key: String, reach: FloatArray, held: Float = 2f) {
        listOf("left", "up", "right", "down").forEachIndexed { k, dir ->
            cfg.append(String.format(Locale.US, "%s_reach_%s = %.3f\n", key, dir, reach[k]))
        }
        cfg.append("${key}_hitbox_rect = true\n")
        cfg.append("${key}_range_mod = $held\n")
        cfg.append("${key}_range_mod_exclusive = true\n")
    }

    /** One axis's reach: both sides in one key when they match, each on its own otherwise. */
    private fun reach(cfg: StringBuilder, key: String, axis: String, a: String, b: String, ra: Float, rb: Float) {
        if (ra == rb) {
            cfg.append(String.format(Locale.US, "%s_reach_%s = %.4f\n", key, axis, ra))
        } else {
            cfg.append(String.format(Locale.US, "%s_reach_%s = %.4f\n", key, a, ra))
            cfg.append(String.format(Locale.US, "%s_reach_%s = %.4f\n", key, b, rb))
        }
    }

    /** A stick's knob goes [ranges] times half the desc's rect from its centre, past it, and the value peaks there. */
    fun travel(cfg: StringBuilder, key: String, ranges: Float) {
        cfg.append(String.format(Locale.US, "%s_stick_travel = %.4f\n", key, ranges))
    }

    /** The [image] the engine stretches over the desc's rect, moves with the thumb and recentres on release. */
    fun knob(cfg: StringBuilder, key: String, image: String) {
        cfg.append("${key}_overlay = \"$image\"\n")
        cfg.append("${key}_movable = true\n")
    }
}
