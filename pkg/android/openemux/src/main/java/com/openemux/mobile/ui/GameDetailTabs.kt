package com.openemux.mobile.ui

import android.content.Context
import androidx.core.content.edit
import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.DEFAULT_COVER_ASPECT
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.dumps.Identification
import com.openemux.mobile.data.MetadataLookup
import com.openemux.mobile.data.PlayStatus
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.RomIdentity
import com.openemux.mobile.data.RomNaming
import com.openemux.mobile.data.RenameCheck
import com.openemux.mobile.data.romTitle
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Game details' tabs (issue 1146, the desktop's 1082): everything about a game on one screen. */
enum class DetailTab(@StringRes val label: Int) {
    SUMMARY(R.string.details_tab_summary),
    INFO(R.string.details_tab_info),
    ARTWORK(R.string.details_tab_artwork),
    FILE(R.string.details_tab_file),
    PERSONAL(R.string.details_tab_personal),
}

/** The row of tabs under the screen's header. */
@Composable
fun DetailTabRow(selected: DetailTab, onSelect: (DetailTab) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            DetailTab.entries.forEach { t ->
                val on = t == selected
                Column(
                    Modifier.weight(1f).heightIn(min = 44.dp).gamepadFocus(corner = 10.dp).clip(RoundedCornerShape(10.dp))
                        .semantics { this.selected = on }
                        .clickable(role = Role.Tab) { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(t.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = Type.Small.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = if (on) Oe.AccentText else Oe.Muted),
                        modifier = Modifier.padding(top = 12.dp, bottom = 10.dp, start = 2.dp, end = 2.dp),
                    )
                    Box(Modifier.fillMaxWidth(0.8f).height(2.dp).background(if (on) Oe.AccentText else Color.Transparent))
                }
            }
        }
        HorizontalDivider(color = Oe.Divider, thickness = 1.dp)
    }
}

/** The year of a release date ("2001-06-11" → "2001"), or "". */
internal fun releaseYear(date: String?): String = Regex("""\b(\d{4})\b""").find(date.orEmpty())?.groupValues?.get(1).orEmpty()

/** The Summary's two lines under the title: year · region · version, then developer · publisher. */
internal fun summaryLines(info: Map<String, String>): Pair<String, String> =
    listOf(releaseYear(info["release_date"]), info["region"].orEmpty(), info["version"].orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") to
        listOf(info["developer"].orEmpty(), info["publisher"].orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" · ")

/** The rating a tap on star [n] leaves: the same star again clears it. */
internal fun ratingAfterTap(current: String?, n: Int): String = if (current == n.toString()) "" else n.toString()

/** Five stars that set the game's rating at once, like Favorite. */
@Composable
fun RatingStars(rating: String?, onRate: (String) -> Unit, modifier: Modifier = Modifier, size: Int = 28) {
    val n = rating?.toIntOrNull() ?: 0
    val label = stringResource(R.string.metadata_field_rating)
    Row(modifier.semantics { contentDescription = label }) {
        (1..5).forEach { i ->
            val description = pluralStringResource(R.plurals.details_rate_stars, i, i)
            Box(
                Modifier.size((size + 8).dp).gamepadFocus(corner = 8.dp).clip(RoundedCornerShape(8.dp))
                    .semantics { contentDescription = description }
                    .clickable(role = Role.RadioButton) { onRate(ratingAfterTap(rating, i)) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Star, if (i <= n) Oe.Star else Oe.Chevron, size.dp, filled = i <= n)
            }
        }
    }
}

/** The Summary's facts beside the title: the release, the credits and the stars. */
@Composable
fun SummaryFacts(rom: Rom, info: Map<String, String>, align: TextAlign, modifier: Modifier = Modifier) {
    val lib = LocalActions.current.app.library
    val (release, credits) = summaryLines(info)
    Column(modifier, horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
        if (release.isNotEmpty()) Text(release, style = Type.Small, textAlign = align, modifier = Modifier.padding(top = 4.dp))
        if (credits.isNotEmpty()) Text(credits, style = Type.Small, textAlign = align, modifier = Modifier.padding(top = 2.dp))
        RatingStars(info[GameInfo.RATING], { r -> lib.updateRom(rom.key) { it.copy(info = GameInfo.cleanFields(it.info + (GameInfo.RATING to r))) } }, Modifier.padding(top = 4.dp), size = 22)
    }
}

/**
 * The cover as a box on a shelf (the desktop's `box_art.py`): turned a little around its left edge, with a spine.
 * Drawn from the cover alone.
 */
@Composable
fun BoxArt(cover: String, title: String, modifier: Modifier = Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    Box(modifier.padding(end = 10.dp)) {
        Box(
            Modifier.graphicsLayer {
                rotationY = BOX_TURN_DEGREES
                transformOrigin = TransformOrigin(0f, 0.5f)
                cameraDistance = 9f * density
            },
        ) {
            CoverArt(cover, title, Modifier.padding(start = 10.dp).clip(RoundedCornerShape(4.dp)))
            // The spine: the cover's left edge, shaded.
            Box(Modifier.width(10.dp).matchParentHeight().background(Color(0xCC0B0B10)).clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp)))
        }
    }
}

