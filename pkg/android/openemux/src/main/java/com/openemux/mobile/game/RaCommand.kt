package com.openemux.mobile.game

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

object GameExtras {
    const val TITLE = "OE_TITLE"
    const val CONSOLE = "OE_CONSOLE"
    const val CART = "OE_CART"
    const val STATES_DIR = "OE_STATES_DIR"
    const val ROM_BASE = "OE_ROM_BASE"
    const val PLAYTIME = "OE_PLAYTIME"
    const val SHADERS_DIR = "OE_SHADERS_DIR"
    const val SHADER = "OE_SHADER"
    const val CORE_NAME = "OE_CORE_NAME"
    const val LOAD_SLOT = "OE_LOAD_SLOT"
    const val HARDCORE = "OE_HARDCORE"
    const val LAUNCH_DIR = "OE_LAUNCH_DIR"
    const val SKIN_SIZE = "OE_SKIN_SIZE"
    const val SKINS_BASE = "OE_SKINS_BASE"
    const val CORE_ID = "OE_CORE_ID"
    /** The core id the skin's binds follow: [CORE_ID], or a device of it (the Wii Remote's, WiiController.skinCore). */
    const val SKIN_CORE = "OE_SKIN_CORE"
    /** A Wii game's id (WiiController.gameId), for Automatic in the controller sheet (issue 1519); absent when unread. */
    const val WII_GAME_ID = "OE_WII_GAME_ID"
    /** The Controller choice a Wii game plays with (a device or Automatic), its own or the console's. */
    const val WII_CHOICE = "OE_WII_CHOICE"
    /** The folder the Wii controller picked in game is dropped into for the library (WiiControllerPicks). */
    const val WII_PICKS = "OE_WII_PICKS"
    /** The library key of the ROM running, which a shader picked in game is saved for. */
    const val ROM_KEY = "OE_ROM_KEY"
    /** The folder a shader picked in game is dropped into for the library (ShaderPicks). */
    const val SHADER_PICKS = "OE_SHADER_PICKS"
    /** The console's SkinVariant id, so a redraw in game uses the skin the launch did. */
    const val SKIN_VARIANT = "OE_SKIN_VARIANT"
    /** The player's skin the console plays with (SkinStore.ref), absent for the bundled one (issue 782). */
    const val SKIN_CUSTOM = "OE_SKIN_CUSTOM"
    /** The folder a skin picked in game is dropped into for the library (SkinPicks). */
    const val SKIN_PICKS = "OE_SKIN_PICKS"
    /** Whether the game starts with anchor mode on (issue 841), as the console's settings have it. */
    const val ANCHOR = "OE_ANCHOR"
    /** The folder anchor mode turned on or off in game is dropped into for the library (AnchorPicks). */
    const val ANCHOR_PICKS = "OE_ANCHOR_PICKS"
    /** The controller combination that pauses (PauseComboPref), for the one-time hint in game (issue 924). */
    const val PAUSE_COMBO = "OE_PAUSE_COMBO"
    /** The folder of the skin the game opens with: a kept one (SkinCache, issue 917), no longer under the launch folder. */
    const val SKIN_DIR = "OE_SKIN_DIR"
    /** A game together (issue 1076): "host" or "client" (NetplayRole), absent otherwise. */
    const val NETPLAY_ROLE = "OE_NETPLAY_ROLE"
    /** The session's one-time code (NetplayCode), the key of the app's channel to the other phone. */
    const val NETPLAY_CODE = "OE_NETPLAY_CODE"
    /** The netplay port; the app's channel is the next one. */
    const val NETPLAY_PORT = "OE_NETPLAY_PORT"
    /** Host: the address the other player types, for the waiting panel. Player 2: the host's address. */
    const val NETPLAY_ADDRESS = "OE_NETPLAY_ADDRESS"
    /** Host: what the play-together check offers the joiner (Offer, as JSON). */
    const val NETPLAY_INFO = "OE_NETPLAY_INFO"
    /**
     * Host over the internet (issue 1278): the check already passed in the app, through libretro's relay, so the game
     * hosts at once, with no waiting panel and no check of its own. Absent on a local network.
     */
    const val NETPLAY_INTERNET = "OE_NETPLAY_INTERNET"
    /** Host over the internet: the name the joiner gave in the check, for the log watcher's intruder test. */
    const val NETPLAY_PEER = "OE_NETPLAY_PEER"
    /** The starting points' folder (issue 1261), where the pause sheet pins a state. */
    const val POINTS_DIR = "OE_POINTS_DIR"
    /** The game's own graphics values (issue 1531), as [com.openemux.mobile.data.GraphicsExtras] encodes them; absent where it has none. */
    const val GRAPHICS = "OE_GRAPHICS"
    /** The console's graphics values under the game's, for the Graphics page's "Console default". */
    const val GRAPHICS_CONSOLE = "OE_GRAPHICS_CONSOLE"
    /** The folder a graphics setting changed in game is dropped into for the library (GraphicsPicks). */
    const val GRAPHICS_PICKS = "OE_GRAPHICS_PICKS"
    /** Whether RetroAchievements is on for the session: *Find the best settings* is not offered then. */
    const val ACHIEVEMENTS = "OE_ACHIEVEMENTS"
    /** Whether the session can quit and come back where it was (an auto state, not hardcore or a starting point). */
    const val RESUMABLE = "OE_RESUMABLE"
}

