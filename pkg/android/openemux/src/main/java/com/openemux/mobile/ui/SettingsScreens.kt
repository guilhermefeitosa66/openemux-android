package com.openemux.mobile.ui

import com.openemux.mobile.data.BiosDef
import com.openemux.mobile.data.CorePicks
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.navigation.NavBackStackEntry
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import android.widget.Toast
import com.openemux.mobile.data.webApiKeyToKeep
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.AppLocale
import com.openemux.mobile.findActivity
import com.openemux.mobile.data.AchievementsState
import com.openemux.mobile.data.Console
import com.openemux.mobile.data.BiosImportReport
import com.openemux.mobile.data.KNOWN_BIOS
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.LoginResult
import com.openemux.mobile.data.RaLogin
import com.openemux.mobile.data.RaWebApi
import com.openemux.mobile.data.SHADERS
import com.openemux.mobile.data.shaderById
import com.openemux.mobile.share.ShareProtocol
import com.retroarch.BuildConfig
import com.retroarch.R
import kotlinx.coroutines.launch
import com.openemux.mobile.ui.theme.ReadyThemeList
import com.openemux.mobile.ui.theme.ThemeModeExtras
import com.openemux.mobile.ui.theme.UserThemes

@Composable
internal fun SectionHeader(text: String, trailing: String? = null) {
    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
        Text(text.uppercase(), style = Type.SectionCaps, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = Type.Caption.copy(color = Oe.Faint))
    }
}

private val THEMES = listOf(
    Triple(ThemePref.SYSTEM, R.string.settings_theme_system, R.string.settings_theme_system_desc),
    Triple(ThemePref.LIGHT, R.string.settings_theme_light, R.string.settings_theme_light_desc),
    Triple(ThemePref.DARK, R.string.settings_theme_dark, R.string.settings_theme_dark_desc),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(entry: NavBackStackEntry? = null) {
    // Saveable: a density change recreates the activity, and an open sheet must still be there.
    var themeSheet by rememberSaveable { mutableStateOf(false) }
    var languageSheet by rememberSaveable { mutableStateOf(false) }
    var nameSheet by rememberSaveable { mutableStateOf(false) }
    GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_open), "B" to stringResource(R.string.settings_hint_back), "L1 R1" to stringResource(R.string.settings_hint_tabs)))
    val a = LocalActions.current
    val layout = LocalWindowLayout.current
    val split = layout.splitSettings
    var pickedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = SettingsItem.of(pickedKey)
    // On a phone each item is a screen of its own, or a sheet.
    fun openAlone(item: SettingsItem) {
        when (item) {
            SettingsItem.Theme -> themeSheet = true
            SettingsItem.Language -> languageSheet = true
            else -> item.route?.let { a.nav.navigate(it) }
        }
    }
    // A screen of its own that a resize turned back into a pane hands its item over.
    LaunchedEffect(entry) { entry?.savedStateHandle?.remove<String>(PICKED)?.let { pickedKey = it } }
    OnSplitChange(split) { change ->
        if (change == SplitChange.Parted) picked?.let {
            pickedKey = null
            // A license text sits on About on a phone too, so Back steps there first as it does in the pane.
            if (it is SettingsItem.License) openAlone(SettingsItem.About)
            openAlone(it)
        } else sheetToPane(themeSheet, languageSheet)?.let {
            // The phone's sheet becomes the pane's item; the screens of their own hand theirs back by themselves.
            themeSheet = false
            languageSheet = false
            pickedKey = it.key
        }
    }

    if (split) {
        ListDetailScaffold(
            listWidth = layout.settingsListDp.dp, detailWidth = null,
            // A license text steps back to About first, as its back link does.
            selected = picked != null, onClear = { pickedKey = if (picked is SettingsItem.License) SettingsItem.About.key else null },
            list = { SettingsList(picked, onRename = { nameSheet = true }) { pickedKey = it.key } },
            detail = { SettingsPane(picked) { pickedKey = it.key } },
        )
    } else {
        SettingsList(null, onRename = { nameSheet = true }, onPick = ::openAlone)
    }

    if (nameSheet) DeviceNameSheet { nameSheet = false }
    if (themeSheet) {
        OeSheet({ themeSheet = false }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.settings_theme), style = Type.Title.copy(fontSize = 22.sp), modifier = Modifier.padding(bottom = 6.dp))
                ThemeOptions()
                ThemeModeExtras(Oe.Raised)
                ReadyThemeList(Oe.Raised)
                UserThemes(Oe.Raised, onLeave = { themeSheet = false })
            }
        }
    }
    if (languageSheet) {
        OeSheet({ languageSheet = false }, scroll = false) {
            SheetBarIcons()
            MarginFocusScroll { Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.settings_language), style = Type.Title.copy(fontSize = 22.sp), modifier = Modifier.padding(bottom = 6.dp))
                LanguageOptions { languageSheet = false }
            } }
        }
    }
}

