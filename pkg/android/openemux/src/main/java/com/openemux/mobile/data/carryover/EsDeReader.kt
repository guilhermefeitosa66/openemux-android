package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.GameInfo
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/**
 * ES-DE's side (issue 1179): `gamelists/<system>/gamelist.xml`, one `<game>` per file. It brings the favorite, the last
 * time played, the rating (0 to 1) and the scraped details. ES-DE keeps no play time; its play count has nowhere to go
 * in this app, and neither have the description (the notes are the player's own) or the scraped name (the library
 * keeps the file's).
 */
internal object EsDeReader {
    /** ES-DE's tags, by the [GameInfo] field they fill. */
    private val DETAILS = mapOf("developer" to "developer", "publisher" to "publisher", "genre" to "genre", "players" to "players")

    /** ES-DE's 0-to-1 rating as stars, "1" to "5"; "" for none. */
    fun stars(text: String?): String {
        val r = text?.trim()?.toDoubleOrNull() ?: return ""
        if (r.isNaN() || r <= 0.0) return ""
        return (r.coerceAtMost(1.0) * 5).roundToInt().coerceIn(1, 5).toString()
    }

    /** "19910821T000000" → "1991-08-21"; "" for anything else. */
    fun releaseDate(text: String?): String {
        val m = DATE.find(text?.trim().orEmpty())?.takeIf { it.range.first == 0 } ?: return ""
        val (y, mo, d) = m.destructured
        if (y == "0000" || mo.toInt() !in 1..12 || d.toInt() !in 1..31) return ""
        return "$y-$mo-$d"
    }

    private val DATE = Regex("""(\d{4})(\d{2})(\d{2})""")

    /** "20230102T131415", in the device's time, → epoch milliseconds; 0 for anything else. */
    fun lastPlayed(text: String?, zone: TimeZone = TimeZone.getDefault()): Long {
        val t = text?.trim().orEmpty()
        if (!STAMP.matches(t)) return 0L
        val format = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).apply { isLenient = false; timeZone = zone }
        return runCatching { format.parse(t)!!.time }.getOrDefault(0L).coerceAtLeast(0L)
    }

    private val STAMP = Regex("""\d{8}T\d{6}""")

    /** The parser, with DOCTYPEs and external entities refused: a game list never needs them. */
    private fun builder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        // Android's parser knows none of these and resolves no external entity anyway; the JVM's honours them.
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
    }.newDocumentBuilder()

    private fun Element.text(tag: String): String? {
        val nodes = getElementsByTagName(tag)
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.parentNode == this) return node.textContent
        }
        return null
    }

    /** A game list's games; throws on a file that is not one. */
    private fun gamelist(file: SourceFile, text: String, zone: TimeZone): List<ImportedGame> {
        // ES-DE writes an <alternativeEmulator> next to <gameList>, two roots no XML parser takes: only the list is read.
        val start = text.indexOf("<gameList")
        require(start >= 0) { "not a game list" }
        val close = text.lastIndexOf("</gameList>")
        val list = if (close > start) text.substring(start, close + "</gameList>".length) else text.substring(start)
        val root = builder().parse(InputSource(StringReader(list))).documentElement
        val console = EsDeSystems.consoleOf(file.parent)
        val games = root.getElementsByTagName("game")
        return (0 until games.length).mapNotNull { i ->
            val game = games.item(i) as Element
            val name = game.text("path")?.trim()?.substringAfterLast('/')?.substringAfterLast('\\').orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val info = buildMap {
                DETAILS.forEach { (tag, field) -> game.text(tag)?.let { put(field, it) } }
                put(GameInfo.RATING, stars(game.text("rating")))
                put("release_date", releaseDate(game.text("releasedate")))
            }
            ImportedGame(
                Source.ESDE, console, listOf(name),
                lastPlayed = lastPlayed(game.text("lastplayed"), zone),
                favorite = game.text("favorite")?.trim().equals("true", ignoreCase = true),
                info = GameInfo.cleanFields(info),
            ).takeIf { it.hasData }
        }
    }

    fun read(files: List<Pair<SourceFile, String>>, zone: TimeZone = TimeZone.getDefault()): ReaderResult {
        var unreadable = 0
        val games = files.flatMap { (file, text) -> runCatching { gamelist(file, text, zone) }.getOrElse { unreadable++; emptyList() } }
        return ReaderResult(games, files.isNotEmpty(), unreadable)
    }
}
