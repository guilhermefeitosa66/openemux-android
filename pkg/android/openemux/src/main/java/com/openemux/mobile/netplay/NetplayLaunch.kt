package com.openemux.mobile.netplay

import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.launch.HARDCORE_UNBOUND_KEYS
import java.io.File

/** A game started to play together (issue 1076): hosting it, or joining the host the play-together check approved. */
sealed interface NetplayLaunch {
    val code: String
    val role: NetplayRole

    /**
     * Host: [address] is what the other player types, shown on the waiting panel. [internet] (issue 1278): the joiner
     * [peer] already passed the check through libretro's relay, and the game hosts at once.
     */
    data class Host(override val code: String, val address: String, val internet: Boolean = false, val peer: String = "") : NetplayLaunch {
        override val role get() = NetplayRole.HOST
    }

    /** Join the host at [address] (its RetroArch port, the check's `go`) with [core], the one [offer] named. */
    data class Join(override val code: String, val address: NetplayAddress, val core: CoreDef, val offer: Offer) : NetplayLaunch {
        override val role get() = NetplayRole.CLIENT
    }

    /**
     * The engine settings of the session, over the game's own: the private session ([NetplayConfig]), the speed
     * hotkeys unbound as in hardcore (netplay cannot keep them in step), and for player 2 the load hotkey too: the
     * host refuses a state loaded by player 2 and drops that player.
     */
    fun configKeys(port: Int, nickname: String): Map<String, String> = buildMap {
        putAll(NetplayConfig.keys(port, nickname))
        HARDCORE_UNBOUND_KEYS.forEach { put(it, "nul") }
        put("input_rewind", "nul")
        if (role == NetplayRole.CLIENT) put("input_load_state", "nul")
    }
}

/**
 * Player 2's copy of the skin (issue 1076): the strip's Load key presses nothing, since loading a state there would
 * drop that player from the host's game. The skin's own files stay as they are (a kept skin serves later games).
 */
object NetplaySkin {
    private val LOAD_DESC = Regex("""(_desc\d+ = ")load_state,""")

    /** [cfg] with every Load key's bind turned into a key that presses nothing. */
    fun withoutLoad(cfg: String): String = LOAD_DESC.replace(cfg) { it.groupValues[1] + "nul," }

    /** Copies the skin folder [from] to [to], every `.cfg` in it without Load; answers [cfg]'s copy. */
    fun copyWithoutLoad(from: File, to: File, cfg: File): File {
        to.deleteRecursively()
        from.copyRecursively(to, overwrite = true)
        patchWithoutLoad(to)
        return File(to, cfg.relativeTo(from).path)
    }

    /** Every `.cfg` under [dir] without Load, in place: a skin redrawn in game for player 2. */
    fun patchWithoutLoad(dir: File) {
        dir.walkTopDown().filter { it.isFile && it.extension == "cfg" }.forEach { f ->
            val text = f.readText()
            val patched = withoutLoad(text)
            if (patched != text) f.writeText(patched)
        }
    }
}
