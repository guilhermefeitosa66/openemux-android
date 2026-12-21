package com.openemux.mobile

import com.openemux.mobile.data.carryover.CarryOverManager
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.openemux.mobile.ui.trimSkinThumbnails
import com.retroarch.BuildConfig
import com.openemux.mobile.data.AchievementsCache
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.AchievementsLibrary
import com.openemux.mobile.data.AchievementsStore
import com.openemux.mobile.data.AccountStore
import com.openemux.mobile.data.ArtImages
import com.openemux.mobile.data.ArtKind
import com.openemux.mobile.data.ArtProvider
import com.openemux.mobile.data.ArtSearch
import com.openemux.mobile.data.Artwork
import com.openemux.mobile.data.PrefsAccountStore
import com.openemux.mobile.data.RomRenamer
import com.openemux.mobile.data.ProviderSettingsStore
import com.openemux.mobile.data.ScreenScraper
import com.openemux.mobile.data.UrlHttp
import com.openemux.mobile.data.BackupManager
import com.openemux.mobile.data.BackupRoots
import com.openemux.mobile.data.Covers
import com.openemux.mobile.data.Importer
import com.openemux.mobile.data.Labels
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.Paths
import com.openemux.mobile.data.CorePicks
import com.openemux.mobile.data.CheckSchedule
import com.openemux.mobile.data.Setup
import com.openemux.mobile.data.UpdateStore
import com.openemux.mobile.data.runQuietly
import com.openemux.mobile.launch.GameLauncher
import android.content.Intent
import android.os.StrictMode
import androidx.core.content.ContextCompat
import com.openemux.mobile.share.HandlerScheduler
import com.openemux.mobile.share.LibraryShareAdapter
import com.openemux.mobile.share.ServiceShareLayer
import com.openemux.mobile.share.ShareCoordinator
import com.openemux.mobile.share.ShareNotifications
import com.openemux.mobile.share.ShareService
import com.openemux.mobile.share.TransferService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

class OpenEmuxApp : Application() {
    lateinit var library: Library
        private set
    lateinit var covers: Covers
        private set
    lateinit var labels: Labels
        private set
    /** The per-game artwork manager's model (issue 746). */
    lateinit var artwork: Artwork
        private set
    /** Renames a game and what it keeps under its name (issue 790). */
    lateinit var renamer: RomRenamer
        private set
    /** Artwork providers, their order and the ScreenScraper accounts (issue 753). */
    lateinit var providers: ProviderSettingsStore
        private set
    lateinit var accounts: AccountStore
        private set
    lateinit var screenScraper: ScreenScraper
    /** The Info tab's Look Up (issue 1146). */
    lateinit var metadataLookup: com.openemux.mobile.data.MetadataLookup
        private set
    /** Settings › Game info (issue 1280): which sources Look Up asks, in which order. */
    lateinit var gameInfoSources: com.openemux.mobile.data.metadata.SourceSettingsStore
        private set
    lateinit var artSearch: ArtSearch
        private set
    lateinit var launcher: GameLauncher
        private set
    lateinit var importer: Importer
        private set
    lateinit var setup: Setup
        private set

    /** Core choices that download their core first (PokeDaisy's, issue 1030); on the main thread. */
    lateinit var corePicks: CorePicks
        private set
    lateinit var achievements: AchievementsStore
        private set
    lateinit var updates: UpdateStore
        private set
    lateinit var backup: BackupManager
        private set
    /** Settings → Bring over what you had (issue 1179). */
    lateinit var carryOver: CarryOverManager
        private set

    /** libretro's cheat database (issue 1261): opened on first use, downloaded only when the player asks. */
    val cheatDatabase: com.openemux.mobile.data.CheatDatabase by lazy {
        com.openemux.mobile.data.CheatDatabase(library.paths.cheatDatabase, log = { android.util.Log.i("OpenEmuxCheats", it) })
    }

    /** Share nearby. Created on first use; nothing listens until a screen starts it. */
    val share: ShareService by lazy { ShareService.create(this) }

    lateinit var shareNotifications: ShareNotifications
        private set