/** The settings themselves; [picked] is the item shown beside the list, null on a phone. */
@Composable
private fun SettingsList(picked: SettingsItem?, onRename: () -> Unit, onPick: (SettingsItem) -> Unit) {
    val a = LocalActions.current
    val lib = a.app.library
    val split = LocalWindowLayout.current.splitSettings
    // Recomposes the console rows when a default changes.
    val meta by lib.meta.collectAsState()
    val roms by lib.roms.collectAsState()
    val context = LocalContext.current
    // Only the consoles in the library: the others do not need their BIOS yet.
    val owned = roms.map { it.console }.toSet()
    // A BIOS import elsewhere (the BIOS pane beside this list) reads the disk again.
    val biosRevision by a.app.importer.biosRevision.collectAsState()
    val missing = remember(owned, biosRevision) { KNOWN_BIOS.filter { it.console in owned && !a.app.importer.biosPresent(it) } }
    val missingOptional = missing.count { !it.required }
    val missingRequired = missing.filter { it.required }.map { it.console }.distinct().size

    MarginFocusScroll(trailing = FocusMargin + TabBarHeight + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().holdFocusAtEnd(FocusDirection.Down).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.settings_title), style = Type.Display, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp))

        val biosPicked = picked == SettingsItem.Bios
        Row(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp).fillMaxWidth().paneOpener(biosPicked).gamepadFocus(corner = 20.dp.themed, background = if (biosPicked) Oe.AccentTint else Oe.Surface).rowFocus("bios-tile").clip(RoundedCornerShape(20.dp.themed))
                .border(1.dp, Oe.Border, RoundedCornerShape(20.dp.themed)).semantics { selected = biosPicked }
                .clickable(role = Role.Button) { onPick(SettingsItem.Bios) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val ok = missingOptional == 0
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp.themed)).background(if (ok) Oe.OkBg else Oe.WarnBg),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Chip, if (ok) Oe.Ok else Oe.Warn, 24.dp) }
            Column(Modifier.weight(1f)) {
                Text("BIOS", style = Type.Section.copy(fontSize = 16.sp))
                Text(
                    when {
                        missingRequired > 0 -> countString(R.plurals.settings_bios_consoles_missing, missingRequired, missingRequired)
                        missingOptional > 0 -> countString(R.plurals.settings_bios_optional_missing, missingOptional, missingOptional)
                        else -> stringResource(R.string.settings_bios_all_ready)
                    },
                    style = Type.Small, modifier = Modifier.padding(top = 2.dp),
                )
            }
            Box(Modifier.height(34.dp).clip(RoundedCornerShape(17.dp.themed)).background(Oe.Accent).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.settings_import), style = Type.Button.copy(fontSize = 13.sp))
            }
        }

        SectionHeader(stringResource(R.string.settings_section_appearance))
        Card(Modifier.padding(horizontal = 20.dp)) {
            ListRow(
                stringResource(R.string.settings_theme), value = themeLabel(),
                selected = picked == SettingsItem.Theme, onClick = { onPick(SettingsItem.Theme) },
            )
            val language = AppLocale.current(context)
            ListRow(
                stringResource(R.string.settings_language), divider = true, selected = picked == SettingsItem.Language, onClick = { onPick(SettingsItem.Language) },
                value = AppLocale.LANGUAGES.firstOrNull { it.first == language }?.let { "${it.third} ${it.second}" } ?: stringResource(R.string.settings_theme_system),
            )
        }

        SectionHeader(stringResource(R.string.settings_section_accounts))
        Card(Modifier.padding(horizontal = 20.dp)) {
            val ra by a.app.achievements.state.collectAsState()
            ListRow(
                stringResource(R.string.ra_title),
                subtitle = when {
                    !ra.signedIn -> stringResource(R.string.ra_not_signed_in)
                    ra.enabled -> stringResource(R.string.ra_signed_in_as, ra.username)
                    else -> stringResource(R.string.ra_signed_in_tracking_off, ra.username)
                },
                minHeight = 60.dp,
                leading = {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp.themed)).background(Oe.AccentTint), contentAlignment = Alignment.Center) {
                        Icon(Icons.Trophy, Oe.AccentText, 22.dp)
                    }
                },
                selected = picked == SettingsItem.Accounts, onClick = { onPick(SettingsItem.Accounts) },
            )
            val ss by a.app.accounts.account.collectAsState()
            ListRow(
                "ScreenScraper",
                subtitle = if (ss.user.isNotEmpty()) stringResource(R.string.ra_signed_in_as, ss.user) else stringResource(R.string.accounts_ss_not_signed_in),
                minHeight = 60.dp, divider = true,
                leading = {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp.themed)).background(Oe.AccentTint), contentAlignment = Alignment.Center) {
                        Icon(Icons.Image, Oe.AccentText, 22.dp)
                    }
                },
                onClick = { onPick(SettingsItem.Accounts) },
            )
        }

        SectionHeader(stringResource(R.string.settings_section_artwork))
        Card(Modifier.padding(horizontal = 20.dp)) {
            ListRow(
                stringResource(R.string.providers_title), subtitle = stringResource(R.string.providers_desc), minHeight = 60.dp,
                leading = {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp.themed)).background(Oe.AccentTint), contentAlignment = Alignment.Center) {
                        Icon(Icons.Image, Oe.AccentText, 22.dp)
                    }
                },
                selected = picked == SettingsItem.ArtworkProviders, onClick = { onPick(SettingsItem.ArtworkProviders) },
            )
            ListRow(
                stringResource(R.string.game_info_title), subtitle = stringResource(R.string.game_info_desc), minHeight = 60.dp, divider = true,
                leading = {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp.themed)).background(Oe.AccentTint), contentAlignment = Alignment.Center) {
                        Icon(Icons.Info, Oe.AccentText, 22.dp)
                    }
                },
                selected = picked == SettingsItem.GameInfo, onClick = { onPick(SettingsItem.GameInfo) },
            )
        }

        SectionHeader(stringResource(R.string.settings_section_consoles), stringResource(R.string.settings_section_consoles_trailing))
        Card(Modifier.padding(horizontal = 20.dp)) {
            // Always the canonical order, never the player's shelf order (issue 1421).
            Console.entries.forEachIndexed { i, c ->
                val s = remember(meta) { lib.consoleSettings(c) }
                ListRow(
                    c.fullName,
                    subtitle = "${c.core(s.core).name} · ${shaderById(s.shader).name()}",
                    divider = i > 0, minHeight = 60.dp,
                    leading = { ConsoleIcon(c) },
                    selected = picked == SettingsItem.Console(c.id), onClick = { onPick(SettingsItem.Console(c.id)) },
                )
            }
        }

        SectionHeader(stringResource(R.string.settings_share_section))
        Card(Modifier.padding(horizontal = 20.dp)) {
            val share = a.app.shareCoordinator
            val name by share.deviceName.collectAsState()
            LaunchedEffect(Unit) { share.loadName() }
            ListRow(stringResource(R.string.settings_device_name), value = name ?: "…", onClick = onRename)
        }

        SectionHeader(stringResource(R.string.settings_section_general))
        Card(Modifier.padding(horizontal = 20.dp)) {
            ListRow(stringResource(R.string.settings_rom_folder), subtitle = "Android/data/${context.packageName}/files/roms", value = "${roms.size}")
            ListRow(
                stringResource(R.string.settings_controllers), subtitle = controllersSummary(), divider = true, minHeight = 60.dp,
                selected = picked == SettingsItem.Controllers, onClick = { onPick(SettingsItem.Controllers) },
            )
            // Every emulator at once (issue 922), for whoever wants the device ready offline.
            val setupState by a.app.setup.state.collectAsState()
            ListRow(
                stringResource(R.string.settings_setup_all), subtitle = setupSummary(setupState), divider = true, minHeight = 60.dp,
                onClick = { a.app.startSetup() }, enabled = setupState !is Setup.State.Running && setupState !is Setup.State.Done,
            )
            // What is on the device, brought up to the buildbot's builds (issue 1361); counted off the main thread.
            val updateState by a.app.setup.updates.collectAsState()
            val anyCore by androidx.compose.runtime.produceState(false, setupState, updateState) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { a.app.setup.anyCoreInstalled() }
            }
            var updatesSheet by remember { mutableStateOf(false) }
            ListRow(
                stringResource(R.string.settings_updates_row), subtitle = emulatorUpdatesSummary(updateState, anyCore), divider = true, minHeight = 60.dp,
                onClick = { updatesSheet = true }, enabled = anyCore && setupState !is Setup.State.Running,
            )
            if (updatesSheet) EmulatorUpdatesSheet { updatesSheet = false }
            ListRow(
                stringResource(R.string.captures_states), subtitle = stringResource(R.string.captures_states_desc), divider = true, minHeight = 60.dp,
                selected = picked == SettingsItem.SaveStates, onClick = { onPick(SettingsItem.SaveStates) },
            )
            ListRow(
                stringResource(R.string.captures_screenshots), subtitle = stringResource(R.string.captures_screenshots_desc), divider = true, minHeight = 60.dp,
                selected = picked == SettingsItem.Screenshots, onClick = { onPick(SettingsItem.Screenshots) },
            )
            ListRow(
                stringResource(R.string.settings_backup), subtitle = stringResource(R.string.settings_backup_desc), divider = true, minHeight = 60.dp,
                selected = picked == SettingsItem.Backup, onClick = { onPick(SettingsItem.Backup) },
            )
            ListRow(
                stringResource(R.string.carryover_title), subtitle = stringResource(R.string.carryover_row_desc), divider = true, minHeight = 60.dp,
                selected = picked == SettingsItem.CarryOver, onClick = { onPick(SettingsItem.CarryOver) },
            )
            val updates = a.app.updates
            val checkUpdates by updates.enabled.collectAsState()
            SwitchRow(stringResource(R.string.settings_update_check), stringResource(R.string.settings_update_check_desc), checkUpdates, { updates.setEnabled(it) }, divider = true)
            ListRow(
                stringResource(if (split) R.string.settings_about_licenses else R.string.settings_about), value = "OpenEmux ${BuildConfig.VERSION_NAME}", divider = true,
                selected = picked == SettingsItem.About || picked is SettingsItem.License, onClick = { onPick(SettingsItem.About) },
            )
        }
        Spacer(BottomSpace)
    } }
}