/**
 * Talks to the running engine through RetroArch's network command
 * interface (network_cmd_enable), which the engine polls on its own
 * thread every frame, paused or not. Call from a background thread.
 */
object RaCommand {
    private const val PORT = 55355
    // The engine binds IPv4 only; getLoopbackAddress() may be ::1.
    private val host: InetAddress by lazy { InetAddress.getByName("127.0.0.1") }

    fun send(command: String) {
        runCatching {
            DatagramSocket().use { socket ->
                val data = command.toByteArray()
                socket.send(DatagramPacket(data, data.size, host, PORT))
            }
        }
    }

    fun ask(command: String, timeoutMs: Int = 400): String? = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val data = command.toByteArray()
            socket.send(DatagramPacket(data, data.size, host, PORT))
            val buffer = ByteArray(4096)
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
                String(packet.data, 0, packet.length).trim()
            } catch (_: SocketTimeoutException) {
                null
            }
        }
    }.getOrNull()

    // The reply is "GET_STATUS <PAUSED|PLAYING> <system>,<file>": match the state word, not a file name that holds it.
    fun isPaused(): Boolean = ask("GET_STATUS")?.startsWith("GET_STATUS PAUSED") == true

    /** True only on a reply saying the content runs: no reply (a timeout) is not taken as running. */
    fun isPlaying(): Boolean = ask("GET_STATUS")?.startsWith("GET_STATUS PLAYING") == true

    /** Content is up, playing or paused; no reply is not taken as running. */
    fun isRunning(timeoutMs: Int = 400): Boolean = ask("GET_STATUS", timeoutMs)
        ?.let { it.startsWith("GET_STATUS PLAYING") || it.startsWith("GET_STATUS PAUSED") } == true

    /** True from a restart's command until the engine has paused again after it. */
    @Volatile private var restarting = false

    fun resume() {
        // A sheet closed during a restart lands here too: the frames the reset plays read as playing.
        while (restarting) Thread.sleep(30)
        if (isPaused()) send("PAUSE_TOGGLE")
    }

    /**
     * Restarts the content and answers the engine's reply. Reset while paused, the engine plays 8 frames to blank the
     * picture and pauses again: asked in between, [resume] finds it playing, sends nothing, and the game then stays
     * paused on black. So this returns, and [resume] goes on, only once it has paused.
     */
    fun restart(): String? {
        restarting = true
        try {
            return ask(RESTART_COMMAND, 3000).also { if (!replyFailed(it)) awaitPaused(3000) }
        } finally {
            restarting = false
        }
    }

    /** Waits for the content to be paused, for [timeoutMs] at most. */
    private fun awaitPaused(timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isPaused()) return
            Thread.sleep(30)
        }
    }
}