private fun Modifier.matchParentHeight() = this.fillMaxHeight()

private const val BOX_TURN_DEGREES = 20f

/** "Rename the file when saving" (the desktop's rename_on_save): on by default, as there. */
object DetailPrefs {
    private const val FILE = "openemux_details"
    private const val RENAME_ON_SAVE = "rename_on_save"
    fun renameOnSave(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(RENAME_ON_SAVE, true)
    fun setRenameOnSave(context: Context, on: Boolean) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putBoolean(RENAME_ON_SAVE, on) }
}

/** The name the file would take from [info], or null when that changes nothing (or the console keeps its names). */
internal fun metadataName(rom: Rom, info: Map<String, String>): String? =
    if (rom.console.keepsFiles) null else RomNaming.nameFromMetadata(rom.baseName, info).takeIf { it.isNotEmpty() && it != rom.baseName }

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Type.SectionCaps, modifier = modifier.padding(top = 10.dp, bottom = 6.dp).semantics { heading() })
}

/** What the Info tab's Look Up says. */
@StringRes
internal fun lookupMessage(result: MetadataLookup.Result): Int = when (result) {
    is MetadataLookup.Result.Found -> if (result.fields.isEmpty()) R.string.details_lookup_nothing_new else R.string.details_lookup_found
    MetadataLookup.Result.NotFound -> R.string.details_lookup_not_found
    MetadataLookup.Result.Off -> R.string.details_lookup_off
    MetadataLookup.Result.NoAccount -> R.string.artwork_msg_no_credentials
    MetadataLookup.Result.Quota -> R.string.artwork_msg_quota
    MetadataLookup.Result.Refused -> R.string.details_lookup_refused
    is MetadataLookup.Result.Unreachable -> R.string.details_lookup_unreachable
}

/**
 * The Info tab: the display title and every field the desktop's Game Info has, with Look Up, a ROM hack switch that
 * shows the hack's fields, and Save / Revert. The title is shown in the library; the file keeps its name unless
 * "Rename the file when saving" is on (File tab). [onRenamed] gets the game under its new name.
 */
