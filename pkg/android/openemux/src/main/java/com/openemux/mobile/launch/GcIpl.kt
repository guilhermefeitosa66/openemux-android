package com.openemux.mobile.launch

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.biosFilesIn
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * The GameCube IPL for Dolphin (issue 1174). The BIOS sheet imports `IPL.bin` into the system folder, but Dolphin's
 * libretro core never looks there: it wants `<system>/dolphin-emu/Sys/GC/<USA|EUR|JAP>/IPL.bin` (or the same under
 * `<saves>/User/GC/`), in the folder of the region of the disc it boots, and it skips the IPL anyway unless its
 * "Skip GameCube BIOS" option is off. With no file for the disc's region it boots without one, as it always has.
 *
 * So a GameCube launch copies the imported dump into the folders of its own region, found from its CRC32, removes
 * it from the others (a dump replaced or deleted leaves nothing behind), and turns the option off when a copy is in
 * place. The `Sys/GC` region folders are in OpenEmux's own system folder and are OpenEmux's: Dolphin's other system
 * files beside them, and a `User/GC` IPL put there by hand, are never touched. A copy, not a link: the app's
 * external storage takes neither kind. No Android types, so plain JUnit tests it.
 */
object GcIpl {
    /** The core whose IPL this is. */
    const val CORE = "dolphin"

    /** Dolphin's core option; its default, "enabled", never boots the IPL. */
    const val SKIP_OPTION = "dolphin_skip_gc_bios"

    /** The region folders Dolphin looks in for a GameCube disc (BootManager.cpp). */
    val FOLDERS = listOf("USA", "EUR", "JAP")

    /** Dolphin hashes the first 2 MiB, the size of the official IPLs. */
    const val HASHED_BYTES = 2 * 1024 * 1024

    private val NTSC = setOf("USA", "JAP")

    /**
     * Redump's CRC32 of each known IPL (Dolphin's Core/Boot/Boot.cpp, Load_BS2), to the folders it serves. An NTSC
     * dump is the same on a USA and a Japanese console; the Brazilian MPAL one runs NTSC-U games. The Triforce
     * arcade IPL is not a GameCube's, and an unknown dump is not used.
     */
    val KNOWN: Map<Long, Set<String>> = mapOf(
        0x6DAC1F2AL to NTSC, // NTSC 1.0
        0xD5E6FEEAL to NTSC, // NTSC 1.1
        0xD235E3F9L to NTSC, // NTSC 1.2 (DOL-001)
        0x86573808L to NTSC, // NTSC 1.2 (DOL-101)
        0x667D0B64L to setOf("USA"), // MPAL 1.1 (Brazil)
        0x4F319F43L to setOf("EUR"), // PAL 1.0
        0xAD1B7F16L to setOf("EUR"), // PAL 1.2
    )

    /** What a launch found: the imported dump's CRC32 (null with none imported) and the folders it is in now. */
    data class Sync(val crc: Long?, val folders: Set<String>)

    /** Where Dolphin finds the IPL of [folder] under [systemDir]. */
    fun target(systemDir: File, folder: String) = File(systemDir, "dolphin-emu/Sys/GC/$folder/IPL.bin")

    /** The CRC32 of [file]'s first [HASHED_BYTES], as Dolphin computes it. */
    fun crc(file: File): Long {
        val crc = CRC32()
        val buffer = ByteArray(64 * 1024)
        var left = HASHED_BYTES
        file.inputStream().use { input ->
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, left))
                if (n < 0) break
                crc.update(buffer, 0, n)
                left -= n
            }
        }
        return crc.value
    }

    /** Puts the IPL imported into [systemDir] where Dolphin looks for it, and takes it out of every other region. */
    fun sync(systemDir: File): Sync {
        val ipl = biosFilesIn(systemDir, Console.GC).firstOrNull()?.second
        val crc = ipl?.let(::crc)
        val wanted = crc?.let { KNOWN[it] }.orEmpty()
        for (folder in FOLDERS) {
            val target = target(systemDir, folder)
            if (folder in wanted) copyIfChanged(ipl!!, target) else if (target.isFile) target.delete()
        }
        return Sync(crc, wanted)
    }

    /**
     * The lines a GameCube launch with Dolphin adds to `core-options.cfg`: the IPL turned on when a copy of it is in
     * place, nothing otherwise. A copy that cannot be made leaves the launch as it was before (no IPL). [log] says
     * what was found; [place] is [sync], replaced in the tests.
     */
    fun launchOptions(systemDir: File, log: (String) -> Unit = {}, place: (File) -> Sync = ::sync): String {
        val sync = try {
            place(systemDir)
        } catch (e: IOException) {
            log("IPL not placed: ${e.message ?: e.javaClass.simpleName}")
            return ""
        } catch (e: SecurityException) {
            log("IPL not placed: ${e.message ?: e.javaClass.simpleName}")
            return ""
        }
        log(
            when {
                sync.crc == null -> "no IPL imported"
                sync.folders.isEmpty() -> "IPL.bin is not a known dump (CRC32 %08x), not used".format(sync.crc)
                else -> "IPL in dolphin-emu/Sys/GC/${sync.folders.sorted().joinToString(", ")}"
            },
        )
        return if (sync.folders.isEmpty()) "" else "$SKIP_OPTION = \"disabled\"\n"
    }

    /** Writes [source] over [target] through a `.part` file, unless [target] already holds the same bytes. */
    private fun copyIfChanged(source: File, target: File) {
        if (target.isFile && target.length() == source.length() && target.readBytes().contentEquals(source.readBytes())) return
        target.parentFile!!.mkdirs()
        val part = File(target.path + ".part")
        source.copyTo(part, overwrite = true)
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("could not write ${target.path}")
        }
    }
}
