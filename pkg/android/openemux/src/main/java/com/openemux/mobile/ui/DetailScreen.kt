package com.openemux.mobile.ui

import com.openemux.mobile.data.Cheats
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.CorePicks
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.openemux.mobile.netplay.Netplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import android.text.format.Formatter
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.ArtKind
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.isPatch
import com.openemux.mobile.data.SHADERS
import com.openemux.mobile.data.SaveState
import com.openemux.mobile.data.shaderById
import com.openemux.mobile.data.GraphicsSetting
import com.openemux.mobile.data.GraphicsSettings
import com.retroarch.R

private enum class Sheet { None, Core, Shader, Graphics, States, Skin, Achievements, WrongCore, PlayTogether, Color }

/** One of the game's settings: what the list row or the tabletop tile shows, and what a tap opens. */
private class Setting(val label: String, val value: String, val isDefault: Boolean, val onClick: (() -> Unit)?)

/**
 * How a game's detail is laid out: a phone's column, the library's side pane, two columns on a tablet, or a
 * phone on its side with the cartridge left of the actions.
 */
enum class DetailStyle { Phone, Pane, TwoColumns, Landscape }

@Composable
fun DetailScreen(key: String) {
    val layout = LocalWindowLayout.current
    // Opened on its own beside a library that a resize gives its pane back: the game goes back there.
    ReturnToSplit(libraryPaneShown(), Routes.LIBRARY, key)
    RomDetail(key, detailStyleOf(layout))
}

/**
 * A game's detail in [style]. [active] tells whether its buttons answer the
 * gamepad (the pane only while it holds focus); [onClose] runs after the game
 * is removed, [onOpenFull] opens the pane's game on its own screen, and
 * [onRenamed] gets the game's new key after a rename (issue 790).
 */
