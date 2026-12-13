package com.openemux.mobile.launch

import com.openemux.mobile.netplay.readNBytesCompat
import java.io.File

/** Why FinalBurn Neo could not run an arcade set (issue 1372), as the desktop reads it (issue 1142). */
enum class ArcadeProblemKind {
    /** The core started and never named the set: it does not know it. */
    UNKNOWN,
    /** Set files it looked for and found nowhere: the set, its parent or its BIOS. */
    MISSING,
    /** Every file is there, but not every ROM in them is the one this version of the core expects. */
    MISMATCH,
    /** A set the core knows and marks as not working. */
    NOT_WORKING,
}

/** What FinalBurn Neo said was wrong with a set; [sets] names the zips it found nowhere, for [ArcadeProblemKind.MISSING]. */
data class ArcadeSetProblem(val kind: ArcadeProblemKind, val sets: List<String> = emptyList())

private const val FBNEO_RUNNING = "[FBNeo] Running v"
private const val FBNEO_KNOWN = "[FBNeo] Romset name:"
private const val FBNEO_NOT_WORKING = "[FBNeo] This romset is known but marked as not working"
private val FBNEO_REQUIRED = Regex("""\[FBNeo] ROM at index \d+ with name .* is required""")
private val FBNEO_SEARCHING = Regex("""\[FBNeo] Searching all possible locations for romset (\S+)""")
private const val FBNEO_FOUND = "[FBNeo] Romset found at "
private const val FBNEO_NO_ARCHIVE = "[FBNeo] None of those archives was found in your paths"

/** How much of a session's log is read from its start: the set is loaded first, whatever the game did afterwards. */
const val ARCADE_HEAD_BYTES = 256 * 1024

/**
 * What FinalBurn Neo's start-up lines in [text] say was wrong with the set, or null. A log without the core's
 * "Running" line says nothing either way, so it gives null: better silence than a wrong message.
 */
fun arcadeSetProblem(text: String): ArcadeSetProblem? {
    if (FBNEO_RUNNING !in text) return null
    if (FBNEO_KNOWN !in text) return ArcadeSetProblem(ArcadeProblemKind.UNKNOWN)
    if (FBNEO_NOT_WORKING in text) return ArcadeSetProblem(ArcadeProblemKind.NOT_WORKING)
    // Every ROM was found: a parent or a BIOS that is nowhere is no problem then, a non-merged set carries their files.
    if (!FBNEO_REQUIRED.containsMatchIn(text) && FBNEO_NO_ARCHIVE !in text) return null
    val searched = LinkedHashSet<String>()
    val found = HashSet<String>()
    var current: String? = null
    for (line in text.lineSequence()) {
        val match = FBNEO_SEARCHING.find(line)
        if (match != null) {
            current = match.groupValues[1].also { searched += it }
        } else if (FBNEO_FOUND in line && current != null) {
            found += current
        }
    }
    val missing = searched.filter { it !in found }.map { "$it.zip" }
    return if (missing.isNotEmpty()) ArcadeSetProblem(ArcadeProblemKind.MISSING, missing) else ArcadeSetProblem(ArcadeProblemKind.MISMATCH)
}

/** [arcadeSetProblem] for the first [limit] bytes of the session's log [file]; null without one. Never throws. */
fun readArcadeSetProblem(file: File, limit: Int = ARCADE_HEAD_BYTES): ArcadeSetProblem? = runCatching {
    // InputStream.readNBytes is API 33; the app runs from 26.
    val bytes = file.inputStream().use { it.readNBytesCompat(limit) }
    arcadeSetProblem(String(bytes, Charsets.UTF_8))
}.getOrNull()
