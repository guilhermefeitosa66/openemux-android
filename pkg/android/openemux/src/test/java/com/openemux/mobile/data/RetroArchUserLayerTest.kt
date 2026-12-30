package com.openemux.mobile.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** What the player changed inside RetroArch's menu, per game (issue 1567): ownership, the diff, the merge, the store. */
class RetroArchUserLayerTest {
    private lateinit var root: File
    private lateinit var file: File
    private lateinit var dir: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("user-layer").toFile()
        file = File(root, "internal/retroarch-user-layer.json")
        dir = File(root, "launch/current").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val record = UserLayerLaunch(
        "SFC/game.sfc",
        appConfig = mapOf("video_smooth" to "false", "cheat_database_path" to "/x"),
        appCoreOptions = mapOf("gb_colorization" to "auto"),
        ownedConfig = setOf("cheevos_enable"),
        ownedCoreOptions = setOf("mupen64plus-43screensize"),
    )

    private fun write(name: String, text: String) = File(dir, name).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test
    fun theAppOwnsWhatMakesItWork() {
        listOf(
            "input_player1_a", "input_overlay", "video_shader_enable", "video_viewport_bias_portrait_x", "custom_viewport_width",
            "system_directory", "libretro_info_path", "log_dir", "video_driver", "menu_driver", "network_cmd_port",
            "netplay_nickname", "cheevos_hardcore_mode_enable", "audio_volume", "audio_mute_enable", "state_slot",
            "savestate_auto_save", "savefile_directory", "screenshot_directory", "config_save_on_exit", "core_options_path",
            "global_core_options", "game_specific_options", "auto_overrides_enable", "auto_remaps_enable",
            "menu_show_load_core", "content_show_history", "rgui_config_directory", "video_fullscreen", "video_window_opacity",
            "sort_savestates_enable", "quit_on_close_content", "content_runtime_log", "stdin_cmd_enable", "replay_slot",
            "fastforward_frameskip",
        ).forEach { assertTrue(it, RetroArchUserLayer.ownsConfigKey(it)) }
        listOf("rewind_enable", "rewind_granularity", "video_smooth", "aspect_ratio_index", "fps_show", "audio_latency")
            .forEach { assertFalse(it, RetroArchUserLayer.ownsConfigKey(it)) }
    }

    @Test
    fun aConfigTextIsReadAsRetroArchWritesIt() {
        val text = "# a comment\nrewind_enable = \"true\"\nfps = 60 # trailing\nempty = \"\"\nnot a line\nrewind_enable = \"false\"\nodd = \"open\n"
        assertEquals(mapOf("rewind_enable" to "false", "fps" to "60", "empty" to "", "odd" to "open"), RetroArchUserLayer.parse(text))
        assertEquals("a = \"1\"\nb = \"x y\"\n", RetroArchUserLayer.format(linkedMapOf("a" to "1", "b" to "x y")))
    }

    @Test
    fun aChangeIsAKeyOfTheBaselineWhoseValueMoved() {
        val baseline = mapOf("rewind_enable" to "false", "video_smooth" to "false", "input_player1_a" to "x", "same" to "1")
        val ended = mapOf("rewind_enable" to "true", "video_smooth" to "false", "input_player1_a" to "z", "same" to "1", "app_only" to "1")
        assertEquals(mapOf("rewind_enable" to "true"), RetroArchUserLayer.changes(baseline, ended, RetroArchUserLayer::ownsConfigKey))
    }

    @Test
    fun aChangeBackToTheAppsValueLeavesTheLayer() {
        val layer = mapOf("video_smooth" to "true", "rewind_enable" to "true")
        val merged = RetroArchUserLayer.merged(layer, mapOf("video_smooth" to "false", "fps_show" to "true"), mapOf("video_smooth" to "false"))
        assertEquals(mapOf("rewind_enable" to "true", "fps_show" to "true"), merged)
    }