@Composable
fun RomDetail(
    key: String, style: DetailStyle, active: Boolean = true, onClose: (() -> Unit)? = null, onOpenFull: (() -> Unit)? = null,
    onRenamed: ((String) -> Unit)? = null,
) {
    val a = LocalActions.current
    val lib = a.app.library
    val roms by lib.roms.collectAsState()
    val meta by lib.meta.collectAsState()
    val revision by lib.revision.collectAsState()
    val rom = roms.firstOrNull { it.key == key } ?: return
    val romMeta = meta.roms[key]
    // Listed off the main thread (issue 918); null until known, so the page never offers "Play" and then "Continue".
    val known by produceState<List<SaveState>?>(null, rom, revision) { value = withContext(Dispatchers.IO) { lib.states(rom) } }
    val states = known.orEmpty()
    val cheevos by a.app.achievements.state.collectAsState()
    // Hardcore refuses loading a state: no "Continue", and the states stay for when it is off.
    val hardcore = cheevos.hardcoreActive
    val auto = if (hardcore) null else states.firstOrNull { it.isAuto }
    // A suspended game brings its old save back on Continue: the save import says to use Restart (issue 1005).
    val hasAutoState = states.any { it.isAuto }
    val context = LocalContext.current
    fun playState(st: SaveState) {
        if (hardcore) Toast.makeText(context, R.string.detail_hardcore_no_load, Toast.LENGTH_SHORT).show()
        else a.play(rom, st.isAuto, st.slot.takeIf { !st.isAuto })
    }
    val playtime by produceState(0L, rom, revision) { value = withContext(Dispatchers.IO) { lib.playtimeSeconds(rom) } }
    val core = lib.effectiveCore(rom)
    val shader = lib.effectiveShader(rom)
    val color = lib.effectiveColor(rom)
    // The skin is the console's (issues 718, 720): the row shows it and opens the same choice as the console's settings.
    val artSource = rememberArtSource(rom)
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    // Read again when the skin sheet closes: a skin may have been picked, renamed or deleted there.
    var skinRevision by remember { mutableIntStateOf(0) }
    val skinList = rememberSkinList(lib, rom.console, skinRevision)
    var confirmDelete by remember { mutableStateOf(false) }
    // What the player changed inside RetroArch's menu for this game (issue 1567): a badge and Discard changes.
    val layers by lib.userLayer.entries.collectAsState()
    val changedInRetroArch = layers[key]?.isEmpty == false
    var confirmDiscard by remember { mutableStateOf(false) }
    // The name a rename starts from: the file's own, or one built from the metadata (File tab); null when closed.
    var renameFrom by rememberSaveable { mutableStateOf<String?>(null) }
    // Game details' tab (issue 1146); a new game opens on Summary.
    var tab by rememberSaveable(key) { mutableStateOf(DetailTab.SUMMARY) }
    val close = onClose ?: { a.nav.popBackStack(); Unit }
    fun share() {
        a.app.shareCoordinator.startSend(listOf(rom))
        a.nav.navigate(Routes.SHARE)
    }
    // The title is the game's display title now: tapping it opens Info, where it is edited (issue 1146).
    val rename = { tab = DetailTab.INFO }
    // The state whose menu is open, and the one being confirmed.
    var stateMenu by remember { mutableStateOf<SaveState?>(null) }
    var deletingState by remember { mutableStateOf<SaveState?>(null) }
    // Starting points (issue 1261): shown over the states, made from a state's options.
    val points = rememberStartingPoints(rom)
    fun deleteState(st: SaveState) {
        Toast.makeText(context, if (lib.deleteState(st)) R.string.game_state_deleted else R.string.game_state_delete_failed, Toast.LENGTH_SHORT).show()
    }
    // L1/R1 walk this console's games in the library's order; in the pane they stay the library's.
    val siblings = roms.filter { it.console == rom.console }
    fun sibling(step: Int) {
        val next = siblings.getOrNull(siblings.indexOfFirst { it.key == key } + step) ?: return
        a.nav.navigate(Routes.rom(next.key)) { popUpTo(Routes.ROM) { inclusive = true } }
    }
    val walk = style != DetailStyle.Pane
    // A names what it does on the focused stop: Play (or Continue) on that button, else it just chooses (issue 701).
    // True until Play loses focus once, so the bar opens on "Play" while Play is about to take it.
    var playHeld by remember { mutableStateOf(true) }
    val playWasFocused = remember { booleanArrayOf(false) }
    GamepadButtons(
        hints = listOf(
            "A" to stringResource(if (!playHeld) R.string.settings_hint_choose else if (auto != null) R.string.detail_continue else R.string.detail_play),
            "X" to stringResource(R.string.detail_favorite),
            "Y" to stringResource(R.string.detail_share),
            "B" to stringResource(if (walk) R.string.detail_back else R.string.library_hint_list),
        ),
        l1 = if (walk) ({ sibling(-1) }) else null,
        r1 = if (walk) ({ sibling(1) }) else null,
        x = { lib.updateRom(key) { it.copy(favorite = !it.favorite) } },
        y = ::share,
        enabled = active,
    )
    val playFocus = rememberSaveable { mutableStateOf<String?>(null) }
    // In the pane the split brings focus back to its side; restoring "play" when the gamepad wakes would pull it off the list.
    val playFocusModifier = Modifier.onFocusChanged {
        val now = it.hasFocus || it.isFocused
        if (now) playHeld = true else if (playWasFocused[0]) playHeld = false
        playWasFocused[0] = now
    }
        .then(if (style == DetailStyle.Pane) Modifier else Modifier.restorableFocus("play", playFocus, initial = true))
    val tabletop = LocalTabletop.current
    val compact = LocalWindowLayout.current.width == SizeClass.Compact

    // The screen's blocks, laid out per style on a flat screen and split across the fold in tabletop.
    val favoriteButton: @Composable () -> Unit = {
        RoundIconButton(
            Icons.Star, stringResource(if (romMeta?.favorite == true) R.string.detail_favorite_remove else R.string.detail_favorite_add),
            { lib.updateRom(key) { it.copy(favorite = !it.favorite) } },
            tint = if (romMeta?.favorite == true) Oe.Star else Oe.Muted, background = Oe.Control.copy(alpha = 0.8f),
            filled = romMeta?.favorite == true,
            // X is the pad's favorite: not a stop, or A on it would contradict "A: Play" (issue 701).
            padFocus = false,
        )
    }
    // Share sits where the overflow menu was (issue 790): Y is its pad shortcut, so, like the favorite, it is no stop.
    val shareButton: @Composable () -> Unit = {
        RoundIconButton(Icons.Share, stringResource(R.string.detail_share), ::share, background = Oe.Control.copy(alpha = 0.8f), padFocus = false)
    }
    // The bar over every tab: back, the game's name, favorite and share (issue 1146). The layouts below no longer
    // carry a header of their own.
    val topBar: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (style != DetailStyle.Pane) {
                RoundIconButton(Icons.Back, stringResource(R.string.detail_back), { a.nav.popBackStack() }, background = Oe.Control.copy(alpha = 0.8f), padFocus = false)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(rom.console.displayName, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tab != DetailTab.SUMMARY) Text(rom.title, style = Type.Section, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onOpenFull != null) {
                RoundIconButton(Icons.Expand, stringResource(R.string.library_open_full), onOpenFull, background = Oe.Control.copy(alpha = 0.8f))
                Spacer(Modifier.width(8.dp))
            }
            favoriteButton()
            Spacer(Modifier.width(8.dp))
            shareButton()
        }
    }
    val header: @Composable () -> Unit = {}
    val cartridge: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            DetailArt(rom, color, Modifier.fillMaxWidth())
            Box(Modifier.padding(top = 6.dp).fillMaxWidth(0.83f).height(10.dp).blur(6.dp).clip(CircleShape).background(Color(0x8C000000)))
            if (showsNoArt(rom)) SearchArtworkButton(rom, Modifier.padding(top = 10.dp))
        }
    }
    // One column (issue 1076): some callers put these in a Box, where two siblings would land on the same spot and
    // Play together would cover Play.
    val playButtons: @Composable (Dp, Dp) -> Unit = { height, restart -> Column(Modifier.fillMaxWidth()) {
        // The states are still being listed: the row keeps its room and shows the right button once they are known.
        if (known == null) Spacer(Modifier.height(height)) else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (auto != null) {
                PrimaryButton(stringResource(R.string.detail_continue), { a.play(rom, true, null) }, Modifier.weight(1f).then(playFocusModifier), icon = Icons.Play, height = height)
                SecondaryButton(stringResource(R.string.detail_restart), { a.play(rom, false, null) }, Modifier.width(restart), height = height)
            } else {
                PrimaryButton(stringResource(R.string.detail_play), { a.play(rom, false, null) }, Modifier.weight(1f).then(playFocusModifier), icon = Icons.Play, height = height)
            }
        }
        // Play together (issue 1076): only on the consoles that play together. It asks Host or Join (issue 1104).
        if (known != null && Netplay.offered(rom.console)) {
            SecondaryButton(
                stringResource(R.string.netplay_play_together),
                { sheet = Sheet.PlayTogether },
                Modifier.padding(top = 10.dp).fillMaxWidth(), height = height, icon = Icons.Players,
            )
        }
        if (known != null && changedInRetroArch) RetroArchChanges({ confirmDiscard = true }, Modifier.padding(top = 10.dp))
    } }
    // RetroAchievements (issue 1041): after Play, before the save states; nothing without a set or the feature.
    // A patch entry's base ROM (issue 1175) follows, with the same spacing.
    val achievements: @Composable (Modifier) -> Unit = { modifier ->
        // Signed in without a Web API key (issue 1261): say the library could show progress, with the way to the key.
        if (cheevos.needsWebApiKey) AchievementsSetupCard({ a.nav.navigate(Routes.ACCOUNTS) }, modifier)
        else AchievementsSection(rom, { sheet = Sheet.Achievements }, modifier)
        if (rom.isPatch) PatchCard(rom, modifier)
    }
    val statesSection: @Composable (Int) -> Unit = { count ->
        Column {
            points.Section(count, hardcore, Modifier.padding(bottom = 18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.detail_save_states), style = Type.Section, modifier = Modifier.weight(1f))
                if (states.isNotEmpty()) {
                    Text(
                        stringResource(R.string.detail_see_all, states.size), style = Type.Small.copy(color = Oe.AccentText),
                        modifier = Modifier.gamepadFocus(corner = 8.dp.themed).clip(RoundedCornerShape(8.dp.themed)).clickable(role = Role.Button) { sheet = Sheet.States }.linkTarget().padding(4.dp),
                    )
                }
            }
            if (states.isEmpty()) {
                Text(stringResource(R.string.detail_no_states), style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            } else {
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    states.take(count).forEach { st ->
                        StateTile(
                            st.slot, st.thumbnail, st.modified, Modifier.weight(1f), onClick = { playState(st) }, onOptions = { stateMenu = st },
                            menu = { StateOptionsMenu(stateMenu == st, { stateMenu = null }, onPin = { points.pinning = st }) { deletingState = st } },
                        )
                    }
                    repeat(count - states.size.coerceAtMost(count)) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    // The game's settings: label, value, whether the console's default applies, and what a tap opens.
    val info = romMeta?.info.orEmpty()
    val settings = listOf(
        Setting(stringResource(R.string.detail_core), coreLabel(core), romMeta?.core == null) { sheet = Sheet.Core },
        Setting(stringResource(R.string.detail_shader), shader.name(), romMeta?.shader == null) { sheet = Sheet.Shader },
        // The game's graphics settings (issue 1531), where its core has any: its own over the console's.
        if (GraphicsSettings.offered(rom.console, core.id)) Setting(
            stringResource(R.string.graphics_title),
            graphicsSummary(GraphicsSettings.of(core.id), lib.graphicsValues(rom, core.id)) ?: stringResource(R.string.detail_console_default),
            romMeta?.options.orEmpty().keys.none { k -> GraphicsSettings.of(core.id).any { it.key == k } },
        ) { sheet = Sheet.Graphics } else null,
        // The way into the artwork manager (issue 746): the art the game shows, and where it came from.
        Setting(stringResource(R.string.artwork_title), artSource?.let { stringResource(it) } ?: "", false) { a.nav.navigate(Routes.artwork(rom.key)) },
        Setting(
            stringResource(R.string.detail_controller_skin),
            skinValue(skinList)?.text() ?: "OpenEmux ${rom.console.short}", false,
            if (skinList?.shown == true) ({ sheet = Sheet.Skin }) else null,
        ),
        // The game's cheats (issue 1043): what is on, or that hardcore leaves them out. None on a console whose core
        // takes none (the 3DS, issue 1391).
        if (Cheats.offered(rom.console)) Setting(stringResource(R.string.detail_cheats), cheatsSummary(rom, hardcore), false) { a.nav.navigate(Routes.cheats(rom.key)) } else null,
    ).filterNotNull()
    val settingsCard: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Card {
                settings.forEachIndexed { i, it ->
                    ListRow(it.label, value = it.value, divider = i > 0, onClick = it.onClick,
                        trailing = if (it.isDefault) ({ Tag(stringResource(R.string.detail_default_tag), Oe.Surface2, Oe.Muted) }) else null)
                }
            }
        }
    }

    // Followed after a rename: the screen is keyed on the game, as L1/R1 are.
    val followRename: (Rom) -> Unit = { renamed ->
        onRenamed?.invoke(renamed.key) ?: a.nav.navigate(Routes.rom(renamed.key)) { popUpTo(Routes.ROM) { inclusive = true } }
    }
    // Game details (issue 1146): one bar and the tabs over everything; Summary is the page the game always had.
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        topBar()
        DetailTabRow(tab, { tab = it })
        Box(Modifier.weight(1f).fillMaxWidth()) {
    if (tab == DetailTab.SUMMARY) {
            if (tabletop && style != DetailStyle.Pane) {
                TabletopDeck {
                    MarginFocusScroll { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 20.dp)) {
                        playButtons(54.dp, if (compact) 120.dp else 160.dp)
                        achievements(Modifier.padding(top = 18.dp))
                        Spacer(Modifier.height(18.dp))
                        statesSection(if (compact) 3 else 4)
                        Spacer(Modifier.height(18.dp))
                        SettingTiles(settings, columns = if (compact) 2 else 4)
                    } }
                }
                // The top half: the game itself, art beside the title when the half is wide enough.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val room = maxHeight
                    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(top = 14.dp)) {
                        header()
                        val overline = "${rom.console.short} · ${core.name}"
                        val meta = formatPlaytime(playtime)
                        if (compact) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                cartridge(Modifier.width(minOf(264.dp, (room - 160.dp) * 1.6f).coerceAtLeast(120.dp)))
                                DetailTitle(overline, rom.title, meta, TextAlign.Center, rename)
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Box(Modifier.matchParentSize().drawBehind { drawCircle(Brush.radialGradient(listOf(Color(0x617C3AED), Color(0x007C3AED)), radius = size.maxDimension * 0.6f), radius = size.maxDimension * 0.6f) })
                                    cartridge(Modifier.width(minOf(320.dp, (room - 90.dp) * 1.6f).coerceAtLeast(140.dp)))
                                }
                                Box(Modifier.weight(1f)) { DetailTitle(overline, rom.title, meta, TextAlign.Start, rename) }
                            }
                        }
                    }
                }
            } else when (style) {
                DetailStyle.Phone -> Box(Modifier.fillMaxSize()) {
                    // The violet glow behind the cartridge.
                    Glow(Modifier.fillMaxWidth().height(340.dp).offset(y = 40.dp))
                    MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                        header()

                        cartridge(Modifier.fillMaxWidth().padding(top = 6.dp).wrapContentWidth().width(264.dp))

                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            RenamableTitle(rom.title, Type.Title, TextAlign.Center, onRename = rename)
                            Text(
                                "${rom.console.displayName} · ${core.name} · ${formatPlaytime(playtime)}",
                                style = Type.Small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
                            )
                            SummaryFacts(rom, info, TextAlign.Center)
                        }

                        Box(Modifier.padding(horizontal = 20.dp)) { playButtons(52.dp, 120.dp) }
                        achievements(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp))
                        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) { statesSection(3) }

                        settingsCard(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp))
                        Spacer(Modifier.height(28.dp))
                        Spacer(Modifier.height(hintBarInset))
                    } }
                }

                DetailStyle.Pane -> Box(Modifier.fillMaxSize()) {
                    Glow(Modifier.fillMaxWidth().height(320.dp).offset(y = 20.dp))
                    // Room for the tab bar if one ever sits under the pane (beside the rail it is 0dp), and Down stops at the last item.
                    MarginFocusScroll(trailing = FocusMargin + TabBarHeight + hintBarInset) { Column(Modifier.fillMaxSize().statusBarsPadding().holdFocusAtEnd(FocusDirection.Down).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                        Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            DetailArt(rom, color, Modifier.width(236.dp))
                            if (showsNoArt(rom)) SearchArtworkButton(rom, Modifier.padding(top = 12.dp))
                            RenamableTitle(rom.title, Type.Title.copy(fontSize = 23.sp), TextAlign.Center, Modifier.padding(top = 18.dp), onRename = rename)
                            Text(
                                "${rom.console.displayName} · ${core.name} · ${formatPlaytime(playtime)}",
                                style = Type.Small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
                            )
                            SummaryFacts(rom, info, TextAlign.Center)
                        }
                        Box(Modifier.padding(top = 16.dp)) { playButtons(52.dp, 120.dp) }
                        achievements(Modifier.padding(top = 18.dp))
                        Box(Modifier.padding(top = 18.dp)) { statesSection(3) }
                        settingsCard(Modifier.padding(top = 16.dp))
                        Spacer(Modifier.height(TabBarHeight + 24.dp))
                        Spacer(Modifier.height(hintBarInset))
                    } }
                }

                // A phone on its side: the cartridge with its name on the left, every action on the right. Continue,
                // Restart and the colour fit 360dp of height with the hint bar; the settings below them scroll, and say so.
                DetailStyle.Landscape -> Row(
                    // The app's root already pads the system bars and the cutout on every side.
                    Modifier.fillMaxSize().statusBarsPadding(),
                ) {
                    // One focus group per column: Right from the header enters the actions, Left from them comes back.
                    Box(Modifier.fillMaxWidth(0.42f).fillMaxHeight().focusGroup()) {
                        Glow(Modifier.fillMaxWidth().fillMaxHeight(0.9f).offset(y = 30.dp))
                        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                            header()
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                // The cartridge by the height left over (less its shadow), never wider than the column.
                                val width = minOf(maxWidth, (maxHeight - 16.dp) * rom.console.cartAspect).coerceAtLeast(0.dp)
                                cartridge(Modifier.width(width))
                            }
                            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                RenamableTitle(rom.title, Type.Title, TextAlign.Center, onRename = rename)
                                Text(
                                    "${rom.console.displayName} · ${core.name} · ${formatPlaytime(playtime)}",
                                    style = Type.Small, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                SummaryFacts(rom, info, TextAlign.Center)
                            }
                            Spacer(Modifier.height(10.dp + hintBarInset))
                        }
                    }
                    val scroll = rememberScrollState()
                    // Up from the play buttons stays on them, off the rail and the header beside them.
                    Box(Modifier.weight(1f).fillMaxHeight().holdFocusAtEnd(FocusDirection.Up)) {
                        // A focused row stops above the fade, not under it.
                        MarginFocusScroll(trailing = maxOf(FocusMargin, EndFade) + hintBarInset) { Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 12.dp, end = 20.dp, top = 12.dp)) {
                            playButtons(48.dp, 112.dp)
                            achievements(Modifier.padding(top = 14.dp))
                            Box(Modifier.padding(top = 14.dp)) { statesSection(3) }
                            Text(stringResource(R.string.detail_settings_for_game), style = Type.Section, modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
                            settingsCard(Modifier)
                            Spacer(Modifier.height(28.dp + hintBarInset))
                            Spacer(Modifier.navigationBarsPadding())
                        } }
                        // There is more below: the foot fades into the page until the end is reached.
                        if (scroll.canScrollForward) {
                            Box(
                                Modifier.align(Alignment.BottomCenter).padding(bottom = hintBarInset).fillMaxWidth().height(EndFade)
                                    .background(Brush.verticalGradient(listOf(Oe.Bg.copy(alpha = 0f), Oe.Bg))),
                            )
                        }
                    }
                }

                DetailStyle.TwoColumns -> BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
                    // The cartridge's column gives way first, down to 240dp, so the right one keeps up to 320dp;
                    // below 840dp the gutters narrow too, or a 600dp window leaves the right column 216dp.
                    val gap = if (maxWidth < 840.dp) 24.dp else 48.dp
                    val room = maxWidth - gap * 3
                    val left = minOf(460.dp, room - 320.dp).coerceAtLeast(240.dp)
                    val right = minOf(560.dp, room - left)
                    Row(Modifier.fillMaxSize().padding(horizontal = gap), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)) {
                        MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.width(left).fillMaxHeight().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                            Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.TopCenter) {
                                Glow(Modifier.fillMaxWidth().height(360.dp))
                                Column(Modifier.padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    DetailArt(rom, color, Modifier.widthIn(max = 400.dp).fillMaxWidth())
                                    Box(Modifier.padding(top = 10.dp).fillMaxWidth(0.8f).height(12.dp).blur(8.dp).clip(CircleShape).background(Color(0x8C000000)))
                                    if (showsNoArt(rom)) SearchArtworkButton(rom, Modifier.padding(top = 12.dp))
                                }
                            }
                            Spacer(Modifier.height(hintBarInset))
                        } }
                        MarginFocusScroll(trailing = FocusMargin + hintBarInset) { Column(Modifier.width(right).fillMaxHeight().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(top = 44.dp, bottom = 28.dp)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) {
                                    Text("${rom.console.short} · ${core.name}".uppercase(), style = Type.Eyebrow)
                                    RenamableTitle(rom.title, Type.Display.copy(fontSize = 34.sp, lineHeight = 38.sp), TextAlign.Start, Modifier.padding(top = 4.dp), onRename = rename)
                                    val last = romMeta?.lastPlayed ?: 0L
                                    Text(
                                        if (last > 0) stringResource(R.string.detail_played_last, formatPlaytime(playtime), formatAgo(last)) else formatPlaytime(playtime),
                                        style = Type.Small, modifier = Modifier.padding(top = 8.dp),
                                    )
                                    SummaryFacts(rom, info, TextAlign.Start)
                                }
                            }
                            // Restart never takes more than 40% of a narrow column from Continue.
                            Box(Modifier.padding(top = 22.dp)) { playButtons(56.dp, minOf(160.dp, right * 0.4f)) }
                            achievements(Modifier.padding(top = 26.dp))
                            Box(Modifier.padding(top = 26.dp)) { statesSection(detailStatesCount(right.value)) }
                            Text(stringResource(R.string.detail_settings_for_game), style = Type.Section, modifier = Modifier.padding(top = 26.dp, bottom = 10.dp))
                            settingsCard(Modifier)
                            Spacer(Modifier.height(hintBarInset))
                        } }
                    }
                }
            }
    } else {
        val trailing = FocusMargin + hintBarInset + if (style == DetailStyle.Pane) TabBarHeight else 0.dp
        MarginFocusScroll(trailing = trailing) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(horizontal = if (style == DetailStyle.TwoColumns) 48.dp else 20.dp).padding(top = 8.dp),
            ) {
                when (tab) {
                    DetailTab.INFO -> InfoTab(rom, followRename)
                    DetailTab.ARTWORK -> ArtworkTab(rom, color, romMeta?.color == null) { sheet = Sheet.Color }
                    DetailTab.FILE -> FileTab(rom, files = {
                        // Export and import of the game's file and save (issue 1005), above the one destructive row.
                        GameFilesCard(rom, core, hasAutoState, Modifier.padding(top = 18.dp))
                        // Still behind its confirmation (issue 790).
                        RemoveCard(Modifier.padding(top = 14.dp)) { confirmDelete = true }
                    }) { renameFrom = it }
                    DetailTab.PERSONAL -> PersonalTab(rom)
                    DetailTab.SUMMARY -> {}
                }
                Spacer(Modifier.height(28.dp + hintBarInset))
            }
        }
    }
        }
    }

    when (sheet) {
        Sheet.Core -> CoreSheet(rom) { sheet = Sheet.None }
        Sheet.WrongCore -> WrongCoreSheet(rom, core) { sheet = Sheet.None }
        Sheet.PlayTogether -> PlayTogetherSheet(
            onHost = { if (Netplay.allowed(rom.console, core.id)) { sheet = Sheet.None; a.host(rom) } else sheet = Sheet.WrongCore },
            // Over the internet (issue 1278): the same core rule; the warning and the invite come on the next screen.
            onHostInternet = { if (Netplay.allowed(rom.console, core.id)) { sheet = Sheet.None; a.nav.navigate(Routes.hostInternet(rom.key)) } else sheet = Sheet.WrongCore },
            // Joining takes the host's core, whatever this game's own is: no core check here.
            onJoin = { sheet = Sheet.None; a.nav.navigate(Routes.join(rom.key)) },
        ) { sheet = Sheet.None }
        Sheet.Shader -> ShaderSheet(rom) { sheet = Sheet.None }
        Sheet.Graphics -> GraphicsSheet(rom) { sheet = Sheet.None }
        Sheet.States -> StatesSheet(states, ::playState, ::deleteState, onPin = { points.pinning = it }) { sheet = Sheet.None }
        Sheet.Skin -> SkinSheet(lib, rom.console) { sheet = Sheet.None; skinRevision++ }
        Sheet.Achievements -> AchievementsSheet(rom) { sheet = Sheet.None }
        Sheet.Color -> CartColorSheet(
            rom.console, color, stringResource(R.string.detail_cart_color), null, rom,
            onPick = { id -> lib.updateRom(key) { it.copy(color = id) } },
            onDefault = { lib.updateRom(key) { it.copy(color = null) }; sheet = Sheet.None },
        ) { sheet = Sheet.None }
        Sheet.None -> {}
    }

    renameFrom?.let { from ->
        RenameSheet(rom, initial = from, onClose = { renameFrom = null }) { renamed ->
            renameFrom = null
            followRename(renamed)
        }
    }
    if (confirmDelete) {
        OeConfirmDialog(
            { confirmDelete = false },
            stringResource(R.string.detail_remove_title, rom.title), stringResource(R.string.detail_remove_message),
            stringResource(R.string.detail_remove), { confirmDelete = false; lib.delete(rom); close() },
            stringResource(R.string.detail_cancel),
        )
    }
    if (confirmDiscard) {
        OeConfirmDialog(
            { confirmDiscard = false },
            stringResource(R.string.detail_retroarch_discard_title), stringResource(R.string.detail_retroarch_discard_message),
            stringResource(R.string.detail_retroarch_discard), {
                confirmDiscard = false
                lib.userLayer.discard(key)
                Toast.makeText(context, R.string.detail_retroarch_discarded, Toast.LENGTH_SHORT).show()
            },
            stringResource(R.string.detail_cancel),
            confirmColor = Oe.Danger,
        )
    }
    deletingState?.let { st -> DeleteStateDialog(st.slot, { deletingState = null }) { deleteState(st) } }
    points.Dialogs()
}

