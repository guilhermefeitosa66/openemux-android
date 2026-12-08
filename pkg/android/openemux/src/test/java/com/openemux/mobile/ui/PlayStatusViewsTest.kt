package com.openemux.mobile.ui

import com.openemux.mobile.data.PlayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** How a play status is named and drawn (issue 1177). */
class PlayStatusViewsTest {
    @Test
    fun `every status has a name of its own`() {
        val names = PlayStatus.entries.map { playStatusLabel(it) }
        assertEquals(names.size, names.toSet().size)
        assertFalse(gameInfoLabel("status") in names)
    }

    @Test
    fun `the backlog and no status draw nothing, the rest a mark`() {
        assertNull(playStatusIcon(null))
        assertNull(playStatusIcon(PlayStatus.WANT_TO_PLAY))
        for (s in PlayStatus.entries - PlayStatus.WANT_TO_PLAY) assertNotNull(playStatusIcon(s))
        assertEquals(Icons.Play, playStatusIcon(PlayStatus.PLAYING))
        assertEquals(Icons.Check, playStatusIcon(PlayStatus.BEATEN))
        assertEquals(Icons.Trophy, playStatusIcon(PlayStatus.MASTERED))
        assertEquals(Icons.Close, playStatusIcon(PlayStatus.DROPPED))
        // Completed and Mastered share the trophy; Mastered's is solid, not only gold.
        assertEquals(listOf(PlayStatus.PLAYING, PlayStatus.MASTERED), PlayStatus.entries.filter { filledMark(it) })
    }

    @Test
    fun `a selection shares a status only when every game has the same`() {
        assertEquals(PlayStatus.BEATEN, sharedStatus(listOf(PlayStatus.BEATEN, PlayStatus.BEATEN)))
        assertNull(sharedStatus(listOf(PlayStatus.BEATEN, null)))
        assertNull(sharedStatus(listOf(PlayStatus.BEATEN, PlayStatus.PLAYING)))
        assertNull(sharedStatus(emptyList()))
    }
}
