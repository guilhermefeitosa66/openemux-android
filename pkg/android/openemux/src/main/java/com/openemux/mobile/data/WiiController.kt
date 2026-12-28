package com.openemux.mobile.data

import java.io.InputStream

/**
 * The Wii Remote `dolphin` gives player 1 (issue 1511). The ids are the port devices the core publishes for a Wii disc
 * with RETRO_ENVIRONMENT_SET_CONTROLLER_INFO (libretro/dolphin, Source/Core/DolphinLibretro/Input.cpp, `InitStage2`),
 * read there and written as they are.
 *
 * Each device reads the RetroPad differently (Input.cpp, `ResetControllers`):
 * - [NUNCHUK]: A on A, B on B, 1 on Start, 2 on Select, − on L, + on R, C on X, Z on Y;
 * - [REMOTE], held upright: A on A, B on B, 1 on X, 2 on Y, − on Select, + on Start;
 * - [SIDEWAYS]: A on X, B on Y, 1 on B, 2 on A, − on Select, + on Start, and the core's "Sideways Wiimote" setting
 *   turns the D-pad for a remote held on its side;
 * - [CLASSIC]: the Classic Controller's own A, B, X, Y, L, R, ZL, ZR, + on Start, − on Select;
 *
 * and HOME on R3 and a shake on R2 for every Wii Remote.
 */
object WiiController {
    const val NUNCHUK = "769"
    const val SIDEWAYS = "513"
    const val REMOTE = "1"
    const val CLASSIC = "1025"
    /** A GameCube controller in the Wii's GameCube port, the Wii Remote unplugged (Input.cpp, RETRO_DEVICE_GC_ON_WII). */
    const val GAMECUBE = "1537"

    /** The Controller option's default: the device follows the game ([device]). */
    const val AUTO = "auto"

    /** Every device offered (issue 1519), in the order the controller sheet lists them after Automatic. */
    val DEVICES = listOf(NUNCHUK, SIDEWAYS, REMOTE, CLASSIC, GAMECUBE)

    /** The device a game not in [WiiGames] plays with: the Nunchuk, the scheme most of the library uses. */
    const val FALLBACK = NUNCHUK

    /**
     * The device for the Controller [choice]: [AUTO] picks the first device [games] lists for the game whose id is
     * [gameId] ([WiiGames.automatic]), [FALLBACK] for a game it does not list or an id that could not be read; any
     * other choice that is a device is itself, and one that is not (an old or broken value) is [AUTO]'s.
     */
    fun device(choice: String?, gameId: String?, games: WiiGames = WiiGames.current): String =
        choice?.takeIf { it in DEVICES } ?: games.automatic(gameId) ?: FALLBACK

    /**
     * The quarter turns, clockwise, player 1's D-pad needs for [device] in the game whose id is [gameId] (issue 1519):
     * a game reads the remote alone the way it is played ([WiiGames.held]), whichever way the player picked. The upright
     * remote in a game played on its side reads Up as Left, so it turns 1 (Up goes to the remote's Right, the game's
     * Up); the sideways remote, which dolphin turns itself, in a game played upright turns back, 3. Anything else, or
     * a game the table does not say, 0: as it is.
     */
    fun dpadTurn(device: String, gameId: String?, games: WiiGames = WiiGames.current): Int = when {
        device == REMOTE && games.held(gameId) == SIDEWAYS -> 1
        device == SIDEWAYS && games.held(gameId) == REMOTE -> 3
        else -> 0
    }

    /** The engine command that turns player 1's D-pad for [device] in that game ([dpadTurn]); 0 puts it back. */
    fun dpadTurnCommand(device: String, gameId: String?, games: WiiGames = WiiGames.current): String =
        "SET_DPAD_TURN 1 ${dpadTurn(device, gameId, games)}"

    /** The devices that are a Wii Remote, with the Nunchuk, alone or on its side: the right stick may point with them. */
    val REMOTES = setOf(NUNCHUK, SIDEWAYS, REMOTE)

    /**
     * The skin's binds for [device] on [coreId] (data/Skin.kt's core binds, launch/SkinBinds.kt's packages): the Wii's
     * skin is written for the Nunchuk, and the other devices read its buttons elsewhere. [coreId] itself for anything else.
     */
    fun skinCore(coreId: String, device: String): String = when {
        coreId != CORE -> coreId
        device == SIDEWAYS -> "$CORE:sideways"
        device == REMOTE -> "$CORE:remote"
        device == CLASSIC -> "$CORE:classic"
        device == GAMECUBE -> "$CORE:gamecube"
        else -> coreId
    }

    /** The device a [skinCore] names ([skinCore]'s inverse), or null for a core id that is not dolphin's. */
    fun deviceOf(skinCore: String?): String? = when (skinCore) {
        CORE -> NUNCHUK
        "$CORE:sideways" -> SIDEWAYS
        "$CORE:remote" -> REMOTE
        "$CORE:classic" -> CLASSIC
        "$CORE:gamecube" -> GAMECUBE
        else -> null
    }

