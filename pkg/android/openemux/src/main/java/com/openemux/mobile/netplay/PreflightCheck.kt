package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Rom
import com.openemux.mobile.share.CoreIdentity
import com.openemux.mobile.share.HashCache
import java.io.File
import java.security.MessageDigest

/** What the other phone's answer means for this one (issue 1076): a game to start, or why not. */
sealed interface PreflightResult {
    /** The same file and the same emulator: start [rom] with [core], connected to the host. */
    data class Ready(val rom: Rom, val core: CoreDef, val info: HostInfo) : PreflightResult
    /** The host plays something this app never plays together (a newer app, a different console list). */
    data class NotAllowed(val info: HostInfo) : PreflightResult
    /** Joining from [wanted]'s page (issue 1104), while the host plays another file. */
    data class OtherGame(val info: HostInfo, val wanted: Rom) : PreflightResult
    /** No file in the library is the exact same as the host's. */
    data class NoGame(val info: HostInfo) : PreflightResult
    /** The host's emulator is not one this phone has. */
    data class OtherCore(val info: HostInfo) : PreflightResult
    /** Same emulator, another version: [mine] here. */
    data class OtherVersion(val info: HostInfo, val mine: String) : PreflightResult
}

/**
 * Decides whether this phone can join the host's game, from its [HostInfo]: the console and the core must be ones
 * that play together, a ROM of the library must have the host's SHA-256 (files of another size are never read), and
 * the core must be the same by `corename` and `display_version`. [identity] reads an installed core's `.info`; the
 * core comes down first ([ensureCore]) when the phone knows it but never downloaded it.
 */
class PreflightCheck(
    private val roms: () -> List<Rom>,
    private val sha256: (File) -> String?,
    private val installed: (CoreDef) -> Boolean,
    private val ensureCore: suspend (CoreDef) -> Unit,
    private val identity: (CoreDef) -> CoreIdentity,
) {
    /**
     * [wanted] is the game the join started from (issue 1104): its own file must be the host's, else [PreflightResult.OtherGame]
     * (or [PreflightResult.NoGame] when no file of the library is the host's);
     * without it, any file of the library that is the host's will do.
     */
    suspend fun check(info: HostInfo, wanted: Rom? = null): PreflightResult {
        val console = Console.entries.firstOrNull { it.id == info.console } ?: return PreflightResult.NotAllowed(info)
        if (!Netplay.allowed(console, info.core)) return PreflightResult.NotAllowed(info)
        fun inLibrary() = roms().filter { it.console == console && it.file.length() == info.size }
            .firstOrNull { sha256(it.file) == info.sha256 }
        val rom = if (wanted != null) {
            wanted.takeIf { it.console == console && it.file.length() == info.size && sha256(it.file) == info.sha256 }
                // "Open it in your library" only when the library has it; else the host's game is missing here.
                ?: return if (inLibrary() != null) PreflightResult.OtherGame(info, wanted) else PreflightResult.NoGame(info)
        } else {
            inLibrary() ?: return PreflightResult.NoGame(info)
        }
        val core = console.cores.firstOrNull { it.id == info.core } ?: return PreflightResult.OtherCore(info)
        if (!installed(core)) ensureCore(core)
        val mine = identity(core)
        if (mine.corename != info.corename) return PreflightResult.OtherCore(info)
        if (mine.version != info.version) return PreflightResult.OtherVersion(info, mine.version)
        return PreflightResult.Ready(rom, core, info)
    }
}

/** A file's SHA-256, remembered by path, size and time in Share nearby's [HashCache], or null when it cannot be read. */
class RomHashes(private val cache: HashCache) {
    fun sha256(file: File): String? {
        val size = file.length()
        val mtime = file.lastModified()
        cache.lookup(file.path, size, mtime)?.let { return it }
        val hash = runCatching { fileSha256(file) }.getOrNull() ?: return null
        cache.put(file.path, size, mtime, hash)
        runCatching { cache.save() }
        return hash
    }
}

fun fileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().toHex()
}