/**
 * Under the play buttons when the player changed settings inside RetroArch's own menu for the game (issue 1567): a
 * warning pill, and Discard changes, which [onDiscard] confirms before the game goes back to OpenEmux's settings.
 */
@Composable
fun RetroArchChanges(onDiscard: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f)) { Tag(stringResource(R.string.detail_retroarch_changed), Oe.WarnBg, Oe.WarnText) }
        SecondaryButton(stringResource(R.string.detail_retroarch_discard_changes), onDiscard, compact = true)
    }
}

/**
 * Whether the game shows no art of its own: a cartridge with no label (not one still on its way),
 * or a box console with no cover. Such a game offers "Search artwork…" (issue 746).
 */
@Composable
private fun showsNoArt(rom: Rom): Boolean =
    if (rom.console.usesLabels) labelFor(rom) == null && !labelPending(rom) else coverFor(rom) == null

/**
 * Where the art the game shows came from (the label on a cartridge console, the cover on the
 * others), as the string naming it; null until it is read (see [rememberArtStates]).
 */
@Composable
private fun rememberArtSource(rom: Rom): Int? {
    val artwork = LocalActions.current.app.artwork
    val kinds = remember(rom.console) { listOf(artwork.primaryKind(rom.console)) }
    val state = rememberArtStates(rom, kinds)[kinds.single()]
    val pending = labelPending(rom)
    // A label still on its way is not missing: the cartridge above shows it loading, so the row waits too.
    if (state?.source == null && kinds.single() == ArtKind.LABEL && pending) return null
    return state?.let { artworkSourceLabel(it.source) }
}

