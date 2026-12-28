package com.openemux.mobile.game

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.WiiController
import com.openemux.mobile.data.WiiGames
import com.openemux.mobile.ui.Icon
import com.openemux.mobile.ui.Icons
import com.openemux.mobile.ui.Oe
import com.openemux.mobile.ui.PrimaryButton
import com.openemux.mobile.ui.RadioCard
import com.openemux.mobile.ui.Type
import com.openemux.mobile.ui.restorableFocus
import com.retroarch.R

/**
 * The Wii game's controller as the pause sheet shows it (issue 1519): [choice] is what the game plays with (Automatic
 * or a device, WiiController), [gameId] the game's id for Automatic and the controllers it refuses ([games]); [pick]
 * keeps another, applied when the game resumes.
 */
class WiiControllers(
    val choice: MutableState<String>,
    val gameId: String?,
    val games: WiiGames,
    val pick: (String) -> Unit,
)

/** A controller's name, its line and how it is held, for the sheet. */
enum class WiiDevice(val id: String, @StringRes val title: Int, @StringRes val line: Int, @StringRes val hold: Int) {
    NUNCHUK(WiiController.NUNCHUK, R.string.wii_controller_nunchuk, R.string.wii_controller_nunchuk_desc, R.string.wii_hold_nunchuk),
    SIDEWAYS(WiiController.SIDEWAYS, R.string.wii_controller_sideways, R.string.wii_controller_sideways_desc, R.string.wii_hold_sideways),
    REMOTE(WiiController.REMOTE, R.string.wii_controller_remote, R.string.wii_controller_remote_desc, R.string.wii_hold_remote),
    CLASSIC(WiiController.CLASSIC, R.string.wii_controller_classic, R.string.wii_controller_classic_desc, R.string.wii_hold_classic),
    GAMECUBE(WiiController.GAMECUBE, R.string.wii_controller_gamecube, R.string.wii_controller_gamecube_desc, R.string.wii_hold_gamecube),
    ;

    companion object {
        fun of(id: String): WiiDevice = entries.firstOrNull { it.id == id } ?: NUNCHUK
    }
}

/** The device [choice] plays with for [gameId]: Automatic's pick from [games], else the device itself. */
fun wiiPlayed(choice: String, gameId: String?, games: WiiGames): WiiDevice =
    WiiDevice.of(WiiController.device(choice, gameId, games))

/** The sheet's page: Automatic and the five controllers, the one played drawn on screen and on a real Wii, and Resume. */
@Composable
internal fun WiiControllerPage(wii: WiiControllers, wide: Boolean, onResume: () -> Unit) {
    val choice = wii.choice.value
    val played = wiiPlayed(choice, wii.gameId, wii.games)
    val automatic = wiiPlayed(WiiController.AUTO, wii.gameId, wii.games)
    val refused = wii.games.accepts(wii.gameId, played.id) == false
    val focused = remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.restorableFocus(WiiController.AUTO, focused, initial = choice == WiiController.AUTO)) {
            RadioCard(
                choice == WiiController.AUTO, stringResource(R.string.wii_controller_auto),
                stringResource(R.string.wii_controller_auto_picked, stringResource(automatic.title)),
                onClick = { wii.pick(WiiController.AUTO) }, background = Oe.Raised,
            )
        }
        WiiDevice.entries.forEach { d ->
            Box(Modifier.restorableFocus(d.id, focused, initial = choice == d.id)) {
                RadioCard(choice == d.id, stringResource(d.title), stringResource(d.line), onClick = { wii.pick(d.id) }, background = Oe.Raised)
            }
        }
        if (refused) WiiRefusedNote()
        val pictures = @Composable { modifier: Modifier ->
            WiiPicture(stringResource(R.string.wii_controller_on_screen), modifier) { WiiLayoutPreview(played) }
            WiiPicture(stringResource(R.string.wii_controller_on_wii), modifier) { WiiHoldArt(played) }
        }
        // Side by side, as large as a wide sheet lets them be.
        Row(Modifier.padding(top = 8.dp).height(PICTURE_HEIGHT), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pictures(Modifier.weight(1f).fillMaxHeight())
        }
        PrimaryButton(stringResource(R.string.wii_controller_resume), onResume, Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Play)
    }
}