@Composable
fun InfoTab(rom: Rom, onRenamed: (Rom) -> Unit) {
    val app = LocalActions.current.app
    val lib = app.library
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val meta by lib.meta.collectAsState()
    val saved = meta.roms[rom.key]?.info.orEmpty()
    val edited = GameInfo.FIELDS.filter { it !in GameInfo.fieldsOf(GameInfo.Group.PERSONAL) }
    val values = remember(rom.key, saved) { mutableStateMapOf<String, String>().apply { edited.forEach { put(it, saved[it].orEmpty()) } } }
    var hack by remember(rom.key, saved) { mutableStateOf(GameInfo.isRomHack(saved)) }
    var busy by remember { mutableStateOf(false) }
    var looking by remember { mutableStateOf(false) }
    var message by remember(rom.key) { mutableStateOf<Int?>(null) }
    values[GameInfo.ROM_HACK] = if (hack) "1" else ""
    // With the switch off the hack fields are cleared on save, or they would turn it back on (isRomHack reads them).
    fun formValue(f: String) = if (!hack && f in GameInfo.HACK_FIELDS) "" else values[f]
    val changes = edited.mapNotNull { f -> GameInfo.cleanValue(f, formValue(f)).takeIf { it != saved[f].orEmpty() }?.let { f to it } }.toMap()

    fun save() {
        if (busy || changes.isEmpty()) return
        busy = true
        lib.updateRom(rom.key) { it.copy(info = GameInfo.cleanFields(it.info + changes)) }
        val info = GameInfo.cleanFields(saved + changes)
        val name = metadataName(rom, info)
        if (name == null || !DetailPrefs.renameOnSave(context) || info[GameInfo.TITLE].isNullOrEmpty()) { busy = false; return }
        scope.launch {
            val renamer = app.renamer
            val result = withContext(Dispatchers.IO) { if (renamer.check(rom, name) == RenameCheck.OK) renamer.rename(rom, name) else null }
            busy = false
            if (result is com.openemux.mobile.data.RenameResult.Done) onRenamed(result.rom)
            else Toast.makeText(context, R.string.details_rename_skipped, Toast.LENGTH_SHORT).show()
        }
    }

    fun lookUp() {
        if (looking) return
        looking = true
        message = null
        scope.launch {
            val result = app.metadataLookup.lookUp(rom, saved + changes)
            looking = false
            if (result is MetadataLookup.Result.Found) {
                // Fills only what is empty in the form: what the player typed wins, and the title is never touched.
                val fresh = result.fields.filter { (k, v) -> k in edited && values[k].isNullOrEmpty() && v.isNotEmpty() }
                fresh.forEach { (k, v) -> values[k] = v }
                if (fresh[GameInfo.ROM_HACK] == "1" || GameInfo.HACK_FIELDS.any { it in fresh }) hack = true
                message = if (fresh.isEmpty()) R.string.details_lookup_nothing_new else R.string.details_lookup_found
            } else message = lookupMessage(result)
        }
    }

    val next = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

    @Composable
    fun field(name: String) {
        OeTextField(
            stringResource(gameInfoLabel(name)), values[name].orEmpty(), { values[name] = it.take(GameInfo.maxLength(name)) },
            Modifier.fillMaxWidth(), readOnly = busy, keyboardOptions = next,
        )
    }

    @Composable
    fun group(group: GameInfo.Group) {
        SectionTitle(stringResource(gameInfoSection(group)))
        Card { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { GameInfo.fieldsOf(group).forEach { field(it) } } }
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.metadata_section_title), Modifier.weight(1f))
            SecondaryButton(
                stringResource(if (looking) R.string.details_looking_up else R.string.details_look_up), ::lookUp,
                height = 40.dp, compact = true,
            )
        }
        Card {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OeTextField(
                    stringResource(R.string.metadata_field_title), values[GameInfo.TITLE].orEmpty(),
                    { values[GameInfo.TITLE] = it.take(GameInfo.MAX_FIELD_LENGTH) }, Modifier.fillMaxWidth(), readOnly = busy,
                    keyboardOptions = next,
                )
                if (values[GameInfo.TITLE].isNullOrBlank()) {
                    Text(stringResource(R.string.details_title_empty, romTitle(rom.console, rom.file.name)), style = Type.Small)
                }
                field("subtitle")
            }
        }
        Text(
            message?.let { stringResource(it) } ?: stringResource(R.string.details_title_note),
            style = Type.Small, modifier = Modifier.padding(top = 8.dp),
        )
        group(GameInfo.Group.GAME)
        group(GameInfo.Group.RELEASE)
        Card(Modifier.padding(top = 16.dp)) {
            SwitchRow(stringResource(R.string.metadata_field_rom_hack), stringResource(R.string.details_rom_hack_note), hack, { hack = it })
            if (hack) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GameInfo.HACK_FIELDS.forEach { field(it) }
                }
            }
        }
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(stringResource(R.string.details_revert), {
                edited.forEach { values[it] = saved[it].orEmpty() }
                hack = GameInfo.isRomHack(saved)
                message = null
            }, Modifier.weight(1f))
            PrimaryButton(stringResource(R.string.metadata_save), ::save, Modifier.weight(1f), enabled = !busy && changes.isNotEmpty())
        }
    }
}

/**
 * The Personal tab: the play status (issue 1177), with RetroAchievements' award offered when it is ahead of the one
 * the player chose; the rating, cleared with its own button; and the notes.
 */
