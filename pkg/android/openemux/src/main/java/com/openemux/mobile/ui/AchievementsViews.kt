package com.openemux.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.openemux.mobile.OpenEmuxApp
import com.openemux.mobile.data.AchievementsLibrary
import com.openemux.mobile.data.AchievementsSync
import com.openemux.mobile.data.RaAchievement
import com.openemux.mobile.data.RaGameDetail
import com.openemux.mobile.data.RaGameTimes
import com.openemux.mobile.data.RaGameVersion
import com.openemux.mobile.data.RaUnsupported
import com.openemux.mobile.data.RaProgress
import com.openemux.mobile.data.RaWebApi
import com.openemux.mobile.data.Rom
import com.retroarch.R
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * The library's RetroAchievements progress as the screens read it (issue 1041). [revision] is the cache's, so a
 * new answer gives a new value and the tiles that read it recompose; off, every game answers null.
 */
@Immutable
internal data class AchievementLookup(val enabled: Boolean, val revision: Int, private val library: AchievementsLibrary?) {
    fun of(rom: Rom): RaProgress? = if (enabled) library?.cache?.progressFor(rom.file.path) else null

    /** The game an unrecognized file looks like, for "this version isn't supported" (issue 1178); null otherwise. */
    fun unsupported(rom: Rom, knownName: String? = null): RaUnsupported? =
        if (enabled) library?.cache?.unsupportedFor(rom.file.path, rom.title, knownName) else null

    /** RetroAchievements' median times for a game, when cached and any is known (issue 1178). */
    fun times(gameId: Int): RaGameTimes? = if (enabled) library?.cache?.times(gameId)?.times?.takeUnless { it.isEmpty } else null

    /** The highest award the user holds for [rom]'s game (issue 1177), or null. */
    fun award(rom: Rom): String? = if (enabled) library?.cache?.awardFor(rom.file.path) else null

    companion object {
        val Off = AchievementLookup(false, 0, null)
    }
}

internal val LocalAchievements = compositionLocalOf { AchievementLookup.Off }

/** The lookup for the app's account and cache, new on every change of either. */
@Composable
internal fun rememberAchievementLookup(app: OpenEmuxApp): AchievementLookup {
    val state by app.achievements.state.collectAsState()
    val revision by app.achievementsLibrary.cache.revision.collectAsState()
    return remember(state.libraryEnabled, revision) { AchievementLookup(state.libraryEnabled, revision, app.achievementsLibrary) }
}