/** The picked item beside the settings list, or a hint while nothing is picked. */
@Composable
private fun SettingsPane(picked: SettingsItem?, onPick: (SettingsItem) -> Unit) {
    if (picked == null) {
        PanePlaceholder(Icons.Sliders, stringResource(R.string.settings_pick_hint), Modifier.padding(bottom = TabBarHeight))
        return
    }
    // Each item starts at its top, with a scroll of its own.
    key(picked.key) {
        // Down past the item's last row stays there instead of falling onto the tab bar, as in the list.
        Box(Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 16.dp, bottom = TabBarHeight).holdFocusAtEnd(FocusDirection.Down)) {
            Box(Modifier.widthIn(max = 680.dp)) {
                when (picked) {
                    is SettingsItem.Console -> ConsoleSettingsScreen(picked.id, embedded = true, onOpenBios = { onPick(SettingsItem.Bios) })
                    SettingsItem.Bios -> BiosScreen(embedded = true)
                    SettingsItem.Theme -> ThemePane()
                    SettingsItem.Language -> LanguagePane()
                    SettingsItem.Controllers -> ControllersScreen(embedded = true)
                    SettingsItem.Accounts -> AccountsScreen(embedded = true)
                    SettingsItem.ArtworkProviders -> ArtworkProvidersScreen(embedded = true)
                    SettingsItem.GameInfo -> GameInfoSourcesScreen(embedded = true)
                    SettingsItem.Backup -> BackupScreen(embedded = true)
                    SettingsItem.CarryOver -> CarryOverScreen(embedded = true)
                    SettingsItem.SaveStates -> CapturesScreen(screenshots = false, embedded = true)
                    SettingsItem.Screenshots -> CapturesScreen(screenshots = true, embedded = true)
                    SettingsItem.About -> AboutScreen(embedded = true, onOpenLicense = { onPick(SettingsItem.License(it)) })
                    is SettingsItem.License -> LicenseTextScreen(picked.id, embedded = true, onBack = { onPick(SettingsItem.About) })
                }
            }
        }
    }
}

/** A pane's title and the line that explains it. */
@Composable
private fun PaneTitle(title: String, lead: String) {
    Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp, bottom = 18.dp)) {
        Text(title, style = Type.Display.copy(fontSize = 30.sp, lineHeight = 34.sp))
        Text(lead, style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp))
    }
}

/** What the settings list shows for the theme: a built-in's name, or the user theme's (System when it is gone). */
@Composable
private fun themeLabel(): String {
    val context = LocalContext.current
    val custom = ThemePref.custom
    if (custom != null && ActiveTheme.resolved?.id == custom) {
        val name = remember(custom, ActiveTheme.resolved) {
            if (com.openemux.mobile.data.theme.ReadyThemes.isReadyId(custom)) ActiveTheme.readyThemes(context).firstOrNull { it.id == custom }?.name
            else ActiveTheme.store(context).get(custom)?.name
        }
        if (name != null) return name
    }
    return stringResource((THEMES.firstOrNull { it.first == ThemePref.value } ?: THEMES.first()).second)
}

/** The theme choices as the sheet lists them. */
@Composable
private fun ThemeOptions() {
    val context = LocalContext.current
    THEMES.forEach { (id, name, blurb) ->
        RadioCard(ThemePref.value == id, stringResource(name), stringResource(blurb), onClick = { ThemePref.set(context, id) }, background = Oe.Raised)
    }
}

