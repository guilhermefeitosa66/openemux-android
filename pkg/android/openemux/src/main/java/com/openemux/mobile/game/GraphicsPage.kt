package com.openemux.mobile.game

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.GraphicsKind
import com.openemux.mobile.data.GraphicsPicks
import com.openemux.mobile.data.GraphicsSetting
import com.openemux.mobile.data.GraphicsSettings
import com.openemux.mobile.ui.Card
import com.openemux.mobile.ui.GraphicsChoices
import com.openemux.mobile.ui.GraphicsChoicesTitle
import com.openemux.mobile.ui.GraphicsRows
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.PrimaryButton
import com.openemux.mobile.ui.SecondaryButton
import com.openemux.mobile.ui.Type
import com.openemux.mobile.ui.graphicsChoiceName
import com.retroarch.R
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The pause sheet's Graphics page as the game has it (issue 1531): the console and core it plays, the game's own values
 * ([own]) and the console's under them ([consoleValues]), where a change goes for the library
 * ([picks]) and what this session allows. [onRestart] quits with the auto state saved and has the library start the game
 * again, resumed.
 */
class GameGraphics(
    val console: Console,
    val core: String,
    val romKey: String,
    own: Map<String, String>,
    consoleValues: Map<String, String>,
    val picks: File?,
    /** RetroAchievements is on for the session: the test could unlock one, so it is not offered. */
    val achievements: Boolean,
    val hardcore: Boolean,
    /** The session can quit and come back where it was (not hardcore or a starting point). */
    val resumable: Boolean,
    /** The screen's height in pixels, which the test's candidates go up to. */
    val screenHeight: Int,
    val onRestart: () -> Unit,
) {
    /** The game's own values. */
    var own by mutableStateOf(own)
    /** The console's, under the game's. */
    var consoleValues by mutableStateOf(consoleValues)

    /** The value [setting] plays with now: the game's, else the console's; null for the core's default. */
    fun current(setting: GraphicsSetting): String? = own[setting.key] ?: consoleValues[setting.key]

    val settings: List<GraphicsSetting> get() = GraphicsSettings.of(core)

    /** Why *Find the best settings* is not offered, or null when it is. */
    @get:StringRes
    val testBlocked: Int?
        get() = when {
            hardcore -> R.string.graphics_test_off_hardcore
            achievements -> R.string.graphics_test_off_achievements
            GraphicsSettings.candidates(core, screenHeight).size < 2 -> R.string.graphics_test_off_restart
            else -> null
        }

    /**
     * Sets [key] to [value] for this game (null: back to the console's): saved for the library, and sent to the engine
     * at once when the core applies it while running; true when it applies only after a restart, which is then what
     * puts it in place (a core reading a restart-only option mid-game could draw it half applied).
     */
    fun set(setting: GraphicsSetting, value: String?, send: (String) -> Unit = { RaCommand.send(it) }): Boolean {
        own = if (value == null) own - setting.key else own + (setting.key to value)
        record(GraphicsPicks.rom(romKey), mapOf(setting.key to value))
        if (setting.live) (value ?: consoleValues[setting.key] ?: setting.default)?.let { send("SET_CORE_OPTION ${setting.key} $it") }
        return !setting.live
    }

    /** Saves [value] of [setting] for every game of the console, the games' own values of it given up. */
    fun setForConsole(setting: GraphicsSetting, value: String, send: (String) -> Unit = { RaCommand.send(it) }): Boolean {
        own = own - setting.key
        consoleValues = consoleValues + (setting.key to value)
        record(GraphicsPicks.console(console), mapOf(setting.key to value))
        if (setting.live) send("SET_CORE_OPTION ${setting.key} $value")
        return !setting.live
    }

    private val writes = mutableListOf<Thread>()

    private fun record(target: String, change: Map<String, String?>) {
        val dir = picks ?: return
        // Off the sheet's scope: closing the sheet right after the pick must not cancel the write.
        val write = thread(name = "graphics-pick") { GraphicsPicks.record(dir, target, change) }
        synchronized(writes) { writes += write }
    }

    /** Waits for the picks still being written: before a restart, whose quit ends the process. */
    fun flush(timeoutMs: Long = 2000) {
        val pending = synchronized(writes) { writes.toList().also { writes.clear() } }
        val until = System.currentTimeMillis() + timeoutMs
        pending.forEach { it.join((until - System.currentTimeMillis()).coerceAtLeast(1)) }
    }

    /** *Find the best settings*: where it is. Kept here, not in the page, so closing the sheet does not lose a test. */
    internal var test by mutableStateOf<TestState>(TestState.Idle)
    private val cancel = AtomicBoolean(false)
    @Volatile private var afterTest: (() -> Unit)? = null

    /**
     * Runs [best] on its own thread from where the game is, [test] following it. [post] runs the end on the main thread.
     */
    fun startTest(
        best: BestSettings = BestSettings({ c, t -> RaCommand.ask(c, t) }, log = { Log.w("OpenEmux", "Find the best settings: $it") }),
        post: (() -> Unit) -> Unit = { Handler(Looper.getMainLooper()).post(it) },
    ) {
        val resolution = GraphicsSettings.find(core, GraphicsKind.RESOLUTION) ?: return
        if (test is TestState.Running) return
        cancel.set(false)
        test = TestState.Running(0, 0)
        thread(name = "graphics-test") {
            val r = best.run(
                resolution, GraphicsSettings.candidates(core, screenHeight), current(resolution),
                cancelled = { cancel.get() }, progress = { step, of -> post { test = TestState.Running(step, of) } },
            )
            post {
                test = when (r) {
                    is BestSettings.Result.Recommended -> TestState.Done(r)
                    BestSettings.Result.Cancelled -> TestState.Idle
                    BestSettings.Result.Failed -> TestState.Failed
                }
                afterTest?.invoke()
                afterTest = null
            }
        }
    }

    /** Stops a running test; it puts the game back before it ends. */
    fun cancelTest() = cancel.set(true)

    /**
     * The sheet is closing: [resume] at once, or, with a test running, once the test has stopped and put the game back
     * (resuming before would let the test roll the game back under the player).
     */
    fun leave(resume: () -> Unit) {
        if (test !is TestState.Running) return resume()
        afterTest = resume
        cancelTest()
    }
}

