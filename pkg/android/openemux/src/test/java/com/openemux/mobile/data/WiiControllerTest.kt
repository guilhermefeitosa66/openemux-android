package com.openemux.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Synthetic headers only: a few bytes laid out as each format has them, never a real disc. */
class WiiControllerTest {
    private fun bytes(size: Int, vararg at: Pair<Int, ByteArray>): ByteArray =
        ByteArray(size).also { b -> at.forEach { (offset, v) -> v.copyInto(b, offset) } }

    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    private fun plainWii(id: String) = bytes(0x60, 0 to id.toByteArray(), 0x18 to u32(0x5D1C9EA3))
    private fun plainGc(id: String) = bytes(0x60, 0 to id.toByteArray(), 0x1C to u32(0xC2339F3D))
    private fun wia(magic: String, discType: Long, id: String) =
        bytes(0x60, 0 to (magic.toByteArray() + 1), 0x48 to u32(discType), 0x58 to id.toByteArray())
    private fun wbfs(shift: Int, id: String) =
        bytes((1 shl shift) + 0x10, 0 to "WBFS".toByteArray(), 8 to byteArrayOf(shift.toByte()), (1 shl shift) to id.toByteArray())

    @Test fun theGameIdIsReadFromEveryWiiFormat() {
        assertEquals("SMNE01", WiiController.gameId(plainWii("SMNE01")))
        assertEquals("SUKP01", WiiController.gameId(wia("RVZ", 2, "SUKP01")))
        assertEquals("RMGE01", WiiController.gameId(wia("WIA", 2, "RMGE01")))
        assertEquals("SMNJ01", WiiController.gameId(wbfs(9, "SMNJ01")))
        assertEquals("SF8E01", WiiController.gameId(wbfs(12, "SF8E01")))
    }

    @Test fun aCisoFileIsReadAfterItsBlockMap() {
        fun ciso(disc: ByteArray) = bytes(0x8000 + disc.size, 0 to "CISO".toByteArray(), 0x8000 to disc)
        assertEquals("SMNE01", WiiController.gameId(ciso(plainWii("SMNE01"))))
        assertEquals(WiiController.SIDEWAYS, WiiController.device(WiiController.AUTO, WiiController.gameId { ByteArrayInputStream(ciso(plainWii("SMNE01"))) }, games))
        // A GameCube CISO, or one cut short before its disc, has none.
        assertNull(WiiController.gameId(ciso(plainGc("GALE01"))))
        assertNull(WiiController.gameId(ciso(plainWii("SMNE01")).copyOf(0x8000)))
    }

    @Test fun anythingButAWiiDiscHasNoGameId() {
        // A GameCube disc, plain or compressed: the Wii's controller never applies to it.
        assertNull(WiiController.gameId(plainGc("GALE01")))
        assertNull(WiiController.gameId(wia("RVZ", 1, "GALE01")))
        // No magic, too short, a sector size WBFS never uses, an id that is not one.
        assertNull(WiiController.gameId(ByteArray(0x60)))
        assertNull(WiiController.gameId(plainWii("SMNE01").copyOf(4)))
        assertNull(WiiController.gameId(wbfs(9, "SMNE01").copyOf(0x204)))
        assertNull(WiiController.gameId(bytes(0x20, 0 to "WBFS".toByteArray())))
        assertNull(WiiController.gameId("WBFS".toByteArray()))
        assertNull(WiiController.gameId(wbfs(13, "SMNE01")))
        assertNull(WiiController.gameId(plainWii("sm e01")))
    }