    @Test
    fun theLayerGoesOverTheAppsConfigButNeverOverWhatItOwns() {
        val app = linkedMapOf("video_smooth" to "false", "input_player1_a" to "x", "cheevos_enable" to "true")
        val layer = mapOf("video_smooth" to "true", "input_player1_a" to "z", "rewind_enable" to "true", "extra_owned" to "1")
        assertEquals(
            mapOf("video_smooth" to "true", "input_player1_a" to "x", "cheevos_enable" to "true", "rewind_enable" to "true"),
            RetroArchUserLayer.applyConfig(app, layer, setOf("extra_owned")),
        )
    }

    @Test
    fun theLayersCoreOptionsComeLastWithNoKeyTwice() {
        val app = "mgba_skip_bios = \"ON\"\ngb_colorization = \"auto\"\n"
        val text = RetroArchUserLayer.applyCoreOptions(app, mapOf("gb_colorization" to "custom", "mgba_skip_bios" to "OFF", "x" to "1"), setOf("mgba_skip_bios"))
        assertEquals("mgba_skip_bios = \"ON\"\ngb_colorization = \"custom\"\nx = \"1\"\n", text)
        assertEquals(app, RetroArchUserLayer.applyCoreOptions(app, mapOf("mgba_skip_bios" to "OFF"), setOf("mgba_skip_bios")))
        assertEquals("a = \"1\"\n", RetroArchUserLayer.applyCoreOptions("a = \"0\"\n", mapOf("a" to "1"), emptySet()))
    }

    @Test
    fun aLaunchRecordRoundTrips() {
        assertEquals(record, UserLayerLaunch.fromJson(record.toJson()))
        val stamped = record.copy(configStamp = "a:1:2", coreStamp = "b:3:4")
        assertEquals(stamped, UserLayerLaunch.fromJson(stamped.toJson()))
        assertEquals(UserLayerLaunch("k", emptyMap(), emptyMap(), emptySet(), emptySet()), UserLayerLaunch.fromJson("{\"rom\":\"k\"}"))
    }

    @Test
    fun noBaselineMeansTheMenuNeverOpened() {
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\n")
        write(RetroArchUserLayer.CORE_OPTIONS, "a = \"1\"\n")
        val found = RetroArchUserLayer.sessionChanges(dir, record)
        assertNull(found.config)
        assertNull(found.coreOptions)
    }

