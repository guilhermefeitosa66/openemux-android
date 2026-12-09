package com.openemux.mobile.data

import java.text.Normalizer

/**
 * Which RetroAchievements game a file RetroAchievements does not recognize looks like (issue 1178), by title.
 *
 * Only a guess, made to tell the user that the game has a set and their version is not one of the supported ones:
 * it never makes the file count as recognized. So it is strict: both names are cleaned the same way and must be
 * equal, RetroAchievements' hacks, homebrew, prototypes and subsets (tagged `~Hack~`, `[Subset - …]`) are left out,
 * only games with achievements count, and more than one candidate gives no answer rather than a wrong one.
 */
object AchievementsMatch {
    private val tags = Regex("[(\\[][^)\\]]*[)\\]]")
    private val marks = Regex("\\p{M}")
    private val notAlnum = Regex("[^a-z0-9]+")
    private val trailingArticle = Regex(",\\s*(the|a|an)\\s*$", RegexOption.IGNORE_CASE)
    private val raTag = Regex("~[^~]+~")

    /**
     * A name as both sides are compared: tags in brackets dropped, a trailing ", The" moved to the front, accents
     * stripped, lowercase, `&` read as "and", and everything but letters and digits removed.
     */
    fun clean(name: String): String {
        var text = name.replace(tags, " ").trim()
        trailingArticle.find(text)?.let { m -> text = m.groupValues[1] + " " + text.substring(0, m.range.first) }
        val ascii = Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "")
        return ascii.lowercase().replace("&", "and").replace(notAlnum, "")
    }

    /** The names a RetroAchievements title stands for, cleaned; none for a tagged title or a subset. */
    fun raNames(title: String): List<String> {
        if (raTag.containsMatchIn(title) || title.contains("[Subset", ignoreCase = true)) return emptyList()
        return title.split(" | ").map(::clean).filter { it.isNotEmpty() }.distinct()
    }

    /**
     * The one game of [titles] (`game id → title`) with achievements in [totals] that [knownName] (the verified
     * No-Intro / Redump name, issue 1279), else [romTitle], else [fileName] names; null for none or several.
     */
    fun match(romTitle: String, fileName: String, titles: Map<Int, String>, totals: Map<Int, Int>, knownName: String? = null): Int? {
        val byName = HashMap<String, MutableSet<Int>>()
        for ((id, title) in titles) {
            if ((totals[id] ?: 0) <= 0) continue
            raNames(title).forEach { byName.getOrPut(it) { HashSet() } += id }
        }
        // A verified name that names several games says nothing: the title and the file name are tried as before.
        knownName?.let { byName[clean(it)] }?.singleOrNull()?.let { return it }
        for (name in listOf(romTitle, fileName)) {
            val key = clean(name)
            if (key.isEmpty()) continue
            val ids = byName[key] ?: continue
            return ids.singleOrNull()
        }
        return null
    }
}