/** The trophy pill and the progress bar over a tile's art; nothing for a game without a set. */
@Composable
internal fun BoxScope.AchievementBadge(progress: RaProgress?) {
    if (progress == null || progress.total <= 0) return
    if (progress.awarded > 0) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.22f))) {
            Box(Modifier.fillMaxWidth(progress.fraction).height(4.dp).background(Oe.Accent))
        }
    }
    val description = pluralStringResource(R.plurals.achievements_tile_description, progress.total, progress.awarded, progress.total)
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 10.dp).clip(CircleShape)
            .background(if (progress.mastered) Oe.Accent else Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val ink = if (progress.mastered) Oe.OnAccent else Color.White
        Icon(Icons.Trophy, ink, 12.dp, stroke = 2.2f)
        Text("${progress.awarded}/${progress.total}", style = Type.Caption.copy(color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** What the Table view shows for a game's progress: `15/40 · 37%`, `32/32 · Mastered`, `0/24`; null without a set. */
@Composable
internal fun achievementsTableText(progress: RaProgress?): String? = when {
    progress == null || progress.total <= 0 -> null
    progress.mastered -> stringResource(R.string.achievements_table_mastered, progress.awarded, progress.total)
    progress.awarded == 0 -> "0/${progress.total}"
    else -> stringResource(R.string.achievements_table_value, progress.awarded, progress.total, (progress.fraction * 100).toInt())
}

/** An achievement's unlock date as the user's locale writes it; RetroAchievements sends UTC `yyyy-MM-dd HH:mm:ss`. */
internal fun formatUnlockDate(raw: String, locale: Locale = Locale.getDefault()): String {
    if (raw.isBlank()) return ""
    val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return try {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(parser.parse(raw.trim())!!)
    } catch (_: ParseException) {
        raw.substringBefore(' ')
    }
}

/**
 * A median time as the card writes it (issue 1178): whole hours from one hour up, minutes (at least 1) below; a time
 * that rounds to 60 minutes reads "1 h".
 */
internal data class PlayTime(val hours: Boolean, val value: Long)

internal fun playTime(seconds: Long): PlayTime =
    if ((seconds + 30) / 60 >= 60) PlayTime(true, (seconds + 1800) / 3600) else PlayTime(false, maxOf(1L, (seconds + 30) / 60))

@Composable
private fun playTimeText(seconds: Long): String {
    val t = playTime(seconds)
    return stringResource(if (t.hours) R.string.achievements_hours else R.string.achievements_minutes, t.value)
}

/** "Median time: Beat 5 h · Complete 18 h · Master 22 h", the parts RetroAchievements has. */
@Composable
private fun TimesLine(times: RaGameTimes?, modifier: Modifier = Modifier) {
    if (times == null) return
    val parts = listOfNotNull(
        times.beat?.let { stringResource(R.string.achievements_time_beat, playTimeText(it)) },
        times.complete?.let { stringResource(R.string.achievements_time_complete, playTimeText(it)) },
        times.master?.let { stringResource(R.string.achievements_time_master, playTimeText(it)) },
    )
    Text(stringResource(R.string.achievements_times, parts.joinToString(" · ")), style = Type.Small, modifier = modifier)
}

/** The line under the bar: unlocked and points when the game's list is known, unlocked only before. */
@Composable
private fun countsLine(progress: RaProgress, detail: RaGameDetail?): String {
    if (detail == null) return stringResource(R.string.achievements_unlocked, progress.awarded, progress.total)
    val (earned, total) = AchievementsSync.points(detail)
    // The counts come from the same answer as the bar (the newer one); only the points need the list.
    return stringResource(R.string.achievements_unlocked_points, progress.awarded, progress.total, earned, total)
}

@Composable
private fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Oe.Raised)) {
        Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(CircleShape).background(Oe.Accent))
    }
}

@Composable
private fun BadgeImage(achievement: RaAchievement, size: androidx.compose.ui.unit.Dp) {
    val url = RaWebApi.badgeUrl(achievement.badge, locked = !achievement.unlocked)
    val shape = RoundedCornerShape(8.dp.themed)
    Box(Modifier.size(size).clip(shape).background(Oe.Raised)) {
        if (url != null) AsyncImage(
            url, null, Modifier.size(size).alpha(if (achievement.unlocked) 1f else 0.6f), contentScale = ContentScale.Crop,
        )
    }
}

/**
 * The game page's Achievements section: the bar first, the counts, one row of badges, and "See all". Shown only
 * while the library shows achievements and the game has a set. Opening the page asks for the game's list when the
 * copy is missing or old.
 */
@Composable
internal fun AchievementsSection(rom: Rom, onSeeAll: () -> Unit, modifier: Modifier = Modifier) {
    val app = LocalActions.current.app
    val lookup = LocalAchievements.current
    val progress = lookup.of(rom)
    if (progress == null) {
        // Matching walks the console's whole list: once per cache revision, not on every recomposition. The verified
        // dump name (issue 1279) is the surest name for it.
        val dumpRevision by app.dumps.revision.collectAsState()
        val unsupported = remember(lookup, rom, dumpRevision) { lookup.unsupported(rom, app.dumps.verifiedName(rom)) }
        unsupported?.let { UnsupportedVersionCard(it, modifier) }
        return
    }
    val detail = remember(lookup) { app.achievementsLibrary.cache.details(progress.gameId)?.detail }
    val times = remember(lookup) { lookup.times(progress.gameId) }
    var loading by remember(rom.key) { mutableStateOf(false) }
    var failed by remember(rom.key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun load(force: Boolean) {
        loading = true
        scope.launch {
            failed = app.achievementsLibrary.refreshGame(rom.file.path, force) != null
            loading = false
            // The times are extra: without them the line is simply not shown. After a failure they wait for the
            // retry, so a second call timing out cannot hold the lock the retry needs.
            if (!failed) app.achievementsLibrary.refreshTimes(rom.file.path, force)
        }
    }
    LaunchedEffect(rom.key, lookup.enabled) { load(force = false) }
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth().gamepadFocus(corner = 8.dp.themed).clip(RoundedCornerShape(8.dp.themed))
                    .clickable(role = Role.Button, onClick = onSeeAll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Trophy, Oe.AccentText, 18.dp)
                Text(stringResource(R.string.achievements_title), style = Type.Section, modifier = Modifier.padding(start = 8.dp).weight(1f))
                Text(stringResource(R.string.detail_see_all, progress.total), style = Type.Small.copy(color = Oe.AccentText), modifier = Modifier.linkTarget().padding(4.dp))
            }
            ProgressLine(progress.fraction, Modifier.padding(top = 12.dp))
            Text(countsLine(progress, detail), style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            TimesLine(times, Modifier.padding(top = 4.dp))
            when {
                detail != null -> {
                    val row = AchievementsSync.badgeRow(detail, BADGE_ROW)
                    if (row.isNotEmpty()) Row(Modifier.padding(top = 12.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { BadgeImage(it, 40.dp) }
                    }
                }
                loading -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                    Text(stringResource(R.string.achievements_loading), style = Type.Small, modifier = Modifier.padding(start = 10.dp))
                }
                failed -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.achievements_error), style = Type.Small, modifier = Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.achievements_retry), { load(force = true) }, height = 40.dp, compact = true)
                }
            }
        }
    }
}

