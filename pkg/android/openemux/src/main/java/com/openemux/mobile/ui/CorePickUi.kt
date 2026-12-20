package com.openemux.mobile.ui

import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.CorePicks
import com.retroarch.R

/**
 * Picks [core] for [target] (a console's default or a game's own core): a PokeDaisy core not on the device yet is
 * downloaded first and [apply] waits for it (issue 1030); a toast says how the download ended.
 */
fun pickCore(context: Context, picks: CorePicks, target: String, core: CoreDef, apply: () -> Unit) {
    val app = context.applicationContext
    picks.pick(target, core, apply) { result -> Toast.makeText(app, corePickMessage(app, result) ?: return@pick, Toast.LENGTH_LONG).show() }
}

/** The toast for a pick's download: null when there is nothing to say (another core was picked meanwhile). */
fun corePickMessage(context: Context, result: CorePicks.Result): String? = when (result) {
    is CorePicks.Result.Installed -> context.getString(R.string.detail_core_installed, result.core.name)
    is CorePicks.Result.Failed -> context.getString(
        R.string.detail_core_install_failed, result.core.name,
        context.getString(result.error.reason, result.error.item, result.error.detail),
    )
    is CorePicks.Result.Superseded -> null
}

/**
 * [core]'s name with its version, "melonDS v1.1" (issue 1406): read again whenever a core or the info files change,
 * so a picker on screen follows an update.
 */
@Composable
fun coreLabel(core: CoreDef): String {
    val setup = LocalActions.current.app.setup
    val changed by setup.installed.collectAsState()
    return remember(core.id, changed) { setup.versions.label(core) }
}

/** "Downloading… 3.1 MB / 9.8 MB" while [core] downloads for [target]; null otherwise. */
@Composable
fun corePickProgress(picks: CorePicks, target: String, core: CoreDef): String? {
    val running by picks.progress.collectAsState()
    val p = running[target]?.takeIf { it.core == core.id } ?: return null
    val context = LocalContext.current
    val size = if (p.total > 0) {
        "${Formatter.formatShortFileSize(context, p.bytes)} / ${Formatter.formatShortFileSize(context, p.total)}"
    } else {
        Formatter.formatShortFileSize(context, p.bytes)
    }
    return stringResource(R.string.detail_core_downloading, size)
}