    /** The library's RetroAchievements progress (issue 1041). */
    lateinit var achievementsLibrary: AchievementsLibrary
        private set

    /** The dump check (issue 1279): each game against the No-Intro and Redump list the APK carries. */
    lateinit var dumps: com.openemux.mobile.data.dumps.DumpPass
        private set

    /** Files handed over by "Open with" or "Share" (ImportActivity), waiting for the library to import them. */
    val externalImports = MutableStateFlow<List<android.net.Uri>?>(null)

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var visible = false
    @Volatile private var coordinator: ShareCoordinator? = null

    /** The screens' side of Share nearby; created by the first screen or link that needs it. */
    val shareCoordinator: ShareCoordinator
        get() = coordinator ?: synchronized(this) {
            coordinator ?: ShareCoordinator(
                ServiceShareLayer(this, share, LibraryShareAdapter(library, covers) { launcher.playing }),
                HandlerScheduler(),
                shareNotifications,
                { ContextCompat.startForegroundService(this, Intent(this, TransferService::class.java)) },
                appScope,
                // Start, stop and the network calls run one at a time, in order.
                Dispatchers.IO.limitedParallelism(1),
                // Hashing the manifest runs beside them, so it never holds up an offer.
                Dispatchers.IO,
            ).also {
                it.setForeground(visible)
                coordinator = it
            }
        }

    /** The main activity started or stopped: offers and results go to the screen or to notifications. */
    fun setForeground(foreground: Boolean) {
        visible = foreground
        coordinator?.setForeground(foreground)
    }