/**
 * Signed in but without a Web API key (issue 1261): the library can't read progress, and the person may not know it
 * could. One line, and "Set Up…" opening the account's settings, where the key goes. Signed out shows nothing.
 */
@Composable
internal fun AchievementsSetupCard(onSetUp: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Trophy, Oe.AccentText, 18.dp)
                Text(stringResource(R.string.achievements_title), style = Type.Section, modifier = Modifier.padding(start = 8.dp).weight(1f))
            }
            Text(stringResource(R.string.achievements_setup_key), style = Type.Small, modifier = Modifier.padding(top = 8.dp))
            SecondaryButton(stringResource(R.string.achievements_setup_open), onSetUp, Modifier.padding(top = 12.dp), height = 40.dp, compact = true)
        }
    }
}

/**
 * The card for a file RetroAchievements does not recognize while its title is a game with a set (issue 1178): this
 * version isn't supported, and the versions that are, each with its patch link when RetroAchievements has one.
 */
@Composable
private fun UnsupportedVersionCard(game: RaUnsupported, modifier: Modifier = Modifier) {
    val app = LocalActions.current.app
    val lookup = LocalAchievements.current
    val versions = remember(lookup, game.gameId) { app.achievementsLibrary.cache.versions(game.gameId)?.versions }
    var loading by remember(game.gameId) { mutableStateOf(false) }
    var failed by remember(game.gameId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun load(force: Boolean) {
        loading = true
        scope.launch {
            failed = app.achievementsLibrary.refreshVersions(game.gameId, force) != null
            loading = false
        }
    }
    LaunchedEffect(game.gameId, lookup.enabled) { load(force = false) }
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Trophy, Oe.AccentText, 18.dp)
                Text(stringResource(R.string.achievements_title), style = Type.Section, modifier = Modifier.padding(start = 8.dp))
            }
            Text(stringResource(R.string.achievements_unsupported_version, game.title), style = Type.Small.copy(color = Oe.Text),
                modifier = Modifier.padding(top = 10.dp))
            when {
                !versions.isNullOrEmpty() -> {
                    Text(stringResource(R.string.achievements_supported_versions), style = Type.Small, modifier = Modifier.padding(top = 12.dp))
                    versions.forEach { VersionRow(it) }
                }
                loading -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                    Text(stringResource(R.string.achievements_versions_loading), style = Type.Small, modifier = Modifier.padding(start = 10.dp))
                }
                versions != null -> Text(stringResource(R.string.achievements_versions_none), style = Type.Small, modifier = Modifier.padding(top = 12.dp))
                failed -> Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.achievements_versions_error), style = Type.Small, modifier = Modifier.weight(1f))
                    SecondaryButton(stringResource(R.string.achievements_retry), { load(force = true) }, height = 40.dp, compact = true)
                }
            }
        }
    }
}

