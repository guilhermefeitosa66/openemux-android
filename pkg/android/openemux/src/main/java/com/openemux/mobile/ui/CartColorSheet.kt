package com.openemux.mobile.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.CART_COLORS
import com.openemux.mobile.data.CartColors
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.SavedCartColors
import com.retroarch.R

/** A colour id's swatch: a named shell's, or the free colour itself. */
fun cartColorSwatch(id: String?): Color = Color(CartColors.argb(id).toInt())

/** A colour id's name: a named shell's, or the free colour's hex. */
@Composable
fun cartColorName(id: String?): String =
    if (CartColors.isCustom(id)) id!!.uppercase() else stringResource(CART_COLORS.firstOrNull { it.id == id }?.label ?: CART_COLORS[0].label)

@StringRes
private fun paletteName(id: String): Int = when (id) {
    CartColors.SHELL -> R.string.cart_palette_shell
    CartColors.SAVED -> R.string.cart_palette_saved
    "basic" -> R.string.cart_palette_basic
    "dracula" -> R.string.cart_palette_dracula
    "pastel" -> R.string.cart_palette_pastel
    "nord" -> R.string.cart_palette_nord
    "gruvbox" -> R.string.cart_palette_gruvbox
    "neon" -> R.string.cart_palette_neon
    "earth" -> R.string.cart_palette_earth
    else -> R.string.cart_palette_green_screen
}

/**
 * The cartridge colour sheet (issue 1146, the desktop's Custom Color dialog of issue 983): a live preview, the
 * palettes (the named shells, the saved free colours, the presets), and any colour by its hex. [onPick] gets a named
 * id or a `#rrggbb`; [onDefault], when given, puts the console's (or the shell's) own colour back. [preview] is the
 * game the preview wears, if any.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CartColorSheet(
    console: Console,
    selected: String,
    title: String,
    subtitle: String?,
    preview: Rom?,
    onPick: (String) -> Unit,
    onDefault: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val app = LocalActions.current.app
    val store = remember(app) { SavedCartColors(app.library.paths.cartColors) }
    var saved by remember { mutableStateOf(store.load()) }
    var palette by rememberSaveable { mutableStateOf(if (CartColors.isCustom(selected) && selected in saved) CartColors.SAVED else CartColors.SHELL) }
    var hex by rememberSaveable { mutableStateOf(if (CartColors.isCustom(selected)) selected.drop(1).uppercase() else "") }
    var current by remember { mutableStateOf(selected) }
    fun pick(id: String) {
        current = id
        if (CartColors.isCustom(id)) saved = store.add(id)
        onPick(id)
    }
    val typed = CartColors.parseHex(hex)
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.Title.copy(fontSize = 22.sp), modifier = Modifier.weight(1f))
                if (onDefault != null) {
                    Text(
                        stringResource(R.string.cart_color_use_default), style = Type.Small.copy(color = Oe.AccentText),
                        modifier = Modifier.gamepadFocus(corner = 8.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onDefault() }.padding(6.dp),
                    )
                }
            }
            if (subtitle != null) Text(subtitle, style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            if (console.frame != null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    Cartridge(console, preview?.let { labelFor(it) }, preview?.title.orEmpty(), current, Modifier.width(200.dp), cover = preview?.let { coverFor(it) })
                }
            }
            val colors = CartColors.palette(palette, saved)
            if (colors.isEmpty()) {
                Text(stringResource(R.string.cart_palette_saved_empty), style = Type.Small, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    colors.forEach { id ->
                        val name = cartColorName(id)
                        Box(
                            Modifier.size(42.dp).gamepadFocus(corner = 21.dp).clip(CircleShape)
                                .border(2.dp, if (id == current) Oe.AccentText else Color.Transparent, CircleShape)
                                .clickable(onClickLabel = name, role = Role.RadioButton) { pick(id) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(cartColorSwatch(id)).border(1.dp, Oe.Text.copy(alpha = 0.18f), CircleShape))
                        }
                    }
                }
            }
            FocusRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf(CartColors.SHELL, CartColors.SAVED) + CartColors.PRESETS.map { it.first }).forEach { id ->
                    val on = id == palette
                    Box(
                        Modifier.height(34.dp).gamepadFocus(corner = 17.dp).clip(RoundedCornerShape(17.dp))
                            .background(if (on) Oe.AccentSoft else Oe.Control).clickable(role = Role.Tab) { palette = id }.padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(paletteName(id)), style = Type.Small.copy(color = if (on) Oe.AccentOnSoft else Oe.Muted, fontSize = 13.sp)) }
                }
            }
            Text(stringResource(R.string.cart_color_custom), style = Type.Section, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(typed?.let { cartColorSwatch(it) } ?: Oe.Surface2).border(1.dp, Oe.Border, CircleShape))
                OeTextField(
                    stringResource(R.string.cart_color_hex), hex, { hex = it.take(7) }, Modifier.weight(1f),
                    isError = hex.isNotEmpty() && typed == null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                )
                SecondaryButton(stringResource(R.string.cart_color_apply), { typed?.let(::pick) }, height = 48.dp, compact = true)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
