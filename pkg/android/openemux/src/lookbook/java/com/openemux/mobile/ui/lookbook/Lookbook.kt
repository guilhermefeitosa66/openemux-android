package com.openemux.mobile.ui.lookbook

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.openemux.mobile.ui.InputMode
import com.openemux.mobile.ui.LocalWindowLayout
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.OpenEmuxTheme
import com.openemux.mobile.ui.WindowLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The design lookbook's component captures (issue 1246): each composable the lookbook documents, rendered on the JVM
 * (Robolectric, native graphics) in every state it has, dark and light, and written as a PNG under
 * `build/outputs/lookbook/` with an entry in `manifest.json` that the OpenEmux side copies into `docs/design/img/`.
 *
 * Nothing is compared: these tests only record. Regenerate with
 * `./gradlew --no-daemon -Plookbook testDebugUnitTest --tests 'com.openemux.mobile.ui.lookbook.*'`.
 */

/** The window a capture stands for: the width it is drawn at and the [WindowLayout] its composables read. */
enum class Frame(val id: String, val widthDp: Int, val heightDp: Int) {
    PHONE("phone", 360, 800),
    LANDSCAPE("landscape", 800, 360),
    TABLET("tablet", 840, 1180),
}

enum class Theme(val id: String) { DARK("dark"), LIGHT("light") }

/**
 * One picture: [slug] names the component, [state] the state shown ("default" is left out of the file name).
 * [pad] turns the gamepad layout on (larger targets, the focus look); [focus] is the text or test tag of the node
 * the pad focuses. [fill] draws the whole [frame] (a layout capture) instead of a strip as wide as it.
 */
class Shot(
    val slug: String,
    val component: String,
    val source: String,
    val state: String = "default",
    val frame: Frame = Frame.PHONE,
    val pad: Boolean = false,
    val focus: String? = null,
    val fill: Boolean = false,
    val width: Dp? = null,
    val padding: PaddingValues = PaddingValues(16.dp),
    val content: @Composable () -> Unit,
) {
    fun file(theme: Theme): String = buildList {
        add(slug)
        if (state != "default") add(state)
        if (frame != Frame.PHONE) add(frame.id)
        if (theme == Theme.LIGHT) add("light")
    }.joinToString(".") + ".png"
}

/** The page's background behind the specimen, the window size it reads, and the app's theme. */
@Composable
private fun Specimen(shot: Shot) {
    val f = shot.frame
    CompositionLocalProvider(LocalWindowLayout provides WindowLayout.of(f.widthDp.toFloat(), f.heightDp.toFloat())) {
        OpenEmuxTheme {
            Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)) {
                Box(
                    Modifier.testTag(SPECIMEN)
                        .then(if (shot.fill) Modifier.size(f.widthDp.dp, f.heightDp.dp) else Modifier.width(shot.width ?: f.widthDp.dp))
                        .background(Oe.Bg)
                        .padding(shot.padding),
                ) { shot.content() }
            }
        }
    }
}

const val SPECIMEN = "lookbook-specimen"

/** [Shot.focus] for "the first item the pad reaches", for items with no text or tag to find them by. */
const val FIRST = "@first"

/** Collects the shots of one test, then renders each in both themes. */
class Lookbook(private val compose: ComposeContentTestRule) {
    private val shots = mutableListOf<Shot>()

    fun shot(
        slug: String, component: String, source: String, state: String = "default", frame: Frame = Frame.PHONE,
        pad: Boolean = false, focus: String? = null, fill: Boolean = false, width: Dp? = null,
        padding: PaddingValues = PaddingValues(16.dp), content: @Composable () -> Unit,
    ) {
        shots += Shot(slug, component, source, state, frame, pad, focus, fill, width, padding, content)
    }