/** Where the test is: not run, running a candidate, done with a result, or failed. */
internal sealed interface TestState {
    data object Idle : TestState
    data class Running(val step: Int, val of: Int) : TestState
    data class Done(val result: BestSettings.Result.Recommended) : TestState
    data object Failed : TestState
}

/**
 * The pause sheet's Graphics page (issue 1531): the game's settings, a note when one applies only after a restart, and
 * *Find the best settings* ([GameGraphics.test]). [restartFirst] opens it with the restart note, for the lookbook.
 */
@Composable
internal fun GraphicsPage(
    graphics: GameGraphics, restartFirst: Boolean = false, onToast: (String) -> Unit,
) {
    var open by remember { mutableStateOf<GraphicsSetting?>(null) }
    var restart by remember { mutableStateOf(restartFirst) }
    val test = graphics.test
    val context = androidx.compose.ui.platform.LocalContext.current
    val resolution = remember(graphics.core) { GraphicsSettings.find(graphics.core, GraphicsKind.RESOLUTION) }

    Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val setting = open
        if (setting != null) {
            GraphicsChoicesTitle(setting)
            GraphicsChoices(setting, graphics.own[setting.key], graphics.consoleValues[setting.key]) { value ->
                if (graphics.set(setting, value)) restart = true
                open = null
            }
            return@Column
        }
        if (graphics.settings.isEmpty()) {
            Text(stringResource(R.string.graphics_ps_needs_hw), style = Type.Small)
            return@Column
        }
        Card { GraphicsRows(graphics.settings, graphics.own, graphics.consoleValues) { open = it } }
        if (restart) Note(if (graphics.resumable) R.string.graphics_restart_note else R.string.graphics_next_time_note) {
            if (graphics.resumable) SecondaryButton(stringResource(R.string.graphics_restart_now), graphics.onRestart, Modifier.padding(top = 8.dp).fillMaxWidth())
        }

        // Find the best settings (issue 1531): only on request, from where the player is.
        Text(stringResource(R.string.graphics_test_title), style = Type.Section, modifier = Modifier.padding(top = 8.dp))
        when (val t = test) {
            TestState.Idle -> {
                Text(stringResource(R.string.graphics_test_desc), style = Type.Small)
                val blocked = graphics.testBlocked
                if (blocked != null) Text(stringResource(blocked), style = Type.Small.copy(color = Oe.Faint))
                else PrimaryButton(stringResource(R.string.graphics_test_start), { graphics.startTest() }, Modifier.fillMaxWidth())
            }
            is TestState.Running -> {
                Text(
                    if (t.of == 0) stringResource(R.string.graphics_test_starting)
                    else stringResource(R.string.graphics_test_running, t.step, t.of),
                    style = Type.Small,
                )
                SecondaryButton(stringResource(R.string.graphics_test_cancel), { graphics.cancelTest() }, Modifier.fillMaxWidth())
            }
            is TestState.Done -> {
                val r = t.result
                val best = graphicsChoiceName(r.choice)
                val bestShort = graphicsChoiceName(r.choice, short = true)
                val current = resolution!!.choice(graphics.current(resolution)) ?: resolution.choice(resolution.default)
                Text(stringResource(R.string.graphics_test_result, best), style = Type.Body.copy(fontSize = 15.sp))
                current?.let { Text(stringResource(R.string.graphics_test_current, graphicsChoiceName(it)), style = Type.Small) }
                Text(
                    when {
                        r.noneHeld -> stringResource(R.string.graphics_test_reason_none)
                        r.next != null -> stringResource(R.string.graphics_test_reason_drop, bestShort, graphicsChoiceName(r.next, short = true))
                        else -> stringResource(R.string.graphics_test_reason_all, bestShort)
                    },
                    style = Type.Small,
                )
                // Only what would change something: the game already at it, or the console, has nothing to apply.
                val forGame = current?.value != r.choice.value
                val forConsole = (graphics.consoleValues[resolution.key] ?: resolution.default) != r.choice.value
                if (forGame) PrimaryButton(stringResource(R.string.graphics_test_apply_game), {
                    if (graphics.set(resolution, r.choice.value)) restart = true
                    graphics.test = TestState.Idle
                    onToast(context.getString(R.string.graphics_test_applied, best))
                }, Modifier.fillMaxWidth())
                if (forConsole) SecondaryButton(stringResource(R.string.graphics_test_apply_console, graphics.console.displayName), {
                    if (graphics.setForConsole(resolution, r.choice.value)) restart = true
                    graphics.test = TestState.Idle
                    onToast(context.getString(R.string.graphics_test_applied, best))
                }, Modifier.fillMaxWidth())
                SecondaryButton(
                    stringResource(if (forGame || forConsole) R.string.graphics_test_cancel else R.string.graphics_test_close),
                    { graphics.test = TestState.Idle }, Modifier.fillMaxWidth(),
                )
            }
            TestState.Failed -> {
                Text(stringResource(R.string.graphics_test_failed), style = Type.Small.copy(color = Oe.WarnText))
                SecondaryButton(stringResource(R.string.graphics_test_close), { graphics.test = TestState.Idle }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Note(@StringRes text: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Oe.WarnBg).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Warn, Oe.WarnText, 18.dp, stroke = 2.2f)
            Text(stringResource(text), style = Type.Body.copy(color = Oe.WarnText, fontSize = 13.sp, lineHeight = 18.sp))
        }
        content()
    }
}
