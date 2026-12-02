package com.openemux.mobile.data

import android.util.Log
import com.retroarch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

/** A GET written to [out] as it arrives; [onProgress] gets the bytes so far and the total (0 while unknown). */
fun interface CoreFetch {
    /** Throws an [IOException]: an [HttpError] for an answer other than 200. */
    suspend fun fetch(url: String, out: OutputStream, onProgress: (bytes: Long, total: Long) -> Unit)
}

/** The plain [HttpURLConnection] GET, cancellable between chunks. */
object UrlCoreFetch : CoreFetch {
    override suspend fun fetch(url: String, out: OutputStream, onProgress: (Long, Long) -> Unit) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "OpenEmux")
        try {
            if (conn.responseCode != 200) throw HttpError(conn.responseCode)
            val total = conn.contentLengthLong.coerceAtLeast(0)
            var read = 0L
            var shown = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    // A launch cancelled from the overlay stops here, between chunks.
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    if (read - shown > 256 * 1024) { shown = read; onProgress(read, total) }
                }
            }
            onProgress(read, total)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * The cores OpenEmux builds itself (guilhermefeitosa66/openemux-cores, issue 1030): today PokeDaisy's. The Android
 * twin of the desktop's `extra_cores.py`. A core is downloaded only when it is chosen or launched, from the latest
 * release, and installed only when its file and its `.info` both match the SHA-256 the release's `manifest.json`
 * gives; a mismatch leaves nothing behind. What was installed is recorded, so [updateInstalled] replaces a core the
 * release has rebuilt.
 */
