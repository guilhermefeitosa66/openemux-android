package com.openemux.mobile.ui

import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openemux.mobile.MainActivity
import com.retroarch.R
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Issue 1076, on a device: on a game that plays together, Play and "Play together" are both on the game's page,
 * one under the other, and nothing covers Play, so a tap on Play reaches Play. They were once two siblings in a
 * Box, and "Play together" was drawn on top of Play. Needs a device past the first-run setup; seeds one SNES game
 * named to sort first.
 */
@RunWith(AndroidJUnit4::class)
class PlayButtonsInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val title = "AAA 1076 Together"
    private val file get() = File(context.getExternalFilesDir(null), "roms/SFC/$title.sfc")

    @Before
    fun seed() {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(16))
    }

    @After
    fun clean() {
        file.delete()
    }

    @Test
    fun portrait() = check(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)

    @Test
    fun landscape() = check(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)

    private fun check(orientation: Int) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.requestedOrientation = orientation }
            assumeTrue("first-run setup not done on this device", waitFor(20_000) { hasText(text(R.string.library_shelf_title)) })
            // The first press only enters gamepad mode; then walk the shelf to the SNES shelf and open the game.
            pad(KeyEvent.KEYCODE_DPAD_DOWN)
            val route = List(8) { KeyEvent.KEYCODE_DPAD_DOWN } + KeyEvent.KEYCODE_DPAD_RIGHT +
                List(8) { KeyEvent.KEYCODE_DPAD_DOWN } + List(8) { KeyEvent.KEYCODE_DPAD_UP }
            for (key in route) { if (focused()?.contains("SNES") == true) break; pad(key) }
            assertTrue("SNES shelf focused, got ${focused()}", focused()?.contains("SNES") == true)
            pad(KeyEvent.KEYCODE_BUTTON_A)
            assertTrue("the seeded game focused, got ${focused()}", waitFor(4_000) { focused()?.contains(title) == true })
            pad(KeyEvent.KEYCODE_BUTTON_A)

            assertTrue("Play together on the game's page", waitFor(6_000) { button(text(R.string.netplay_play_together)) != null })
            val play = button(text(R.string.detail_play))
            val together = button(text(R.string.netplay_play_together))
            assertNotNull("Play on the game's page", play)
            assertNotNull("Play together on the game's page", together)
            assertTrue("Play is shown", play!!.isVisibleToUser)
            assertTrue("Play together is shown", together!!.isVisibleToUser)

            val p = bounds(play)
            val t = bounds(together)
            assertTrue("Play ($p) and Play together ($t) overlap", !Rect.intersects(p, t))
            assertTrue("Play together ($t) is not under Play ($p)", t.top >= p.bottom)

            // A tap at Play's centre reaches Play: no other button there (a container holding all of Play is not one).
            val (x, y) = p.centerX() to p.centerY()
            val other = clickables().filter { it != play }.map(::bounds).filter { it.contains(x, y) && !it.contains(p) }
            assertTrue("something else takes the tap on Play: $other", other.isEmpty())
        }
    }

    /** The app's own label, in whatever language the device runs it. */
    private fun text(id: Int) = context.getString(id)

    private fun bounds(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }

    private fun pad(code: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            instrumentation.sendKeySync(
                KeyEvent(now, SystemClock.uptimeMillis(), action, code, 0, 0, -1, 0, 0, InputDevice.SOURCE_GAMEPAD),
            )
        }
        instrumentation.waitForIdleSync()
        SystemClock.sleep(700)
    }

    private fun waitFor(ms: Long, check: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            if (runCatching(check).getOrDefault(false)) return true
            SystemClock.sleep(200)
        }
        return false
    }

    private fun root(): AccessibilityNodeInfo? = instrumentation.uiAutomation.rootInActiveWindow

    private fun nodes(n: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (n == null) return@sequence
        yield(n)
        for (i in 0 until n.childCount) yieldAll(nodes(n.getChild(i)))
    }

    private fun label(n: AccessibilityNodeInfo): String? =
        nodes(n).firstNotNullOfOrNull { (it.text ?: it.contentDescription)?.toString()?.takeIf(String::isNotBlank) }

    private fun clickables() = nodes(root()).filter { it.isClickable }.toList()

    /** The clickable node labelled exactly [text]. */
    private fun button(text: String): AccessibilityNodeInfo? = clickables().firstOrNull { label(it) == text }

    private fun focused(): String? = nodes(root()).firstOrNull { it.isFocused }?.let(::label)

    private fun hasText(text: String): Boolean = nodes(root()).any { it.text?.toString() == text }
}
