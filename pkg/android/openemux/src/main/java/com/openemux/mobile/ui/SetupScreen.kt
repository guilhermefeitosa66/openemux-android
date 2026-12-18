package com.openemux.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.openemux.mobile.data.Setup
import com.retroarch.R

/** The "Download all emulators" row's second line in the settings (issue 922). */
@Composable
fun setupSummary(state: Setup.State): String = when (state) {
    is Setup.State.Running -> stringResource(R.string.settings_setup_pill_running, state.done, state.total)
    is Setup.State.Failed -> state.message()
    Setup.State.Done -> stringResource(R.string.settings_setup_all_done)
    is Setup.State.Idle -> stringResource(R.string.settings_setup_all_desc)
}