/** The violet glow behind the cartridge. */
@Composable
private fun Glow(modifier: Modifier) {
    Box(
        modifier.drawBehind {
            drawCircle(
                Brush.radialGradient(listOf(Color(0x617C3AED), Color(0x007C3AED)), center = Offset(size.width / 2, size.height / 2), radius = size.width * 0.6f),
                radius = size.width * 0.6f,
            )
        }
    )
}

/** The top half's words in tabletop: console and core, the title, then the time played. */
@Composable
private fun DetailTitle(overline: String, title: String, meta: String, align: TextAlign, onRename: () -> Unit) {
    val horizontal = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = horizontal) {
        Text(overline, style = Type.Eyebrow.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), textAlign = align)
        RenamableTitle(title, Type.Display, align, Modifier.padding(top = 6.dp), onRename = onRename)
        Text(meta, style = Type.Small.copy(fontSize = 14.sp), textAlign = align, modifier = Modifier.padding(top = 6.dp))
    }
}

/**
 * The game's name with a pencil at its end that opens the rename sheet (issue 790). The name gives
 * way to the pencil, which stays beside it on a centred title too.
 */
@Composable
private fun RenamableTitle(
    title: String, style: TextStyle, align: TextAlign, modifier: Modifier = Modifier, onRename: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (align == TextAlign.Center) Arrangement.Center else Arrangement.Start,
    ) {
        Text(title, style = style, textAlign = align, modifier = Modifier.weight(1f, fill = false))
        val label = stringResource(R.string.detail_rename)
        Box(
            Modifier.size(MinTouchTarget).gamepadFocus(corner = 24.dp).clip(CircleShape)
                .clickable(onClickLabel = label, role = Role.Button, onClick = onRename).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Pencil, Oe.Muted, 18.dp) }
    }
}

