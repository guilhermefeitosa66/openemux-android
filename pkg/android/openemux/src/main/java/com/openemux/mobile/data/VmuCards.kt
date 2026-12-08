package com.openemux.mobile.data

import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * One Dreamcast memory card per game (issue 1260, the Android side of the desktop's issue 1213).
 *
 * Every Dreamcast launch asks Flycast for a card of the game's own in slot A1 ([OPTION] = [VALUE]); the other cards
 * stay shared in `system/dc/`. Flycast writes the game's card in RetroArch's save directory (`saves/DC/` here) and
 * names it after the disc's product id (`T-8101N.A1.bin`), or after the ROM file when the disc has none. Every disc
 * of a multi-disc game shares one id, so they share one card.
 *
 * The product id is in the disc's header, which the app does not read. So the card is learned from the session
 * instead: the card that appeared or changed in `saves/DC/` while the game ran is the game's. [VmuCards] keeps that
 * link per save stem, for save history, Share nearby, a rename and a backup to find.
 *
 * The saves already on the shared card (everything played before this) are carried over once per game: before the
 * game's first launch with a card of its own, the shared card is copied in under the ROM's name. Flycast reads a card
 * under that name when none under the product id exists, writes it out under the product id and deletes the old
 * name. A game that already has a card keeps it, and the unused copy is removed after the session. The shared card
 * itself is never changed.
 */
object Dreamcast {
    /** Flycast still names its options `reicast_*`; its values are `disabled`, `VMU A1` and `All VMUs`. */
    const val OPTION = "reicast_per_content_vmus"
    const val VALUE = "VMU A1"
    const val CORE = "flycast"
    const val CARD_SUFFIX = ".A1.bin"
    const val SHARED_CARD = "vmu_save_A1.bin"
    /** A VMU's flash: 128 KiB. A shared card larger than this is not one. */
    const val CARD_SIZE = 128 * 1024

    /** A per-game A1 card's file name, `<id>.A1.bin`. */
    fun isCardName(name: String): Boolean =
        name.length > CARD_SUFFIX.length && name.endsWith(CARD_SUFFIX) && '/' !in name && '\\' !in name && !name.startsWith(".")

    /** The card Flycast reads under the ROM's own name. */
    fun stemCardName(stem: String) = "$stem$CARD_SUFFIX"

    /** The shared A1 card Flycast keeps in the system folder. */
    fun sharedCard(paths: Paths) = File(paths.system, "dc/$SHARED_CARD")
}

/** What [VmuCards.prepare] saw before a launch. */
class CardSession(
    val stem: String,
    val before: Map<String, Pair<Long, Long>>,
    /** The copy of the shared card put in for the game, if one was. */
    val seed: File? = null,
    val seedDigest: String = "",
)

/**
 * Which card in `saves/DC/` is each Dreamcast game's, in `vmu-cards.json`: `{"version": 1, "games": {stem: {"card":
 * name, "seeded": bool}}}`. `card` is the product-id card the game was seen to use; a card under the game's own name
 * is never stored, since it is found by name anyway and a rename carries it. `seeded` is set once the shared card was
 * copied for the game, so it is never copied twice. Every instance shares one lock: the launcher, the shelf, a
 * receive and a rename each make their own.
 */
class VmuCards(private val paths: Paths) {
    private val dir get() = paths.saves(Console.DC)

    private fun load(): MutableMap<String, Pair<String, Boolean>> {
        val file = paths.vmuCards
        if (!file.isFile) return mutableMapOf()
        return try {
            val games = JSONObject(file.readText()).getJSONObject("games")
            games.keys().asSequence().mapNotNull { stem ->
                val entry = games.optJSONObject(stem) ?: return@mapNotNull null
                val card = (entry.opt("card") as? String)?.takeIf(Dreamcast::isCardName).orEmpty()
                val seeded = entry.opt("seeded") == true
                if (card.isEmpty() && !seeded) null else stem to (card to seeded)
            }.toMap().toMutableMap()
        } catch (e: Exception) {
            if (e !is IOException && e !is JSONException) throw e
            // The links come back after each game's next session; the "seeded" marks do not, which only means a copy.
            Log.w(TAG, "vmu cards unreadable, starting empty", e)
            mutableMapOf()
        }
    }

    private fun save(games: Map<String, Pair<String, Boolean>>) {
        val json = JSONObject()
        games.forEach { (stem, entry) -> json.put(stem, JSONObject().put("card", entry.first).put("seeded", entry.second)) }
        try {
            val file = paths.vmuCards
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(JSONObject().put("version", VERSION).put("games", json).toString())
            if (!tmp.renameTo(file)) throw IOException("cannot write $file")
        } catch (e: IOException) {
            Log.w(TAG, "vmu cards not saved", e)
        }
    }

    private fun set(stem: String, card: String? = null, seeded: Boolean? = null) = synchronized(LOCK) {
        val games = load()
        val old = games[stem] ?: ("" to false)
        val entry = (card ?: old.first) to (seeded ?: old.second)
        if (entry == old) return@synchronized
        if (entry.first.isEmpty() && !entry.second) games.remove(stem) else games[stem] = entry
        save(games)
    }

    /** The product-id card stored for the game, or "". */
    fun cardName(stem: String): String = synchronized(LOCK) { load()[stem]?.first.orEmpty() }

    fun seeded(stem: String): Boolean = synchronized(LOCK) { load()[stem]?.second == true }

    /** The game's card on disk, or null: the stored one, else the one under the game's own name. */
    fun cardFor(stem: String): File? =
        listOf(cardName(stem), Dreamcast.stemCardName(stem)).filter { it.isNotEmpty() }.map { File(dir, it) }.firstOrNull { it.isFile }

    /** Every card file of the game: the stored one and the one under its own name, those that exist. */
    fun cards(stem: String): List<File> =
        listOf(cardName(stem), Dreamcast.stemCardName(stem)).filter { it.isNotEmpty() }.distinct().map { File(dir, it) }.filter { it.isFile }

    /** Remembers [name] as the game's card (a received one, a learned one). */
    fun link(stem: String, name: String) {
        if (!Dreamcast.isCardName(name)) return
        set(stem, card = if (name == Dreamcast.stemCardName(stem)) "" else name)
    }

    /** Follows a renamed game. */
    fun renamed(oldStem: String, newStem: String): Unit = synchronized(LOCK) {
        if (oldStem == newStem) return@synchronized
        val games = load()
        val entry = games.remove(oldStem) ?: return@synchronized
        games[newStem] = entry
        save(games)
    }

    /** Before a launch: notes the folder's cards, and copies the shared card in if this game is owed it. Never throws. */
    fun prepare(stem: String): CardSession {
        val session = CardSession(stem, cardsIn(dir))
        try {
            synchronized(LOCK) {
                if (seeded(stem) || cardFor(stem) != null) return session
                val data = holdsSaves(Dreamcast.sharedCard(paths)) ?: return session
                dir.mkdirs()
                val seed = File(dir, Dreamcast.stemCardName(stem))
                val tmp = File(dir, ".${seed.name}.tmp")
                tmp.writeBytes(data)
                if (!tmp.renameTo(seed)) {
                    tmp.delete()
                    throw IOException("cannot write $seed")
                }
                set(stem, seeded = true)
                Log.i(TAG, "vmu: shared card copied for $stem")
                return CardSession(stem, session.before, seed, digest(data))
            }
        } catch (e: IOException) {
            Log.w(TAG, "vmu: shared card not copied for $stem", e)
        }
        return session
    }

    /** The launch never started: undoes the copy, so the next one makes it. */
    fun abandon(session: CardSession?) {
        val seed = session?.seed ?: return
        synchronized(LOCK) {
            if (fileDigest(seed) == session.seedDigest) seed.delete()
            set(session.stem, seeded = false)
        }
    }

    /** After the session: learns the game's card, drops an unused copy. The card's name, or "" when nothing says. */
    fun settle(session: CardSession?): String {
        session ?: return ""
        val after = cardsIn(dir)
        val seedName = session.seed?.name
        // A card another game is linked to is that game's, even when it changed during this session (one received
        // over Share nearby, one copied in by hand): taking it would put the other game's saves in this one's history.
        // Another disc of the same game is not another game: every disc shares the product id, so the card is both's.
        val game = sameGame(session.stem)
        val others = synchronized(LOCK) {
            load().filterKeys { it != session.stem && sameGame(it) != game }.values.map { it.first }.filter { it.isNotEmpty() }.toSet()
        }
        val changed = after.filter { (name, seen) -> name != seedName && name !in others && session.before[name] != seen }
            .entries.sortedWith(compareByDescending<Map.Entry<String, Pair<Long, Long>>> { it.value.second }.thenByDescending { it.key })
            .map { it.key }
        var card = changed.firstOrNull().orEmpty()
        val seed = session.seed
        if (seed != null && seedName in after) {
            if (fileDigest(seed) == session.seedDigest) {
                // Nothing wrote the copy: Flycast used a card of the game's own (an earlier disc's), or the game saved
                // nothing. It is the shared card's bytes, which stay in the system folder, so it goes and the next
                // launch copies it again. Kept, it would pass for the game's card in its history and Share nearby.
                synchronized(LOCK) {
                    if (!seed.delete()) Log.w(TAG, "vmu: unused card copy left at $seed")
                    if (changed.isEmpty()) set(session.stem, seeded = false)
                }
            } else {
                // Flycast read and wrote the copy itself: a disc with no product id, whose card is named after the ROM.
                card = seedName!!
            }
        }
        if (card.isNotEmpty()) {
            link(session.stem, card)
            Log.i(TAG, "vmu: ${session.stem} uses card $card")
        }
        return card
    }

    companion object {
        const val VERSION = 1
        private const val TAG = "OpenEmuxVmu"
        private val LOCK = Any()

        private val DISC_TAG = Regex("""\s*[(\[](?:disc|disk|cd)\s*\d+(?:\s*of\s*\d+)?[)\]]""", RegexOption.IGNORE_CASE)

        /** A stem without its disc tag: `Shenmue (Disc 2)` and `Shenmue (Disc 1)` are one game. */
        fun sameGame(stem: String): String = stem.replace(DISC_TAG, "").trim().lowercase()

        /** `{name: (size, mtime)}` of the A1 cards in [dir]. */
        fun cardsIn(dir: File): Map<String, Pair<Long, Long>> =
            dir.listFiles().orEmpty().filter { it.isFile && Dreamcast.isCardName(it.name) }.associate { it.name to (it.length() to it.lastModified()) }

        /** The card's bytes when it holds anything; an all-zero card is blank (Flycast formats it on load). */
        fun holdsSaves(file: File): ByteArray? {
            if (!file.isFile || file.length() > Dreamcast.CARD_SIZE) return null
            val data = try {
                file.readBytes()
            } catch (_: IOException) {
                return null
            }
            return data.takeIf { d -> d.isNotEmpty() && d.size <= Dreamcast.CARD_SIZE && d.any { it != 0.toByte() } }
        }

        private fun digest(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

        private fun fileDigest(file: File): String = try {
            digest(file.readBytes())
        } catch (_: IOException) {
            ""
        }
    }
}
