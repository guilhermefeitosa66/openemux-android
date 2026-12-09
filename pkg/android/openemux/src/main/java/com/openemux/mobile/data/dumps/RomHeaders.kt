package com.openemux.mobile.data.dumps

/**
 * Dump headers and byte orders, found by signature (issue 1279, the desktop's `core/rom_headers.py`, issue 1211).
 *
 * No-Intro hashes a cartridge's data, not what an emulator or a copier device put in front of it: an NES file keeps
 * its 16-byte iNES header, so its CRC never equals No-Intro's. Headers are found by their signature, never by a fixed
 * offset (a headerless dump stripped of 16 bytes would lose real data), and Nintendo 64 images are compared in the
 * big-endian order No-Intro uses.
 */
object RomHeaders {
    /** How many bytes of a file [headerSize] and [n64Order] read. */
    const val HEAD_BYTES = 16

    private class Signature(val bytes: ByteArray, val offset: Int, val length: Int)

    /** Console id → its header's signature, where the signature starts, and the header's size. */
    private val SIGNATURES = mapOf(
        "FC" to Signature("NES\u001a".toByteArray(Charsets.ISO_8859_1), 0, 16),
        "FDS" to Signature("FDS\u001a".toByteArray(Charsets.ISO_8859_1), 0, 16),
        "LYNX" to Signature("LYNX".toByteArray(Charsets.ISO_8859_1), 0, 64),
        "A7800" to Signature("ATARI7800".toByteArray(Charsets.ISO_8859_1), 1, 128),
    )

    /** The SNES copier header's size, and the extensions of the ROMs that may have one. */
    const val COPIER_HEADER_SIZE = 512
    val COPIER_EXTENSIONS = setOf("smc", "sfc", "swc", "fig")

    enum class N64Order { Z64, V64, N64 }

    private val N64_ORDERS = mapOf(
        listOf(0x80, 0x37, 0x12, 0x40) to N64Order.Z64,
        listOf(0x37, 0x80, 0x40, 0x12) to N64Order.V64,
        listOf(0x40, 0x12, 0x37, 0x80) to N64Order.N64,
    )

    /** Whether a file of [size] bytes with [extension] starts with an SNES copier header: 512 over a multiple of 1 KiB. */
    fun hasCopierHeader(size: Long, extension: String): Boolean =
        extension.lowercase() in COPIER_EXTENSIONS && size % 1024 == COPIER_HEADER_SIZE.toLong()

    /**
     * How many bytes at the start of the file are a header, not the dump: [head] is the file's first [HEAD_BYTES]
     * bytes (or all of it when shorter), [size] its size, [extension] its extension without the dot. 0 when none.
     */
    fun headerSize(consoleId: String, head: ByteArray, size: Long, extension: String): Int {
        if (consoleId == "SFC") return if (hasCopierHeader(size, extension)) COPIER_HEADER_SIZE else 0
        val rule = SIGNATURES[consoleId] ?: return 0
        if (size <= rule.length || head.size < rule.offset + rule.bytes.size) return 0
        for (i in rule.bytes.indices) if (head[rule.offset + i] != rule.bytes[i]) return 0
        return rule.length
    }

    /** The byte order of a Nintendo 64 image, or null for anything else. */
    fun n64Order(consoleId: String, head: ByteArray): N64Order? {
        if (consoleId != "N64" || head.size < 4) return null
        return N64_ORDERS[(0 until 4).map { head[it].toInt() and 0xFF }]
    }

    /**
     * The first [length] bytes of [data] (a whole number of 4-byte words) put in big-endian order, in place. A
     * trailing part word, which a real image never has, is left as it is.
     */
    fun toBigEndian(data: ByteArray, length: Int, order: N64Order?) {
        if (order == null || order == N64Order.Z64) return
        var i = 0
        val whole = length - length % 4
        while (i < whole) {
            if (order == N64Order.V64) {
                swap(data, i, i + 1)
                swap(data, i + 2, i + 3)
            } else {
                swap(data, i, i + 3)
                swap(data, i + 1, i + 2)
            }
            i += 4
        }
    }

    private fun swap(data: ByteArray, a: Int, b: Int) {
        val t = data[a]
        data[a] = data[b]
        data[b] = t
    }
}
