package com.openemux.mobile.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.Tag
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Issue 1076, on a device: in a game together the pause sheet's header keeps its text readable. The
 * "Playing together · Player 1" tag once sat beside the subtitle and took its width, so "Playing now · Snes9x" came
 * out one letter per line. Laid out as the sheet does it (cart, text, close button), on a narrow phone and with the
 * longer Portuguese and German strings.
 */
@RunWith(AndroidJUnit4::class)
class PauseHeaderInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun portugueseOnANarrowPhone() = check(320.dp, "Jogando agora · Snes9x", "Jogando junto · Jogador 1")

    @Test
    fun germanOnANarrowPhone() = check(320.dp, "Wird gerade gespielt · Genesis Plus GX", "Gemeinsam spielen · Spieler 2")

    @Test
    fun wideWindow() = check(700.dp, "Playing now · Snes9x", "Playing together · Player 1")

    private fun check(width: Dp, subtitle: String, tag: String) {
        compose.setContent {
            OpenEmuxTheme {
                Row(Modifier.width(width), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(92.dp, 60.dp))
                    PauseHeaderText("Goof Troop", subtitle, Modifier.weight(1f), tags = true) {
                        Tag(tag, Oe.AccentSoft, Oe.AccentOnSoft)
                    }
                    Box(Modifier.size(44.dp))
                }
            }
        }
        val title = compose.onNodeWithTag(PauseHeaderTitleTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val sub = compose.onNodeWithTag(PauseHeaderSubtitleTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tags = compose.onNodeWithTag(PauseHeaderTagsTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        compose.onNodeWithText(tag, useUnmergedTree = true).assertExists()

        // The subtitle gets the text column's width, not a sliver of it, and stays on one line.
        assertTrue("subtitle only ${sub.width} wide", sub.width >= 120.dp)
        assertTrue("subtitle on more than one line: ${sub.height}", sub.height < 28.dp)
        assertTrue("title on more than one line: ${title.height}", title.height < 34.dp)
        // The tag is on a line of its own, under the subtitle.
        assertTrue("the tags (${tags.top}) are not under the subtitle (${sub.bottom})", tags.top >= sub.bottom)
    }
}
