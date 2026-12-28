package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GraphicsKind
import com.openemux.mobile.data.GraphicsSettings
import com.openemux.mobile.game.BestSettings
import com.openemux.mobile.game.GameGraphics
import com.openemux.mobile.game.GraphicsPage
import com.openemux.mobile.game.TestState
import com.openemux.mobile.ui.Card
import com.openemux.mobile.ui.GraphicsChoices
import com.openemux.mobile.ui.GraphicsRows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Graphics settings (issue 1531): the rows as the console and a game list them, a setting's list, and the pause
 * sheet's Graphics page with its restart note and *Find the best settings* at each step. GameCube values, no game.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class GraphicsLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    private val dolphin = GraphicsSettings.of("dolphin")
    private val resolution = GraphicsSettings.find("dolphin", GraphicsKind.RESOLUTION)!!

    private fun game(achievements: Boolean = false, core: String = "dolphin") = GameGraphics(
        Console.GC, core, "GC/Demo.iso", mapOf("dolphin_efb_scale" to "3"), mapOf("dolphin_max_anisotropy" to "4"),
        picks = null, achievements = achievements, hardcore = false, resumable = true, screenHeight = 1080,
    ) {}

    @Test
    fun rows() = Lookbook(compose).apply {
        val src = "ui/GraphicsRows.kt"
        shot("graphics-rows", "GraphicsRows", src, state = "console") {
            Card(Modifier.padding(16.dp)) { GraphicsRows(dolphin, mapOf("dolphin_efb_scale" to "2"), null) {} }
        }
        shot("graphics-rows", "GraphicsRows", src, state = "game") {
            Card(Modifier.padding(16.dp)) { GraphicsRows(dolphin, mapOf("dolphin_efb_scale" to "3"), mapOf("dolphin_max_anisotropy" to "4")) {} }
        }
        shot("graphics-choices", "GraphicsChoices", src) {
            androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) { GraphicsChoices(resolution, "3", "2") {} }
        }
    }.run()

    @Test
    fun pausePage() = Lookbook(compose).apply {
        val src = "game/GraphicsPage.kt"
        shot("graphics-page", "GraphicsPage", src) { GraphicsPage(game()) {} }
        shot("graphics-page", "GraphicsPage", src, state = "restart") { GraphicsPage(game(), restartFirst = true) {} }
        shot("graphics-page", "GraphicsPage", src, state = "achievements") { GraphicsPage(game(achievements = true)) {} }
        shot("graphics-page", "GraphicsPage", src, state = "testing") { GraphicsPage(game().also { it.test = TestState.Running(2, 3) }) {} }
        val choices = GraphicsSettings.candidates("dolphin", 1080)
        val result = BestSettings.Result.Recommended(
            choices[1], listOf(BestSettings.Sample(choices[0], 190.0, true), BestSettings.Sample(choices[1], 96.0, true), BestSettings.Sample(choices[2], 61.0, false)),
            60, choices[2],
        )
        shot("graphics-page", "GraphicsPage", src, state = "result") { GraphicsPage(game().also { it.test = TestState.Done(result) }) {} }
        // Already at the original, and nothing holds more: nothing to apply, only Close.
        val none = BestSettings.Result.Recommended(choices[0], listOf(BestSettings.Sample(choices[0], 52.0, false)), 60, choices[0])
        val original = GameGraphics(Console.GC, "dolphin", "GC/Demo.iso", emptyMap(), mapOf("dolphin_efb_scale" to "1"), null, false, false, true, 1080) {}
        shot("graphics-page", "GraphicsPage", src, state = "result-none") { GraphicsPage(original.also { it.test = TestState.Done(none) }) {} }
        shot("graphics-page", "GraphicsPage", src, state = "failed") { GraphicsPage(game().also { it.test = TestState.Failed }) {} }
    }.run()
}