@Composable
fun PersonalTab(rom: Rom) {
    val lib = LocalActions.current.app.library
    val meta by lib.meta.collectAsState()
    val romMeta = meta.roms[rom.key]
    val saved = romMeta?.info.orEmpty()
    var notes by remember(rom.key, saved[GameInfo.NOTES]) { mutableStateOf(saved[GameInfo.NOTES].orEmpty()) }
    fun set(field: String, value: String) = lib.updateRom(rom.key) { it.copy(info = GameInfo.cleanFields(it.info + (field to value))) }
    val status = romMeta?.status
    val offered = PlayStatus.offered(status, romMeta?.statusAuto == true, LocalAchievements.current.award(rom), romMeta?.statusCleared == true)
    Column {
        SectionTitle(stringResource(R.string.metadata_field_status))
        StatusChoices(status, { lib.setStatus(listOf(rom.key), it) })
        if (offered != null) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.status_award_offer, stringResource(playStatusLabel(offered))), style = Type.Small, modifier = Modifier.weight(1f))
                SecondaryButton(stringResource(R.string.status_award_use), { lib.setStatus(listOf(rom.key), offered) }, height = 40.dp, compact = true)
            }
        }
        SectionTitle(stringResource(R.string.metadata_field_rating), Modifier.padding(top = 8.dp))
        Card {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RatingStars(saved[GameInfo.RATING], { set(GameInfo.RATING, it) }, Modifier.weight(1f))
                if (!saved[GameInfo.RATING].isNullOrEmpty()) {
                    SecondaryButton(stringResource(R.string.details_rating_clear), { set(GameInfo.RATING, "") }, height = 40.dp, compact = true)
                }
            }
        }
        SectionTitle(stringResource(R.string.metadata_field_notes), Modifier.padding(top = 8.dp))
        OeTextField(
            stringResource(R.string.metadata_field_notes), notes, { notes = it.take(GameInfo.MAX_NOTES_LENGTH) },
            Modifier.fillMaxWidth(), minLines = 5,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
        )
        if (notes.length >= NOTES_COUNTER_FROM) {
            Text(stringResource(R.string.metadata_notes_count, notes.length, GameInfo.MAX_NOTES_LENGTH), style = Type.Small, modifier = Modifier.padding(top = 6.dp))
        }
        PrimaryButton(
            stringResource(R.string.metadata_save), { set(GameInfo.NOTES, notes) },
            Modifier.padding(top = 12.dp).fillMaxWidth(), enabled = notes.trim() != saved[GameInfo.NOTES].orEmpty(),
        )
    }
}

/** From how many characters of notes the counter shows. */
private const val NOTES_COUNTER_FROM = 3500

/**
 * The File tab: what the file is (name, folder, size, CRC32, MD5, the dump check of issue 1279), Rename, Rename from metadata, the "Rename the file
 * when saving" switch, and the game's files card and Remove (moved here from the old single page).
 */
@Composable
fun FileTab(rom: Rom, files: @Composable () -> Unit, onRename: (String) -> Unit) {
    val context = LocalContext.current
    val lib = LocalActions.current.app.library
    val meta by lib.meta.collectAsState()
    val info = meta.roms[rom.key]?.info.orEmpty()
    val size by produceState<Long?>(null, rom) { value = withContext(Dispatchers.IO) { rom.file.length() } }
    val identity by produceState<RomIdentity?>(null, rom) {
        value = withContext(Dispatchers.IO) { runCatching { RomIdentity.of(rom.file, rom.console.extensions) }.getOrNull() }
    }
    // The dump check (issue 1279): what the pass matched; a game it has not reached yet is read now.
    val dumps = LocalActions.current.app.dumps
    val dumpRevision by dumps.revision.collectAsState()
    val dumpPass by dumps.progress.collectAsState()
    val known = remember(rom, dumpRevision) { dumps.status(rom) }
    // What the on-demand read answered, for a game the pass never matches (a file gone meanwhile).
    var checked by remember(rom) { mutableStateOf<Identification?>(null) }
    val dump = known?.takeIf { it.status != Identification.Status.PENDING } ?: checked ?: known
    LaunchedEffect(rom, known?.status, dumpPass.running) {
        if (known?.status == Identification.Status.PENDING && !dumpPass.running) checked = dumps.check(rom)
    }
    var renameOnSave by remember { mutableStateOf(DetailPrefs.renameOnSave(context)) }
    val fromMetadata = metadataName(rom, info)
    val computing = stringResource(R.string.details_file_computing)
    Column {
        SectionTitle(stringResource(R.string.details_tab_file))
        Card {
            ListRow(stringResource(R.string.details_file_name), subtitle = rom.file.name, subtitleLines = 3)
            ListRow(stringResource(R.string.details_file_folder), subtitle = rom.file.parentFile?.path.orEmpty(), subtitleLines = 3, divider = true)
            ListRow(stringResource(R.string.details_file_size), value = size?.let { Formatter.formatShortFileSize(context, it) } ?: computing, divider = true)
            ListRow("CRC32", value = identity?.crc ?: computing, divider = true)
            ListRow("MD5", subtitle = identity?.md5 ?: computing, divider = true)
            if (dump != null) {
                ListRow(stringResource(R.string.details_dump), subtitle = dumpText(dump, GameInfo.isRomHack(info)), subtitleLines = 4, divider = true)
                if (dump.status == Identification.Status.VERIFIED) {
                    ListRow(stringResource(R.string.details_identified_as), subtitle = dump.name, subtitleLines = 3, divider = true)
                }
            }
        }
        SectionTitle(stringResource(R.string.details_file_name_section), Modifier.padding(top = 8.dp))
        Card {
            if (!rom.console.keepsFiles) {
                ListRow(stringResource(R.string.detail_rename), onClick = { onRename(rom.baseName) })
                ListRow(
                    stringResource(R.string.details_rename_from_metadata), subtitle = fromMetadata ?: stringResource(R.string.details_rename_from_metadata_none),
                    subtitleLines = 2, divider = true, onClick = fromMetadata?.let { n -> { onRename(n) } }, enabled = fromMetadata != null,
                )
                SwitchRow(
                    stringResource(R.string.details_rename_on_save), stringResource(R.string.details_rename_on_save_note), renameOnSave,
                    { renameOnSave = it; DetailPrefs.setRenameOnSave(context, it) }, divider = true,
                )
            } else {
                ListRow(stringResource(R.string.rename_error_keeps_name), minHeight = 56.dp)
            }
        }
        files()
    }
}

