package com.openemux.mobile.netplay

import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Rom
import com.openemux.mobile.share.CoreIdentity
import com.openemux.mobile.share.HashCache
import java.io.File
import java.security.MessageDigest

/**
 * The joiner's verdict on the host's [Offer] (issue 1285, the protocol's section 7): its [status], and for a game it
 * can start, [rom] and [core]. [core] is also set when only the version differs, [mine] being this phone's version;
 * a core this phone never plays together leaves it null.
 */
data class Verdict(
    val status: JoinStatus,
    val rom: Rom? = null,
    val core: CoreDef? = null,
    val mine: String = "",
    /** Why the core could not be downloaded, when that is what made it missing. */
    val failure: Exception? = null,
)

/**
 * Decides whether this phone can join the host's game, in the protocol's order: the very same file in the library
 * (files of another size are never read), the game the join started from, the host's core mapped to this phone's
 * own file of the same stem (fetched first when the phone knows it but never downloaded it), then the same `.info`
 * `corename` and `display_version`, unknown counting as empty.
 */
class OfferJudge(
    private val roms: () -> List<Rom>,
    private val sha256: (File) -> String?,
    private val installed: (CoreDef) -> Boolean,
    private val ensureCore: suspend (CoreDef) -> Unit,
    private val identity: (CoreDef) -> CoreIdentity,
) {
    /** [wanted] is the game the join started from (issue 1104): searched first, and the only one that may match. */
    suspend fun judge(offer: Offer, wanted: Rom? = null): Verdict {
        val console = Netplay.console(offer.console)?.takeIf(Netplay::offered) ?: return Verdict(JoinStatus.MISSING_GAME)
        val ofConsole = roms().filter { it.console == console && it.key != wanted?.key }
        val candidates = if (wanted?.console == console) listOf(wanted) + ofConsole else ofConsole
        val rom = candidates.firstOrNull { it.file.length() == offer.size && sha256(it.file)?.lowercase() == offer.sha256 }
            ?: return Verdict(if (candidates.any { sameTitle(it, offer.title) }) JoinStatus.DIFFERENT_GAME else JoinStatus.MISSING_GAME)
        if (wanted != null && rom.key != wanted.key) return Verdict(JoinStatus.OTHER_GAME, rom)
        val core = Netplay.coreFor(console, offer.coreFile) ?: return Verdict(JoinStatus.CORE_MISSING, rom)
        var failure: Exception? = null
        if (!installed(core)) {
            try {
                ensureCore(core)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A download that failed leaves the core missing, which is what the host hears; this side says why.
                failure = e
            }
        }
        if (!installed(core)) return Verdict(JoinStatus.CORE_MISSING, rom, core, failure = failure)
        val mine = identity(core)
        if (mine.corename != offer.coreName || mine.version != offer.coreVersion) return Verdict(JoinStatus.CORE_VERSION, rom, core, mine.version)
        return Verdict(JoinStatus.READY, rom, core)
    }

    companion object {
        /** Titles compared on their letters and digits only, case aside, against the game's name and its file's. */
        fun sameTitle(rom: Rom, title: String): Boolean {
            val wanted = key(title)
            return wanted.isNotEmpty() && (key(rom.title) == wanted || key(rom.file.nameWithoutExtension) == wanted)
        }

        private fun key(text: String) = text.filter(Char::isLetterOrDigit).lowercase()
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