    @Test fun aStreamIsReadAtMostIdBytesAndAFailureIsUnknown() {
        // A file far longer than the budget, handed out a few bytes at a time.
        val source = wbfs(12, "SMNE01").copyOf(WiiController.ID_BYTES * 2)
        var read = 0
        val endless = object : InputStream() {
            override fun read(): Int = source[read++].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, 7)
                source.copyInto(b, off, read, read + n)
                read += n
                return n
            }
        }
        assertEquals("SMNE01", WiiController.gameId { endless })
        assertEquals(WiiController.ID_BYTES, read)
        assertEquals("SUKE01", WiiController.gameId { ByteArrayInputStream(wia("WIA", 2, "SUKE01")) })
        assertNull(WiiController.gameId { null })
        assertNull(WiiController.gameId { throw IOException("gone") })
    }

    /** The app's own table, as the app ships it. */
    private val games = WiiGames.parse(File("src/main/assets/${WiiGames.ASSET}").readText())

    @Test fun automaticGivesEachListedGameTheSimplestControllerItTakes() {
        // The platformers with no Classic Controller: the remote on its side (the issue's own two first).
        for (id in listOf("SMNE01", "SUKE01", "R8PP01", "SF8J01", "REXE01", "SSQE01", "RK5E01")) {
            assertEquals(id, WiiController.SIDEWAYS, WiiController.device(WiiController.AUTO, id, games))
        }
        // The Classic Controller wherever it is taken, Kirby's Dream Collection and Brawl included.
        for (id in listOf("RSBE01", "RMCP01", "SX4P01", "S72E01", "SVMJ01")) {
            assertEquals(id, WiiController.CLASSIC, WiiController.device(WiiController.AUTO, id, games))
        }
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, "RKDE18", games))
        assertEquals(WiiController.REMOTE, WiiController.device(WiiController.AUTO, "SUPE01", games))
        // A game not listed, or no game id: the Nunchuk; no choice at all is Automatic's.
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, "RMGE01", games))
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, null, games))
        assertEquals(WiiController.CLASSIC, WiiController.device(null, "RSBE01", games))
        // A device picked by hand is the device, whatever the game; a value that is none is Automatic.
        assertEquals(WiiController.CLASSIC, WiiController.device(WiiController.CLASSIC, "SMNE01", games))
        assertEquals(WiiController.REMOTE, WiiController.device(WiiController.REMOTE, null, games))
        assertEquals(WiiController.GAMECUBE, WiiController.device(WiiController.GAMECUBE, "SUKE01", games))
        assertEquals(WiiController.SIDEWAYS, WiiController.device("2049", "SUKE01", games))
        // With no table read, every game falls back to the Nunchuk.
        assertEquals(WiiController.NUNCHUK, WiiController.device(WiiController.AUTO, "SUKE01", WiiGames.EMPTY))
    }

    @Test fun theTableSaysWhichControllersAGameRefuses() {
        assertEquals(false, games.accepts("SUKE01", WiiController.NUNCHUK))
        assertEquals(true, games.accepts("SUKE01", WiiController.REMOTE))
        assertEquals(true, games.accepts("SUKE01", WiiController.SIDEWAYS))
        assertEquals(false, games.accepts("SMNE01", WiiController.CLASSIC))
        assertEquals(true, games.accepts("SMNE01", WiiController.NUNCHUK))
        assertEquals(true, games.accepts("RSBE01", WiiController.GAMECUBE))
        assertEquals(false, games.accepts("SX4E01", WiiController.GAMECUBE))
        // An upright-only game takes the remote on its side too: the game cannot tell them apart.
        assertEquals(true, games.accepts("SUPE01", WiiController.SIDEWAYS))
        // A game the table does not list, a short id or none: unknown.
        assertNull(games.accepts("RMGE01", WiiController.NUNCHUK))
        assertNull(games.accepts("SM", WiiController.NUNCHUK))
        assertNull(games.accepts(null, WiiController.NUNCHUK))
        assertEquals(75, games.size)
    }

    @Test fun theTableSaysWhichWayAGameReadsTheRemoteAlone() {
        // Played on its side: Kirby's Return to Dream Land, Kirby's Dream Collection (with the Classic first).
        assertEquals(WiiController.SIDEWAYS, games.held("SUKE01"))
        assertEquals(WiiController.SIDEWAYS, games.held("S72E01"))
        // Upright: Wii Party, Wii Play.
        assertEquals(WiiController.REMOTE, games.held("SUPE01"))
        assertEquals(WiiController.REMOTE, games.held("RHAE01"))
        // Not said: only with an extension, not listed, no id, or listed both ways.
        assertNull(games.held("SX4E01"))
        assertNull(games.held("RMGE01"))
        assertNull(games.held(null))
        assertNull(WiiGames.parse("ABC sideways remote").held("ABCE01"))
    }

    @Test fun theDpadTurnsWhenTheRemoteIsHeldTheOtherWayFromTheGames() {
        // The maintainer's QA: the upright remote in Kirby's Dream Collection read Up as Left. A quarter clockwise.
        assertEquals(1, WiiController.dpadTurn(WiiController.REMOTE, "S72E01", games))
        assertEquals(1, WiiController.dpadTurn(WiiController.REMOTE, "SUKP01", games))
        assertEquals("SET_DPAD_TURN 1 1", WiiController.dpadTurnCommand(WiiController.REMOTE, "SUKE01", games))
        // The sideways remote, turned by dolphin, in an upright game: back the other way.
        assertEquals(3, WiiController.dpadTurn(WiiController.SIDEWAYS, "SUPE01", games))
        // The way the game reads it: as it is.
        assertEquals(0, WiiController.dpadTurn(WiiController.SIDEWAYS, "SUKE01", games))
        assertEquals(0, WiiController.dpadTurn(WiiController.REMOTE, "SUPE01", games))
        assertEquals("SET_DPAD_TURN 1 0", WiiController.dpadTurnCommand(WiiController.SIDEWAYS, "SUKE01", games))
        // An extension is read as it is, whatever the game.
        for (device in listOf(WiiController.NUNCHUK, WiiController.CLASSIC, WiiController.GAMECUBE)) {
            assertEquals(0, WiiController.dpadTurn(device, "SUKE01", games))
            assertEquals(0, WiiController.dpadTurn(device, "SUPE01", games))
        }
        // A game the table does not say: as it is.
        assertEquals(0, WiiController.dpadTurn(WiiController.REMOTE, "RMGE01", games))
        assertEquals(0, WiiController.dpadTurn(WiiController.SIDEWAYS, null, games))
        // The app's table by default.
        assertEquals(0, WiiController.dpadTurn(WiiController.REMOTE, "SUKE01", WiiGames.EMPTY))
    }

    @Test fun aLineTheAppCannotReadIsLeftOutWhole() {
        val parsed = WiiGames.parse(
            """
            # a comment
            ABC sideways nunchuk   # a game
            ABD classic wheel
            ab1 classic
            ABCD classic
            ABE
            ABF remote remote
            """.trimIndent(),
        )
        assertEquals(2, parsed.size)
        assertEquals(WiiController.SIDEWAYS, parsed.automatic("ABCE01"))
        assertNull(parsed.automatic("ABDE01"))
        assertEquals(true, parsed.accepts("ABFE01", WiiController.REMOTE))
    }

    @Test fun theAppsTableIsReadOnceFromItsAssets() {
        val before = WiiGames.current
        try {
            WiiGames.current = WiiGames.EMPTY
            val text = File("src/main/assets/${WiiGames.ASSET}").readText()
            var opened = 0
            val assets = { opened++; ByteArrayInputStream(text.toByteArray()) }
            assertEquals(75, WiiGames.load(assets).size)
            assertEquals(75, WiiGames.load(assets).size)
            assertEquals(1, opened)
            assertEquals(WiiController.SIDEWAYS, WiiController.device(WiiController.AUTO, "SUKE01"))
            // An asset that cannot be read leaves the empty table, and the next launch tries again.
            WiiGames.current = WiiGames.EMPTY
            val broken: () -> InputStream = { throw IOException("gone") }
            assertEquals(0, WiiGames.load(broken).size)
        } finally {
            WiiGames.current = before
        }
    }

    @Test fun theCoreIdsAreTheOnesDolphinPublishes() {
        // libretro/dolphin, Input.cpp: RETRO_DEVICE_WIIMOTE 1, _SW 513, _NC 769, _CC 1025, GC_ON_WII 1537.
        assertEquals(listOf("769", "513", "1", "1025", "1537"), WiiController.DEVICES)
        assertEquals(setOf("769", "513", "1"), WiiController.REMOTES)
    }

    @Test fun theSkinCoreNamesTheRemoteHeldOtherwiseThanWithTheNunchuk() {
        assertEquals("dolphin", WiiController.skinCore("dolphin", WiiController.NUNCHUK))
        assertEquals("dolphin:sideways", WiiController.skinCore("dolphin", WiiController.SIDEWAYS))
        assertEquals("dolphin:remote", WiiController.skinCore("dolphin", WiiController.REMOTE))
        assertEquals("dolphin:classic", WiiController.skinCore("dolphin", WiiController.CLASSIC))
        assertEquals("dolphin:gamecube", WiiController.skinCore("dolphin", WiiController.GAMECUBE))
        assertEquals("other", WiiController.skinCore("other", WiiController.SIDEWAYS))
    }

    @Test fun eachDevicePlaysWithItsOwnSkin() {
        assertEquals(Console.GC, WiiController.skinConsole(WiiController.GAMECUBE))
        for (device in listOf(WiiController.NUNCHUK, WiiController.SIDEWAYS, WiiController.REMOTE, WiiController.CLASSIC)) {
            assertEquals(Console.WII, WiiController.skinConsole(device))
        }
        assertEquals(
            listOf("WII", "WII_SIDEWAYS", "WII_REMOTE", "WII_CLASSIC", "WII_GAMECUBE"),
            WiiController.DEVICES.map(WiiController::skinPackage),
        )
        // Every package but the Nunchuk's (the Wii's own) is one of PACKAGES, and says the console its skin is.
        assertEquals(WiiController.PACKAGES, WiiController.DEVICES.map(WiiController::skinPackage) - "WII")
        assertEquals(listOf(Console.WII, Console.WII, Console.WII, Console.GC), WiiController.PACKAGES.map(WiiController::packageConsole))
    }

    @Test fun theSkinCoreNamesItsDeviceBack() {
        for (device in WiiController.DEVICES) {
            assertEquals(device, WiiController.deviceOf(WiiController.skinCore(WiiController.CORE, device)))
        }
        assertEquals(null, WiiController.deviceOf("mupen64plus_next"))
        assertEquals(null, WiiController.deviceOf(null))
    }

    @Test fun eachPackageBindsItsKeysForItsDevice() {
        // The Classic Controller's package names its buttons as dolphin reads them; the others are the Wii's, moved.
        assertEquals(WiiController.CORE, WiiController.packageCore(WiiController.CLASSIC))
        assertEquals("dolphin:sideways", WiiController.packageCore(WiiController.SIDEWAYS))
        assertEquals("dolphin:remote", WiiController.packageCore(WiiController.REMOTE))
        assertEquals(WiiController.CORE, WiiController.packageCore(WiiController.NUNCHUK))
    }
}
