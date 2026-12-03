package com.openemux.mobile.game

import android.content.res.Configuration
import android.content.res.Resources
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
import androidx.test.platform.app.InstrumentationRegistry
import com.retroarch.R
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.Tag
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * Issue 1076, on a device: in a game together the pause sheet's header keeps its text readable. The
 * "Playing together · Player 1" tag once sat beside the subtitle and took its width, so "Playing now · Snes9x" came
 * out one letter per line. Laid out as the sheet does it (cart, text, close button), with the app's own strings, on a
 * narrow phone in Portuguese, German and Tamil (the longest) and on a wide window.
 */
@RunWith(AndroidJUnit4::class)
class PauseHeaderInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun portugueseOnANarrowPhone() = check(320.dp, "pt-BR")

    @Test
    fun germanOnANarrowPhone() = check(320.dp, "de")

    // The longest strings, with both tags: the second one wraps to a line of its own instead of being squeezed.
    @Test
    fun tamilWithBothTagsOnANarrowPhone() = check(320.dp, "ta", hardcore = true)

    @Test
    fun wideWindow() = check(700.dp, "en")

    /** The app's own strings in [locale]: the subtitle of a Genesis Plus GX game, the tags of player 1. */
    private fun strings(locale: String): Resources {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(target.resources.configuration).apply { setLocale(Locale.forLanguageTag(locale)) }
        return target.createConfigurationContext(config).resources
    }

    private fun check(width: Dp, locale: String, hardcore: Boolean = false) {
        val res = strings(locale)
        val subtitle = res.getString(R.string.game_playing_now, "Genesis Plus GX")
        val tag = res.getString(R.string.netplay_session_tag_host)
        val hardcoreTag = res.getString(R.string.game_hardcore_tag)
        compose.setContent {
            OpenEmuxTheme {
                Row(Modifier.width(width), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(92.dp, 60.dp))
                    PauseHeaderText("Goof Troop", subtitle, Modifier.weight(1f), tags = true) {
                        if (hardcore) Tag(hardcoreTag, Oe.WarnBg, Oe.WarnText)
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
        // Each tag is a one-line pill, never squeezed into a column of its own.
        val pill = compose.onNodeWithText(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("the tag is squeezed: ${pill.width} x ${pill.height}", pill.height < 28.dp && pill.width > 60.dp)
    }
}