/** "Remove from library" on a card of its own, in the danger colour; [onClick] asks first. */
@Composable
private fun RemoveCard(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = stringResource(R.string.detail_remove_from_library)
    Card(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).gamepadFocus(corner = 0.dp.themed).rowFocus(label)
                .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Trash, Oe.Danger, 20.dp)
            Text(label, style = Type.Body.copy(color = Oe.Danger))
        }
    }
}

/** The game's settings as tiles, [columns] to a row, for the tabletop's bottom half. */
@Composable
private fun SettingTiles(settings: List<Setting>, columns: Int) {
    val defaultSuffix = stringResource(R.string.detail_default_suffix)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        settings.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { SettingTile(it.label, if (it.isDefault) it.value + defaultSuffix else it.value, it.onClick, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CoreSheet(rom: Rom, onClose: () -> Unit) {
    val a = LocalActions.current
    val lib = a.app.library
    val meta by lib.meta.collectAsState()
    val choice = meta.roms[rom.key]?.core
    val defaultCore = rom.console.core(lib.consoleSettings(rom.console).core)
    val states = remember(rom) { lib.states(rom) }
    val context = LocalContext.current
    val picks = a.app.corePicks
    val target = CorePicks.rom(rom.key)
    OeSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.detail_core_sheet_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(rom.title, style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(18.dp))
            RadioCard(
                choice == null, stringResource(R.string.detail_console_default),
                stringResource(R.string.detail_core_default_desc, coreLabel(defaultCore), rom.console.short),
                onClick = { picks.choose(target) { lib.updateRom(rom.key) { it.copy(core = null) } } },
                background = Oe.Raised,
            )
            Row(Modifier.padding(top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.detail_pin_for_rom), style = Type.Tag.copy(color = Oe.Faint, fontSize = 12.sp, letterSpacing = 1.sp))
                HorizontalDivider(Modifier.padding(start = 10.dp).weight(1f), color = Oe.Divider)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rom.console.cores.forEach { c ->
                    RadioCard(
                        choice == c.id, coreLabel(c),
                        corePickProgress(picks, target, c)
                            ?: if (c.id == defaultCore.id) stringResource(R.string.detail_core_pinned_desc, coreLabel(c)) else stringResource(c.description),
                        // A PokeDaisy core is downloaded before it is pinned (issue 1030).
                        onClick = { pickCore(context, picks, target, c) { lib.updateRom(rom.key) { it.copy(core = c.id) } } },
                        background = Oe.Raised,
                    )
                }
            }
            if (states.isNotEmpty()) {
                Row(
                    Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp.themed)).background(Oe.WarnBg).padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Warn, Oe.WarnText, 18.dp)
                    Text(
                        countString(R.plurals.detail_core_states_warning, states.size, states.size, coreLabel(lib.effectiveCore(rom))),
                        style = Type.Small.copy(color = Oe.WarnText),
                    )
                }
            }
            PrimaryButton(stringResource(R.string.detail_done), onClose, Modifier.padding(top = 18.dp).fillMaxWidth(), height = 54.dp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShaderSheet(rom: Rom, onClose: () -> Unit) {
    val a = LocalActions.current
    val lib = a.app.library
    val meta by lib.meta.collectAsState()
    val choice = meta.roms[rom.key]?.shader
    val default = shaderById(lib.consoleSettings(rom.console).shader)
    OeSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.detail_shader_sheet_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(rom.title, style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(18.dp))
            RadioCard(
                choice == null, stringResource(R.string.detail_console_default), stringResource(R.string.detail_shader_default_desc, default.name(), rom.console.short),
                onClick = { lib.updateRom(rom.key) { it.copy(shader = null) } }, background = Oe.Raised,
            )
            Row(Modifier.padding(top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.detail_pin_for_rom), style = Type.Tag.copy(color = Oe.Faint, fontSize = 12.sp, letterSpacing = 1.sp))
                HorizontalDivider(Modifier.padding(start = 10.dp).weight(1f), color = Oe.Divider)
            }
            FocusRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SHADERS.forEach { s ->
                    ShaderTile(s.id, s.name(), choice == s.id) { lib.updateRom(rom.key) { it.copy(shader = s.id) } }
                }
            }
            PrimaryButton(stringResource(R.string.detail_done), onClose, Modifier.padding(top = 18.dp).fillMaxWidth(), height = 54.dp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatesSheet(states: List<SaveState>, onPick: (SaveState) -> Unit, onDelete: (SaveState) -> Unit, onPin: (SaveState) -> Unit, onClose: () -> Unit) {
    var menu by remember { mutableStateOf<SaveState?>(null) }
    var deleting by remember { mutableStateOf<SaveState?>(null) }
    // The last one deleted: nothing left to list.
    LaunchedEffect(states.isEmpty()) { if (states.isEmpty()) onClose() }
    OeSheet(onClose, scroll = false) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.detail_save_states), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.detail_states_sheet_hint), style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp - FocusOutset))
            // As many cells as the sheet's width holds, as tall as the states need up to most of the window.
            MarginFocusScroll { LazyVerticalGrid(
                GridCells.Adaptive(160.dp), Modifier.heightIn(max = (LocalWindowLayout.current.heightDp * 0.7f).dp),
                contentPadding = PaddingValues(vertical = FocusOutset),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(states, key = { it.file.path }) { st ->
                    StateTile(
                        st.slot, st.thumbnail, st.modified, onClick = { onClose(); onPick(st) }, onOptions = { menu = st },
                        menu = { StateOptionsMenu(menu == st, { menu = null }, onPin = { onClose(); onPin(st) }) { deleting = st } },
                    )
                }
            } }
        }
        deleting?.let { st -> DeleteStateDialog(st.slot, { deleting = null }) { onDelete(st) } }
    }
}

