package com.openemux.mobile.data

/**
 * A game's file name from its metadata, and its version from its file name: the desktop's `core/rom_naming.py`
 * (issue 1086), ported for issue 1146 so both apps build the same names. The metadata is the source and the file name
 * can follow it, No-Intro style (`Title (Region) (Rev 1)`), with a ROM hack's own version kept (`(v1.2)`). Pure
 * functions: [RomRenamer] does the renaming.
 */
object RomNaming {
    /** Longest name built, in UTF-8 bytes, without the extension: room for it within the 255 file systems allow. */
    const val MAX_NAME_BYTES = 180

    /** The fields a name is built from. */
    val NAME_PARTS = listOf("title", "subtitle", "region", "version", "hack_version")

    private const val FORBIDDEN = "/\\:*?\"<>|"

    private val TAG_VERSION = Regex("""\((Rev [0-9A-Z]+|v\d+(?:[._]\d+)*[a-z]?|Version \d+(?:\.\d+)*)\)""", RegexOption.IGNORE_CASE)
    private val TRAILING_VERSION = Regex("""[\s_-]+v(\d+(?:[._]\d+)*[a-z]?)$""", RegexOption.IGNORE_CASE)
    private val TRAILING_TAGS = Regex("""(\s*[(\[][^()\[\]]*[)\]])+\s*$""")
    private val HACK_TAG = Regex("""\((?:[^()]*\b)?hack\b[^()]*\)|\[h\d*[A-Za-z]?]""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""\(([^()]*)\)|\[([^\[\]]*)]""")
    private val HACK_VERSION = Regex("""v?\d+(?:[._]\d+)*[a-z]?""", RegexOption.IGNORE_CASE)

    /** Region names No-Intro puts in a name's tag: a tag made only of these is the region the metadata replaces. */
    private val REGION_WORDS = listOf(
        "USA", "Europe", "Japan", "World", "Asia", "Korea", "China", "Taiwan", "Hong Kong",
        "Brazil", "Australia", "Canada", "France", "Germany", "Spain", "Italy", "Netherlands",
        "Sweden", "Denmark", "Norway", "Finland", "Russia", "UK", "Scandinavia", "Mexico",
        "Portugal", "Greece", "Poland", "India", "Unknown",
    ).map { it.lowercase() }.toSet()

    private fun plainVersion(text: String) = text.replace('_', '.')

    /** The version a file name carries, or "": `Contra (USA) (Rev 1)` → `Rev 1`; `monomyth_v1_2` → `1.2`. */
    fun versionFromFileName(stem: String): String {
        val s = stem.trim()
        TAG_VERSION.find(s)?.let { tag ->
            val value = tag.groupValues[1]
            return if (value.take(1).equals("v", true) && value.getOrNull(1)?.isDigit() == true) plainVersion(value.drop(1)) else value
        }
        return TRAILING_VERSION.find(s)?.let { plainVersion(it.groupValues[1]) }.orEmpty()
    }

    /** The hack's own version a file name carries (`v1.2` → `1.2`), or "": `(Rev 1)` is the original game's. */
    fun hackVersionFromFileName(stem: String): String {
        val s = stem.trim()
        for (tag in TAG_VERSION.findAll(s)) {
            val value = tag.groupValues[1]
            if (isHackVersion(value)) return plainVersion(value.trimStart('v', 'V'))
        }
        return TRAILING_VERSION.find(s)?.let { plainVersion(it.groupValues[1]) }.orEmpty()
    }

    /** Whether a file name marks itself as a hack: `(Hack)`, `[h1]`... */
    fun hasHackTag(stem: String): Boolean = HACK_TAG.containsMatchIn(stem)

    /** The title part of a file name, its trailing tags and version gone; the whole name when nothing would be left. */
    fun baseTitle(stem: String): String {
        val original = stem.trim()
        var text = original
        while (true) {
            val trimmed = TRAILING_VERSION.replace(TRAILING_TAGS.replace(text, ""), "").trim()
            if (trimmed == text) break
            text = trimmed
        }
        return text.ifEmpty { original }
    }

