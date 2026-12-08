package com.openemux.mobile.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** One Dreamcast memory card per game (issue 1260). */
class VmuCardsTest {
    private val root = Files.createTempDirectory("vmu").toFile()
    private val paths = Paths(File(root, "ext"), File(root, "int"))
    private val cards = VmuCards(paths)
    private val dir get() = paths.saves(Console.DC)
    private val shared = ByteArray(Dreamcast.CARD_SIZE) { (it % 7).toByte() }

    private fun card(name: String, bytes: ByteArray = "card $name".toByteArray(), mtime: Long = 1_700_000_000_000) =
        File(dir, name).apply { parentFile!!.mkdirs(); writeBytes(bytes); setLastModified(mtime) }

    private fun sharedCard(bytes: ByteArray = shared) =
        Dreamcast.sharedCard(paths).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    @Test fun cardNames() {
        assertTrue(Dreamcast.isCardName("T-8101N.A1.bin"))
        for (name in listOf(".A1.bin", ".x.A1.bin", "a/b.A1.bin", "a\\b.A1.bin", "Game.srm", "Game.A2.bin")) assertFalse(name, Dreamcast.isCardName(name))
        assertEquals("Crazy Taxi.A1.bin", Dreamcast.stemCardName("Crazy Taxi"))
    }

    @Test fun theFirstLaunchCarriesTheSharedCardOverOnce() {
        sharedCard()
        val session = cards.prepare("Crazy Taxi")
        val seed = File(dir, "Crazy Taxi.A1.bin")
        assertEquals(seed, session.seed)
        assertArrayEquals(shared, seed.readBytes())
        assertTrue(cards.seeded("Crazy Taxi"))
        // Flycast read the copy and wrote the game's card under its product id, removing the old name.
        seed.delete()
        card("MK-51035.A1.bin", mtime = 1_700_000_100_000)
        assertEquals("MK-51035.A1.bin", cards.settle(session))
        assertEquals("MK-51035.A1.bin", cards.cardName("Crazy Taxi"))
        assertEquals(File(dir, "MK-51035.A1.bin"), cards.cardFor("Crazy Taxi"))
        // Never copied twice.
        assertNull(cards.prepare("Crazy Taxi").seed)
        assertEquals(listOf(File(dir, "MK-51035.A1.bin")), cards.cards("Crazy Taxi"))
    }

    @Test fun aBlankOrOversizedSharedCardIsNotCopied() {
        sharedCard(ByteArray(Dreamcast.CARD_SIZE))
        assertNull(cards.prepare("A").seed)
        sharedCard(ByteArray(Dreamcast.CARD_SIZE + 1) { 1 })
        assertNull(cards.prepare("A").seed)
        sharedCard(ByteArray(0))
        assertNull(cards.prepare("A").seed)
        assertNull(VmuCards.holdsSaves(File(root, "missing")))
        assertFalse(cards.seeded("A"))
    }

    @Test fun aGameWithACardGetsNoCopy() {
        sharedCard()
        card("Game.A1.bin")
        assertNull(cards.prepare("Game").seed)
    }

    @Test fun anUnusedCopyIsRemovedAndOwedAgain() {
        sharedCard()
        val session = cards.prepare("Disc 2")
        // Nothing wrote the copy, nothing else changed: it goes, and the next launch copies again.
        assertEquals("", cards.settle(session))
        assertFalse(session.seed!!.exists())
        assertFalse(cards.seeded("Disc 2"))
        assertEquals("", cards.settle(null))
    }

    @Test fun aCopyFlycastWroteItselfIsTheGamesCard() {
        sharedCard()
        val session = cards.prepare("Homebrew")
        session.seed!!.writeBytes("written".toByteArray())
        assertEquals("Homebrew.A1.bin", cards.settle(session))
        // A card under the game's own name is found by name: nothing stored for it.
        assertEquals("", cards.cardName("Homebrew"))
        assertEquals(session.seed, cards.cardFor("Homebrew"))
    }

    @Test fun anotherGamesCardIsNeverTaken() {
        card("OTHER.A1.bin")
        cards.link("Other", "OTHER.A1.bin")
        val session = cards.prepare("Mine")
        card("OTHER.A1.bin", "changed".toByteArray(), mtime = 1_700_000_500_000)
        card("MINE.A1.bin", mtime = 1_700_000_100_000)
        assertEquals("MINE.A1.bin", cards.settle(session))
        assertEquals("OTHER.A1.bin", cards.cardName("Other"))
    }

    @Test fun aLaunchThatNeverStartedUndoesTheCopy() {
        sharedCard()
        val session = cards.prepare("Game")
        cards.abandon(session)
        assertFalse(session.seed!!.exists())
        assertFalse(cards.seeded("Game"))
        cards.abandon(null)
        cards.abandon(CardSession("x", emptyMap()))
    }

    @Test fun linksFollowARenameAndAreKeptOnDisk() {
        cards.link("Old", "T-1.A1.bin")
        cards.link("Old", "nope.srm")
        cards.link("Own", "Own.A1.bin")
        assertEquals("", cards.cardName("Own"))
        cards.renamed("Old", "New")
        cards.renamed("New", "New")
        cards.renamed("Missing", "X")
        assertEquals("", cards.cardName("Old"))
        assertEquals("T-1.A1.bin", VmuCards(paths).cardName("New"))
        assertNull(cards.cardFor("New"))
    }

    @Test fun anUnreadableStoreIsEmpty() {
        paths.vmuCards.apply { parentFile!!.mkdirs(); writeText("{not json") }
        assertEquals("", cards.cardName("A"))
        paths.vmuCards.writeText("""{"version":1,"games":{"A":{"card":"../x.A1.bin","seeded":false},"B":5,"C":{"card":"C1.A1.bin","seeded":true}}}""")
        assertEquals("", cards.cardName("A"))
        assertEquals("C1.A1.bin", cards.cardName("C"))
        assertTrue(cards.seeded("C"))
    }

    @Test fun aStoreThatCannotBeWrittenIsOnlyLogged() {
        paths.vmuCards.apply { mkdirs() }
        cards.link("A", "T.A1.bin")
        assertEquals("", cards.cardName("A"))
    }

    @Test fun theOptionIsWrittenForFlycastOnly() {
        assertTrue(ConsoleOptions.lines(Console.DC, Dreamcast.CORE, emptyMap()).contains("${Dreamcast.OPTION} = \"${Dreamcast.VALUE}\""))
    }

    @Test fun discsOfOneGameShareItsCard() {
        assertEquals("shenmue", VmuCards.sameGame("Shenmue (Disc 2)"))
        assertEquals("shenmue (usa)", VmuCards.sameGame("Shenmue (USA) [CD 1 of 3]"))
        card("MK-1.A1.bin")
        cards.link("Shenmue (Disc 1)", "MK-1.A1.bin")
        val session = cards.prepare("Shenmue (Disc 2)")
        card("MK-1.A1.bin", "disc 2 saved".toByteArray(), mtime = 1_700_000_300_000)
        assertEquals("MK-1.A1.bin", cards.settle(session))
        assertEquals("MK-1.A1.bin", cards.cardName("Shenmue (Disc 2)"))
        assertEquals("MK-1.A1.bin", cards.cardName("Shenmue (Disc 1)"))
    }
}