/** The language choices as the sheet lists them; [onPicked] runs before a new language restarts the screen. */
@Composable
private fun LanguageOptions(background: androidx.compose.ui.graphics.Color = Oe.Raised, onPicked: () -> Unit) {
    val context = LocalContext.current
    val language = AppLocale.current(context)
    (listOf(Triple("", stringResource(R.string.settings_theme_system), "")) + AppLocale.LANGUAGES).forEach { (tag, name, flag) ->
        RadioCard(
            language == tag, name, if (tag.isEmpty()) stringResource(R.string.settings_language_system_desc) else "",
            onClick = { onPicked(); if (tag != language) AppLocale.set(context.findActivity(), tag) },
            background = background,
            leading = {
                // The system choice has no flag: a globe of the same size keeps the column aligned.
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    if (flag.isEmpty()) Icon(Icons.Globe, Oe.Muted, 22.dp, stroke = 1.6f)
                    else Text(flag, fontSize = 22.sp)
                }
            },
        )
    }
}

/** Theme in the settings pane: three cards side by side, applied at once. */
@Composable
private fun ThemePane() {
    val context = LocalContext.current
    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PaneTitle(stringResource(R.string.settings_theme), stringResource(R.string.settings_theme_lead))
        Row(Modifier.padding(horizontal = 20.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            THEMES.forEach { (id, name, blurb) ->
                ThemeCard(id, stringResource(name), stringResource(blurb), ThemePref.value == id, Modifier.weight(1f).fillMaxHeight()) { ThemePref.set(context, id) }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp)) {
            ThemeModeExtras(Oe.Surface)
            ReadyThemeList(Oe.Surface)
            UserThemes(Oe.Surface)
        }
        Spacer(Modifier.height(hintBarInset))
    } }
}

/** One theme: a small picture of it, the radio dot, its name and what it does. */
@Composable
private fun ThemeCard(id: String, name: String, blurb: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.gamepadFocus(corner = 16.dp.themed, background = if (selected) Oe.AccentTint else Oe.Surface).clip(RoundedCornerShape(16.dp.themed))
            .border(1.5.dp, if (selected) Oe.AccentBright else Oe.Border, RoundedCornerShape(16.dp.themed))
            .clickable(role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val dark = androidx.compose.ui.graphics.Color(0xFF121216)
        val light = androidx.compose.ui.graphics.Color(0xFFF4F3F8)
        Row(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(10.dp.themed)).border(1.dp, Oe.Border, RoundedCornerShape(10.dp.themed))) {
            val halves = when (id) { ThemePref.LIGHT -> listOf(light); ThemePref.DARK -> listOf(dark); else -> listOf(light, dark) }
            halves.forEach { back ->
                Box(Modifier.weight(1f).fillMaxHeight().background(back).padding(10.dp)) {
                    Box(Modifier.size(width = 34.dp, height = 22.dp).clip(RoundedCornerShape(5.dp.themed)).background(Oe.Accent))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) Oe.AccentBright else Oe.Chevron, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (selected) Box(Modifier.size(9.dp).clip(CircleShape).background(Oe.AccentBright)) }
            Text(name, style = Type.Section)
        }
        Text(blurb, style = Type.Small)
    }
}

