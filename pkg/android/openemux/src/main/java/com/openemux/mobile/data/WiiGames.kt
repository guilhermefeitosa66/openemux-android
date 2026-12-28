package com.openemux.mobile.data

import android.content.res.AssetManager
import android.util.Log
import java.io.InputStream

/**
 * The controllers each Wii game is played with (issue 1519), read from the app's assets/wii/controllers.txt: per game,
 * by the first three letters of its game id (the fourth is the region), the devices it takes, the one Automatic picks
 * first. A game the table does not list is unknown: Automatic gives it [WiiController.FALLBACK] and no device is said
 * to be refused.
 */
class WiiGames(private val table: Map<String, List<String>>) {
    /** The device Automatic gives the game whose id is [gameId], or null when the table does not list it. */
    fun automatic(gameId: String?): String? = entry(gameId)?.first()

    /**
     * Whether the game whose id is [gameId] takes [device], null when the table does not list it. The upright and the
     * sideways Wii Remote are the same to a game (no extension plugged in), so one taken is both.
     */
    fun accepts(gameId: String?, device: String): Boolean? {
        val devices = entry(gameId) ?: return null
        return extension(device) in devices.map(::extension)
    }

    /**
     * How the game whose id is [gameId] reads the Wii Remote alone: [WiiController.SIDEWAYS] for a game the table says
     * is played with it on its side, [WiiController.REMOTE] for one played with it upright, null when the table does
     * not say which (not listed, listed with both, or only with an extension). The game decides it, not the remote: it
     * reads the D-pad turned a quarter for a remote held the other way (issue 1519, the maintainer's QA).
     */
    fun held(gameId: String?): String? {
        val devices = entry(gameId) ?: return null
        val sideways = WiiController.SIDEWAYS in devices
        val upright = WiiController.REMOTE in devices
        return when {
            sideways && !upright -> WiiController.SIDEWAYS
            upright && !sideways -> WiiController.REMOTE
            else -> null
        }
    }

    /** How many games the table lists. */
    val size: Int get() = table.size

    private fun entry(gameId: String?): List<String>? = gameId?.takeIf { it.length >= PREFIX }?.let { table[it.take(PREFIX)] }

    companion object {
        private const val PREFIX = 3
        private const val TAG = "WiiGames"
        const val ASSET = "wii/controllers.txt"

        /** The names the file gives the devices. */
        private val NAMES = mapOf(
            "classic" to WiiController.CLASSIC, "gamecube" to WiiController.GAMECUBE, "nunchuk" to WiiController.NUNCHUK,
            "sideways" to WiiController.SIDEWAYS, "remote" to WiiController.REMOTE,
        )

        val EMPTY = WiiGames(emptyMap())

        /** The table the app reads ([load]); [EMPTY] until then, which gives every game the fallback. */
        @Volatile
        var current: WiiGames = EMPTY

        /**
         * The table in [text]: a line per game, its three-letter prefix then its device names, Automatic's first; `#`
         * starts a comment. A line with a prefix that is not three letters or digits, or a device name the app does not
         * know, is left out whole, so a mistake never gives a game a device it does not take.
         */
        fun parse(text: String): WiiGames = WiiGames(
            text.lineSequence().mapNotNull { raw ->
                val words = raw.substringBefore('#').trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (words.size < 2) return@mapNotNull null
                val prefix = words[0].takeIf { p -> p.length == PREFIX && p.all { it in 'A'..'Z' || it in '0'..'9' } } ?: return@mapNotNull null
                val devices = words.drop(1).map { NAMES[it] ?: return@mapNotNull null }
                prefix to devices.distinct()
            }.toMap(),
        )

        /** Reads the app's table into [current], once; a table that cannot be read leaves [EMPTY], logged. */
        fun load(assets: AssetManager): WiiGames = load { assets.open(ASSET) }

        /** [load] from what [open] reads. */
        @Synchronized
        fun load(open: () -> InputStream): WiiGames {
            if (current !== EMPTY) return current
            return runCatching { parse(open().bufferedReader().use { it.readText() }) }
                .onFailure { Log.w(TAG, "the Wii games' controllers could not be read", it) }
                .getOrDefault(EMPTY)
                .also { current = it }
        }

        /** What a game sees of [device]: its extension, the two ways of holding the remote alone being one. */
        private fun extension(device: String): String = if (device == WiiController.SIDEWAYS) WiiController.REMOTE else device
    }
}
