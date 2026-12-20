package com.openemux.mobile.launch

/**
 * How far a held on-screen stick's knob goes (issue 1400): past the edge of its well, as far as the thumb goes, so a small,
 * a medium and a full push are told apart without looking.
 */
internal object StickTravel {

    /** How far the knob's centre goes from the well's, as a share of the well's radius. */
    const val OF_WELL = 1.2f

    /** The least it goes, in dp: a C stick is small, and the thumb is not. */
    const val LEAST_DP = 48f

    /** The most it goes for that least, as a share of the well's radius: the knob stays by its stick. */
    const val MOST_OF_WELL = 2f

    /** Half the side of the arrow's image, as a share of the well's radius. */
    const val ARROW_HALF = 0.23f

    /** The travel in pixels of a knob whose well has radius [well] pixels, on a screen of [density] pixels per dp. */
    fun travel(well: Float, density: Float): Float = maxOf(well * OF_WELL, minOf(LEAST_DP * density, well * MOST_OF_WELL))
}