/** Language in the settings pane: the sheet's list in a card. */
@Composable
private fun LanguagePane() {
    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PaneTitle(stringResource(R.string.settings_language), stringResource(R.string.settings_language_lead))
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LanguageOptions(background = Oe.Surface) {}
        }
        Spacer(Modifier.height(hintBarInset))
    } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleSettingsScreen(id: String, embedded: Boolean = false, onOpenBios: (() -> Unit)? = null) {
    // In the settings pane the screen around it owns the buttons and Back.
    if (!embedded) {
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, SettingsItem.Console(id).key)
    }
    val a = LocalActions.current
    val lib = a.app.library
    val console = Console.byId(id) ?: return
    val meta by lib.meta.collectAsState()
    val roms by lib.roms.collectAsState()
    val settings = lib.consoleSettings(console)
    val own = remember(meta, roms) { lib.romsWithOwnCore(console) }
    val context = LocalContext.current
    val picks = a.app.corePicks
    val coreTarget = CorePicks.console(console)
    val count = roms.count { it.console == console }
    var colorSheet by remember { mutableStateOf(false) }
    var ownSheet by remember { mutableStateOf(false) }
    // The console's skins: the player's own, the bundled ones and the imported packages (issue 782).
    var skinRevision by remember { mutableIntStateOf(0) }
    val skinList = rememberSkinList(lib, console, skinRevision)
    val sample = roms.firstOrNull { it.console == console }

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
            if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.settings_console_defaults), style = Type.Eyebrow)
                    Text(console.displayName, style = Type.Display.copy(fontSize = 28.sp, lineHeight = 30.sp), modifier = Modifier.padding(top = 4.dp))
                    if (embedded) Text(stringResource(R.string.settings_console_defaults_lead), style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp))
                }
                Box(Modifier.width(92.dp).rotate(6f)) {
                    Cartridge(
                        console, sample?.let { labelFor(it) }, sample?.title ?: console.displayName,
                        settings.color, Modifier.fillMaxWidth(), cover = sample?.let { coverFor(it) },
                    )
                }
            }
        }

        Text(stringResource(R.string.settings_default_core), style = Type.Section, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp))
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            console.cores.forEach { c ->
                RadioCard(
                    settings.core == c.id, coreLabel(c), corePickProgress(picks, coreTarget, c) ?: stringResource(c.description),
                    // A PokeDaisy core is downloaded before it becomes the default (issue 1030).
                    onClick = { pickCore(context, picks, coreTarget, c) { lib.updateConsole(console) { it.copy(core = c.id) } } },
                    badge = if (c.recommended) stringResource(R.string.settings_recommended) else null,
                )
            }
        }

        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            Text(stringResource(R.string.settings_default_shader), style = Type.Section, modifier = Modifier.weight(1f))
            Text(shaderById(settings.shader).name(), style = Type.Small)
        }
        FocusRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SHADERS.forEach { s ->
                ShaderTile(s.id, s.name(), settings.shader == s.id) { lib.updateConsole(console) { it.copy(shader = s.id) } }
            }
        }

        // Inline, like the core: the choice is in plain sight on the console's screen (issue 718).
        if (skinList?.shown == true) {
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text(stringResource(R.string.skins_title), style = Type.Section, modifier = Modifier.weight(1f))
                skinValue(skinList)?.let { Text(it.text(), style = Type.Small, maxLines = 1) }
            }
            Text(stringResource(R.string.skins_lead), style = Type.Small, modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp))
            SkinList(lib, console, skinList, onChanged = { skinRevision++ }, Modifier.padding(horizontal = 20.dp))
        }

        OnRequestCoreCard(console, a.app.setup, Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp))
        Card(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
            val bios = KNOWN_BIOS.filter { it.console == console }.sortedByDescending { it.required }.firstOrNull()
            if (bios != null) {
                val biosRevision by a.app.importer.biosRevision.collectAsState()
                val present = remember(bios, biosRevision) { a.app.importer.biosPresent(bios) }
                ListRow(
                    "BIOS", subtitle = "${bios.fileName()} · ${stringResource(if (bios.required) R.string.settings_bios_required else R.string.settings_bios_optional)}",
                    // Wraps, so a long list of names still shows the folder and whether it is required (issue 1414).
                    subtitleLines = 8,
                    onClick = { onOpenBios?.invoke() ?: a.nav.navigate(Routes.BIOS) },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Icon(if (present) Icons.Check else Icons.Alert, if (present) Oe.Ok else Oe.Muted, 16.dp, stroke = 2.4f)
                            Text(stringResource(if (present) R.string.settings_bios_found else R.string.settings_bios_missing), style = Type.Section.copy(fontSize = 13.sp, color = if (present) Oe.Ok else Oe.Muted))
                        }
                    },
                )
            } else {
                ListRow("BIOS", subtitle = stringResource(R.string.settings_bios_not_needed), value = "—")
            }
            // A console the app draws its own skin for has no other package: nothing to pick, the row says which skin it is.
            if (skinList != null && !skinList.shown) ListRow(
                stringResource(R.string.settings_default_skin), value = "OpenEmux ${console.short}", divider = true,
            )
            if (console.frame != null) ListRow(
                stringResource(R.string.settings_cart_color), value = cartColorName(settings.color), divider = true,
                onClick = { colorSheet = true },
                trailing = { Box(Modifier.size(18.dp).clip(RoundedCornerShape(9.dp.themed)).background(cartColorSwatch(settings.color))) },
            )
            ConsoleOptionRows(console, settings, lib)
        }
        // The graphics settings of the console's core (issue 1531), for every game without its own.
        ConsoleGraphics(console, settings, lib)

        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 28.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Info, Oe.Muted, 18.dp)
            val text = if (own.isEmpty()) countString(R.plurals.settings_applies_all, count, count, console.short)
            else countString(R.plurals.settings_applies_except, own.size, count, own.size)
            Column {
                Text(text, style = Type.Small)
                if (own.isNotEmpty()) {
                    Text(
                        stringResource(R.string.settings_see_which), style = Type.Small.copy(color = Oe.AccentText),
                        modifier = Modifier.padding(top = 2.dp).gamepadFocus(corner = 6.dp.themed).clip(RoundedCornerShape(6.dp.themed)).clickable(role = Role.Button) { ownSheet = true }.linkTarget(),
                    )
                }
            }
        }
        Spacer(Modifier.height(hintBarInset))
    } }

    if (colorSheet) {
        // Any colour (issue 1146): the named shells, the palettes and a hex, as a game's own.
        CartColorSheet(
            console, settings.color, stringResource(R.string.settings_cart_color), stringResource(R.string.settings_cart_color_desc, console.short), sample,
            onPick = { c -> lib.updateConsole(console) { it.copy(color = c) } },
            onDefault = { lib.updateConsole(console) { it.copy(color = "default") }; colorSheet = false },
        ) { colorSheet = false }
    }
    if (ownSheet) {
        OeSheet({ ownSheet = false }) {
            SheetBarIcons()
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text(stringResource(R.string.settings_own_core_title), style = Type.Title.copy(fontSize = 22.sp))
                Spacer(Modifier.height(12.dp))
                own.forEach { rom ->
                    ListRow(rom.title, value = coreLabel(lib.effectiveCore(rom)), onClick = { ownSheet = false; a.nav.navigate(Routes.rom(rom.key)) })
                }
            }
        }
    }
}