/**
 * The Controller button over a Wii game (issue 1519): its window is a touch target at least, and the key is [key]'s box
 * inside it, in pixels (null: the whole window), the size of the skin's menu key and under it. Over the key the skin
 * drew there ([drawn], the bundled Wii packages) it only shows the press; on a skin with none it draws the key itself,
 * the Wii Remote's glyph on a dark pill.
 */
@Composable
fun WiiControllerButton(drawn: Boolean, key: WiiControllerKey.Box? = null, onClick: () -> Unit) {
    val label = stringResource(R.string.wii_controller_title)
    val pill = RoundedCornerShape(percent = 50)
    val px = LocalDensity.current
    // One touch target, the whole window; the press shows on the key alone.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().clickable(
            interactionSource = press, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick,
        ).semantics { contentDescription = label },
    ) {
        val face = if (key == null || key.width <= 0 || key.height <= 0) Modifier.fillMaxSize() else with(px) {
            Modifier.offset(key.left.toDp(), key.top.toDp()).size(key.width.toDp(), key.height.toDp())
        }
        BoxWithConstraints(
            face.clip(pill).then(if (drawn) Modifier else Modifier.background(Color(0x99000000))).indication(press, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            if (!drawn) Icon(Icons.WiiRemote, Color.White, minOf(22.dp, maxHeight * 0.62f))
        }
    }
}

/** The game's table says it refuses the controller played: it plays on, but may ask for another. */
@Composable
internal fun WiiRefusedNote() {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Oe.WarnBg).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Warn, Oe.WarnText, 18.dp, stroke = 2.2f)
        Text(stringResource(R.string.wii_controller_refused), style = Type.Body.copy(color = Oe.WarnText, fontSize = 13.sp, lineHeight = 18.sp))
    }
}

@Composable
private fun WiiPicture(title: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Oe.Raised).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = Type.SectionCaps)
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { content() }
    }
}

/** A key of the on-screen layout drawing: its label and its centre and radius, in fractions of the controls' area. */
data class WiiLayoutKey(val label: String, val x: Float, val y: Float, val r: Float, val dpad: Boolean = false, val stick: Boolean = false)

/**
 * The on-screen controls of [device]'s package (tools/skins/Skin.dc.html, upright), drawn small: where each key is,
 * not how it looks. The GameCube controller plays the GameCube's skin.
 */
fun wiiLayoutKeys(device: WiiDevice): List<WiiLayoutKey> = when (device) {
    WiiDevice.NUNCHUK -> listOf(
        WiiLayoutKey("", 0.24f, 0.30f, 0.15f, stick = true), WiiLayoutKey("", 0.24f, 0.74f, 0.12f, dpad = true),
        WiiLayoutKey("B", 0.58f, 0.26f, 0.06f), WiiLayoutKey("C", 0.72f, 0.22f, 0.06f), WiiLayoutKey("Z", 0.86f, 0.18f, 0.06f),
        WiiLayoutKey("A", 0.56f, 0.46f, 0.08f), WiiLayoutKey("1", 0.72f, 0.42f, 0.08f), WiiLayoutKey("2", 0.88f, 0.38f, 0.08f),
    )
    WiiDevice.SIDEWAYS -> listOf(
        WiiLayoutKey("", 0.24f, 0.42f, 0.17f, dpad = true),
        WiiLayoutKey("B", 0.64f, 0.26f, 0.06f), WiiLayoutKey("A", 0.82f, 0.22f, 0.06f),
        WiiLayoutKey("1", 0.64f, 0.48f, 0.10f), WiiLayoutKey("2", 0.84f, 0.44f, 0.10f),
    )
    // A, B, 1 and 2 on the Classic Controller's a, b, y and x (the maintainer's QA).
    WiiDevice.REMOTE -> listOf(
        WiiLayoutKey("", 0.24f, 0.42f, 0.17f, dpad = true),
        WiiLayoutKey("2", 0.76f, 0.16f, 0.055f), WiiLayoutKey("1", 0.66f, 0.28f, 0.055f),
        WiiLayoutKey("A", 0.86f, 0.28f, 0.055f), WiiLayoutKey("B", 0.76f, 0.40f, 0.055f),
    )
    WiiDevice.CLASSIC -> listOf(
        WiiLayoutKey("", 0.22f, 0.28f, 0.13f, stick = true), WiiLayoutKey("", 0.22f, 0.70f, 0.10f, dpad = true),
        WiiLayoutKey("x", 0.76f, 0.16f, 0.055f), WiiLayoutKey("y", 0.66f, 0.28f, 0.055f),
        WiiLayoutKey("a", 0.86f, 0.28f, 0.055f), WiiLayoutKey("b", 0.76f, 0.40f, 0.055f),
        WiiLayoutKey("", 0.78f, 0.70f, 0.10f, stick = true),
    )
    WiiDevice.GAMECUBE -> listOf(
        WiiLayoutKey("", 0.22f, 0.28f, 0.13f, stick = true), WiiLayoutKey("", 0.22f, 0.70f, 0.09f, dpad = true),
        WiiLayoutKey("A", 0.76f, 0.30f, 0.09f), WiiLayoutKey("B", 0.62f, 0.42f, 0.055f),
        WiiLayoutKey("X", 0.90f, 0.22f, 0.05f), WiiLayoutKey("Y", 0.74f, 0.14f, 0.05f),
        WiiLayoutKey("C", 0.78f, 0.70f, 0.09f, stick = true),
    )
}

