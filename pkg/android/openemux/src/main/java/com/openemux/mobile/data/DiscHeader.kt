package com.openemux.mobile.data

import java.io.InputStream

/**
 * Tells a GameCube disc image from a Wii one by its first bytes (issue 1511), for an imported file whose extension
 * both consoles take and no folder decides. Only the header is read, never the whole image:
 *
 * - a plain image (`.iso`, `.gcm`) carries the Wii magic `0x5D1C9EA3` at offset `0x18` or the GameCube magic
 *   `0xC2339F3D` at `0x1C`, both big-endian;
 * - Dolphin's `.rvz` and `.wia` start with `RVZ\x01` or `WIA\x01`, and their `disc_type` (a big-endian u32 at `0x48`)
 *   is 1 for a GameCube disc and 2 for a Wii one.
 *
 * Anything else (a short or unreadable file, a `.ciso`, another console's image) is unknown: null, and the extension
 * order decides.
 */
object DiscHeader {
    /** The most [console] reads: the plain image's magics end at 0x20, the RVZ/WIA disc type at 0x4C. */
    const val HEADER_BYTES = 0x60

    private const val WII_MAGIC = 0x5D1C9EA3
    private const val GC_MAGIC = 0xC2339F3D.toInt()
    private const val WII_MAGIC_AT = 0x18
    private const val GC_MAGIC_AT = 0x1C
    private const val DISC_TYPE_AT = 0x48
    private const val DISC_TYPE_GC = 1
    private const val DISC_TYPE_WII = 2
    private val RVZ = byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'Z'.code.toByte(), 1)
    private val WIA = byteArrayOf('W'.code.toByte(), 'I'.code.toByte(), 'A'.code.toByte(), 1)

    /** [Console.GC] or [Console.WII] for a header that says so, null otherwise. */
    fun console(head: ByteArray): Console? {
        if (startsWith(head, RVZ) || startsWith(head, WIA)) {
            return when (u32(head, DISC_TYPE_AT)) {
                DISC_TYPE_GC -> Console.GC
                DISC_TYPE_WII -> Console.WII
                else -> null
            }
        }
        return when {
            u32(head, WII_MAGIC_AT) == WII_MAGIC -> Console.WII
            u32(head, GC_MAGIC_AT) == GC_MAGIC -> Console.GC
            else -> null
        }
    }

    /** The console of the disc [open] reads, from at most [HEADER_BYTES] bytes; null when it cannot be read or told. */
    fun console(open: () -> InputStream?): Console? = runCatching { open()?.use { console(head(it)) } }.getOrNull()

    /**
     * The console the header of the file named [name] names, when the GameCube or the Wii could take that file along
     * with another console (an `.iso`, `.rvz`, `.wia`, `.ciso`); null for a header that tells nothing. Any other file
     * is null without being opened.
     */
    fun decides(name: String, open: () -> InputStream?): Console? {
        val candidates = Console.forExtension(RomIntake.extensionOf(name))
        if (candidates.size < 2 || (Console.GC !in candidates && Console.WII !in candidates)) return null
        return console(open)?.takeIf { it in candidates }
    }

    /** Up to [HEADER_BYTES] bytes from the start of [input]: fewer when the file is shorter. */
    private fun head(input: InputStream): ByteArray {
        val buffer = ByteArray(HEADER_BYTES)
        var read = 0
        while (read < HEADER_BYTES) {
            val n = input.read(buffer, read, HEADER_BYTES - read)
            if (n < 0) break
            read += n
        }
        return buffer.copyOf(read)
    }

    private fun startsWith(head: ByteArray, magic: ByteArray): Boolean =
        head.size >= magic.size && magic.indices.all { head[it] == magic[it] }

    /** The big-endian u32 at [at], or null past the end of [head]. */
    private fun u32(head: ByteArray, at: Int): Int? {
        if (head.size < at + 4) return null
        return (head[at].toInt() and 0xFF shl 24) or (head[at + 1].toInt() and 0xFF shl 16) or
            (head[at + 2].toInt() and 0xFF shl 8) or (head[at + 3].toInt() and 0xFF)
    }
}