@Composable
fun BiosScreen(embedded: Boolean = false, console: String? = null) {
    if (!embedded) {
        // A opens or folds a console's card; Import is a button inside it (issue 1422).
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, SettingsItem.Bios.key)
    }
    // Opened for [console] from a launch that found its BIOS missing (issue 923): scrolled to its card once.
    val scroll = rememberScrollState()
    var columnTop by remember { mutableStateOf(0f) }
    var landed by remember(console) { mutableStateOf(console == null) }
    val density = LocalDensity.current.density
    val a = LocalActions.current
    val importer = a.app.importer
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<BiosImportReport?>(null) }
    // The console being imported: one import at a time on the screen.
    var working by remember { mutableStateOf<Console?>(null) }
    // The console the picker was opened for, kept across a process death while the picker is up.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    // The consoles whose card is open (issue 1422): none, or the one the screen was opened for. For this visit only.
    var openIds by rememberSaveable(console) { mutableStateOf(openAtStart(console).toList()) }
    val open = openIds.toSet()
    val revision by importer.biosRevision.collectAsState()
    // Each console's Import button, so closing the summary puts the pad's focus back on the one that was used.
    val importTargets = remember { mutableMapOf<Console, PadFocusTarget>() }
    val padScope = LocalPadScope.current
    fun refocus(c: Console) {
        // Its Import is inside the card: folded while the import ran, the card opens again, so the focus has a target.
        openIds = (openIds.toSet() + c.id).toList()
        scope.launch {
            // After the sheet's own hand-back (posted when its window goes), so this one is the last word.
            withFrameNanos { }
            withFrameNanos { }
            if (InputMode.gamepad) importTargets[c]?.let { padScope.focus(it) }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        val console = pending?.let { name -> Console.entries.firstOrNull { it.name == name } }
        pending = null
        if (console != null && uris.isNotEmpty()) {
            // The card imported into stays open, showing its new state.
            openIds = (openIds.toSet() + console.id).toList()
            working = console
            scope.launch {
                report = runCatching { importer.importBios(console, uris) }.getOrElse {
                    BiosImportReport(console, emptyList(), uris.map { BiosImportReport.Rejected(it.lastPathSegment ?: "?", BiosImportReport.Reason.IO) })
                }
                working = null
            }
        }
    }

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(scroll).navigationBarsPadding().onGloballyPositioned { columnTop = it.positionInRoot().y }) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
            if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
            Text("BIOS", style = Type.Display, modifier = Modifier.padding(top = 4.dp))
            Text(
                stringResource(R.string.settings_bios_intro),
                style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                stringResource(R.string.settings_bios_import_help),
                style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp),
            )
        }

        // Like the desktop's BIOS page: every console the catalog names, each file with its state.
        val consoles = remember(revision) {
            Console.entries.mapNotNull { c ->
                val defs = KNOWN_BIOS.filter { it.console == c }.sortedByDescending { it.required }
                if (defs.isEmpty()) null else c to defs.map { it to importer.biosPresent(it) }
            }
        }
        val ready = consoles.count { (_, defs) -> defs.none { (d, present) -> d.required && !present } }
        SectionHeader(stringResource(R.string.settings_bios_consoles), stringResource(R.string.settings_bios_ready_count, ready, consoles.size))
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            consoles.forEach { (c, defs) ->
                val target = if (c.id == console && !landed) Modifier.onGloballyPositioned { coords ->
                    landed = true
                    val top = (coords.positionInRoot().y - columnTop + scroll.value - 80 * density).toInt().coerceAtLeast(0)
                    scope.launch { scroll.animateScrollTo(top); refocus(c) }
                } else Modifier
                val consoleReady = defs.none { (d, present) -> d.required && !present }
                CollapsibleCard(
                    c.fullName, expanded = c.id in open, onToggle = { openIds = toggledSection(openIds.toSet(), c.id).toList() }, modifier = target,
                    subtitle = stringResource(R.string.settings_count_of, defs.count { it.second }, defs.size),
                    leading = { ConsoleIcon(c) },
                    trailing = { Icon(if (consoleReady) Icons.Check else Icons.Alert, if (consoleReady) Oe.Ok else Oe.Warn, 18.dp, stroke = 2.4f) },
                ) {
                    defs.forEach { (def, present) -> BiosEntryRow(def, present) }
                    HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
                    val label = stringResource(R.string.settings_bios_import_a11y, c.fullName)
                    SecondaryButton(
                        stringResource(R.string.settings_bios_import),
                        {
                            if (working == null) {
                                pending = c.name
                                picker.launch(arrayOf("*/*"))
                            }
                        },
                        Modifier.padding(14.dp).fillMaxWidth()
                            .focusRequester(importTargets.getOrPut(c) { PadFocusTarget() }.requester)
                            .semantics { contentDescription = label },
                        height = 44.dp, icon = Icons.Download, busy = working == c,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.settings_bios_footer),
            style = Type.Small.copy(color = Oe.Faint), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 28.dp),
        )
        Spacer(Modifier.height(hintBarInset))
    } }
    report?.let { r -> BiosImportSheet(r) { report = null; refocus(r.console) } }
}

/**
 * Settings › Accounts (issue 1146, the desktop's issue 1113): every sign-in on one page, RetroAchievements with its
 * settings and the ScreenScraper account that used to sit under Artwork providers.
 */
@Composable
fun AccountsScreen(embedded: Boolean = false) {
    if (!embedded) {
        GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back)))
        ReturnToSplit(LocalWindowLayout.current.splitSettings, Routes.SETTINGS, SettingsItem.Accounts.key)
    }
    val a = LocalActions.current
    val store = a.app.achievements
    val state by store.state.collectAsState()

    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp)) {
            if (!embedded) BackLink(stringResource(R.string.settings_title)) { a.nav.popBackStack() }
            FitText(stringResource(R.string.accounts_title), Type.Display, Modifier.padding(top = 4.dp))
        }
        SectionHeader(stringResource(R.string.ra_title))
        if (state.signedIn) AchievementsAccount(state) else AchievementsSignIn(state.lastUsername)
        ScreenScraperAccountSection()
        Spacer(Modifier.height(28.dp))
        Spacer(Modifier.height(hintBarInset))
    } }
}

@Composable
private fun AchievementsSignIn(lastUsername: String) {
    val a = LocalActions.current
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf(lastUsername) }
    // Not saveable: the password must not reach the saved-instance bundle.
    var password by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun signIn() {
        if (busy) return
        val attempt = password
        busy = true
        error = null
        scope.launch {
            when (val r = RaLogin.login(username, attempt)) {
                is LoginResult.Ok -> if (!a.app.achievements.setAccount(r.username, r.token)) error = context.getString(R.string.ra_error_unreachable)
                is LoginResult.Refused -> error = r.message ?: context.getString(R.string.ra_error_unreachable)
                LoginResult.Unreachable -> error = context.getString(R.string.ra_error_unreachable)
                LoginResult.Missing -> error = context.getString(R.string.ra_error_missing)
            }
            password = ""
            busy = false
        }
    }

    Text(
        stringResource(R.string.ra_intro),
        style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
    )
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OeTextField(
            stringResource(R.string.ra_username), username, { username = it },
            isError = error != null, readOnly = busy, contentType = ContentType.Username,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        )
        OeTextField(
            stringResource(R.string.ra_password), password, { password = it },
            isError = error != null, readOnly = busy, password = true, revealed = revealed,
            onReveal = { revealed = !revealed }, revealLabel = stringResource(if (revealed) R.string.ra_hide_password else R.string.ra_show_password),
            contentType = ContentType.Password,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { signIn() }),
        )
        error?.let { message ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp.themed)).background(Oe.DangerBg).padding(horizontal = 14.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Alert, Oe.Danger, 20.dp, stroke = 2.4f)
                Text(message, style = Type.Body.copy(fontSize = 14.sp, color = Oe.Danger))
            }
        }
        PrimaryButton(
            stringResource(if (busy) R.string.ra_signing_in else R.string.ra_sign_in), { signIn() },
            Modifier.fillMaxWidth(), height = 54.dp, enabled = !busy,
        )
    }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp)) {
        Text(stringResource(R.string.ra_no_account), style = Type.Small)
        Text(
            stringResource(R.string.ra_create_account), style = Type.Small.copy(color = Oe.AccentText),
            modifier = Modifier.padding(top = 2.dp).gamepadFocus(corner = 6.dp.themed).clip(RoundedCornerShape(6.dp.themed))
                .clickable(role = Role.Button) { uri.openUri("https://retroachievements.org/createaccount.php") }.linkTarget(),
        )
    }
}