class ExtraCores(
    private val paths: Paths,
    private val abi: String?,
    private val fetch: CoreFetch = UrlCoreFetch,
    private val base: String = BASE,
) {
    /** One `cores[]` entry of the manifest: the build of [core] (a stem) for [os] / [arch], released as [asset]. */
    data class Entry(val core: String, val os: String, val arch: String, val asset: String, val sha256: String)

    data class Asset(val asset: String, val sha256: String)

    data class Manifest(val release: String, val cores: List<Entry>, val info: Map<String, Asset>) {
        /** The build of [stem] for Android on [abi], if the release has one. */
        fun entryFor(stem: String, abi: String): Entry? = cores.firstOrNull { it.core == stem && it.os == OS && it.arch == abi }
    }

    /** A download that arrived but is not what the manifest says. */
    class MismatchException(name: String) : IOException("$name does not match its SHA-256")

    private val record = File(paths.cores, RECORD)

    /** One install of a given core at a time: a pick and a launch asking for it share it. */
    private val locks = mutableMapOf<String, Mutex>()

    private fun lockFor(id: String) = synchronized(locks) { locks.getOrPut(id) { Mutex() } }

    /** The latest release's manifest; an [IOException] when it cannot be fetched or read. */
    suspend fun manifest(): Manifest = withContext(Dispatchers.IO) {
        val out = ByteArrayOutputStream()
        fetch.fetch("$base/releases/latest/download/manifest.json", out) { _, _ -> }
        parse(out.toString(Charsets.UTF_8.name()))
    }

    /**
     * Downloads, verifies and installs [core]; [onProgress] follows the core's own file. Throws a
     * [Setup.SetupException] with the words for what went wrong. A core already on the device is left alone, also
     * when another caller installed it while this one waited for its turn.
     */
    suspend fun install(core: CoreDef, onProgress: (bytes: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        val abi = abi ?: throw Setup.SetupException(R.string.data_setup_unsupported, core.name, "", IOException("unsupported ABI"))
        lockFor(core.id).withLock {
            if (File(paths.cores, core.fileName).let { it.isFile && it.length() > 0 }) return@withLock
            try {
                val manifest = manifest()
                val entry = manifest.entryFor(core.stem, abi)
                    ?: throw Setup.SetupException(R.string.data_setup_unavailable, core.name, abi, IOException("no ${core.stem} for $abi"))
                installEntry(core, manifest, entry, onProgress)
            } catch (e: Setup.SetupException) {
                throw e
            } catch (e: IOException) {
                throw downloadFailure(e, core.name, R.string.data_setup_http_cores)
            }
        }
    }

    /**
     * Replaces each recorded core whose build the latest release has changed (start-up, quiet): a core that can no
     * longer be fetched stays as it is. Returns how many were replaced.
     */
    suspend fun updateInstalled(): Int = withContext(Dispatchers.IO) {
        val abi = abi ?: return@withContext 0
        val installed = readRecord().filterKeys { id -> File(paths.cores, "${id}_libretro_android.so").length() > 0 }
        if (installed.isEmpty()) return@withContext 0
        val manifest = try {
            manifest()
        } catch (e: IOException) {
            Log.w(TAG, "extra cores not checked for updates", e)
            return@withContext 0
        }
        var replaced = 0
        for ((id, sha) in installed) {
            val core = CORES.firstOrNull { it.id == id } ?: continue
            val entry = manifest.entryFor(core.stem, abi) ?: continue
            if (entry.sha256 == sha) continue
            try {
                lockFor(id).withLock { installEntry(core, manifest, entry) { _, _ -> } }
                replaced++
            } catch (e: IOException) {
                Log.w(TAG, "${core.stem} not updated", e)
            }
        }
        replaced
    }

    /** Whether any core of this source was installed, so start-up checks for updates only then. */
    fun anyInstalled(): Boolean = readRecord().isNotEmpty()

    private suspend fun installEntry(core: CoreDef, manifest: Manifest, entry: Entry, onProgress: (Long, Long) -> Unit) {
        val asset = "$base/releases/download/${manifest.release}"
        val coreFile = File(paths.cores, core.fileName)
        val coreStaged = download("$asset/${entry.asset}", coreFile, entry.sha256, core.name, onProgress)
        try {
            // The .info names the core in RetroArch and in Share nearby: verified as well, before either goes in.
            val info = manifest.info[core.stem]
            val infoFile = File(paths.info, "${core.stem}.info")
            val infoStaged = info?.let { download("$asset/${it.asset}", infoFile, it.sha256, core.name) { _, _ -> } }
            if (infoStaged != null && !infoStaged.renameTo(infoFile)) {
                infoStaged.delete()
                throw IOException("could not write ${infoFile.name}")
            }
            if (!coreStaged.renameTo(coreFile)) throw IOException("could not write ${coreFile.name}")
        } finally {
            coreStaged.delete()
        }
        writeRecord(readRecord() + (core.id to entry.sha256))
    }

    /** [url] into a file of its own beside [target], checked against [sha256]; the caller moves it into place. */
    private suspend fun download(url: String, target: File, sha256: String, name: String, onProgress: (Long, Long) -> Unit): File {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            part.outputStream().use { out ->
                fetch.fetch(url, DigestStream(out, digest), onProgress)
            }
            if (hex(digest.digest()) != sha256.lowercase()) throw MismatchException(name)
            return part
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    private fun readRecord(): Map<String, String> = try {
        val cores = JSONObject(record.readText()).optJSONObject("cores") ?: JSONObject()
        cores.keys().asSequence().mapNotNull { id -> cores.optJSONObject(id)?.optString("sha256")?.takeIf { it.isNotEmpty() }?.let { id to it } }.toMap()
    } catch (_: IOException) {
        emptyMap()
    } catch (_: JSONException) {
        emptyMap()
    }

    private fun writeRecord(cores: Map<String, String>) {
        val json = JSONObject().put("version", 1).put("cores", JSONObject().apply { cores.forEach { (id, sha) -> put(id, JSONObject().put("sha256", sha)) } })
        record.parentFile?.mkdirs()
        val part = File(record.path + ".part")
        part.writeText(json.toString(2))
        if (!part.renameTo(record)) part.delete()
    }

    private class DigestStream(private val out: OutputStream, private val digest: MessageDigest) : OutputStream() {
        override fun write(b: Int) { out.write(b); digest.update(b.toByte()) }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); digest.update(b, off, len) }
        override fun flush() = out.flush()
    }

    companion object {
        const val BASE = "https://github.com/guilhermefeitosa66/openemux-cores"
        const val OS = "android"
        const val RECORD = "extra-cores.json"
        private const val TAG = "OpenEmuxExtraCores"
        private const val SCHEMA = 1

        /** Every core of this source the consoles offer. */
        val CORES: List<CoreDef> get() = Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.OPENEMUX_CORES }.distinctBy { it.id }

        /** Reads a manifest; refuses another schema or one missing what an install needs. */
        fun parse(text: String): Manifest {
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw IOException("manifest is not JSON", e)
            }
            if (json.optInt("schema", -1) != SCHEMA) throw IOException("manifest schema ${json.opt("schema")} is not $SCHEMA")
            val release = json.optString("release").takeIf { it.isNotEmpty() } ?: throw IOException("manifest has no release")
            val cores = json.optJSONArray("cores") ?: throw IOException("manifest has no cores")
            val info = json.optJSONObject("info") ?: throw IOException("manifest has no info")
            val entries = (0 until cores.length()).mapNotNull { i ->
                val c = cores.optJSONObject(i) ?: return@mapNotNull null
                val asset = c.optString("asset")
                val sha = c.optString("sha256")
                if (asset.isEmpty() || sha.isEmpty() || '/' in asset) null
                else Entry(c.optString("core"), c.optString("os"), c.optString("arch"), asset, sha.lowercase())
            }
            val assets = info.keys().asSequence().mapNotNull { stem ->
                val a = info.optJSONObject(stem) ?: return@mapNotNull null
                val asset = a.optString("asset")
                val sha = a.optString("sha256")
                if (asset.isEmpty() || sha.isEmpty() || '/' in asset) null else stem to Asset(asset, sha.lowercase())
            }.toMap()
            return Manifest(release, entries, assets)
        }

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}