/** The centre keys under the controls, as the package has them. */
fun wiiCenterKeys(device: WiiDevice): List<String> = when (device) {
    WiiDevice.GAMECUBE -> listOf("START")
    WiiDevice.CLASSIC -> listOf("−", "HOME", "+")
    else -> listOf("−", "HOME", "+", "SHAKE")
}

/** The phone upright, the game on top and [device]'s controls under it. */
@Composable
internal fun WiiLayoutPreview(device: WiiDevice) {
    val label = stringResource(R.string.wii_layout_preview, stringResource(device.title))
    val measurer = rememberTextMeasurer()
    val ink = Oe.Text
    val key = Oe.Muted.copy(alpha = 0.45f)
    val line = Oe.Muted
    val screen = Color(0xFF0B0B0E)
    Canvas(Modifier.aspectRatio(0.56f).semantics { contentDescription = label }) {
        val w = size.width
        val h = size.height
        val r = w * 0.08f
        drawRoundRect(line.copy(alpha = 0.12f), cornerRadius = CornerRadius(r, r))
        drawRoundRect(line, cornerRadius = CornerRadius(r, r), style = Stroke(1.5.dp.toPx()))
        drawRoundRect(screen, Offset(w * 0.06f, h * 0.06f), Size(w * 0.88f, h * 0.34f), CornerRadius(r / 2, r / 2))
        // The controls' area: under the game, over the centre keys.
        val top = h * 0.44f
        val area = h * 0.42f
        fun text(s: String, at: Offset, size: Float) {
            if (s.isEmpty()) return
            val laid = measurer.measure(s, TextStyle(color = ink, fontSize = (size / density).sp))
            drawText(laid, topLeft = at - Offset(laid.size.width / 2f, laid.size.height / 2f))
        }
        wiiLayoutKeys(device).forEach { k ->
            val c = Offset(k.x * w, top + k.y * area)
            val rad = k.r * w
            when {
                k.dpad -> {
                    val arm = rad * 0.36f
                    drawRect(key, Offset(c.x - arm, c.y - rad), Size(2 * arm, 2 * rad))
                    drawRect(key, Offset(c.x - rad, c.y - arm), Size(2 * rad, 2 * arm))
                }
                k.stick -> {
                    drawCircle(key.copy(alpha = 0.6f), rad, c)
                    drawCircle(key, rad * 0.55f, c)
                }
                else -> drawCircle(key, rad, c)
            }
            text(k.label, c, rad * 1.1f)
        }
        val centre = wiiCenterKeys(device)
        centre.forEachIndexed { i, s ->
            val cx = w * (i + 1) / (centre.size + 1)
            val cy = h * 0.92f
            drawRoundRect(key, Offset(cx - w * 0.08f, cy - h * 0.012f), Size(w * 0.16f, h * 0.024f), CornerRadius(h, h))
            text(s, Offset(cx, cy - h * 0.035f), w * 0.045f)
        }
    }
}

/**
 * How [device] is held on a real Wii, as line art of our own (no photograph, no logo): stroke paths on a 160 x 100 grid,
 * the screen pointed at drawn dashed.
 */
