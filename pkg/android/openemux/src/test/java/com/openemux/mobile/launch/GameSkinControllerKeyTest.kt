package com.openemux.mobile.launch

import com.openemux.mobile.game.WiiControllerKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A skin's folder says whether its package drew the Wii's Controller key, for the game's button (issue 1519). */
class GameSkinControllerKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theMarkFollowsTheSkinDrawnLast() {
        val dir = tmp.newFolder("skin")
        val mark = File(dir, WiiControllerKey.DRAWN_MARK)
        GameSkin.markControllerKey(dir, drawn = true)
        assertTrue(mark.isFile)
        GameSkin.markControllerKey(dir, drawn = true)
        assertTrue(mark.isFile)
        // Redrawn with a skin that has no such key (the player's own): the mark goes.
        GameSkin.markControllerKey(dir, drawn = false)
        assertFalse(mark.exists())
        GameSkin.markControllerKey(dir, drawn = false)
        assertFalse(mark.exists())
    }
}
