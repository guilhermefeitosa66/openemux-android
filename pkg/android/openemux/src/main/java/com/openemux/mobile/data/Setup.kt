package com.openemux.mobile.data

import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.retroarch.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.zip.ZipInputStream

/**
 * The emulator downloads: the cores for this device's ABI, every core's .info
 * and the system files PPSSPP and Dolphin need. Nothing gates the app on them
 * (issue 922): the core a console needs is fetched the first time one of its
 * games is launched ([ensureCore]), the info files come down on their own at
 * first run ([ensureInfo]), and "Download all emulators" ([run]) fetches the
 * rest, three at a time. What is already installed is skipped, so a retry
 * picks up where it stopped. "Update emulators" ([checkUpdates], [update], issue 1361) replaces what the buildbot
 * has rebuilt since, downloading only what changed. The shelf and a console page offer the cores of the consoles
 * that have games ([installCores], issue 1393), and the check runs at start at most once a week ([checkAtStart],
 * issue 1423), the days in between showing what it found.
 */
class Setup(
    private val paths: Paths,
    abis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty(),
    extraFetch: CoreFetch = UrlCoreFetch,
    private val http: BuildbotHttp = UrlBuildbotHttp,
    private val base: String = BUILDBOT,
    /** The online-check record (issue 1423): the weekly start-up checks and the servers' `Retry-After`. */
    private val schedule: CheckSchedule? = null,
) {
    enum class Step(@StringRes val label: Int) {
        CORES(R.string.data_setup_step_cores),
        INFO(R.string.data_setup_step_info),
        SYSTEM(R.string.data_setup_step_system),
    }

    sealed interface State {
        /** Nothing running; [missing] cores still to fetch on demand (0 once everything is on the device). */
        data class Idle(val missing: Int) : State
        /** [item] is null for an archive named after its step. */
        data class Running(val step: Step, val done: Int, val total: Int, val item: String?, val bytes: Long) : State {
            @Composable
            fun itemName(): String = item ?: stringResource(step.label)
        }
        /** [reason] takes the item's name as %1$s and [detail] as %2$s. */
        data class Failed(
            @StringRes val reason: Int,
            val step: Step,
            val done: Int,
            val total: Int,
            val item: String? = null,
            val detail: String = "",
        ) : State {
            @Composable
            fun message(): String = stringResource(reason, item ?: stringResource(step.label), detail)
        }
        /** Every emulator and its files are on the device. */
        data object Done : State
    }

    /** A download that failed, with the words for it: [reason] takes [item] as %1$s and [detail] as %2$s. */
    class SetupException(@StringRes val reason: Int, val item: String, val detail: String, cause: IOException) : IOException(cause.message, cause)

    /** One file of the buildbot newer than the device's copy: [name] null for the core info, [bytes] -1 when unknown. */
    class Update internal constructor(
        val step: Step,
        val name: String?,
        val bytes: Long,
        internal val item: Item,
        /** For a core: its file name and the CRC the buildbot's index lists for it, kept once it is installed. */
        internal val indexEntry: Pair<String, Long>? = null,
        /** For a core: its id, so a console page offers only its own cores' updates (issue 1393). */
        val coreId: String? = null,
    ) {
        override fun toString() = "Update($step, $name, $bytes)"
    }

    sealed interface UpdateCheck {
        /** Not checked yet. */
        data object Idle : UpdateCheck
        data object Checking : UpdateCheck
        /**
         * Checked: [items] newer on the server (none: everything is current), [unchecked] archives that could not be
         * compared, [updated] how many the update that just ended replaced.
         */
        data class Ready(val items: List<Update>, val unchecked: Int = 0, val updated: Int = 0) : UpdateCheck {
            val bytes get() = items.sumOf { it.bytes.coerceAtLeast(0) }
        }
        data class Running(val done: Int, val total: Int, val item: Update, val bytes: Long) : UpdateCheck
        /** [name] is null for the check itself; [reason] takes the item's name as %1$s and [detail] as %2$s. */
        data class Failed(@StringRes val reason: Int, val name: String?, val detail: String, val left: List<Update>) : UpdateCheck
    }

    /** [name] is null for an archive named after its step. */
    internal class Item(val step: Step, val name: String?, val url: String, val installed: () -> Boolean, val install: (File) -> Unit)

    private val abi = abis.firstOrNull { it in ABIS }

    /** The cores OpenEmux builds itself (PokeDaisy's), installed only when chosen (issue 1030). */
    val extra = ExtraCores(paths, abi, extraFetch, schedule = schedule)

    /** Each core's version, as its pickers show it (issue 1406); read again after every change [installed] marks. */
    val versions = CoreVersions(paths)
    private val abisNamed = abis.joinToString()
    private val marks = File(paths.internal, "setup")
    private val indexRecords = CoreIndexRecords(marks)

    /**
     * Counted off the main thread by [refresh]. Never [State.Done] from a stamp alone (issue 1393): a stamp restored
     * from another device's backup said "every emulator is on the device" on a tablet that had none.
     */
    private val _state = MutableStateFlow<State>(State.Idle(-1))
    val state: StateFlow<State> = _state.asStateFlow()

    private val _updates = MutableStateFlow<UpdateCheck>(UpdateCheck.Idle)
    val updates: StateFlow<UpdateCheck> = _updates.asStateFlow()

    private val _prompt = MutableStateFlow(false)
    /** The shelf's and the console pages' "Emulator updates available": found by the check at start, until "Not now". */
    val prompt: StateFlow<Boolean> = _prompt.asStateFlow()
    /** What the check once kept per app version (issue 1361), before it ran at every start. */
    private val checkedVersion = File(marks, "updates-checked")
    /** The cores the last download asked for, null for every emulator: what "Try again" repeats. */
    @Volatile private var lastRequest: List<CoreDef>? = null
    /** What the last check found, so an update of some of it (a console page's) leaves the rest on offer. */
    @Volatile private var lastFound: List<Update> = emptyList()

    private val _installed = MutableStateFlow(0)
    /**
     * Moves each time a core lands on the device, whoever fetched it (a launch, the console's settings, a banner,
     * an update): the banners read the files again on it (issue 1393).
     */
    val installed: StateFlow<Int> = _installed.asStateFlow()

    private fun coresChanged() {
        versions.invalidate()
        _installed.value++
    }
    /** A check and an update never run at once: one would overwrite the other's state. */
    private val updating = Mutex()
    private var checkedAt = 0L

    /** One download of a given file at a time: a launch and "Download all" asking for the same core share it. */
    private val downloads = Mutex()

    private fun coreItem(abi: String, core: CoreDef): Item {
        val target = File(paths.cores, core.fileName)
        return Item(Step.CORES, core.name, "$base/nightly/android/latest/$abi/${core.fileName}.zip", { target.length() > 0 }) { zip ->
            unzip(zip, paths.cores) { entry -> if (entry == core.fileName) entry else null }
        }
    }

    private val infoEntry: (String) -> String? = { entry -> entry.takeIf { it.endsWith(".info") && '/' !in it } }

    private val infoItem = marked("info", Step.INFO, null, "$base/assets/frontend/info.zip") { zip -> unzip(zip, paths.info, infoEntry) }

    private fun systemItem(name: String, file: String) =
        marked("system-$file", Step.SYSTEM, name, "$base/assets/system/$file.zip") { zip -> unzip(zip, paths.system) { it } }

    private fun items(abi: String): List<Item> =
        buildbotCores().map { coreItem(abi, it) } + infoItem + SYSTEM_PACKS.map { (name, file) -> systemItem(name, file) }

    /** An archive that leaves no single file to check for: a marker records it. */
    private fun marked(id: String, step: Step, name: String?, url: String, install: (File) -> Unit): Item {
        val mark = File(marks, "$id.ok")
        return Item(step, name, url, { mark.exists() }) { zip -> install(zip); mark.parentFile?.mkdirs(); mark.writeText("") }
    }

    /** Whether [core] is on the device, so a launch can start at once. */
    fun coreInstalled(core: CoreDef): Boolean = File(paths.cores, core.fileName).length() > 0

    /** Whether the core info files are on the device (the pickers' names). */
    fun infoInstalled(): Boolean = infoItem.installed()

    /** How many of the cores the consoles name are not on the device yet. */
    fun missingCores(): Int {
        val abi = abi ?: return 0
        return buildbotCores().count { !coreItem(abi, it).installed() }
    }

    /** The cores a console's banner downloads (issue 1393): its buildbot ones, but those fetched only on request. */
    fun downloadableCores(console: Console): List<CoreDef> = console.cores.filter { it.source == CoreSource.BUILDBOT && !it.onRequest }

    /** Which of [console]'s downloadable cores are not on the device; none on a device the buildbot does not build for. */
    fun missingCores(console: Console): List<CoreDef> = if (abi == null) emptyList() else downloadableCores(console).filter { !coreInstalled(it) }

    /**
     * What a console page offers to download (issue 1393): every downloadable core it lists that is missing, while the
     * console cannot play at all. Once one of its cores is there, the page offers nothing: the others are a choice.
     */
    fun coresToOffer(console: Console): List<CoreDef> =
        if (consolesWithoutEmulator(listOf(console)).isEmpty()) emptyList() else missingCores(console)

    /**
     * Those of [consoles] that cannot play at all: no core of theirs on the device, and one the buildbot has. Arcade,
     * whose only core is downloaded on request, is never among them.
     */
    fun consolesWithoutEmulator(consoles: Collection<Console>): List<Console> =
        if (abi == null) emptyList() else consoles.filter { c -> downloadableCores(c).isNotEmpty() && c.cores.none { coreInstalled(it) } }

    /**
     * Counts the cores still to fetch; [State.Done] only when every file of "Download all emulators" is on the device,
     * read from the files themselves. Nothing changes while a download runs.
     */
    fun refresh() {
        if (_state.value is State.Running) return
        val abi = abi
        _state.value = when {
            abi == null -> State.Idle(0)
            items(abi).all { it.installed() } -> State.Done
            else -> State.Idle(missingCores())
        }
    }

    /** The core info files, fetched once at first run so the pickers name the cores; quiet, logged on failure. */
    suspend fun ensureInfo() = withContext(Dispatchers.IO) {
        if (infoItem.installed()) return@withContext
        runCatching { fetch(infoItem) { _, _ -> } }
            // The info files carry each core's version: a picker already on screen shows it now (issue 1406).
            .onSuccess { coresChanged() }
            .onFailure { Log.w(TAG, "core info not fetched yet", it) }
    }

    /**
     * Replaces the PokeDaisy cores the release has rebuilt ([ExtraCores.updateInstalled], at start, quiet); one that
     * was replaced counts as a core change, so its new version shows at once (issue 1406).
     */
    suspend fun updateExtraCores() {
        if (!extra.anyInstalled()) return
        if (extra.updateInstalled() > 0) coresChanged()
    }

    /**
     * Fetches [core] if it is not on the device, with the files its emulator needs (the PSP and GameCube system
     * packs) and the info files; [onProgress] gets the bytes so far and the total (0 while unknown). Throws a
     * [SetupException] when a download fails; cancellation stops it between chunks.
     */
    suspend fun ensureCore(core: CoreDef, onProgress: (bytes: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        // A core downloaded only on request (FinalBurn Neo, issue 1146) is fetched by [installOnRequest], never here.
        if (core.onRequest && !coreInstalled(core)) throw SetupException(R.string.data_setup_on_request, core.name, "", IOException("on request"))
        install(core, onProgress)
    }

    /**
     * Downloads [core], one of those fetched only when the player asks for it ([CoreDef.onRequest]), from the
     * buildbot like any other: the console's settings call this after showing its license note.
     */
    suspend fun installOnRequest(core: CoreDef, onProgress: (bytes: Long, total: Long) -> Unit) = withContext(Dispatchers.IO) {
        install(core, onProgress)
    }

    private suspend fun install(core: CoreDef, onProgress: (bytes: Long, total: Long) -> Unit) {
        val abi = abi ?: throw SetupException(R.string.data_setup_unsupported, core.name, abisNamed, IOException("unsupported ABI"))
        if (core.source == CoreSource.OPENEMUX_CORES) {
            // Not the buildbot's: its own release, verified, with its own .info (ExtraCores).
            val had = coreInstalled(core)
            extra.install(core, onProgress)
            if (!had) coresChanged()
            return
        }
        val wanted = listOfNotNull(
            coreItem(abi, core),
            infoItem,
            SYSTEM_PACKS.firstOrNull { (name, _) -> core.id.contains(name, ignoreCase = true) }?.let { (name, file) -> systemItem(name, file) },
        )
        var fetched = false
        for (item in wanted) {
            if (item.installed()) continue
            downloads.withLock {
                if (item.installed()) return@withLock
                try {
                    fetch(item, onProgress)
                    fetched = true
                } catch (e: IOException) {
                    throw downloadFailure(e, item.name ?: "", R.string.data_setup_http)
                }
            }
        }
        refresh()
        if (fetched) coresChanged()
    }

    /** The buildbot's cores on the device, those downloaded only on request included: what an update checks. */
    private fun installedBuildbotCores() =
        Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.BUILDBOT }.distinctBy { it.id }.filter { coreInstalled(it) }

    /** Whether any buildbot core is on the device, so "Update emulators" has something to look at. */
    fun anyCoreInstalled(): Boolean = abi != null && installedBuildbotCores().isNotEmpty()

    /**
     * Compares what is installed with the buildbot without downloading it (issue 1361): each core's CRC32 with the
     * core index, and the info files and the system packs the app installed with their archive's zip directory,
     * read from its last kilobytes. The answer is also [updates]' state. Nothing happens while an update runs.
     */
    suspend fun checkUpdates(): UpdateCheck = withContext(Dispatchers.IO) {
        val now = _updates.value
        if (now is UpdateCheck.Running || now is UpdateCheck.Checking) return@withContext now
        val abi = abi ?: return@withContext UpdateCheck.Ready(emptyList()).also { _updates.value = it }
        _updates.value = UpdateCheck.Checking
        val result = updating.withLock { try {
            // Not while the buildbot's Retry-After holds, even when the player opened the sheet (issue 1423).
            schedule?.ensureAllowed(CheckSchedule.CORE_INDEX)
            val found = mutableListOf<Update>()
            var unchecked = 0
            val cores = installedBuildbotCores()
            if (cores.isNotEmpty()) {
                val index = parseCoreIndex(http.text("$base/nightly/android/latest/$abi/.index-extended"))
                for (core in cores) {
                    // A core the index does not list (no longer built) is left as it is.
                    val remote = index["${core.fileName}.zip"] ?: continue
                    val local = crc32(File(paths.cores, core.fileName))
                    // Current when it is the build the index lists, or the one installed against this very entry:
                    // the index's CRC is not always that of the file it serves (issue 1370, PPSSPP on arm64).
                    if (local == remote || indexRecords.matches(core.fileName, remote, local)) continue
                    val item = coreItem(abi, core)
                    // A size the server will not give only leaves the size out; a server asking to wait fails the check.
                    val bytes = try { http.size(item.url) } catch (e: IOException) {
                        if (retryAfterSeconds(e) != null) throw e
                        -1L
                    }
                    found += Update(Step.CORES, core.name, bytes, item, core.fileName to remote, core.id)
                }
            }
            val archives = listOf(Triple(infoItem, paths.info, infoEntry)) +
                SYSTEM_PACKS.map { (name, file) -> Triple(systemItem(name, file), paths.system) { entry: String -> entry } }
            // Only what the app itself installed: its marker says so.
            for ((item, dir, keep) in archives.filter { it.first.installed() }) {
                val (outdated, bytes) = archiveOutdated(http, item.url, dir, keep) ?: run { unchecked++; continue }
                if (outdated) found += Update(item.step, item.name, bytes, item)
            }
            lastFound = found
            schedule?.record(CheckSchedule.CORE_INDEX, result = encodeUpdates(found))
            UpdateCheck.Ready(found, unchecked)
        } catch (e: IOException) {
            schedule?.record(CheckSchedule.CORE_INDEX, e, keepResult = true)
            val words = downloadFailure(e, "", R.string.data_setup_http)
            UpdateCheck.Failed(words.reason, null, words.detail, emptyList())
        } }
        checkedAt = System.currentTimeMillis()
        _updates.value = result
        result
    }

    /** Whether the sheet should check again on opening: not while busy, nor right after a check that found something. */
    fun checkIsStale(): Boolean = when (val now = _updates.value) {
        is UpdateCheck.Running, UpdateCheck.Checking -> false
        is UpdateCheck.Ready -> now.items.isEmpty() || System.currentTimeMillis() - checkedAt > 60_000
        // A failed update is shown with what is left to try again; only a failed check is redone.
        is UpdateCheck.Failed -> now.left.isEmpty()
        UpdateCheck.Idle -> true
    }

    /**
     * Replaces [items], one after the other, each downloaded whole before anything is written: a failure or a
     * cancellation leaves the item it was on, and everything after it, as it was. [updates] follows.
     */
    suspend fun update(items: List<Update>) = withContext(Dispatchers.IO) {
        if (_updates.value is UpdateCheck.Running || items.isEmpty()) return@withContext
        updating.withLock { updateLocked(items) }
    }

    /** What is still on offer once [done] are replaced: everything the last check found, and what was asked, less them. */
    private fun leftAfter(done: List<Update>): List<Update> {
        val left = (lastFound + asked).distinct().filter { it !in done }
        lastFound = left
        return left
    }

    /** The updates the running [update] was asked for, also on offer if it stops. */
    @Volatile private var asked: List<Update> = emptyList()

    private suspend fun updateLocked(items: List<Update>) {
        asked = items
        var done = 0
        try {
            for (update in items) {
                _updates.value = UpdateCheck.Running(done, items.size, update, 0)
                downloads.withLock {
                    fetch(update.item) { bytes, _ -> _updates.value = UpdateCheck.Running(done, items.size, update, bytes) }
                    // Bookkeeping only: the core is already in place, so a record that cannot be written fails nothing.
                    update.indexEntry?.let { (file, remote) ->
                        runCatching { recordIndexEntry(file, remote) }.onFailure { Log.w(TAG, "core index record not written: core=$file", it) }
                    }
                }
                done++
            }
            // A console page updates its own cores only: what the check found for the others stays on offer.
            val left = leftAfter(items.take(done))
            _updates.value = UpdateCheck.Ready(left, updated = done)
            _prompt.value = _prompt.value && left.isNotEmpty()
        } catch (e: IOException) {
            // What was replaced before the failure is no longer on offer.
            leftAfter(items.take(done))
            val words = downloadFailure(e, items[done].name ?: "", R.string.data_setup_http)
            _updates.value = UpdateCheck.Failed(words.reason, items[done].name, words.detail, items.drop(done))
        } catch (e: CancellationException) {
            _updates.value = UpdateCheck.Ready(leftAfter(items.take(done)), updated = done)
            throw e
        } finally {
            // What is still on offer is what the days until the next check show (issue 1423).
            schedule?.keep(CheckSchedule.CORE_INDEX, encodeUpdates(lastFound))
            if (done > 0) coresChanged()
            refresh()
        }
    }

    /**
     * Notes that core [fileName] was just installed against the index entry [remote], so the next check takes it as
     * current while the index lists that entry, whatever the file's own CRC (issue 1370). A file that is not what the
     * index says is logged with both CRCs.
     */
    private fun recordIndexEntry(fileName: String, remote: Long) {
        val local = crc32(File(paths.cores, fileName)) ?: return
        indexRecords.record(fileName, remote, local)
        if (local != remote) {
            Log.w(TAG, "core does not match the buildbot index: core=$fileName index_crc=${crcHex(remote)} actual_crc=${crcHex(local)}")
        }
    }

    /**
     * At start (issue 1393), a quiet check; anything newer on the buildbot raises [prompt]. Offline or with the
     * buildbot down nothing is shown; a device with no emulator has nothing to update. At most once a week (issue
     * 1423): in between, what the last check found and is still outdated is offered again, without asking.
     */
    suspend fun checkAtStart() = withContext(Dispatchers.IO) {
        checkedVersion.delete()
        if (!anyCoreInstalled()) return@withContext
        if (schedule != null && !schedule.due(CheckSchedule.CORE_INDEX)) {
            val abi = abi ?: return@withContext
            val kept = decodeUpdates(schedule.result(CheckSchedule.CORE_INDEX), abi)
            if (kept.isNotEmpty() && _updates.value is UpdateCheck.Idle) {
                lastFound = kept
                _updates.value = UpdateCheck.Ready(kept)
                _prompt.value = true
            }
            return@withContext
        }
        // A check or an update already under way (the sheet opened first) is waited for, not taken as an answer.
        val result = checkUpdates().let { now ->
            if (now is UpdateCheck.Ready || now is UpdateCheck.Failed) now
            else updates.first { it is UpdateCheck.Ready || it is UpdateCheck.Failed }
        }
        if (result is UpdateCheck.Failed) {
            // A failed check leaves no banner that cannot work; a failed update keeps what is left to try again.
            if (result.left.isEmpty()) {
                Log.w(TAG, "emulators not checked for updates")
                _updates.value = UpdateCheck.Idle
            }
            return@withContext
        }
        _prompt.value = result is UpdateCheck.Ready && result.items.isNotEmpty()
    }

    /** [updates] as the record keeps them (issue 1423): a core by its id and index CRC, an archive by its step. */
    private fun encodeUpdates(updates: List<Update>): String = JSONArray().apply {
        for (u in updates) {
            val entry = JSONObject().put("bytes", u.bytes)
            val core = u.coreId
            val index = u.indexEntry
            if (core != null && index != null) entry.put("core", core).put("remote", index.second)
            else entry.put("step", u.step.name).put("name", u.name ?: JSONObject.NULL)
            put(entry)
        }
    }.toString()

    /**
     * The updates [text] keeps that still apply: a core still installed and still not the build the index listed
     * (nor the one installed against that entry), an archive the app still has. Anything unreadable is dropped.
     */
    private fun decodeUpdates(text: String?, abi: String): List<Update> {
        val array = try { JSONArray(text ?: return emptyList()) } catch (_: JSONException) { return emptyList() }
        val cores = Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.BUILDBOT }.associateBy { it.id }
        return (0 until array.length()).mapNotNull { i ->
            val entry = array.optJSONObject(i) ?: return@mapNotNull null
            val bytes = entry.optLong("bytes", -1)
            val core = cores[entry.optString("core")]
            if (core != null) {
                val remote = entry.optLong("remote", -1).takeIf { it >= 0 } ?: return@mapNotNull null
                val local = crc32(File(paths.cores, core.fileName)) ?: return@mapNotNull null
                if (local == remote || indexRecords.matches(core.fileName, remote, local)) return@mapNotNull null
                return@mapNotNull Update(Step.CORES, core.name, bytes, coreItem(abi, core), core.fileName to remote, core.id)
            }
            val name = if (entry.isNull("name")) null else entry.optString("name")
            val item = when (entry.optString("step")) {
                Step.INFO.name -> infoItem
                Step.SYSTEM.name -> SYSTEM_PACKS.firstOrNull { it.first == name }?.let { (n, file) -> systemItem(n, file) }
                else -> null
            } ?: return@mapNotNull null
            if (item.installed()) Update(item.step, item.name, bytes, item) else null
        }
    }

    /** "Not now" on the shelf or a console page: the offer goes until the next start. */
    fun dismissPrompt() {
        _prompt.value = false
    }

    /** Every emulator and its files, three downloads at a time; the state follows for the shelf and the sheet. */
    suspend fun run() = download(null)

    /**
     * [cores] and the files their emulators need (the info files, the PSP or GameCube system pack), the way [run]
     * fetches everything (issue 1393): the shelf's banner asks for the consoles with games and no emulator, a
     * console page for its own. Those fetched only on request and OpenEmux's own are left out.
     */
    suspend fun installCores(cores: List<CoreDef>) = download(cores)

    /** "Try again" after a failed download: the same request. */
    suspend fun retry() = download(lastRequest)

    private suspend fun download(cores: List<CoreDef>?) = withContext(Dispatchers.IO) {
        lastRequest = cores
        val abi = abi ?: run {
            _state.value = State.Failed(R.string.data_setup_unsupported, Step.CORES, 0, 0, detail = abisNamed)
            return@withContext
        }
        val items = if (cores == null) items(abi) else itemsFor(abi, cores)
        val todo = items.filter { !it.installed() }
        var done = items.size - todo.size
        if (todo.isNotEmpty()) _state.value = State.Running(todo.first().step, done, items.size, todo.first().name, 0)
        val gate = Semaphore(PARALLEL)
        var failed: State.Failed? = null
        try {
            coroutineScope {
                todo.forEach { item ->
                    launch {
                        gate.withPermit {
                            if (failed != null) return@withPermit
                            try {
                                downloads.withLock {
                                    if (!item.installed()) fetch(item) { bytes, _ -> _state.value = State.Running(item.step, done, items.size, item.name, bytes) }
                                }
                                done++
                                _state.value = State.Running(item.step, done, items.size, item.name, 0)
                            } catch (e: IOException) {
                                failed = failed ?: downloadFailure(e, item.name ?: "", R.string.data_setup_http).let { State.Failed(it.reason, item.step, done, items.size, item.name, it.detail) }
                            }
                        }
                    }
                }
            }
        } finally {
            if (done > items.size - todo.size) coresChanged()
            val f = failed
            if (f != null) {
                _state.value = f
            } else {
                // Cancelled or done: counted again from the files.
                _state.value = State.Idle(-1)
                refresh()
            }
        }
    }

    /** What [installCores] fetches for [cores]: each buildbot core once, the info files, the system packs they use. */
    private fun itemsFor(abi: String, cores: List<CoreDef>): List<Item> {
        val wanted = cores.filter { it.source == CoreSource.BUILDBOT && !it.onRequest }.distinctBy { it.id }
        return wanted.map { coreItem(abi, it) } + infoItem +
            SYSTEM_PACKS.filter { (name, _) -> wanted.any { it.id.contains(name, ignoreCase = true) } }.map { (name, file) -> systemItem(name, file) }
    }

    /** Downloads and installs [item], reporting the bytes through [onProgress]; the temporary file never stays. */
    private suspend fun fetch(item: Item, onProgress: (Long, Long) -> Unit) {
        val tmp = File(marks, "download-${item.url.hashCode().toUInt()}.zip")
        try {
            download(item.url, tmp, onProgress)
            item.install(tmp)
        } finally {
            tmp.delete()
        }
    }

    private suspend fun download(url: String, target: File, onProgress: (Long, Long) -> Unit) {
        target.parentFile?.mkdirs()
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        try {
            if (conn.responseCode != 200) throw HttpError(conn.responseCode)
            val total = conn.contentLengthLong.coerceAtLeast(0)
            var read = 0L
            var shown = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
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
            }
            onProgress(read, total)
        } finally {
            conn.disconnect()
        }
    }

    /** Extracts the entries [rename] keeps, under the name it gives, never outside [dir]. */
    private fun unzip(zip: File, dir: File, rename: (String) -> String?) {
        dir.mkdirs()
        val root = dir.canonicalPath + File.separator
        var extracted = 0
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = rename(entry.name) ?: continue
                val target = File(dir, name)
                if (!target.canonicalPath.startsWith(root)) continue
                if (entry.isDirectory) { target.mkdirs(); continue }
                target.parentFile?.mkdirs()
                // Written aside first, so a cut download never leaves a half core behind.
                val part = File(target.path + ".part")
                part.outputStream().use { input.copyTo(it) }
                if (!part.renameTo(target)) throw IOException("could not write ${target.name}")
                extracted++
            }
        }
        if (extracted == 0) throw IOException("empty archive")
    }


    /** The cores "Download all emulators" fetches and the shelf's pill counts: every console's, but OpenEmux's own. */
    private fun buildbotCores() = Console.entries.flatMap { it.cores }.filter { it.source == CoreSource.BUILDBOT && !it.onRequest }.distinctBy { it.id }

    private companion object {
        const val BUILDBOT = "https://buildbot.libretro.com"
        const val PARALLEL = 3
        const val TAG = "OpenEmuxSetup"
        val ABIS = setOf("arm64-v8a", "x86_64")
        val SYSTEM_PACKS = listOf("PPSSPP" to "PPSSPP", "Dolphin" to "Dolphin")
    }
}

/** The words for a failed download of [name]; [httpReason] names the server for an [HttpError]. */
fun downloadFailure(e: IOException, name: String, @StringRes httpReason: Int): Setup.SetupException {
    val (reason, detail) = when (e) {
        is UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException -> R.string.data_setup_no_internet to ""
        is SocketTimeoutException -> R.string.data_setup_timeout to ""
        is HttpError -> httpReason to e.code.toString()
        // Refused before asking, under the server's Retry-After: the words of the 429 that set it.
        is CheckSchedule.RateLimitedException -> httpReason to "429"
        is ExtraCores.MismatchException -> R.string.data_setup_mismatch to ""
        else -> R.string.data_setup_failed to (e.message ?: e.javaClass.simpleName)
    }
    return Setup.SetupException(reason, name, detail, e)
}

/** The updates a check found for [console]'s own cores (issue 1393): what its page offers. */
fun List<Setup.Update>.forConsole(console: Console): List<Setup.Update> {
    val ids = console.cores.mapTo(HashSet()) { it.id }
    return filter { it.coreId in ids }
}
