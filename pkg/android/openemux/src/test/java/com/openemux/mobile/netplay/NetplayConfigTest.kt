package com.openemux.mobile.netplay

import com.openemux.mobile.data.Console
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The settings every game together is forced to, and the skin without Load for player 2 (issue 1076). */
class NetplayConfigTest {
    private val offer = Offer("Game", "FC", "a".repeat(64), 1, "fceumm_libretro_android.so", "FCEUmm", "1.0", "Pixel")
    private val host = NetplayLaunch.Host("K7P4QX", "192.168.1.20")
    private val join = NetplayLaunch.Join("K7P4QX", NetplayAddress("192.168.1.20"), Console.FC.cores.first { it.id == "fceumm" }, offer)

    @Test
    fun `a session is never announced publicly and is closed to strangers`() {
        listOf(host, join).forEach { launch ->
            val keys = launch.configKeys(Netplay.PORT, "Pixel")
            assertEquals("false", keys["netplay_public_announce"])
            // No password (issue 1285): the play-together check is the gate, and a desktop's RetroArch would ask for it.
            assertEquals("", keys["netplay_password"])
            assertEquals("1", keys["netplay_max_connections"])
            assertEquals("false", keys["netplay_use_mitm_server"])
            assertEquals("false", keys["netplay_nat_traversal"])
            assertEquals("false", keys["netplay_allow_pausing"])
            assertEquals("false", keys["rewind_enable"])
            assertEquals("false", keys["cheevos_enable"])
            assertEquals("false", keys["savestate_auto_save"])
            assertEquals("10", keys["autosave_interval"])
            assertEquals("0", keys["user_language"])
            assertEquals("Pixel", keys["netplay_nickname"])
            assertEquals("nul", keys["input_rewind"])
            assertEquals("nul", keys["input_toggle_fast_forward"])
        }
    }

    @Test
    fun `only player 2 loses Load`() {
        assertFalse("input_load_state" in host.configKeys(Netplay.PORT, "x"))
        assertEquals("nul", join.configKeys(Netplay.PORT, "x")["input_load_state"])
        assertEquals(NetplayRole.HOST, host.role)
        assertEquals(NetplayRole.CLIENT, join.role)
    }

    @Test
    fun `the nickname is quoted, safe and short`() {
        assertEquals("OpenEmux", NetplayConfig.nickname("  "))
        assertEquals("Anas phone", NetplayConfig.nickname("Ana\"s phone"))
        assertFalse(NetplayConfig.nickname("a\\b\"c").any { it == '"' || it == '\\' })
        assertTrue(NetplayConfig.nickname("x".repeat(80)).toByteArray().size <= 31)
        assertTrue(NetplayConfig.nickname("é".repeat(40)).toByteArray().size <= 31)
    }

    @Test
    fun `a skin's Load button becomes nothing and the rest stays`() {
        val cfg = "overlay0_desc0 = \"load_state,0.1,0.1,rect,0.05,0.05\"\noverlay0_desc1 = \"save_state,0.2,0.1,rect,0.05,0.05\"\n"
        val patched = NetplaySkin.withoutLoad(cfg)
        assertTrue(patched.contains("overlay0_desc0 = \"nul,0.1"))
        assertTrue(patched.contains("save_state"))
        assertEquals("a = 1\n", NetplaySkin.withoutLoad("a = 1\n"))
    }

    @Test
    fun `the skin is copied without Load and its cfg is found in the copy`() {
        val root = Files.createTempDirectory("skin").toFile()
        val from = File(root, "skin").apply { mkdirs() }
        val cfg = File(from, "sub/skin.cfg").apply { parentFile.mkdirs(); writeText("overlay0_desc3 = \"load_state,0,0,rect,1,1\"\n") }
        File(from, "img.png").writeBytes(byteArrayOf(1, 2))
        val to = File(root, "copy").apply { mkdirs(); File(this, "stale.cfg").writeText("old") }
        val copied = NetplaySkin.copyWithoutLoad(from, to, cfg)
        assertEquals(File(to, "sub/skin.cfg"), copied)
        assertTrue(copied.readText().contains("\"nul,0"))
        assertTrue(cfg.readText().contains("load_state"))
        assertTrue(File(to, "img.png").exists())
        assertFalse(File(to, "stale.cfg").exists())
        val untouched = File(to, "img.png").lastModified()
        NetplaySkin.patchWithoutLoad(to)
        assertEquals(untouched, File(to, "img.png").lastModified())
        root.deleteRecursively()
    }
}