    @Test
    fun theSessionsChangesComeFromBothFilesAndWhatTheQuickMenuSaved() {
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\nvideo_smooth = \"false\"\ncheevos_enable = \"false\"\nfps_show = \"false\"\nfastforward_frameskip = \"true\"\n")
        // The launch config itself is never read back: only the end the engine wrote.
        write(RetroArchUserLayer.CONFIG, "video_smooth = \"true\"\n")
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\nvideo_smooth = \"false\"\ncheevos_enable = \"true\"\nfps_show = \"false\"\nfastforward_frameskip = \"false\"\n")
        write(RetroArchUserLayer.BASELINE_CORE_OPTIONS, "gb_colorization = \"auto\"\nmgba_skip_bios = \"ON\"\nmupen64plus-43screensize = \"640x480\"\nother = \"a\"\n")
        write(RetroArchUserLayer.CORE_OPTIONS, "gb_colorization = \"custom\"\nmgba_skip_bios = \"OFF\"\nmupen64plus-43screensize = \"1280x960\"\nother = \"a\"\n")
        write("Core/game.opt", "other = \"b\"\n")
        write("Core/game.cfg", "fps_show = \"true\"\n")
        write("Core/notes.txt", "fps_show = \"false\"\n")
        val found = RetroArchUserLayer.sessionChanges(dir, record)
        assertEquals(mapOf("rewind_enable" to "true", "fps_show" to "true"), found.config)
        assertEquals(mapOf("gb_colorization" to "custom", "other" to "b"), found.coreOptions)
        // Read again with the stamps of that read: nothing new.
        val again = RetroArchUserLayer.sessionChanges(dir, record.copy(configStamp = found.configStamp, coreStamp = found.coreStamp))
        assertNull(again.config)
        assertNull(again.coreOptions)
        assertEquals(found.configStamp, again.configStamp)
    }

    @Test
    fun aLastLineStillBeingWrittenIsLeftOut() {
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\nfps_show = \"false\"\n")
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\nfps_show = \"tr")
        assertEquals(mapOf("rewind_enable" to "true"), RetroArchUserLayer.sessionChanges(dir, record).config)
        write(RetroArchUserLayer.ENDED_CONFIG, "fps_show = \"tr")
        assertEquals(emptyMap<String, String>(), RetroArchUserLayer.sessionChanges(dir, record).config)
    }

    @Test
    fun aMissingEndCountsNothing() {
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\n")
        write(RetroArchUserLayer.BASELINE_CORE_OPTIONS, "a = \"1\"\n")
        val found = RetroArchUserLayer.sessionChanges(dir, record)
        assertNull(found.config)
        assertNull(found.coreOptions)
        assertNull(found.configStamp)
    }

    @Test
    fun theStoreKeepsMergesDiscardsAndFollowsTheGame() {
        val store = UserLayerStore(file)
        assertFalse(store.hasChanges("SFC/game.sfc"))
        store.merge("SFC/game.sfc", mapOf("rewind_enable" to "true"), mapOf("gb_colorization" to "custom"), record)
        assertTrue(store.hasChanges("SFC/game.sfc"))
        assertEquals(UserLayer(mapOf("rewind_enable" to "true"), mapOf("gb_colorization" to "custom")), UserLayerStore(file).get("SFC/game.sfc"))
        // Both back to the app's values: nothing left.
        store.merge("SFC/game.sfc", mapOf("video_smooth" to "false"), mapOf("gb_colorization" to "auto"), record)
        assertEquals(UserLayer(mapOf("rewind_enable" to "true")), store.get("SFC/game.sfc"))
        store.renamed("SFC/game.sfc", "SFC/new.sfc")
        store.renamed("SFC/none.sfc", "SFC/other.sfc")
        assertFalse(store.hasChanges("SFC/game.sfc"))
        assertTrue(UserLayerStore(file).hasChanges("SFC/new.sfc"))
        store.discard("SFC/new.sfc")
        assertTrue(UserLayerStore(file).entries.value.isEmpty())
        store.merge("SFC/a.sfc", mapOf("fps_show" to "true"), emptyMap(), record)
        store.merge("SFC/b.sfc", mapOf("fps_show" to "true"), emptyMap(), record)
        store.forget(listOf("SFC/a.sfc"))
        assertEquals(setOf("SFC/b.sfc"), UserLayerStore(file).entries.value.keys)
        // A merge that changes nothing leaves the layer alone.
        store.merge("SFC/b.sfc", mapOf("video_smooth" to "false"), emptyMap(), record)
        assertEquals(setOf("SFC/b.sfc"), store.entries.value.keys)
        store.merge("SFC/c.sfc", mapOf("video_smooth" to "false"), emptyMap(), record)
        assertFalse(store.hasChanges("SFC/c.sfc"))
    }

    @Test
    fun anUnreadableStoreStartsEmpty() {
        file.parentFile!!.mkdirs()
        file.writeText("not json")
        val logs = mutableListOf<String>()
        assertTrue(UserLayerStore(file, { logs += it }).entries.value.isEmpty())
        assertTrue(logs.single().startsWith("user layer: unreadable"))
        file.writeText("{\"a\": {\"config\": {}}, \"b\": 1, \"c\": {\"config\": {\"x\": \"1\", \"n\": 2}}}")
        assertEquals(mapOf("c" to UserLayer(mapOf("x" to "1"))), UserLayerStore(file).entries.value)
    }

    @Test
    fun aWriteThatFailsIsLogged() {
        // The store's file is a folder: the replace fails and the layer stays in memory.
        file.mkdirs()
        File(file, "x").writeText("")
        val logs = mutableListOf<String>()
        val store = UserLayerStore(file, { logs += it })
        store.merge("k", mapOf("fps_show" to "true"), emptyMap(), record)
        assertTrue(store.hasChanges("k"))
        assertTrue(logs.any { it.startsWith("user layer not saved") })
    }

    @Test
    fun aCaptureReadsOnlyWhatTheEngineWroteSince() {
        val store = UserLayerStore(file)
        assertFalse(store.capture(dir))
        val recordFile = write(RetroArchUserLayer.LAUNCH_RECORD, record.toJson())
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\n")
        // The menu never opened: nothing compared.
        assertFalse(store.capture(dir))
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\n")
        assertTrue(store.capture(dir))
        assertEquals(UserLayer(mapOf("rewind_enable" to "true")), store.get("SFC/game.sfc"))
        // The record stays, with what was read: a Discard is not undone by capturing the same files again.
        assertTrue(recordFile.exists())
        store.discard("SFC/game.sfc")
        assertFalse(store.capture(dir))
        assertFalse(store.hasChanges("SFC/game.sfc"))
        // The engine wrote the end again (a later suspend): read again.
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\nfps_show = \"x\"\n")
        File(dir, RetroArchUserLayer.ENDED_CONFIG).setLastModified(System.currentTimeMillis() + 5000)
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\nfps_show = \"y\"\n")
        assertTrue(store.capture(dir))
        assertEquals(UserLayer(mapOf("rewind_enable" to "true", "fps_show" to "x")), store.get("SFC/game.sfc"))
    }

    @Test
    fun aRecordThatCannotBeUpdatedIsLogged() {
        val logs = mutableListOf<String>()
        val store = UserLayerStore(file, { logs += it })
        write(RetroArchUserLayer.LAUNCH_RECORD, record.toJson())
        write(RetroArchUserLayer.BASELINE_CONFIG, "rewind_enable = \"false\"\n")
        write(RetroArchUserLayer.ENDED_CONFIG, "rewind_enable = \"true\"\n")
        // The record's temporary file is a folder: it cannot be written.
        File(dir, RetroArchUserLayer.LAUNCH_RECORD + ".tmp").mkdirs()
        assertTrue(store.capture(dir))
        assertTrue(store.hasChanges("SFC/game.sfc"))
        assertTrue(logs.any { it.startsWith("user layer: launch record not updated") })
    }

    @Test
    fun aRecordThatCannotBeReplacedIsLogged() {
        val logs = mutableListOf<String>()
        val store = UserLayerStore(file, { logs += it })
        write(RetroArchUserLayer.LAUNCH_RECORD, record.toJson())
        write(RetroArchUserLayer.BASELINE_CORE_OPTIONS, "a = \"0\"\n")
        write(RetroArchUserLayer.CORE_OPTIONS, "a = \"1\"\n")
        dir.setWritable(false)
        try {
            assertTrue(store.capture(dir))
        } finally {
            dir.setWritable(true)
        }
        assertEquals(UserLayer(coreOptions = mapOf("a" to "1")), store.get("SFC/game.sfc"))
        assertTrue(logs.any { it.startsWith("user layer: launch record not updated") })
    }

    @Test
    fun anUnreadableLaunchRecordIsDropped() {
        val logs = mutableListOf<String>()
        val store = UserLayerStore(file, { logs += it })
        write(RetroArchUserLayer.LAUNCH_RECORD, "{")
        assertFalse(store.capture(dir))
        assertFalse(File(dir, RetroArchUserLayer.LAUNCH_RECORD).exists())
        assertTrue(logs.single().startsWith("user layer: unreadable launch record"))
    }
}