/** A frame of a game with the shader's look painted over it. */
@Composable
fun ShaderTile(id: String, name: String, selected: Boolean, onClick: () -> Unit) {
    val crt = id == "zfast" || id == "geom"
    Column(Modifier.width(108.dp).gamepadFocus(corner = 12.dp.themed, mat = FocusMat).clickable(onClickLabel = name, role = Role.RadioButton, onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(108.dp, 76.dp).clip(RoundedCornerShape(if (crt) 16.dp else 10.dp))
                .border(if (selected) 2.5.dp else 1.dp, if (selected) Oe.AccentBright else Oe.Border, RoundedCornerShape(if (crt) 16.dp else 10.dp))
                .background(Color.Black),
        ) {
            Image(
                androidx.compose.ui.res.painterResource(com.retroarch.R.drawable.shader_sample), null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                alpha = if (id == "sharp") 1f else 0.95f,
            )
            Box(Modifier.fillMaxSize().drawBehind { drawShaderLook(id) })
        }
        Text(name, style = Type.Caption.copy(color = Oe.Text), modifier = Modifier.alpha(if (selected) 1f else 0.9f))
    }
}

fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShaderLook(id: String) {
    val step = 3.dp.toPx()
    val line = Color(0x73000000)
    if (id == "dot") {
        var x = 0f
        while (x < size.width) { drawRect(line, Offset(x, 0f), androidx.compose.ui.geometry.Size(1f, size.height)); x += step }
    }
    if (id == "dot" || id == "zfast" || id == "geom") {
        var y = 0f
        while (y < size.height) { drawRect(line, Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, 1f)); y += step }
    }
    if (id == "zfast" || id == "geom") {
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0x99000000)), center = center, radius = size.maxDimension * 0.75f))
    }
}

