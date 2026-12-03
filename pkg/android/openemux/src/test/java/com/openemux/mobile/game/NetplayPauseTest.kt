package com.openemux.mobile.game

import com.openemux.mobile.game.PauseTile.AUDIO
import com.openemux.mobile.game.PauseTile.CHANGE_SKIN
import com.openemux.mobile.game.PauseTile.QUIT
import com.openemux.mobile.game.PauseTile.SCREENSHOT
import com.openemux.mobile.game.PauseTile.SHADER
import com.openemux.mobile.netplay.NetplayRole
import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The pause sheet of a game together: no speed, no menu, and no Load for player 2 (issue 1076). */
class NetplayPauseTest {
    private fun session(netplay: NetplayRole?, hardcore: Boolean = false) = PauseSession(
        title = "Game", cartPath = null, statesDir = File("s"), romBase = "game", shadersDir = File("sh"), shader = "",
        coreName = "FCEUmm", startedAt = 0, hardcore = hardcore, netplay = netplay,
    )

    @Test
    fun `a game together keeps no speed, skin editing or engine menu tiles`() {
        assertEquals(listOf(SCREENSHOT, SHADER, AUDIO, CHANGE_SKIN, QUIT), pauseTiles(nds = false, skin = true, tabletop = false, netplay = true))
    }

    @Test
    fun `only player 2 and hardcore lose loading states`() {
        assertTrue(session(null).canLoadStates)
        assertTrue(session(NetplayRole.HOST).canLoadStates)
        assertFalse(session(NetplayRole.CLIENT).canLoadStates)
        assertFalse(session(null, hardcore = true).canLoadStates)
    }

    @Test
    fun `each side has its own tag`() {
        assertEquals(R.string.netplay_session_tag_host, netplayTag(NetplayRole.HOST))
        assertEquals(R.string.netplay_session_tag_client, netplayTag(NetplayRole.CLIENT))
    }
}
