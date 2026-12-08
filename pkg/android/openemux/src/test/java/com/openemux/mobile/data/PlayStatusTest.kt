package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The play status (issue 1177): its ids, its order, and the rules for what a RetroAchievements award may set. */
class PlayStatusTest {
    @Test
    fun `the ids are the desktop's and unknown ones read as none`() {
        assertEquals(listOf("playing", "want_to_play", "beaten", "completed", "mastered", "dropped"), PlayStatus.entries.map { it.id })
        PlayStatus.entries.forEach { assertEquals(it, PlayStatus.parse(it.id)) }
        assertNull(PlayStatus.parse(null))
        assertNull(PlayStatus.parse(""))
        assertNull(PlayStatus.parse("Playing"))
        assertEquals(PlayStatus.entries.toSet(), PlayStatus.MENU.toSet())
        assertEquals(PlayStatus.WANT_TO_PLAY, PlayStatus.MENU.first())
    }

    @Test
    fun `the sort puts playing first, no status in the middle and dropped last`() {
        val order = (PlayStatus.entries + listOf<PlayStatus?>(null)).sortedBy { PlayStatus.sortRank(it) }
        assertEquals(
            listOf(PlayStatus.PLAYING, PlayStatus.WANT_TO_PLAY, null, PlayStatus.BEATEN, PlayStatus.COMPLETED, PlayStatus.MASTERED, PlayStatus.DROPPED),
            order,
        )
    }

    @Test
    fun `each award kind stands for a status`() {
        assertEquals(PlayStatus.BEATEN, PlayStatus.fromAward("beaten-softcore"))
        assertEquals(PlayStatus.BEATEN, PlayStatus.fromAward("beaten-hardcore"))
        assertEquals(PlayStatus.COMPLETED, PlayStatus.fromAward("completed"))
        assertEquals(PlayStatus.MASTERED, PlayStatus.fromAward("mastered"))
        assertNull(PlayStatus.fromAward(null))
        assertNull(PlayStatus.fromAward("unknown"))
    }

    @Test
    fun `an award fills an empty or automatic status, only forward`() {
        assertEquals(PlayStatus.BEATEN, PlayStatus.suggest(null, false, "beaten-softcore"))
        assertEquals(PlayStatus.MASTERED, PlayStatus.suggest(null, false, "mastered"))
        assertEquals(PlayStatus.COMPLETED, PlayStatus.suggest(PlayStatus.BEATEN, true, "completed"))
        assertEquals(PlayStatus.MASTERED, PlayStatus.suggest(PlayStatus.COMPLETED, true, "mastered"))
        // Never backward, never the same again.
        assertNull(PlayStatus.suggest(PlayStatus.MASTERED, true, "beaten-hardcore"))
        assertNull(PlayStatus.suggest(PlayStatus.BEATEN, true, "beaten-hardcore"))
        // No award, or one this version does not know: nothing.
        assertNull(PlayStatus.suggest(null, false, null))
        assertNull(PlayStatus.suggest(PlayStatus.BEATEN, true, "other"))
    }

    @Test
    fun `a status the player chose is never changed, the award is offered instead`() {
        for (chosen in PlayStatus.entries) assertNull(PlayStatus.suggest(chosen, false, "mastered"))
        assertEquals(PlayStatus.BEATEN, PlayStatus.offered(PlayStatus.PLAYING, false, "beaten-softcore"))
        assertEquals(PlayStatus.MASTERED, PlayStatus.offered(PlayStatus.COMPLETED, false, "mastered"))
        assertEquals(PlayStatus.COMPLETED, PlayStatus.offered(PlayStatus.DROPPED, false, "completed"))
        assertEquals(PlayStatus.BEATEN, PlayStatus.offered(PlayStatus.WANT_TO_PLAY, false, "beaten-hardcore"))
        // Nothing to offer: no status (the award applies by itself), an automatic one, no award, or one not ahead.
        assertNull(PlayStatus.offered(null, false, "mastered"))
        assertNull(PlayStatus.offered(PlayStatus.BEATEN, true, "mastered"))
        assertNull(PlayStatus.offered(PlayStatus.PLAYING, false, null))
        assertNull(PlayStatus.offered(PlayStatus.MASTERED, false, "completed"))
        assertNull(PlayStatus.offered(PlayStatus.BEATEN, false, "beaten-hardcore"))
    }

    @Test
    fun `a status the player cleared stays empty, the award is offered instead`() {
        assertNull(PlayStatus.suggest(null, false, "beaten-softcore", cleared = true))
        assertEquals(PlayStatus.BEATEN, PlayStatus.offered(null, false, "beaten-softcore", cleared = true))
        assertNull(PlayStatus.offered(null, false, null, cleared = true))
    }
}
