package com.openemux.mobile.netplay

/**
 * The engine settings every session forces, host and player 2 alike (issue 1076). RetroArch announces a hosted game
 * to its public lobby by default, with the game's name and the nickname, over plain HTTP: a session here never does.
 * One connection, no password (the play-together check is the gate, issue 1285: a stock RetroArch on a desktop would
 * answer one with its own dialog), no relay, no port opening on the router, and the features netplay
 * cannot keep in step (rewind, run-ahead, a state loaded at start, RetroAchievements) off.
 */
object NetplayConfig {
    fun keys(port: Int, nickname: String): Map<String, String> = linkedMapOf(
        "netplay_public_announce" to "false",
        "netplay_password" to "",
        "netplay_spectate_password" to "",
        "netplay_max_connections" to "1",
        "netplay_max_ping" to "0",
        "netplay_use_mitm_server" to "false",
        "netplay_nat_traversal" to "false",
        "netplay_ip_port" to port.toString(),
        "netplay_allow_pausing" to "false",
        "netplay_start_as_spectator" to "false",
        "netplay_allow_slaves" to "false",
        "netplay_nickname" to nickname(nickname),
        // Shown in the app's own words instead (issue 1076); the engine's notices stay as they were.
        "notification_show_netplay_extra" to "false",
        "rewind_enable" to "false",
        "run_ahead_enabled" to "false",
        "preemptive_frames_enable" to "false",
        "savestate_auto_load" to "false",
        // The game's own Resume point stays the solo one: a session never overwrites it.
        "savestate_auto_save" to "false",
        // Battery saves reach the disk every 10 s: a phone sent to the background leaves at once (QUITFOCUS).
        "autosave_interval" to "10",
        "cheevos_enable" to "false",
        // The joiner reads the engine's log for a failed connection (NetplayLog): its lines must be in English.
        "user_language" to "0",
    )

    /** RetroArch's nicknames are 32 bytes: the device name, cut, without the characters its config cannot hold. */
    fun nickname(name: String): String {
        val clean = name.filter { it >= ' ' && it != '"' && it != '\\' }.trim()
        val cut = StringBuilder()
        for (c in clean) {
            if ((cut.toString() + c).toByteArray().size > 31) break
            cut.append(c)
        }
        return cut.toString().ifEmpty { "OpenEmux" }
    }
}