    fun run() {
        var current by mutableStateOf<Shot?>(null)
        var focusManager: FocusManager? = null
        var view: View? = null
        compose.setContent {
            focusManager = LocalFocusManager.current
            view = LocalView.current
            current?.let { shot -> key(shot) { Specimen(shot) } }
        }
        try {
            for (shot in shots) for (theme in Theme.entries) {
                compose.runOnIdle {
                    focusManager?.clearFocus(force = true)
                    InputMode.focused = 0
                    Oe.systemDark = theme == Theme.DARK
                    InputMode.padConnected = shot.pad
                    InputMode.lastInputPad = shot.pad
                    current = null
                }
                compose.waitForIdle()
                compose.runOnIdle { current = shot }
                compose.waitForIdle()
                if (shot.focus != null) InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
                shot.focus?.let { target ->
                    // Out of touch mode, as the app's PadRouter does on a pad press: a clickable takes focus only then.
                    compose.runOnIdle { view?.requestFocusFromTouch() }
                    compose.waitForIdle()
                    // Leaving touch mode puts the focus on the first item the pad reaches; another target is asked for.
                    if (target != FIRST) node(target).requestFocus()
                    else if (compose.onAllNodes(isFocused()).fetchSemanticsNodes().isEmpty()) {
                        compose.runOnIdle { focusManager?.moveFocus(FocusDirection.Next) }
                    }
                    compose.waitForIdle()
                    // The focus fill fades in over 120 ms.
                    compose.mainClock.advanceTimeBy(400)
                    compose.waitForIdle()
                }
                val file = shot.file(theme)
                compose.onNodeWithTag(SPECIMEN).captureRoboImage(Manifest.path(file), options(shot.fill, shot.frame, shot.width))
                Manifest.add(file, shot.slug, shot.component, shot.state, theme.id, shot.frame.id, shot.source)
            }
        } finally {
            reset()
        }
    }

    private fun node(target: String): SemanticsNodeInteraction =
        runCatching { compose.onNodeWithTag(target).also { it.fetchSemanticsNode() } }.getOrNull()
            ?: compose.onNodeWithText(target)
}

/** Back to the app's defaults: the other tests in the JVM read the same objects. */
fun reset() {
    Oe.systemDark = true
    InputMode.padConnected = false
    InputMode.lastInputPad = false
    InputMode.focused = 0
    InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
}

@OptIn(ExperimentalRoborazziApi::class)
/** Recording only, never a compare; wide captures scaled so no PNG is wider than [MAX_WIDTH_PX]. */
fun options(fill: Boolean, frame: Frame, width: Dp?): RoborazziOptions {
    val dp = if (fill || width == null) frame.widthDp else width.value.toInt()
    val px = dp * DENSITY
    val scale = if (px > MAX_WIDTH_PX) MAX_WIDTH_PX.toDouble() / px else 1.0
    return RoborazziOptions(
        taskType = RoborazziTaskType.Record,
        recordOptions = RoborazziOptions.RecordOptions(resizeScale = scale),
    )
}

/** Screen captures (dialogs and sheets are windows of their own). */
@OptIn(ExperimentalRoborazziApi::class)
fun captureScreen(file: String) {
    captureScreenRoboImage(Manifest.path(file), RoborazziOptions(taskType = RoborazziTaskType.Record))
}

/** xhdpi, as every lookbook class's qualifiers say. */
const val DENSITY = 2
const val MAX_WIDTH_PX = 1080

/** Window qualifiers big enough for the widest frame; the captures crop to the specimen. */
const val WINDOW = "w1000dp-h1400dp-xhdpi"

/** A phone-sized window, for the captures of a whole screen (dialogs, sheets). */
const val PHONE_WINDOW = "w360dp-h740dp-xhdpi"

/**
 * `manifest.json`: one entry per PNG. Each capture also leaves `entries/<file>.json`, and the manifest is rebuilt
 * from all of them under a file lock, so test classes (and Gradle's test forks) never overwrite one another's entries.
 */
object Manifest {
    private val out: File by lazy {
        File(System.getProperty("lookbook.out") ?: "build/outputs/lookbook").also { it.mkdirs() }
    }

    fun path(file: String): String = File(out, file).path

    @Synchronized
    fun add(file: String, slug: String, component: String, state: String, theme: String, layout: String, source: String) {
        val entries = File(out, "entries").also { it.mkdirs() }
        val entry = JSONObject()
            .put("file", file).put("slug", slug).put("component", component).put("state", state)
            .put("theme", theme).put("layout", layout).put("source", SOURCE_ROOT + source)
        File(entries, "$file.json").writeText(entry.toString())
        java.io.RandomAccessFile(File(out, ".manifest.lock"), "rw").channel.use { channel ->
            channel.lock().use { write(entries) }
        }
    }

    private fun write(entries: File) {
        val all = entries.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
            .map { JSONObject(it.readText()) }
            .filter { File(out, it.getString("file")).exists() }
        File(out, "manifest.json").writeText(JSONObject().put("entries", JSONArray(all)).toString(2).replace("\\/", "/") + "\n")
    }

    /** Sources are named from the repository root. */
    private const val SOURCE_ROOT = "pkg/android/openemux/src/main/java/com/openemux/mobile/"
}
