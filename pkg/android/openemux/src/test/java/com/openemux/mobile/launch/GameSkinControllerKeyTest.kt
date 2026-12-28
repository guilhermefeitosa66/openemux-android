package com.openemux.mobile.launch

import com.openemux.mobile.game.WiiControllerKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A skin's folder names the overlays whose package drew the Wii's Controller key, for the game's button (issue 1519). */
class GameSkinControllerKeyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theMarkNamesThePackagesOwnOverlaysAndFollowsTheSkinDrawnLast() {
        val dir = tmp.newFolder("skin")
        val mark = File(dir, WiiControllerKey.DRAWN_MARK)
        val cfg = File(dir, "package.cfg").apply {
            writeText("overlays = 2\noverlay0_name = \"portrait\"\noverlay0_descs = 1\noverlay1_name = \"landscape\"\n")
        }
        GameSkin.markControllerKey(dir, cfg)
        assertEquals(setOf("portrait", "landscape"), WiiControllerKey.drawnOverlays(mark.readText()))
        // Redrawn with a skin that has no such key (the player's own): the mark goes.
        GameSkin.markControllerKey(dir, null)
        assertFalse(mark.exists())
        GameSkin.markControllerKey(dir, null)
        assertFalse(mark.exists())
        // A package config with no overlay, or none to read, marks nothing.
        GameSkin.markControllerKey(dir, File(dir, "empty.cfg").apply { writeText("overlays = 0\n") })
        assertFalse(mark.exists())
        GameSkin.markControllerKey(dir, File(dir, "missing.cfg"))
        assertFalse(mark.exists())
    }
}