/**
 * The Artwork tab (the desktop's one Artwork layout): the Cover and, on a cartridge console, the Cartridge, each with
 * its preview and the ways to change it; the cartridge's colour is here too.
 */
@Composable
fun ArtworkTab(rom: Rom, color: String, colorDefault: Boolean, onColor: () -> Unit) {
    val a = LocalActions.current
    val cartridge = rom.console.frame != null
    @Composable
    fun actions(kind: String, choose: Int) {
        Card(Modifier.padding(top = 10.dp)) {
            ListRow(stringResource(choose), onClick = { a.nav.navigate(Routes.artwork(rom.key, "import:$kind")) })
            ListRow(stringResource(R.string.details_art_pick_match), divider = true, onClick = { a.nav.navigate(Routes.artwork(rom.key, "search:$kind")) })
            ListRow(stringResource(R.string.details_art_adjust), divider = true, onClick = { a.nav.navigate(Routes.artwork(rom.key, "edit:$kind")) })
            ListRow(stringResource(R.string.details_art_manage), divider = true, onClick = { a.nav.navigate(Routes.artwork(rom.key, "current:$kind")) })
        }
    }
    BoxWithConstraints {
        val wide = maxWidth >= 560.dp
        val cover: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                SectionTitle(stringResource(R.string.artwork_cover))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Oe.Surface).padding(16.dp), contentAlignment = Alignment.Center) {
                    val url = coverFor(rom)
                    if (url != null) CoverArt(url, rom.title, Modifier.width(160.dp).clip(RoundedCornerShape(8.dp)))
                    else Box(Modifier.width(140.dp).aspectRatio(DEFAULT_COVER_ASPECT).clip(RoundedCornerShape(8.dp)).background(Oe.Surface2), contentAlignment = Alignment.Center) { BoxTitle(rom.title, rom.console) }
                }
                actions("cover", R.string.details_art_choose_image)
            }
        }
        val cart: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                SectionTitle(stringResource(R.string.details_art_cartridge))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Oe.Surface).padding(16.dp), contentAlignment = Alignment.Center) {
                    Cartridge(rom.console, labelFor(rom), rom.title, color, Modifier.width(200.dp), pending = labelPending(rom))
                }
                actions("label", R.string.details_art_choose_label)
                Card(Modifier.padding(top = 10.dp)) {
                    ListRow(
                        stringResource(R.string.detail_cart_color),
                        value = cartColorName(color) + if (colorDefault) stringResource(R.string.detail_default_suffix) else "",
                        onClick = onColor,
                        leading = { Box(Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).background(cartColorSwatch(color))) },
                    )
                }
            }
        }
        if (cartridge && wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { cover(Modifier.weight(1f)); cart(Modifier.weight(1f)) }
        } else {
            Column { cover(Modifier); if (cartridge) cart(Modifier.padding(top = 8.dp)) }
        }
    }
}

/** The Dump row's text (the desktop's `_dump_text`): verified with its list, not recognized, not checked, checking. */
@Composable
private fun dumpText(answer: Identification, romHack: Boolean): String = when (answer.status) {
    Identification.Status.VERIFIED -> stringResource(
        R.string.details_dump_verified,
        stringResource(if (answer.source == "redump") R.string.details_dump_source_redump else R.string.details_dump_source_no_intro),
    )
    Identification.Status.UNKNOWN -> stringResource(if (romHack) R.string.details_dump_rom_hack else R.string.details_dump_unknown)
    Identification.Status.PENDING -> stringResource(R.string.details_dump_checking)
    Identification.Status.NOT_CHECKED -> stringResource(R.string.details_dump_not_checked)
}