    /**
     * The console whose skin a Wii game plays [device] with: the GameCube's for the GameCube controller (its own skin,
     * which dolphin reads the same way in a Wii), the Wii's for every Wii Remote.
     */
    fun skinConsole(device: String): Console = if (device == GAMECUBE) Console.GC else Console.WII

    /**
     * The bundled package a Wii game plays [device] with (issue 1519): one per way of holding the remote, in every
     * colour the Wii skin has; the Nunchuk's is the Wii's own. The GameCube controller's is the GameCube's skin with the
     * Wii's Controller key under its menu key (the maintainer's QA), beside GC.zip in the GameCube's colours and Dark.
     */
    fun skinPackage(device: String): String = when (device) {
        SIDEWAYS -> "WII_SIDEWAYS"
        REMOTE -> "WII_REMOTE"
        CLASSIC -> "WII_CLASSIC"
        GAMECUBE -> GAMECUBE_PACKAGE
        else -> Console.WII.id
    }

    /** The GameCube controller's package (tools/skins/build.py): its skin.json says it is the GameCube's. */
    const val GAMECUBE_PACKAGE = "WII_GAMECUBE"

    /**
     * The packages the controllers other than the Nunchuk play with: beside WII.zip in each colour, and the GameCube
     * controller's beside GC.zip.
     */
    val PACKAGES = listOf("WII_SIDEWAYS", "WII_REMOTE", "WII_CLASSIC", GAMECUBE_PACKAGE)

    /** The console [pack], one of [PACKAGES], says it is for: the GameCube's for [GAMECUBE_PACKAGE], else the Wii's. */
    fun packageConsole(pack: String): Console = if (pack == GAMECUBE_PACKAGE) Console.GC else Console.WII

    /**
     * The core id the bundled package for [device] binds its keys with: the Classic Controller's names its own buttons
     * by the RetroPad's (its X on X, ZL on L, L on L2, − on Select...), as dolphin reads them, so nothing moves them;
     * every other package is the Wii skin's, moved for the device as [skinCore] says.
     */
    fun packageCore(device: String): String = if (device == CLASSIC) CORE else skinCore(CORE, device)

    const val CORE = "dolphin"

    /** The most [gameId] reads: a CISO file's disc header sits after its 32 KiB block map. */
    const val ID_BYTES = 0x8000 + 0x20

    private const val ID_LENGTH = 6

    /** Where an RVZ or WIA file keeps its copy of the disc header: right after its own 0x48-byte header and 0x10 bytes. */
    private const val WIA_DISC_HEADER_AT = 0x58
    private const val WBFS_SECTOR_SHIFT_AT = 8
    private val WBFS = "WBFS".toByteArray()
    private val CISO = "CISO".toByteArray()
    private const val CISO_DISC_AT = 0x8000

    /**
     * The game id (`SMNE01`) of the Wii disc whose first bytes are [head]: a plain image's at 0, an RVZ or WIA file's in
     * its copy of the disc header, a WBFS file's at its first sector, a CISO file's after its block map. Null for anything else or a short file.
     */
    fun gameId(head: ByteArray): String? {
        val at = when {
            startsWith(head, WBFS) -> wbfsDiscAt(head)
            // A CISO file: the disc as it is after the block map, the GameCube's too, so its magics say which.
            startsWith(head, CISO) -> CISO_DISC_AT.takeIf { head.size > it && DiscHeader.console(head.copyOfRange(it, head.size)) == Console.WII }
            DiscHeader.console(head) != Console.WII -> null
            head.size >= 4 && (head[0] == 'R'.code.toByte() || head[0] == 'W'.code.toByte()) && head[3] == 1.toByte() -> WIA_DISC_HEADER_AT
            else -> 0
        } ?: return null
        if (head.size < at + ID_LENGTH) return null
        val id = String(head, at, ID_LENGTH, Charsets.US_ASCII)
        return id.takeIf { s -> s.all { it in 'A'..'Z' || it in '0'..'9' } }
    }

    /** The game id of the disc [open] reads, from at most [ID_BYTES] bytes; null when it cannot be read or told. */
    fun gameId(open: () -> InputStream?): String? = runCatching { open()?.use { gameId(head(it)) } }.getOrNull()

    /** A WBFS file's first sector, where the disc header is: 2^n bytes in, n from 9 (512 B) to 12 (4 KiB). */
    private fun wbfsDiscAt(head: ByteArray): Int? {
        val shift = head.getOrNull(WBFS_SECTOR_SHIFT_AT)?.toInt() ?: return null
        return if (shift in 9..12) 1 shl shift else null
    }

    private fun head(input: InputStream): ByteArray {
        val buffer = ByteArray(ID_BYTES)
        var read = 0
        while (read < ID_BYTES) {
            val n = input.read(buffer, read, ID_BYTES - read)
            if (n < 0) break
            read += n
        }
        return buffer.copyOf(read)
    }

    private fun startsWith(head: ByteArray, magic: ByteArray): Boolean =
        head.size >= magic.size && magic.indices.all { head[it] == magic[it] }
}
