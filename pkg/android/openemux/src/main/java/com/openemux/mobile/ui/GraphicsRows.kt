package com.openemux.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.GraphicsChoice
import com.openemux.mobile.data.GraphicsSetting
import com.retroarch.R

/**
 * The Graphics group's shared parts (issue 1531): the console's settings, a game's in its details and the pause sheet's
 * Graphics page all list the same rows and pick from the same list, in the same words.
 */

/**
 * How [choice] is named: "Original", "3x, for a 1080p screen", "Off", or a filter's own name; [short] leaves out the
 * screen a resolution is for ("3x"), for a sentence.
 */
@Composable
fun graphicsChoiceName(choice: GraphicsChoice, short: Boolean = false): String = when {
    choice.label == 0 -> choice.arg.orEmpty()
    choice.screen != null && !short -> stringResource(R.string.graphics_value_times_for, choice.arg.orEmpty(), choice.screen)
    choice.arg != null -> stringResource(choice.label, choice.arg)
    else -> stringResource(choice.label)
}

/**
 * What a setting reads as when it is left alone: [under] (the console's value, for a game), else the core's default,
 * named when the catalog knows it.
 */
@Composable
fun graphicsDefaultName(setting: GraphicsSetting, under: String?): String {
    val consoleChoice = setting.choice(under)
    return if (consoleChoice != null) stringResource(R.string.graphics_console_default_value, graphicsChoiceName(consoleChoice))
    else setting.choice(setting.default)?.let { stringResource(R.string.graphics_default_value, graphicsChoiceName(it)) }
        ?: stringResource(R.string.graphics_default)
}

/** The description under a setting: what it does, and that it costs speed when it does. */
@Composable
fun graphicsDescription(setting: GraphicsSetting): String {
    val what = stringResource(setting.kind.description)
    return if (setting.costly) stringResource(R.string.graphics_costs_speed, what) else what
}

/**
 * One row per setting: its name over the value in effect ([values], set here) or what it falls back to ([under], the
 * console's for a game). The value sits under the name, not beside it: some are long, and translations longer. What a
 * setting does is said in its list. [onOpen] opens a setting's list.
 */
@Composable
fun GraphicsRows(settings: List<GraphicsSetting>, values: Map<String, String>, under: Map<String, String>?, onOpen: (GraphicsSetting) -> Unit) {
    settings.forEachIndexed { i, setting ->
        val own = setting.choice(values[setting.key])
        ListRow(
            stringResource(setting.kind.label),
            subtitle = own?.let { graphicsChoiceName(it) } ?: graphicsDefaultName(setting, under?.get(setting.key)),
            subtitleLines = 2, divider = i > 0, onClick = { onOpen(setting) },
        )
    }
}

/**
 * A setting's list: first what it falls back to (Default, or the console's value for a game), then every value the core
 * takes. [onPick] hears the value, null for the first entry.
 */
@Composable
fun GraphicsChoices(setting: GraphicsSetting, current: String?, under: String?, onPick: (String?) -> Unit) {
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(graphicsDescription(setting), style = Type.Small, modifier = Modifier.padding(bottom = 6.dp))
        RadioCard(setting.choice(current) == null, graphicsDefaultName(setting, under), "", onClick = { onPick(null) }, background = Oe.Raised)
        setting.choices.forEach { choice ->
            RadioCard(current == choice.value, graphicsChoiceName(choice), "", onClick = { onPick(choice.value) }, background = Oe.Raised)
        }
    }
}

/** A short summary of [values] for a row: "3x, 16x filtering"... the first two set, or null when none is. */
@Composable
fun graphicsSummary(settings: List<GraphicsSetting>, values: Map<String, String>): String? {
    val names = settings.mapNotNull { s -> s.choice(values[s.key])?.let { stringResource(R.string.graphics_summary_item, stringResource(s.kind.label), graphicsChoiceName(it)) } }
    return names.takeIf { it.isNotEmpty() }?.take(2)?.joinToString(stringResource(R.string.graphics_summary_separator))
}

/** The title of a setting's list. */
@Composable
fun GraphicsChoicesTitle(setting: GraphicsSetting) {
    Text(stringResource(setting.kind.label), style = Type.Title.copy(fontSize = 22.sp))
}
