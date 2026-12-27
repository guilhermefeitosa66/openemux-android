package com.openemux.mobile.data.carryover

import com.openemux.mobile.data.Console

/** ES-DE's system folder names (`gamelists/<system>/`), by console (issue 1179). Regional variants go to the same one. */
internal object EsDeSystems {
    private val SYSTEMS: Map<String, Console> = mapOf(
        Console.A2600 to listOf("atari2600"),
        Console.A5200 to listOf("atari5200"),
        Console.A7800 to listOf("atari7800"),
        Console.LYNX to listOf("atarilynx", "lynx"),
        Console.CV to listOf("colecovision", "coleco"),
        Console.FDS to listOf("fds"),
        Console.FC to listOf("nes", "famicom"),
        Console.GB to listOf("gb"),
        Console.GBC to listOf("gbc"),
        Console.GBA to listOf("gba"),
        Console.POKEMINI to listOf("pokemini"),
        Console.GG to listOf("gamegear"),
        Console.INTV to listOf("intellivision"),
        Console.NGP to listOf("ngp", "ngpc"),
        Console.N64 to listOf("n64"),
        Console.NDS to listOf("nds"),
        Console.N3DS to listOf("n3ds"),
        Console.GC to listOf("gc", "gamecube"),
        Console.WII to listOf("wii"),
        Console.O2 to listOf("odyssey2", "videopac"),
        Console.SG1000 to listOf("sg-1000", "sg1000"),
        Console.S32X to listOf("sega32x", "sega32xjp", "sega32xna"),
        Console.MCD to listOf("segacd", "megacd", "megacdjp"),
        Console.MD to listOf("genesis", "megadrive", "megadrivejp"),
        Console.SMS to listOf("mastersystem", "markiii"),
        Console.SATURN to listOf("saturn", "saturnjp"),
        Console.DC to listOf("dreamcast"),
        Console.PS to listOf("psx"),
        Console.PS2 to listOf("ps2"),
        Console.PSP to listOf("psp"),
        Console.SFC to listOf("snes", "sfc", "snesna"),
        Console.PCE to listOf("pcengine", "tg16"),
        Console.PCECD to listOf("pcenginecd", "tg-cd"),
        Console.VECTREX to listOf("vectrex"),
        Console.VB to listOf("virtualboy"),
        Console.WS to listOf("wonderswan", "wonderswancolor"),
        Console.ARCADE to listOf("arcade", "mame", "fbneo", "neogeo", "cps1", "cps2", "cps3"),
    ).flatMap { (console, names) -> names.map { it to console } }.toMap()

    /** The console an ES-DE system folder holds; null for a system this app does not have. */
    fun consoleOf(folder: String?): Console? = folder?.trim()?.lowercase()?.let { SYSTEMS[it] }

    /** Every console has a name here: a test keeps it so when a console is added. */
    val consoles: Set<Console> get() = SYSTEMS.values.toSet()
}
