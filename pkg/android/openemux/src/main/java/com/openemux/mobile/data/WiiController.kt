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

    /** The Controller option's default: the device follows the game ([device]). */
    const val AUTO = "auto"

    /**
     * Games played with the Wii Remote held on its side, by the first three letters of their game id (the fourth is the
     * region), each checked against the names in Dolphin's Data/Sys/wiitdb-en.txt: New Super Mario Bros. Wii, Kirby's
     * Return to Dream Land, Super Paper Mario, Donkey Kong Country Returns, Excite Truck, Mario Party 9 and Super Mario
     * All-Stars 25th Anniversary Edition. Every other game gets the Nunchuk, the scheme most of the library uses.
     */
    val SIDEWAYS_GAMES = setOf("SMN", "SUK", "R8P", "SF8", "REX", "SSQ", "SVM")

    /**
     * The device for the Controller [choice]: [AUTO] picks [SIDEWAYS] for a game of [SIDEWAYS_GAMES] (by its [gameId])
     * and [NUNCHUK] for any other, a game id that could not be read included; any other choice is itself.
     */
    fun device(choice: String, gameId: String?): String = when {
        choice != AUTO -> choice
        gameId != null && gameId.take(3) in SIDEWAYS_GAMES -> SIDEWAYS
        else -> NUNCHUK
    }

    /** The devices that are a Wii Remote, with the Nunchuk, alone or on its side: the right stick may point with them. */
    val REMOTES = setOf(NUNCHUK, SIDEWAYS, REMOTE)

    /**
     * The skin's binds for [device] on [coreId] (data/Skin.kt's core binds): the skin is written for the Nunchuk, and
     * the upright, sideways and Classic devices read its buttons elsewhere. [coreId] itself for anything else.
     */
    fun skinCore(coreId: String, device: String): String = when {
        coreId != CORE -> coreId
        device == SIDEWAYS -> "$CORE:sideways"
        device == REMOTE -> "$CORE:remote"
        device == CLASSIC -> "$CORE:classic"
        else -> coreId
    }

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