@Composable
private fun AchievementsAccount(state: AchievementsState) {
    val store = LocalActions.current.app.achievements
    // The key was well formed but RetroAchievements refused it (issue 1041 review): say so rather than "Key saved" alone.
    val refused by LocalActions.current.app.achievementsLibrary.keyRefused.collectAsState()
    val uri = LocalUriHandler.current
    Card(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Oe.AccentSoft), contentAlignment = Alignment.Center) {
                Text(state.username.take(1).uppercase(), style = Type.Section.copy(color = Oe.AccentOnSoft, fontSize = 18.sp))
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ra_signed_in), style = Type.Small)
                Text(state.username, style = Type.Section.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.height(padSize(PillHeight, PillHeightPad)).gamepadFocus(corner = 18.dp.themed, background = Oe.Raised).clip(RoundedCornerShape(18.dp.themed))
                    .clickable(role = Role.Button) { store.signOut() }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.ra_sign_out), style = Type.Button.copy(color = Oe.Text, fontSize = 14.sp)) }
        }
    }

    SectionHeader(stringResource(R.string.ra_while_playing))
    Card(Modifier.padding(horizontal = 20.dp)) {
        SwitchRow(stringResource(R.string.ra_track), stringResource(R.string.ra_track_desc), state.enabled, { store.setEnabled(it) })
        SwitchRow(
            stringResource(R.string.ra_hardcore), stringResource(R.string.ra_hardcore_desc), state.hardcore, { store.setHardcore(it) },
            enabled = state.enabled, divider = true,
        )
    }

    WebApiKeySection(state)

    Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Info, Oe.Muted, 18.dp)
        Column {
            Text(stringResource(R.string.ra_apply_note), style = Type.Small)
            Text(
                stringResource(R.string.ra_see_progress), style = Type.Small.copy(color = Oe.AccentText),
                modifier = Modifier.padding(top = 6.dp).gamepadFocus(corner = 6.dp.themed).clip(RoundedCornerShape(6.dp.themed))
                    .clickable(role = Role.Button) { uri.openUri("https://retroachievements.org/user/" + Uri.encode(state.username)) }.linkTarget(),
            )
        }
    }
}

/**
 * The Web API key the library reads progress with (issue 1041): optional, under the account. Saved, it shows as
 * "Key saved" with Remove; the field never shows a saved key back.
 */