fun wiiHoldPaths(device: WiiDevice): Pair<List<String>, List<String>> = when (device) {
    // The remote upright in the right hand, the Nunchuk in the left, a cable between them.
    WiiDevice.NUNCHUK -> listOf(
        "M102 22h16a5 5 0 0 1 5 5v58a5 5 0 0 1-5 5h-16a5 5 0 0 1-5-5V27a5 5 0 0 1 5-5z",
        "M110 30v8M106 34h8M110 48a3 3 0 1 0 0.01 0M110 70h0.01M110 78h0.01",
        "M48 40c8-12 26-12 30 2l-4 38c-2 10-18 10-20 0z",
        "M58 48a5 5 0 1 0 10 0a5 5 0 1 0-10 0",
        "M64 82c0 10 14 14 30 8",
    ) to listOf("M110 22V6")
    // On its side in both hands, the D-pad on the left.
    WiiDevice.SIDEWAYS -> listOf(
        "M30 38h100a6 6 0 0 1 6 6v14a6 6 0 0 1-6 6H30a6 6 0 0 1-6-6V44a6 6 0 0 1 6-6z",
        "M44 51h12M50 45v12M100 51a4 4 0 1 0 0.01 0M116 51a4 4 0 1 0 0.01 0M76 51h8",
        "M22 64c-6 8-4 20 6 22h20M138 64c6 8 4 20-6 22h-20",
    ) to emptyList()
    // Upright, pointed at the screen above it.
    WiiDevice.REMOTE -> listOf(
        "M72 40h16a5 5 0 0 1 5 5v44a5 5 0 0 1-5 5H72a5 5 0 0 1-5-5V45a5 5 0 0 1 5-5z",
        "M80 48v8M76 52h8M80 66a3 3 0 1 0 0.01 0M80 80h0.01M80 86h0.01",
        "M46 4h68v20H46z",
    ) to listOf("M80 40V24")
    // Both grips, the D-pad and the left stick, the four buttons and the right stick.
    WiiDevice.CLASSIC -> listOf(
        "M30 30h100c10 0 16 8 16 18v8c0 14-8 26-18 26-8 0-12-8-18-14H50c-6 6-10 14-18 14-10 0-18-12-18-26v-8c0-10 6-18 16-18z",
        "M38 46h12M44 40v12M113.4 39a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0M105.4 47a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0M121.4 47a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0M113.4 55a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0",
        "M58 62a6 6 0 1 0 12 0a6 6 0 1 0-12 0M90 62a6 6 0 1 0 12 0a6 6 0 1 0-12 0",
        "M72 46h4M84 46h4M79 46h2",
    ) to emptyList()
    // The two grips, the stick on the left, the large A and the C stick.
    WiiDevice.GAMECUBE -> listOf(
        "M40 28h80c14 0 22 10 20 24l-4 22c-2 10-14 14-22 6l-10-10H66L56 80c-8 8-20 4-22-6l-4-22c-2-14 6-24 10-24z",
        "M44 46a8 8 0 1 0 16 0a8 8 0 1 0-16 0M102 46a7 7 0 1 0 14 0a7 7 0 1 0-14 0",
        "M60 66h10M65 61v10M96 66a5 5 0 1 0 10 0a5 5 0 1 0-10 0M88.5 56a3.5 3.5 0 1 0 7.0 0a3.5 3.5 0 1 0 -7.0 0M121 38a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
    ) to emptyList()
}

@Composable
internal fun WiiHoldArt(device: WiiDevice) {
    val label = stringResource(device.hold)
    val ink = Oe.Text
    val accent = Oe.AccentBright
    val (paths, pointers) = remember(device) {
        wiiHoldPaths(device).let { (a, b) -> a.map { PathParser().parsePathString(it).toPath() } to b.map { PathParser().parsePathString(it).toPath() } }
    }
    Canvas(Modifier.aspectRatio(1.6f).semantics { contentDescription = label }) {
        val k = size.width / ART_W
        scale(k, Offset.Zero) { drawArt(paths, pointers, ink, accent, 1.6.dp.toPx() / k) }
    }
}

private fun DrawScope.drawArt(paths: List<androidx.compose.ui.graphics.Path>, pointers: List<androidx.compose.ui.graphics.Path>, ink: Color, accent: Color, stroke: Float) {
    paths.forEach { drawPath(it, ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    pointers.forEach {
        drawPath(it, accent, style = Stroke(stroke, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))))
    }
}

private const val ART_W = 160f

/** The two pictures' height, side by side whatever the sheet's width. */
private val PICTURE_HEIGHT = 196.dp
