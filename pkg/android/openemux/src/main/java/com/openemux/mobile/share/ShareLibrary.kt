package com.openemux.mobile.share

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.CoreDef
import com.openemux.mobile.data.Covers
import com.openemux.mobile.data.Library
import com.openemux.mobile.data.Paths
import com.openemux.mobile.data.Rom
import com.openemux.mobile.data.RomMeta
import com.openemux.mobile.data.SaveState
import com.openemux.mobile.data.SkinStore
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.concurrent.thread

/**
 * The library as Share nearby needs it. [Library] needs a `Context`; this
 * port lets the manifest, placement and transfer code run in JVM tests over a
 * real folder layout.
 */
interface ShareLibrary {
    val paths: Paths
    fun romMeta(key: String): RomMeta
    fun effectiveCore(rom: Rom): CoreDef
    fun states(rom: Rom): List<SaveState>
    fun playtimeSeconds(rom: Rom): Long
    fun updateRom(key: String, change: (RomMeta) -> RomMeta)
    /**
     * A transfer placed [placed]: rescan, so the games show. Called off the
     * main thread, on the connection that answers the last upload: it must not
     * hold that answer back (the sender waits for it under a read timeout).
     */
    fun onReceived(placed: List<File>)

    /** A share merged play time into the files this library reads it from (issue 1417): show the new values. */
    fun playtimeChanged() = Unit

    /** The ROM files being played right now: a receive leaves their saves and states alone (issue 1260). */
    fun playing(): Set<File> = emptySet()

    /** The player's controller skins: where one to send is read and a received one is imported. */
    val skins: SkinStore get() = SkinStore(paths.base)

    /**
     * Right before a received skin is imported. Until the app has saved which skin each console plays with, the first
     * by name is the one in use: a new folder must not show up before that is settled, or it could become it.
     */
    fun beforeSkinImport() = Unit
}

/** The library key of a ROM file of [console], as [Library.scan] builds it. */
fun romKey(console: Console, file: File) = "${console.id}/${file.name}"

/** [ShareLibrary] over the app's [Library]. */
class LibraryShareAdapter(
    private val library: Library,
    private val covers: Covers,
    private val playing: () -> Rom? = { null },
) : ShareLibrary {
    override val paths: Paths get() = library.paths
    override fun romMeta(key: String) = library.romMeta(key)
    override fun effectiveCore(rom: Rom) = library.effectiveCore(rom)
    override fun states(rom: Rom) = library.states(rom)
    override fun playtimeSeconds(rom: Rom) = library.playtimeSeconds(rom)
    override fun updateRom(key: String, change: (RomMeta) -> RomMeta) = library.updateRom(key, change)
    override val skins: SkinStore get() = library.skins
    override fun beforeSkinImport() = library.migrateSkins()
    override fun playing(): Set<File> = setOfNotNull(playing.invoke()?.file)
    override fun playtimeChanged() = library.touch()

    override fun onReceived(placed: List<File>) {
        covers.forget(Console.entries.flatMap { console ->
            placed.filter { it.parentFile == paths.roms(console) }.map { romKey(console, it) }
        })
        // The scan walks every console's folder: it runs on its own thread so
        // the sender gets its answer now, not after the scan.
        thread(isDaemon = true, name = "share-rescan") { runBlocking { library.scan() } }
    }
}