/**
 * What Play together does (issue 1104): host this game, or join someone who hosts it. Both start from the game, so
 * the two players meet on the same page.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PlayTogetherSheet(onHost: () -> Unit, onHostInternet: () -> Unit, onJoin: () -> Unit, onClose: () -> Unit) {
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.netplay_play_together), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.netplay_choice_body), style = Type.Small)
            ChoiceButton(Icons.Players, stringResource(R.string.netplay_host), stringResource(R.string.netplay_host_body), onHost, Modifier.padding(top = 4.dp))
            ChoiceButton(Icons.Globe, stringResource(R.string.netplay_host_internet), stringResource(R.string.netplay_host_internet_body), onHostInternet)
            ChoiceButton(Icons.Plus, stringResource(R.string.netplay_join_title), stringResource(R.string.netplay_join_other_body), onJoin)
            SecondaryButton(stringResource(R.string.netplay_cancel), onClose, Modifier.fillMaxWidth().gamepadFocus(corner = 26.dp))
        }
    }
}

/** One of Play together's two choices: an icon, what it does, and a line on who does what. */
@Composable
private fun ChoiceButton(icon: String, title: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp.themed)
    Row(
        modifier.fillMaxWidth().gamepadFocus(corner = 18.dp.themed, background = Oe.Control).clip(shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, Oe.AccentText, 26.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = Type.Section)
            Text(description, style = Type.Small)
        }
    }
}