    private fun isRegion(text: String): Boolean {
        val parts = text.split(',').map { it.trim().lowercase() }
        return parts.isNotEmpty() && parts.all { it in REGION_WORDS }
    }

    private fun isVersion(text: String) = TAG_VERSION.matchEntire("($text)") != null

    /**
     * The tags of a file name the metadata does not rebuild, in order (`(En,Fr,De)`, `(Disc 1)`, `[!]`...): the
     * parenthesised ones and the bracketed ones. A region tag goes with [region], a version tag with [version].
     */
    fun keptTags(stem: String, region: Boolean = true, version: Boolean = true): Pair<List<String>, List<String>> {
        val trailing = TRAILING_TAGS.find(stem) ?: return emptyList<String>() to emptyList()
        val parens = mutableListOf<String>()
        val brackets = mutableListOf<String>()
        for (m in TAG.findAll(trailing.value)) {
            val paren = m.groups[1]?.value
            if (paren != null) {
                val text = paren.trim()
                if (text.isNotEmpty() && !(region && isRegion(text)) && !(version && isVersion(text))) parens += "(${clean(text)})"
            } else if (m.groupValues[2].isNotBlank()) {
                brackets += "[${clean(m.groupValues[2])}]"
            }
        }
        return parens to brackets
    }

    /** One part of a name: forbidden and control characters out, spaces collapsed. */
    fun clean(text: String): String =
        text.map { c -> if (c in FORBIDDEN || c.code < 32 || c.code == 127) ' ' else c }.joinToString("")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    /** Whether a version reads as a hack's own (`1.2`, `v1.2`) rather than the game's revision (`Rev 1`). */
    fun isHackVersion(version: String): Boolean = HACK_VERSION.matches(version.trim())

    private fun versionTag(version: String) = if (version.firstOrNull()?.isDigit() == true) "v$version" else version

    /**
     * A file name (no extension) built from a game's metadata, or "": `<Title>[ - <Subtitle>] (<Region>) (<Version>)
     * (v<Hack version>)`, each part only when set, the file name's other tags kept. "" when the metadata has none of
     * those parts, or nothing usable is left.
     */
    fun nameFromMetadata(fileStem: String, fields: Map<String, String>): String {
        if (NAME_PARTS.none { clean(fields[it].orEmpty()).isNotEmpty() }) return ""
        var title = clean(fields["title"].orEmpty()).ifEmpty { clean(baseTitle(fileStem)) }
        val subtitle = clean(fields["subtitle"].orEmpty())
        if (subtitle.isNotEmpty() && !title.lowercase().contains(subtitle.lowercase())) title = if (title.isNotEmpty()) "$title - $subtitle" else subtitle
        if (title.isEmpty()) return ""
        val region = clean(fields["region"].orEmpty())
        val version = clean(fields["version"].orEmpty())
        val hackVersion = clean(fields["hack_version"].orEmpty())
        val (parens, brackets) = keptTags(fileStem, region = region.isNotEmpty(), version = version.isNotEmpty() || hackVersion.isNotEmpty())
        val tags = buildList {
            if (region.isNotEmpty()) add("($region)")
            addAll(parens)
            if (version.isNotEmpty()) add("(${versionTag(version)})")
            if (hackVersion.isNotEmpty() && hackVersion != version) add("(${versionTag(hackVersion)})")
            addAll(brackets)
        }
        val suffix = tags.joinToString(" ")
        // The cap is in bytes, and it shortens the title, never a tag: a cut tag would be read back wrong.
        val room = MAX_NAME_BYTES - suffix.toByteArray().size - (if (suffix.isNotEmpty()) 1 else 0)
        title = fitBytes(title, maxOf(room, 1)).trim(' ', '.')
        if (title.isEmpty()) return ""
        return if (suffix.isNotEmpty()) "$title $suffix" else title
    }

    /** [text] cut to at most [limit] UTF-8 bytes, on a character boundary. */
    private fun fitBytes(text: String, limit: Int): String {
        val out = StringBuilder()
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            val n = s.toByteArray().size
            if (used + n > limit) break
            out.append(s)
            used += n
            i += Character.charCount(cp)
        }
        return out.toString()
    }
}