@Composable
private fun WebApiKeySection(state: AchievementsState) {
    val store = LocalActions.current.app.achievements
    // The key was well formed but RetroAchievements refused it (issue 1041 review): say so rather than "Key saved" alone.
    val refused by LocalActions.current.app.achievementsLibrary.keyRefused.collectAsState()
    val uri = LocalUriHandler.current
    // Not saveable: the key must not reach the saved-instance bundle.
    var draft by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    fun save() {
        if (draft.isBlank()) return
        invalid = !store.setWebApiKey(draft)
        if (!invalid) draft = ""
    }
    // A key typed or pasted and then left (issue 1261) is kept, not only one confirmed with Save: when the field loses
    // focus, and when the screen goes. Not when the app goes to the background, and never after Sign out, which
    // drops the key (webApiKeyToKeep reads the account as it is then).
    val context = LocalContext.current
    val latest by rememberUpdatedState(draft)
    DisposableEffect(Unit) {
        onDispose {
            val keep = webApiKeyToKeep(latest, store.state.value) ?: return@onDispose
            if (!store.setWebApiKey(keep)) Toast.makeText(context, R.string.ra_web_api_key_invalid, Toast.LENGTH_SHORT).show()
        }
    }
    var focused by remember { mutableStateOf(false) }

    SectionHeader(stringResource(R.string.ra_library_section))
    Card(Modifier.padding(horizontal = 20.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.webApiKey.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Check, Oe.Ok, 20.dp, stroke = 2.4f)
                    Text(stringResource(R.string.ra_web_api_key_saved), style = Type.Body, modifier = Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.ra_web_api_key_remove), { store.setWebApiKey("") }, height = 40.dp, compact = true)
                }
                if (refused) Text(stringResource(R.string.ra_web_api_key_refused), style = Type.Small.copy(color = Oe.Danger),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            } else {
                OeTextField(
                    stringResource(R.string.ra_web_api_key), draft, { draft = it; invalid = false },
                    Modifier.onFocusChanged {
                        if (focused && !it.hasFocus && webApiKeyToKeep(draft, store.state.value) != null) save()
                        focused = it.hasFocus
                    },
                    isError = invalid, password = true, revealed = revealed,
                    onReveal = { revealed = !revealed }, revealLabel = stringResource(if (revealed) R.string.ra_web_api_key_hide else R.string.ra_web_api_key_show),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                if (invalid) Text(stringResource(R.string.ra_web_api_key_invalid), style = Type.Small.copy(color = Oe.Danger),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                PrimaryButton(stringResource(R.string.ra_web_api_key_save), { save() }, Modifier.fillMaxWidth(), height = 48.dp, enabled = draft.isNotBlank())
            }
            Text(stringResource(R.string.ra_web_api_key_hint), style = Type.Small)
            Text(
                stringResource(R.string.ra_web_api_key_link), style = Type.Small.copy(color = Oe.AccentText),
                modifier = Modifier.gamepadFocus(corner = 6.dp.themed).clip(RoundedCornerShape(6.dp.themed))
                    .clickable(role = Role.Button) { uri.openUri(RaWebApi.KEYS_PAGE) }.linkTarget(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen() {
    GamepadButtons(hints = listOf("A" to stringResource(R.string.settings_hint_choose), "B" to stringResource(R.string.settings_hint_back), "L1 R1" to stringResource(R.string.settings_hint_tabs)))
    val a = LocalActions.current
    val flow = rememberImportFlow()
    val result = flow.result
    val working = flow.working
    val context = LocalContext.current

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) flow.files(uris)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) flow.run({ a.app.importer.ambiguitiesInTree(uri) }, { a.app.importer.importRomTree(uri, it) })
    }

    ImportConsoleSheet(flow)

    MarginFocusScroll(trailing = FocusMargin + TabBarHeight + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().holdFocusAtEnd(FocusDirection.Down).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.settings_import), style = Type.Display, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp))
        Text(
            stringResource(R.string.settings_import_intro),
            style = Type.Small.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
        )
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (working) {
                Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                    Text("  " + stringResource(R.string.settings_import_copying), style = Type.Body)
                }
            } else {
                PrimaryButton(stringResource(R.string.settings_import_pick_files), { files.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), icon = Icons.File, height = 54.dp)
                SecondaryButton(stringResource(R.string.settings_import_pick_folder), { folder.launch(null) }, Modifier.fillMaxWidth(), icon = Icons.Folder, height = 54.dp)
                SecondaryButton(stringResource(R.string.settings_import_receive), { a.nav.navigate(Routes.SHARE_RECEIVE) { launchSingleTop = true } }, Modifier.fillMaxWidth(), icon = Icons.Share, height = 54.dp)
            }
        }
        result?.let { r ->
            val ok = r.imported > 0 || r.duplicates > 0
            Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp.themed))
                    .background(if (ok) Oe.OkBg else Oe.WarnBg).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(if (ok) Icons.Check else Icons.Alert, if (ok) Oe.OkText else Oe.WarnText, 20.dp, stroke = 2.4f)
                Text(
                    importMessage(r),
                    style = Type.Body.copy(fontSize = 14.sp, color = if (ok) Oe.OkText else Oe.WarnText),
                    modifier = Modifier.weight(1f),
                )
                if (ok) Text(
                    stringResource(R.string.settings_import_view), style = Type.Section.copy(color = Oe.OkText),
                    modifier = Modifier.gamepadFocus(corner = 8.dp.themed).clip(RoundedCornerShape(8.dp.themed)).clickable { a.nav.navigate(Routes.SHELF) { popUpTo(Routes.SHELF) { inclusive = true } } }.linkTarget().padding(6.dp),
                )
            }
        }

        // Coming from another frontend (issue 1179): once the games are in, what was known of them can follow.
        val libraryRoms by a.app.library.roms.collectAsState()
        if (libraryRoms.isNotEmpty()) {
            Card(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                ListRow(
                    stringResource(R.string.carryover_import_link), subtitle = stringResource(R.string.carryover_import_link_desc), minHeight = 60.dp,
                    onClick = { a.nav.navigate(Routes.CARRY_OVER) { launchSingleTop = true } },
                )
            }
        }

        SectionHeader(stringResource(R.string.settings_import_formats))
        Card(Modifier.padding(horizontal = 20.dp)) {
            Console.entries.forEachIndexed { i, c ->
                ListRow(
                    c.fullName, subtitle = c.extensions.joinToString("  ") { ".$it" } + "  .zip",
                    divider = i > 0, minHeight = 60.dp, leading = { ConsoleIcon(c) },
                )
            }
        }
        SectionHeader(stringResource(R.string.settings_import_where))
        Text(
            stringResource(R.string.settings_import_where_desc, context.packageName),
            style = Type.Small.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
            maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(BottomSpace)
    } }
}

/** Settings › Device Name (Share nearby): what the other devices list this one as; empty goes back to the default. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceNameSheet(onClose: () -> Unit) {
    val share = LocalActions.current.app.shareCoordinator
    val current by share.deviceName.collectAsState()
    // Filled once the name has loaded: saving an empty field would reset it to the default.
    var name by rememberSaveable(current != null) { mutableStateOf(current.orEmpty()) }
    val default = remember { share.defaultName() }
    fun save() {
        if (current == null) return
        share.rename(name)
        onClose()
    }
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.settings_device_name), style = Type.Title.copy(fontSize = 22.sp))
            OeTextField(
                stringResource(R.string.settings_device_name_label), name, { name = it.take(ShareProtocol.MAX_NAME_CHARS) },
                Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
            Text(stringResource(R.string.settings_device_name_hint, default), style = Type.Small)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.detail_cancel), onClose, Modifier.weight(1f))
                PrimaryButton(stringResource(R.string.settings_device_name_save), ::save, Modifier.weight(1f))
            }
        }
    }
}

/** One BIOS entry of a console on the BIOS screen: its file, the files it takes, or a folder's known names (issue 1414). */
@Composable
internal fun BiosEntryRow(def: BiosDef, present: Boolean) {
    ListRow(
        when {
            def.folder != null && def.names.isEmpty() -> def.fileName()
            def.folder != null || def.files.size > 1 -> stringResource(R.string.settings_bios_one_of)
            else -> def.files.first()
        },
        subtitle = when {
            def.folder != null && def.names.isNotEmpty() ->
                (def.names + stringResource(R.string.data_bios_any_other_in, "${def.folder}/")).joinToString(" · ")
            def.folder == null && def.files.size > 1 -> def.files.joinToString(" · ")
            else -> null
        },
        // Every name shown in full: a cut list hides the one the player has (issue 1414).
        divider = true, minHeight = 52.dp, subtitleLines = 8,
        leading = {
            Icon(if (present) Icons.Check else Icons.Alert, if (present) Oe.Ok else if (def.required) Oe.Warn else Oe.Muted, 18.dp, stroke = 2.4f)
        },
        trailing = {
            if (def.required) Tag(stringResource(R.string.settings_bios_tag_required), Oe.WarnBg, Oe.WarnText)
            else Tag(stringResource(R.string.settings_bios_tag_optional), Oe.Surface2, Oe.Muted)
        },
    )
}