    override fun onCreate() {
        super.onCreate()
        // The :game process only needs the RetroArch side.
        if (getProcessName().endsWith(":game")) return
        // An exception nothing caught is logged and shown, and the app goes on (hotfix 1.27.1).
        AppErrors.install(File(filesDir, "logs"))
        // Arcade's game names (issue 1146), read from the APK on first use.
        com.openemux.mobile.data.ArcadeNames.install { assets.open("arcade/names.tsv.gz") }
        // Debug builds log every disk read, write or network call on the main thread (issue 920).
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build(),
            )
        }
        // What the first frame draws from is read here on purpose: the index and the metadata (issue 574), after a
        // restore the process died in is finished or undone. A start that waited for them would flash an empty shelf.
        val policy = StrictMode.allowThreadDiskWrites()
        try {
            Paths(this).let { BackupRoots(it.base, it.internal).recover() }
            library = Library(this)
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
        providers = ProviderSettingsStore(this)
        accounts = PrefsAccountStore(this)
        screenScraper = ScreenScraper(UrlHttp("OpenEmuxScreenScraper"), { accounts.account.value })
        // Game info sources (issue 1280): ScreenScraper, the offline database in the APK, RetroAchievements' facts.
        gameInfoSources = com.openemux.mobile.data.metadata.SourceSettingsStore(this) {
            providers.settings.value.order.any { it.provider == com.openemux.mobile.data.ArtProvider.SCREENSCRAPER && it.enabled }
        }
        metadataLookup = com.openemux.mobile.data.MetadataLookup(
            listOf(
                com.openemux.mobile.data.metadata.ScreenScraperSource(screenScraper),
                // The build unpacks the .gz it finds in assets: the APK holds metadata/game_facts.tsv.
                com.openemux.mobile.data.metadata.OfflineSource({
                    runCatching { assets.open("metadata/game_facts.tsv") }.recoverCatching { assets.open("metadata/game_facts.tsv.gz") }.getOrNull()
                }),
                com.openemux.mobile.data.metadata.RetroAchievementsSource(
                    { achievementsLibrary.signedIn }, { achievementsLibrary.gameIdFor(it) }, { achievementsLibrary.facts(it) },
                ),
            ),
            { gameInfoSources.settings.value },
        )
        covers = Covers(this, library.paths) { providers.settings.value }
        labels = Labels(library.paths, screenScraper) { providers.settings.value }
        artwork = Artwork(library.paths, covers, labels, File(cacheDir, "artwork"))
        renamer = RomRenamer(library.paths, library, covers, labels)
        artSearch = ArtSearch(UrlHttp("OpenEmuxArtSearch", 12_000), screenScraper, covers, { providers.settings.value }, ArtImages::decodable)
        // Working copies the editor left behind when the process died with it open.
        appScope.launch(Dispatchers.IO) { ArtImages.clearScratch(this@OpenEmuxApp) }
        achievements = AchievementsStore(this, File(library.paths.launch, "current/retroarch.cfg"))
        achievementsLibrary = AchievementsLibrary(
            AchievementsCache(File(filesDir, "achievements/cache.json")),
            { achievements.state.value },
            UrlHttp("OpenEmuxCheevos"),
            // RetroAchievements awards fill in the games' play status (issue 1177), never over the player's own.
            onRefreshed = { roms -> library.suggestStatuses(roms) { achievementsLibrary.award(it.file.path) } },
        )
        appScope.launch(Dispatchers.IO) {
            // The library's achievements (issue 1041): the cache first, then a refresh whenever the ROMs or the
            // account change. Signing out drops the account's progress; without a key nothing is asked.
            achievementsLibrary.cache.load()
            val account = achievements.state.map { it.username to it.webApiKey }.distinctUntilChanged()
            combine(library.roms, library.loaded, account) { roms, loaded, _ -> roms to loaded }.collectLatest { (roms, loaded) ->
                val state = achievements.state.value
                if (!state.signedIn) achievementsLibrary.signedOut()
                // Before the first scan the list is the start-up index: wait for the files themselves.
                else if (state.libraryEnabled && loaded) achievementsLibrary.refresh(roms)
            }
        }
        dumps = dumpPass()
        // A game's checksums follow its file, and the verified name is the cover's surest title.
        library.fileMoved = { old, new -> if (new == null) dumps.identifier.forget(old) else dumps.identifier.repath(old, new) }
        covers.verifiedName = dumps::verifiedName
        appScope.launch {
            // Every new or changed file is read once, after the first scan and after each one that changes the list.
            combine(library.roms, library.loaded) { roms, loaded -> roms to loaded }.collectLatest { (roms, loaded) ->
                if (loaded) dumps.refresh(roms)
            }
        }
        // When each automatic online check last ran (issue 1423): GitHub and the buildbot are asked at most weekly.
        val checks = CheckSchedule.forPaths(library.paths)
        setup = Setup(library.paths, schedule = checks)
        corePicks = CorePicks(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), setup::coreInstalled) { core, progress ->
            setup.ensureCore(core, progress)
        }
        launcher = GameLauncher(this, library, covers, labels, achievements, setup)
        importer = Importer(this, library)
        // The core info files come down on their own at first run; the cores wait for their first launch (issue 922).
        appScope.launch {
            setup.ensureInfo()
            setup.refresh()
            // A PokeDaisy core the release has rebuilt is replaced, verified like the first time; quiet on failure,
            // and nothing it throws reaches the app (issue 1423).
            runQuietly("optional core update") { if (setup.extra.anyInstalled()) setup.extra.updateInstalled() }
        }
        backup = BackupManager(this, library)
        carryOver = CarryOverManager(contentResolver, library)
        shareNotifications = ShareNotifications(this).also { it.createChannels() }
        updates = UpdateStore.create(this, checks)
        updates.checkOnce(appScope)
        // At start, at most once a week, a quiet look at whether the buildbot rebuilt the emulators on the device
        // (issues 1361, 1393, 1423); it follows the update-check switch, and only "Update" downloads anything.
        if (updates.enabled.value) appScope.launch { runQuietly("emulator update check") { setup.checkAtStart() } }
        appScope.launch {
            // A provider switched or an account added runs the sync again with them (issue 753). Only
            // what the sync reads counts: reordering or a search-only change must not restart it.
            val syncSettings = providers.settings.map {
                // The cover sync goes by name: ScreenScraper box art is search-only (Covers.mirrorUrl).
                it.serving(ArtKind.COVER).firstOrNull { p -> p != ArtProvider.SCREENSCRAPER } to
                    it.serves(ArtProvider.SCREENSCRAPER, ArtKind.LABEL)
            }.distinctUntilChanged()
            combine(library.roms, artworkRetry, syncSettings, accounts.account) { roms, _, _, _ -> roms }.collectLatest { roms ->
                coroutineScope {
                    launch { covers.prefetch(roms) }
                    launch { labels.sync(roms) }
                }
            }
        }
        appScope.launch {
            // The covers the tiles draw, looked up off the main thread (issue 918): again after a scan, an artwork
            // change or a provider change.
            // A game whose verified name (issue 1279) came, went or changed is matched again: only those.
            var verified = emptyMap<String, String?>()
            combine(library.roms, library.revision, artwork.changes, providers.settings, dumps.revision) { roms, _, _, _, _ -> roms }
                .collectLatest { roms ->
                    val now = roms.associate { it.key to dumps.verifiedName(it) }
                    covers.forget(now.filter { (key, name) -> verified[key] != name }.keys)
                    verified = now
                    covers.refreshUrls(roms)
                }
        }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = retryArtwork()
        })
    }

    /**
     * A game session ended (issue 1041): the user's progress and that game's list are asked again at once, in the
     * app's scope so leaving the screen does not cut it short. Nothing happens without an account and a key.
     */
    fun refreshAchievementsAfter(rom: Rom) {
        if (!achievements.state.value.libraryEnabled) return
        appScope.launch {
            achievementsLibrary.refresh(library.roms.value, force = true)
            achievementsLibrary.refreshGame(rom.file.path, force = true)
        }
    }

    private fun dumpPass(): com.openemux.mobile.data.dumps.DumpPass {
        val log: (String) -> Unit = { message -> android.util.Log.i("OpenEmuxDumps", message) }
        val dir = File(filesDir, "identity")
        val list = com.openemux.mobile.data.dumps.DumpList(
            File(dir, com.openemux.mobile.data.dumps.DumpList.DB_FILENAME),
            { runCatching { assets.open(com.openemux.mobile.data.dumps.DumpList.ASSET) }.getOrNull() },
            { com.openemux.mobile.data.dumps.AndroidSql(it) },
            log,
        )
        val identifier = com.openemux.mobile.data.dumps.Identifier(list, com.openemux.mobile.data.dumps.DumpCache(File(dir, "checksums.json"), log))
        return com.openemux.mobile.data.dumps.DumpPass(
            identifier,
            { key -> library.romMeta(key).info },
            { changes -> library.updateRoms(changes.mapValues { (_, change) -> { meta: com.openemux.mobile.data.RomMeta -> meta.copy(info = change(meta.info)) } }) },
            log,
        )
    }

    private var setupJob: Job? = null

    /** "Download all emulators" (issue 922): one run at a time, in the app's scope, so it outlives the screen that asked. */
    fun startSetup() {
        if (setupJob?.isActive == true) return
        setupJob = appScope.launch { setup.run() }
    }

    /** The shelf's and a console page's "Download" (issue 1393): [cores] only, sharing [startSetup]'s one run at a time. */
    fun startCoreDownload(cores: List<CoreDef>) {
        if (setupJob?.isActive == true) return
        setupJob = appScope.launch { setup.installCores(cores) }
    }

    /** "Try again" on a failed download: the same request, whichever asked for it. */
    fun retrySetup() {
        if (setupJob?.isActive == true) return
        setupJob = appScope.launch { setup.retry() }
    }

    private var updateJob: Job? = null

    /** "Update emulators" (issue 1361): one run at a time, in the app's scope, like [startSetup]. */
    fun startEmulatorUpdate(items: List<Setup.Update>) {
        if (updateJob?.isActive == true) return
        updateJob = appScope.launch { setup.update(items) }
    }

    /** Cancel on the sheet: the item being downloaded is dropped, what it would replace stays. */
    fun cancelEmulatorUpdate() {
        updateJob?.cancel()
    }

    /** Memory asked back: the skin miniatures in memory go first (issue 919). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) trimSkinThumbnails()
    }

    private val artworkRetry = MutableStateFlow(0)

    /** Resumes a paused artwork sync (the app came back to the foreground). */
    fun retryArtwork() {
        if (!::labels.isInitialized) return
        if (labels.progress.value.paused != null || covers.progress.value.paused != null) artworkRetry.value++
    }
}