/**
 * Play together on a game whose core does not play together (issue 1076): which cores do, and a button that makes the
 * first one this phone has (else the first) the game's own core, as the Emulator row would.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun WrongCoreSheet(rom: Rom, core: CoreDef, onClose: () -> Unit) {
    val a = LocalActions.current
    val context = LocalContext.current
    val suggested = Netplay.suggestedCore(rom.console) { a.app.setup.coreInstalled(it) } ?: return
    val allowed = Netplay.allowedCores(rom.console).map { coreLabel(it) }.joinToString(", ")
    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.netplay_play_together), style = Type.Title.copy(fontSize = 22.sp))
            Text(stringResource(R.string.netplay_wrong_core_body, rom.console.displayName, allowed, coreLabel(core)), style = Type.Small)
            PrimaryButton(
                stringResource(R.string.netplay_use_core, coreLabel(suggested)),
                {
                    pickCore(context, a.app.corePicks, CorePicks.rom(rom.key), suggested) { a.app.library.updateRom(rom.key) { it.copy(core = suggested.id) } }
                    onClose()
                },
                Modifier.fillMaxWidth().padding(top = 8.dp).gamepadFocus(corner = 26.dp),
            )
            SecondaryButton(stringResource(R.string.netplay_not_now), onClose, Modifier.fillMaxWidth().gamepadFocus(corner = 26.dp))
        }
    }
}

/** The game's art on Summary: the cover as a 3D box for a console with no cartridge (issue 1146), else the cartridge. */
@Composable
private fun DetailArt(rom: Rom, color: String, modifier: Modifier) {
    val cover = coverFor(rom)
    if (rom.console.frame == null && cover != null) BoxArt(cover, rom.title, modifier)
    else Cartridge(rom.console, labelFor(rom), rom.title, color, modifier, pending = labelPending(rom), cover = cover)
}

/**
 * The game's graphics settings (issue 1531): each one's own value, or the console's under it, with a reset back to the
 * console's. *Find the best settings* runs in game, from the pause sheet: the sheet says so. A PlayStation game on the
 * software core is offered the hardware one, which has a Resolution.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GraphicsSheet(rom: Rom, onClose: () -> Unit) {
    val a = LocalActions.current
    val lib = a.app.library
    val meta by lib.meta.collectAsState()
    val context = LocalContext.current
    val core = lib.effectiveCore(rom)
    val list = GraphicsSettings.of(core.id)
    val own = meta.roms[rom.key]?.options.orEmpty()
    val under = lib.consoleSettings(rom.console).options
    var open by remember { mutableStateOf<GraphicsSetting?>(null) }
    OeSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            val setting = open
            if (setting != null) {
                GraphicsChoicesTitle(setting)
                Text(rom.title, style = Type.Small, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
                GraphicsChoices(setting, own[setting.key], under[setting.key]) { value ->
                    lib.updateRom(rom.key) { m -> m.copy(options = if (value == null) m.options - setting.key else m.options + (setting.key to value)) }
                    open = null
                }
                return@Column
            }
            Text(stringResource(R.string.graphics_title), style = Type.Title.copy(fontSize = 22.sp))
            Text(rom.title, style = Type.Small, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(14.dp))
            if (GraphicsSettings.psHardwareOffer(rom.console, core.id)) {
                val hw = rom.console.cores.first { it.id == GraphicsSettings.PS_HW_CORE }
                Text(stringResource(R.string.graphics_ps_needs_hw), style = Type.Small, modifier = Modifier.padding(bottom = 12.dp))
                SecondaryButton(
                    stringResource(R.string.graphics_ps_use_hw), {
                        pickCore(context, a.app.corePicks, CorePicks.rom(rom.key), hw) { lib.updateRom(rom.key) { it.copy(core = hw.id) } }
                    }, Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.graphics_ps_states_note), style = Type.Small.copy(color = Oe.Faint), modifier = Modifier.padding(top = 8.dp))
            } else {
                Card {
                    GraphicsRows(list, own, under) { open = it }
                }
                Text(stringResource(R.string.graphics_find_in_game), style = Type.Small, modifier = Modifier.padding(top = 12.dp))
                if (list.any { it.key in own }) SecondaryButton(
                    stringResource(R.string.graphics_reset_game), {
                        lib.updateRom(rom.key) { m -> m.copy(options = GraphicsSettings.cleared(core.id, m.options)) }
                    }, Modifier.padding(top = 14.dp).fillMaxWidth(),
                )
            }
            PrimaryButton(stringResource(R.string.detail_done), onClose, Modifier.padding(top = 18.dp).fillMaxWidth(), height = 54.dp)
        }
    }
}
