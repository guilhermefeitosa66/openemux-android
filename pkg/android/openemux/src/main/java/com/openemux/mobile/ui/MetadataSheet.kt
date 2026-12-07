package com.openemux.mobile.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openemux.mobile.data.GameInfo
import com.openemux.mobile.data.RenameCheck
import com.openemux.mobile.data.RenameResult
import com.openemux.mobile.data.Rom
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Metadata… on the detail screen (issue 1028): the game's title and every [GameInfo] field, in the desktop's sections.
 * The title is the game's name, so a new one goes through the rename (its check and its errors, as the rename sheet's);
 * the fields are saved with the game's other settings in meta.json. [onRenamed] gets the game under its new name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataSheet(rom: Rom, onClose: () -> Unit, onRenamed: (Rom) -> Unit) {
    val app = LocalActions.current.app
    val lib = app.library
    val renamer = app.renamer
    val scope = rememberCoroutineScope()
    val meta by lib.meta.collectAsState()
    val saved = remember(rom.key) { meta.roms[rom.key]?.info.orEmpty() }
    val values = remember(rom.key) { mutableStateMapOf<String, String>().apply { GameInfo.FIELDS.forEach { put(it, saved[it].orEmpty()) } } }
    var title by remember(rom.key) { mutableStateOf(TextFieldValue(rom.baseName)) }
    // The ROM hack fields stay folded on a game that is not one, open as soon as one of them says something.
    var hackOpen by rememberSaveable(rom.key) { mutableStateOf(GameInfo.fieldsOf(GameInfo.Group.HACK).any { saved[it] != null }) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<RenameCheck?>(null) }
    val check by produceState(RenameCheck.UNCHANGED, title.text) {
        delay(TITLE_CHECK_DEBOUNCE_MS)
        value = withContext(Dispatchers.IO) { renamer.check(rom, title.text) }
    }
    // Only the fields the player changed: anything else that changed meanwhile (a game received over Share nearby
    // filling its empty fields) is kept on save.
    val changes = GameInfo.FIELDS.mapNotNull { f -> GameInfo.cleanValue(f, values[f]).takeIf { it != saved[f].orEmpty() }?.let { f to it } }.toMap()
    // From the text itself, not the debounced check: a title typed and saved at once is still a rename.
    val renaming = renamer.stemOf(title.text) != rom.baseName
    val titleOk = !renaming || check == RenameCheck.OK || check == RenameCheck.UNCHANGED
    val ready = !busy && titleOk && (renaming || changes.isNotEmpty())
    fun apply(key: String) = lib.updateRom(key) { it.copy(info = GameInfo.cleanFields(it.info + changes)) }

    fun save() {
        if (!ready) return
        busy = true
        failed = false
        // Not cancelled with the sheet: a rename takes the game, and this screen with it, away before it is back.
        scope.launch(NonCancellable) {
            if (!renaming) {
                apply(rom.key)
                busy = false
                onClose()
                return@launch
            }
            when (val result = withContext(Dispatchers.IO) { renamer.rename(rom, title.text) }) {
                // The rename moved the game's settings to its new key: the fields go there, after it.
                is RenameResult.Done -> {
                    apply(result.rom.key)
                    onRenamed(result.rom)
                }
                is RenameResult.Refused -> refused = result.check
                RenameResult.Failed -> failed = true
            }
            busy = false
        }
    }

    val titleError = when {
        failed -> stringResource(R.string.rename_error_failed)
        else -> when (refused ?: check) {
            RenameCheck.EMPTY -> stringResource(R.string.rename_error_empty)
            RenameCheck.BAD_CHARS -> stringResource(R.string.rename_error_chars)
            RenameCheck.LEADING_DOT -> stringResource(R.string.rename_error_dot)
            RenameCheck.TOO_LONG -> stringResource(R.string.rename_error_long)
            RenameCheck.CLASH -> stringResource(R.string.rename_error_clash, rom.console.fullName)
            RenameCheck.LEFTOVERS -> stringResource(R.string.rename_error_leftovers)
            RenameCheck.SHARED -> stringResource(R.string.rename_error_shared, renamer.sharer(rom)?.file?.name.orEmpty())
            RenameCheck.BUSY -> stringResource(R.string.rename_error_busy)
            RenameCheck.KEEPS_NAME -> stringResource(R.string.rename_error_keeps_name)
            RenameCheck.OK, RenameCheck.UNCHANGED -> null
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
    fun section(group: GameInfo.Group, content: @Composable () -> Unit) {
        Text(stringResource(gameInfoSection(group)), style = Type.SectionCaps, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
        Card { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } }
    }

    OeSheet(onClose) {
        SheetBarIcons()
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.metadata_title), style = Type.Section)
            Text(rom.console.fullName, style = Type.Small)
            section(GameInfo.Group.GAME) {
                OeTextField(
                    stringResource(R.string.metadata_field_title), title,
                    // Fixed while a save runs: the rename works on the text it started with.
                    { if (!busy) { if (it.text != title.text) { failed = false; refused = null }; title = it } },
                    Modifier.fillMaxWidth(), isError = titleError != null,
                    suffix = rom.file.extension.takeIf { it.isNotEmpty() }?.let { ".$it" },
                    keyboardOptions = next,
                )
                if (titleError != null) Text(titleError, style = Type.Small.copy(color = Oe.Danger))
                GameInfo.fieldsOf(GameInfo.Group.GAME).forEach { field(it) }
            }
            section(GameInfo.Group.RELEASE) { GameInfo.fieldsOf(GameInfo.Group.RELEASE).forEach { field(it) } }
            // Folded, the section is one row that opens it (as the artwork providers' developer account).
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().height(52.dp).gamepadFocus(corner = 14.dp, background = Oe.Surface).clip(RoundedCornerShape(14.dp))
                    .border(1.dp, Oe.Border, RoundedCornerShape(14.dp)).clickable(role = Role.Button) { hackOpen = !hackOpen }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.metadata_section_hack), style = Type.Body.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                Icon(if (hackOpen) Icons.ChevronUp else Icons.ChevronDown, Oe.Chevron, 16.dp)
            }
            if (hackOpen) Card { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { GameInfo.fieldsOf(GameInfo.Group.HACK).forEach { field(it) } } }
            section(GameInfo.Group.NOTES) {
                val notes = values[GameInfo.NOTES].orEmpty()
                OeTextField(
                    stringResource(R.string.metadata_field_notes), notes, { values[GameInfo.NOTES] = it.take(GameInfo.MAX_NOTES_LENGTH) },
                    // Enter starts a new line: the notes are paragraphs, and saving is the button's.
                    Modifier.fillMaxWidth(), readOnly = busy, minLines = 4,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                )
                // The cap is near: say how much room is left before the field stops taking text.
                if (notes.length >= NOTES_COUNTER_FROM) {
                    Text(stringResource(R.string.metadata_notes_count, notes.length, GameInfo.MAX_NOTES_LENGTH), style = Type.Small)
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(stringResource(R.string.detail_cancel), onClose, Modifier.weight(1f))
                PrimaryButton(stringResource(R.string.metadata_save), ::save, Modifier.weight(1f), enabled = ready)
            }
        }
    }
}

/** How long typing in the title must pause before the new name is checked against the game's folders. */
private const val TITLE_CHECK_DEBOUNCE_MS = 150L

/** From how many characters of notes the counter shows. */
private const val NOTES_COUNTER_FROM = 3500