/** One supported version: RetroAchievements' file name, and "Patch" when it links one (opened in the browser). */
@Composable
private fun VersionRow(version: RaGameVersion) {
    val uri = LocalUriHandler.current
    val patch = version.patchUrl
    val description = if (patch != null) stringResource(R.string.achievements_patch_description, version.name) else version.name
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(version.name, style = Type.Small.copy(color = Oe.Text), maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clearAndSetSemantics {})
        if (patch != null) SecondaryButton(stringResource(R.string.achievements_patch), { runCatching { uri.openUri(patch) } },
            Modifier.padding(start = 10.dp), compact = true)
    }
}

/** At most this many badges in the game page's row: a phone's width of 40dp badges. */
private const val BADGE_ROW = 6

/** "See all": the game's every achievement, with the user's unlocks, and a refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AchievementsSheet(rom: Rom, onClose: () -> Unit) {
    val app = LocalActions.current.app
    val lookup = LocalAchievements.current
    val progress = lookup.of(rom)
    val detail = remember(lookup, progress) { progress?.let { app.achievementsLibrary.cache.details(it.gameId)?.detail } }
    val times = remember(lookup, progress) { progress?.let { lookup.times(it.gameId) } }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // The feature went off (a sign-out) while the sheet was open: nothing left to list.
    LaunchedEffect(progress == null) { if (progress == null) onClose() }
    OeSheet(onClose, scroll = false) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.achievements_title), style = Type.Title.copy(fontSize = 22.sp), modifier = Modifier.weight(1f))
                if (loading) Box(Modifier.size(MinTouchTarget), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Oe.AccentText, strokeWidth = 2.dp)
                } else RoundIconButton(Icons.Refresh, stringResource(R.string.achievements_refresh), {
                    loading = true
                    scope.launch {
                        failed = app.achievementsLibrary.refreshGame(rom.file.path, force = true) != null
                        loading = false
                        if (!failed) app.achievementsLibrary.refreshTimes(rom.file.path, force = true)
                    }
                })
            }
            if (progress != null) {
                Text(countsLine(progress, detail), style = Type.Small, modifier = Modifier.padding(top = 4.dp))
                ProgressLine(progress.fraction, Modifier.padding(top = 10.dp))
                TimesLine(times, Modifier.padding(top = 8.dp))
            }
            if (failed) Text(stringResource(R.string.achievements_error), style = Type.Small.copy(color = Oe.Danger), modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(10.dp))
            when {
                detail != null -> MarginFocusScroll {
                    LazyColumn(
                        Modifier.heightIn(max = (LocalWindowLayout.current.heightDp * 0.7f).dp),
                        contentPadding = PaddingValues(vertical = FocusOutset),
                    ) {
                        items(detail.achievements, key = { it.id }) { AchievementRow(it) }
                    }
                }
                loading -> Text(stringResource(R.string.achievements_loading), style = Type.Small)
            }
        }
    }
}

/** One achievement: its badge, title and description, then the points and the unlock date or "Locked". */
@Composable
private fun AchievementRow(achievement: RaAchievement) {
    val points = pluralStringResource(R.plurals.achievements_points, achievement.points, achievement.points)
    val date = formatUnlockDate(achievement.unlockedAt)
    val status = when {
        !achievement.unlocked -> stringResource(R.string.achievements_locked)
        achievement.hardcore -> stringResource(R.string.achievements_hardcore_on, date)
        else -> date
    }
    val description = listOf(achievement.title, achievement.description, points, status).filter { it.isNotBlank() }.joinToString(", ")
    Row(
        Modifier.fillMaxWidth().gamepadFocus(corner = 10.dp.themed).semantics(mergeDescendants = true) { contentDescription = description }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BadgeImage(achievement, 44.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp).clearAndSetSemantics {}) {
            Text(achievement.title, style = Type.BodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alpha(if (achievement.unlocked) 1f else 0.75f))
            if (achievement.description.isNotBlank()) Text(achievement.description, style = Type.Small, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.width(96.dp).clearAndSetSemantics {}, horizontalAlignment = Alignment.End) {
            Text(points, style = Type.Small.copy(color = Oe.Text), maxLines = 1)
            Text(status, style = Type.Small.copy(fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
