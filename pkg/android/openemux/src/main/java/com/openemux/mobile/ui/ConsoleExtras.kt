package com.openemux.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.ConsoleOption
import com.openemux.mobile.data.ConsoleOptions
import com.openemux.mobile.data.ConsoleSettings
import com.openemux.mobile.data.GraphicsSetting
import com.openemux.mobile.data.GraphicsSettings
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.Setup
import com.retroarch.R
import kotlinx.coroutines.launch

/**
 * The console's core options (issue 1146): a switch for an on/off option, a row opening a list for the others. Each
 * shows only while the console plays with the option's core.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConsoleOptionRows(console: Console, settings: ConsoleSettings, lib: Library) {
    var open by remember { mutableStateOf<ConsoleOption?>(null) }
    ConsoleOptions.of(console).filter { it.core == console.core(settings.core).id }.forEach { option ->
        val value = option.valid(settings.options[option.key])
        if (option.choices.size == 2 && option.choices.first().first == "enabled") {
            SwitchRow(
                stringResource(option.label), stringResource(option.description), value == "enabled",
                { on -> lib.updateConsole(console) { it.copy(options = it.options + (option.key to if (on) "enabled" else "disabled")) } },
                divider = true,
            )
        } else {
            ListRow(
                stringResource(option.label), subtitle = stringResource(option.description), subtitleLines = 2,
                value = stringResource(option.choices.first { it.first == value }.second), divider = true,
                onClick = { open = option },
            )
        }
    }
    val sheet = open
    if (sheet != null) {
        OeSheet({ open = null }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(sheet.label), style = Type.Title.copy(fontSize = 22.sp))
                Text(stringResource(sheet.description), style = Type.Small, modifier = Modifier.padding(bottom = 6.dp))
                val current = sheet.valid(settings.options[sheet.key])
                sheet.choices.forEach { (id, name) ->
                    RadioCard(current == id, stringResource(name), "", onClick = {
                        lib.updateConsole(console) { it.copy(options = it.options + (sheet.key to id)) }
                        open = null
                    }, background = Oe.Raised)
                }
            }
        }
    }
}

/**
 * A core the console plays with that is downloaded only on the player's choice (FinalBurn Neo, issue 1146): what
 * it is, its license note and a Download button, until it is on the device.
 */
@Composable
fun OnRequestCoreCard(console: Console, setup: Setup, modifier: Modifier = Modifier) {
    val core = console.cores.firstOrNull { it.onRequest } ?: return
    val scope = rememberCoroutineScope()
    var revision by remember { mutableStateOf(0) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val installed = remember(revision) { setup.coreInstalled(core) }
    if (installed) return
    val context = androidx.compose.ui.platform.LocalContext.current
    Card(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(core.name, style = Type.Body.copy(fontSize = 17.sp))
            Text(stringResource(R.string.console_core_on_request_desc, core.name), style = Type.Small)
            error?.let { Text(it, style = Type.Small.copy(color = Oe.Danger)) }
            val p = progress
            if (p != null) {
                val percent = if (p.second > 0) (p.first * 100 / p.second).toInt() else 0
                Text(stringResource(R.string.console_core_downloading, core.name, percent), style = Type.Small)
            } else {
                PrimaryButton(stringResource(R.string.console_core_download, core.name), onClick = {
                    error = null
                    progress = 0L to 0L
                    scope.launch {
                        try {
                            setup.installOnRequest(core) { bytes, total -> progress = bytes to total }
                        } catch (e: Setup.SetupException) {
                            error = context.getString(e.reason, e.item, e.detail)
                        } catch (e: java.io.IOException) {
                            error = e.message
                        } finally {
                            progress = null
                            revision++
                        }
                    }
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * The console's Graphics group (issue 1531): the settings its core has, for every game of the console that has no value
 * of its own. Nothing when the core has none (the PlayStation on its software core says where Resolution is).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConsoleGraphics(console: Console, settings: ConsoleSettings, lib: Library) {
    val core = console.core(settings.core).id
    val list = GraphicsSettings.of(core)
    if (list.isEmpty() && !GraphicsSettings.psHardwareOffer(console, core)) return
    var open by remember { mutableStateOf<GraphicsSetting?>(null) }
    SectionHeader(stringResource(R.string.graphics_title))
    Card(Modifier.padding(horizontal = 20.dp)) {
        if (list.isEmpty()) {
            ListRow(stringResource(R.string.graphics_resolution), subtitle = stringResource(R.string.graphics_ps_needs_hw), subtitleLines = 3)
        } else {
            GraphicsRows(list, settings.options, null) { open = it }
        }
    }
    val sheet = open
    if (sheet != null) {
        OeSheet({ open = null }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                GraphicsChoicesTitle(sheet)
                GraphicsChoices(sheet, settings.options[sheet.key], null) { value ->
                    lib.updateConsole(console) { c -> c.copy(options = if (value == null) c.options - sheet.key else c.options + (sheet.key to value)) }
                    open = null
                }
            }
        }
    }
}
