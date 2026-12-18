package com.openemux.mobile.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkinFormatTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun rect(x: Float, y: Float, w: Float, h: Float) = SkinRect(x, y, w, h)

    /** Every type, colour part and optional key, so the round trip covers the whole writer. */
    private val full = OpenEmuxSkin(
        Console.GBA, "Test \"quoted\" skin",
        mapOf(
            SkinLayoutId.PHONE_PORTRAIT to SkinLayout(
                SkinSize(1080, 2340),
                listOf(rect(0f, 120f, 1080f, 720f)),
                SkinBackground(0xFF112233.toInt(), "bg-dark"),
                SkinFrame(rect(0f, 100f, 1080f, 840f), SkinFrameColors(0xFF000000.toInt(), 0x80FFFFFF.toInt(), 0xFF00AA00.toInt(), SkinIconTone.DARK), "bezel"),
                listOf(
                    SkinElement("dpad", SkinElementType.DPAD, "dpad", rect(60f, 1300f, 400f, 400f), "dpad", colors = mapOf("pad" to 0xFF333333.toInt(), "ball" to 0xFFAAAAAA.toInt())),
                    SkinElement("a", SkinElementType.BUTTON, "a", rect(800f, 1350f, 180.5f, 180.5f), "face", SkinShape.CIRCLE, "A", mapOf("button" to 0xFFCC0000.toInt(), "letter" to 0xFFFFFFFF.toInt()), "a-red"),
                    SkinElement("start", SkinElementType.BUTTON, "start", rect(560f, 2100f, 160f, 60f), shape = SkinShape.PILL),
                    SkinElement("stick", SkinElementType.STICK, "analogStick", rect(100f, 1800f, 300f, 300f), colors = mapOf("base" to 0xFF222222.toInt(), "knob" to 0xFF555555.toInt())),
                    SkinElement("save", SkinElementType.ACTION, "quickSave", rect(20f, 110f, 60f, 60f)),
                    SkinElement("key-1", SkinElementType.KEYPAD, "keypad1", rect(400f, 1900f, 80f, 80f), "keypad", SkinShape.RECT, "1", mapOf("letter" to 0xFF000000.toInt())),
                ),
            ),
            SkinLayoutId.FOLD_LANDSCAPE to SkinLayout(SkinSize(2208, 1768), listOf(rect(400f, 0f, 1400f, 1000f))),
        ),
    )

    private val minimal = """{"format":1,"console":"GBA","name":"Mini","layouts":{"phone-portrait":
        {"size":{"width":100,"height":200},"screens":[{"x":0,"y":0,"width":100,"height":60}]}}}"""

    private fun json(skin: OpenEmuxSkin = full) = JSONObject(SkinFormat.toJson(skin))

    private fun JSONObject.layout(id: String = "phone-portrait") = getJSONObject("layouts").getJSONObject(id)
    private fun JSONObject.element(i: Int) = layout().getJSONArray("elements").getJSONObject(i)

    private fun refusedText(error: SkinError, path: String? = null, json: () -> String) {
        try {
            SkinFormat.parse(json())
            fail("expected $error")
        } catch (e: SkinFormatException) {
            assertEquals(e.message, error, e.error)
            path?.let { assertEquals(it, e.path) }
        }
    }

    private fun refused(error: SkinError, path: String? = null, edit: JSONObject.() -> Unit) =
        refusedText(error, path) { json().apply(edit).toString() }

    @Test fun aWrittenSkinReadsBackTheSame() {
        assertEquals(full, SkinFormat.parse(SkinFormat.toJson(full)))
        val mini = SkinFormat.parse(minimal)
        assertEquals(mini, SkinFormat.parse(SkinFormat.toJson(mini)))
        assertEquals(SkinBackground(), mini.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).background)
        assertNull(mini.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).frame)
        assertEquals(emptyList<SkinElement>(), mini.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements)
    }

    @Test fun theWriterKeepsItsOwnOrderAndLeavesUnsetKeysOut() {
        val text = SkinFormat.toJson(full)
        assertTrue(text.startsWith("{\n  \"format\": 1,\n  \"console\": \"GBA\","))
        assertTrue(text.endsWith("}\n"))
        assertTrue("\"x\": 60," in text)
        assertTrue("\"width\": 180.5," in text)
        assertTrue("\"activeIcon\": \"dark\"" in text)
        assertTrue("\"icons\": \"#FFFFFF80\"" in text)
        assertTrue("\"color\": \"#112233\"" in text)
        val root = JSONObject(text)
        assertEquals(JSONArray(listOf("phone", "fold")).toString(), root.getJSONArray("forms").toString())
        // The D-pad's bind is implied; unset keys and empty colour sets are left out.
        assertFalse(root.element(0).has("bind"))
        assertFalse(root.element(2).has("colors") || root.element(2).has("group") || root.element(2).has("label"))
        val fold = root.layout("fold-landscape")
        assertFalse(fold.has("background") || fold.has("frame"))
        assertEquals(0, fold.getJSONArray("elements").length())
        val bare = full.copy(layouts = mapOf(SkinLayoutId.PHONE_PORTRAIT to full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).copy(frame = SkinFrame(rect(0f, 0f, 10f, 10f)))))
        assertFalse(json(bare).layout().getJSONObject("frame").has("colors"))
        assertFalse(json(bare).layout().getJSONObject("frame").has("image"))
    }

    @Test fun theFormsFollowTheLayouts() {
        assertEquals(listOf(SkinForm.PHONE, SkinForm.FOLD), full.forms)
        val all = full.copy(layouts = SkinLayoutId.entries.associateWith { full.layouts.getValue(SkinLayoutId.FOLD_LANDSCAPE) })
        assertEquals(SkinForm.entries, all.forms)
        val tablet = full.copy(layouts = mapOf(SkinLayoutId.TABLET_LANDSCAPE to full.layouts.getValue(SkinLayoutId.FOLD_LANDSCAPE)))
        assertEquals(listOf(SkinForm.TABLET), tablet.forms)
        // The file's "forms" is informative: the layouts decide.
        val read = SkinFormat.parse(json().put("forms", JSONArray(listOf("tablet"))).toString())
        assertEquals(listOf(SkinForm.PHONE, SkinForm.FOLD), read.forms)
    }

    @Test fun theLayoutIdsAreTheFolderNames() {
        assertEquals(
            listOf("phone-portrait", "phone-landscape", "tablet-portrait", "tablet-landscape", "fold-portrait", "fold-landscape"),
            SkinLayoutId.entries.map { it.id },
        )
        assertEquals(SkinLayoutId.FOLD_PORTRAIT, SkinLayoutId.byId("fold-portrait"))
        assertNull(SkinLayoutId.byId("watch-portrait"))
    }

    @Test fun layoutsComeOutInTheirOwnOrderWhateverTheFiles() {
        val text = """{"format":1,"console":"GBA","name":"N","layouts":{
            "fold-landscape":{"size":{"width":10,"height":10},"screens":[{"x":0,"y":0,"width":5,"height":5}]},
            "phone-portrait":{"size":{"width":10,"height":10},"screens":[{"x":0,"y":0,"width":5,"height":5}]}}}"""
        assertEquals(listOf(SkinLayoutId.PHONE_PORTRAIT, SkinLayoutId.FOLD_LANDSCAPE), SkinFormat.parse(text).layouts.keys.toList())
    }

    @Test fun eachElementNamesItsImageFiles() {
        val e = full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements
        assertEquals(listOf("dpad.png", "dpad-ball.png"), e[0].imageFiles)
        assertEquals(listOf("a-red.png"), e[1].imageFiles)
        assertEquals(listOf("stick-base.png", "stick-knob.png"), e[3].imageFiles)
        assertEquals(listOf("key-1.png"), e[5].imageFiles)
        assertEquals("background.png", SkinBackground().imageFile)
        assertEquals("frame.png", SkinFrame(rect(0f, 0f, 1f, 1f)).imageFile)
    }

    /** [skin] unpacked in a folder with skin.json and [images] in its layouts' folders. */
    private fun folder(skin: OpenEmuxSkin, vararg images: String): File {
        val dir = tmp.newFolder()
        File(dir, "skin.json").writeText(SkinFormat.toJson(skin))
        File(dir, "README.txt").writeText("ignored")
        images.forEach { File(dir, it).apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(1, 2, 3)) }
        return dir
    }

    @Test fun aFolderReadsWithItsImagesResolved() {
        val pkg = SkinFormat.readFolder(folder(full, "phone-portrait/bg-dark.png", "phone-portrait/dpad.png", "phone-portrait/a-red.png", "tablet-portrait/x.png"))
        assertEquals(full, pkg.skin)
        val p = SkinLayoutId.PHONE_PORTRAIT
        val elements = full.layouts.getValue(p).elements
        assertEquals("phone-portrait/bg-dark.png", pkg.background(p))
        assertNull(pkg.frame(p)) // bezel.png is missing: the frame's colours are drawn
        assertEquals(listOf("phone-portrait/dpad.png", null), pkg.images(p, elements[0]))
        assertEquals(listOf("phone-portrait/a-red.png"), pkg.images(p, elements[1]))
        assertNull(pkg.background(SkinLayoutId.FOLD_LANDSCAPE))
        assertNull(pkg.frame(SkinLayoutId.FOLD_LANDSCAPE)) // the layout has no frame
        assertNull(pkg.background(SkinLayoutId.TABLET_PORTRAIT)) // a folder with no layout entry is not a layout
        assertEquals(listOf<Byte>(1, 2, 3), pkg.source.open("phone-portrait/dpad.png")!!.use { it.readBytes() }.toList())
        assertNull(pkg.source.open("phone-portrait/frame.png"))
    }

    @Test fun anImageMayBeWebpInsteadOfPng() {
        // Issue 806: <name>.webp stands for <name>.png, in the layout's folder and its keypad page's.
        assertEquals(listOf("a.png", "a.webp"), SkinFormat.imageNames("a.png"))
        assertEquals(listOf("keypad/key-1.png", "keypad/key-1.webp"), SkinFormat.imageNames("keypad/key-1.png"))
        val pkg = SkinFormat.readFolder(folder(full, "phone-portrait/bg-dark.webp", "phone-portrait/dpad.png", "phone-portrait/dpad-ball.webp"))
        val p = SkinLayoutId.PHONE_PORTRAIT
        assertEquals("phone-portrait/bg-dark.webp", pkg.background(p))
        assertEquals(listOf("phone-portrait/dpad.png", "phone-portrait/dpad-ball.webp"), pkg.images(p, full.layouts.getValue(p).elements[0]))
        assertEquals("phone-portrait/x.webp", SkinPackage(full, FolderSkinSource(folder(full, "phone-portrait/x.webp"))).image(p, "x.png"))
        assertNull(pkg.image(p, "nothing.png"))
    }

    @Test fun anImageAsBothPngAndWebpIsADuplicate() {
        val dir = folder(full, "phone-portrait/dpad.png", "fold-landscape/x.png", "fold-landscape/x.webp")
        val e = assertThrows(SkinFormatException::class.java) { SkinFormat.readFolder(dir) }
        assertEquals(SkinError.DUPLICATE_ID, e.error)
        assertEquals("layouts.fold-landscape", e.path)
        assertTrue(e.message!!, "x.png and x.webp" in e.message!!)
        // One name in two layouts, or a pair in a folder that is not one of the skin's layouts, is fine.
        SkinFormat.readFolder(folder(full, "phone-portrait/x.png", "fold-landscape/x.webp", "tablet-portrait/x.png", "tablet-portrait/x.webp", "notes/x.png", "notes/x.webp"))
        // In a keypad page's folder too.
        val keypad = folder(full, "phone-portrait/keypad/key-1.png", "phone-portrait/keypad/key-1.webp")
        assertEquals("layouts.phone-portrait", assertThrows(SkinFormatException::class.java) { SkinFormat.readFolder(keypad) }.path)
    }

    @Test fun aFolderWithNoSkinJsonIsRefused() {
        val dir = tmp.newFolder()
        File(dir, "phone-portrait").mkdirs()
        assertError(SkinError.NO_SKIN_JSON) { SkinFormat.readFolder(dir) }
    }

    @Test fun anOversizedSkinJsonIsRefused() {
        val dir = tmp.newFolder()
        File(dir, "skin.json").writeText(" ".repeat(SkinFormat.MAX_JSON_BYTES + 1))
        assertError(SkinError.TOO_LARGE) { SkinFormat.readFolder(dir) }
    }

    private fun zip(entries: Map<String, ByteArray>): File {
        val file = File.createTempFile("skin", ".zip", tmp.root)
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { (name, bytes) ->
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    @Test fun aZipReadsWithTheSkinAtItsRootOrInOneFolder() {
        val json = SkinFormat.toJson(full).toByteArray()
        val atRoot = SkinFormat.readZip(zip(mapOf("skin.json" to json, "phone-portrait/" to ByteArray(0), "phone-portrait/dpad.png" to byteArrayOf(9))))
        assertEquals(full, atRoot.skin)
        assertEquals("phone-portrait/dpad.png", atRoot.images(SkinLayoutId.PHONE_PORTRAIT, full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[0])[0])
        assertEquals(listOf<Byte>(9), atRoot.source.open("phone-portrait/dpad.png")!!.use { it.readBytes() }.toList())
        assertNull(atRoot.source.open("phone-portrait/a.png"))

        val inFolder = SkinFormat.readZip(zip(mapOf("My skin/skin.json" to json, "My skin/phone-portrait/bg-dark.png" to byteArrayOf(7))))
        assertEquals(full, inFolder.skin)
        assertEquals("phone-portrait/bg-dark.png", inFolder.background(SkinLayoutId.PHONE_PORTRAIT))
        // The single-byte read goes through the same entry.
        assertEquals(7, inFolder.source.open("phone-portrait/bg-dark.png")!!.use { it.read() })
    }

    @Test fun aZipsEntriesThatLeaveTheSkinAreIgnored() {
        val source = ZipSkinSource(zip(mapOf("skin.json" to minimal.toByteArray(), "../evil.png" to byteArrayOf(1), "a/../../b.png" to byteArrayOf(1), "/abs.png" to byteArrayOf(1), "c\\d.png" to byteArrayOf(1))))
        assertEquals(setOf("skin.json"), source.files)
        assertTrue(SkinFormat.safePath("phone-portrait/a.png"))
        assertFalse(SkinFormat.safePath("phone-portrait/../a.png"))
    }

    @Test fun aZipMadeOnMacosReadsFromItsSingleFolder() {
        val json = SkinFormat.toJson(full).toByteArray()
        val pkg = SkinFormat.readZip(zip(mapOf("My skin/skin.json" to json, "__MACOSX/My skin/._skin.json" to byteArrayOf(0))))
        assertEquals(full, pkg.skin)
        assertEquals(setOf("skin.json"), pkg.source.files)
    }

    @Test fun aZipWithNoSkinJsonOrTwoFoldersIsRefused() {
        assertError(SkinError.NO_SKIN_JSON) { SkinFormat.readZip(zip(mapOf("a/skin.json" to minimal.toByteArray(), "b/x.png" to byteArrayOf(1)))) }
        assertError(SkinError.NO_SKIN_JSON) { SkinFormat.readZip(zip(mapOf("x.png" to byteArrayOf(1)))) }
        assertError(SkinError.NO_SKIN_JSON) { SkinFormat.readZip(zip(mapOf("skin/x.png" to byteArrayOf(1)))) }
    }

    @Test fun aFileThatIsNotAZipIsRefused() {
        val file = File(tmp.root, "not.zip").apply { writeText("hello") }
        assertError(SkinError.BAD_PACKAGE) { SkinFormat.readZip(file) }
        assertError(SkinError.BAD_PACKAGE) { SkinFormat.readZip(File(tmp.root, "missing.zip")) }
        // A zip whose skin.json entry is damaged (its local header's signature broken) fails while it is opened.
        val damaged = zip(mapOf("skin.json" to minimal.toByteArray()))
        damaged.writeBytes(damaged.readBytes().also { it[0] = 0 })
        assertError(SkinError.BAD_PACKAGE) { SkinFormat.readZip(damaged) }
    }

    private fun assertError(error: SkinError, block: () -> Unit) {
        try {
            block()
            fail("expected $error")
        } catch (e: SkinFormatException) {
            assertEquals(error, e.error)
        }
    }

    @Test fun theTopLevelIsChecked() {
        refusedText(SkinError.BAD_JSON, "") { "not json" }
        refusedText(SkinError.BAD_JSON) { "[1]" }
        refused(SkinError.MISSING_KEY, "format") { remove("format") }
        refused(SkinError.MISSING_KEY, "format") { put("format", JSONObject.NULL) }
        refused(SkinError.BAD_VALUE, "format") { put("format", "1") }
        refused(SkinError.BAD_VALUE, "format") { put("format", 1.5) }
        refused(SkinError.UNSUPPORTED_FORMAT, "format") { put("format", 2) }
        refused(SkinError.UNKNOWN_CONSOLE, "console") { put("console", "XBOX") }
        refused(SkinError.BAD_VALUE, "console") { put("console", 3) }
        refused(SkinError.BAD_VALUE, "name") { put("name", "  ") }
        refused(SkinError.MISSING_KEY, "layouts") { remove("layouts") }
        refused(SkinError.BAD_VALUE, "layouts") { put("layouts", JSONArray()) }
        refused(SkinError.NO_LAYOUTS, "layouts") { put("layouts", JSONObject()) }
        refused(SkinError.UNKNOWN_LAYOUT, "layouts.watch") { getJSONObject("layouts").put("watch", JSONObject()) }
        refused(SkinError.BAD_VALUE, "layouts.fold-landscape") { getJSONObject("layouts").put("fold-landscape", 1) }
    }

    @Test fun aLayoutsSizeAndScreensAreChecked() {
        refused(SkinError.MISSING_KEY, "layouts.phone-portrait.size") { layout().remove("size") }
        refused(SkinError.BAD_SIZE, "layouts.phone-portrait.size") { layout().getJSONObject("size").put("width", 0) }
        refused(SkinError.BAD_SIZE, "layouts.phone-portrait.size") { layout().getJSONObject("size").put("height", -5) }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.size.width") { layout().getJSONObject("size").put("width", 10.5) }
        refused(SkinError.MISSING_KEY, "layouts.phone-portrait.screens") { layout().remove("screens") }
        refused(SkinError.BAD_SCREENS, "layouts.phone-portrait.screens") { layout().put("screens", JSONArray()) }
        refused(SkinError.BAD_SCREENS, "layouts.phone-portrait.screens") {
            layout().getJSONArray("screens").put(layout().getJSONArray("screens").get(0))
        }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.screens[0]") { layout().put("screens", JSONArray(listOf(1))) }
        refused(SkinError.OUT_OF_LAYOUT, "layouts.phone-portrait.screens[0]") { layout().getJSONArray("screens").getJSONObject(0).put("x", 10) }
        refused(SkinError.BAD_SIZE, "layouts.phone-portrait.screens[0]") { layout().getJSONArray("screens").getJSONObject(0).put("height", 0) }
        refused(SkinError.MISSING_KEY, "layouts.phone-portrait.screens[0].y") { layout().getJSONArray("screens").getJSONObject(0).remove("y") }
    }

    @Test fun theNdsHasTwoScreens() {
        val screen = """{"x":0,"y":0,"width":256,"height":192}"""
        val nds = { screens: String -> """{"format":1,"console":"NDS","name":"DS","layouts":{"phone-portrait":{"size":{"width":256,"height":800},"screens":[$screens]}}}""" }
        assertEquals(2, SkinFormat.parse(nds("$screen,$screen")).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screens.size)
        refusedText(SkinError.BAD_SCREENS) { nds(screen) }
    }

    @Test fun rectsMustStayInTheLayout() {
        listOf("x" to -1, "y" to -1).forEach { (k, v) ->
            refused(SkinError.OUT_OF_LAYOUT, "layouts.phone-portrait.elements[1]") { element(1).put(k, v) }
        }
        refused(SkinError.OUT_OF_LAYOUT) { element(1).put("x", 1000) }
        refused(SkinError.OUT_OF_LAYOUT) { element(1).put("y", 2300) }
        refused(SkinError.OUT_OF_LAYOUT, "layouts.phone-portrait.frame") { layout().getJSONObject("frame").put("width", 2000) }
        refused(SkinError.BAD_SIZE, "layouts.phone-portrait.elements[1]") { element(1).put("width", 0) }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.elements[1].x") { element(1).put("x", "left") }
    }

    @Test fun theBackgroundAndFrameAreChecked() {
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.background") { layout().put("background", "black") }
        refused(SkinError.BAD_COLOR, "layouts.phone-portrait.background.color") { layout().getJSONObject("background").put("color", "#12345") }
        refused(SkinError.BAD_COLOR) { layout().getJSONObject("background").put("color", "red") }
        refused(SkinError.BAD_ID, "layouts.phone-portrait.background.image") { layout().getJSONObject("background").put("image", "../bg") }
        refused(SkinError.BAD_ID) { layout().getJSONObject("background").put("image", "bg.png") }
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.frame.colors.glow") { layout().getJSONObject("frame").getJSONObject("colors").put("glow", "#000000") }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.frame.colors.activeIcon") { layout().getJSONObject("frame").getJSONObject("colors").put("activeIcon", "grey") }
        refused(SkinError.BAD_COLOR, "layouts.phone-portrait.frame.colors.icons") { layout().getJSONObject("frame").getJSONObject("colors").put("icons", "#GGGGGG") }
        refused(SkinError.BAD_ID, "layouts.phone-portrait.frame.image") { layout().getJSONObject("frame").put("image", "Bezel") }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.elements") { layout().put("elements", JSONObject()) }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.elements[0]") { layout().getJSONArray("elements").put(0, "dpad") }
    }

    @Test fun aFrameWithNoColoursOrImageReadsAsDefaults() {
        val text = json().apply {
            layout().getJSONObject("frame").remove("colors")
            layout().getJSONObject("frame").remove("image")
        }.toString()
        val frame = SkinFormat.parse(text).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).frame!!
        assertEquals(SkinFrameColors(), frame.colors)
        assertNull(frame.image)
        val partial = json().apply { layout().getJSONObject("frame").put("colors", JSONObject().put("icons", "#FFFFFF")) }.toString()
        assertEquals(SkinFrameColors(icons = 0xFFFFFFFF.toInt()), SkinFormat.parse(partial).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).frame!!.colors)
    }

    @Test fun elementsAreChecked() {
        refused(SkinError.MISSING_KEY, "layouts.phone-portrait.elements[1].id") { element(1).remove("id") }
        refused(SkinError.BAD_ID, "layouts.phone-portrait.elements[1].id") { element(1).put("id", "A") }
        refused(SkinError.BAD_ID) { element(1).put("id", "a/b") }
        refused(SkinError.BAD_ID) { element(1).put("id", "-a") }
        refused(SkinError.DUPLICATE_ID, "layouts.phone-portrait.elements[2].id") { element(2).put("id", "a") }
        refused(SkinError.DUPLICATE_ID, "layouts.phone-portrait.elements[2]") { element(2).put("id", "bg-dark") }
        refused(SkinError.DUPLICATE_ID) { element(2).put("image", "a-red") }
        refused(SkinError.UNKNOWN_TYPE, "layouts.phone-portrait.elements[1].type") { element(1).put("type", "trigger") }
        refused(SkinError.MISSING_KEY, "layouts.phone-portrait.elements[1].bind") { element(1).remove("bind") }
        refused(SkinError.UNKNOWN_BIND, "layouts.phone-portrait.elements[1].bind") { element(1).put("bind", "jump") }
        refused(SkinError.BIND_NOT_FOR_TYPE, "layouts.phone-portrait.elements[3].bind") { element(3).put("bind", "a") }
        refused(SkinError.BIND_NOT_FOR_TYPE) { element(4).put("bind", "a") }
        refused(SkinError.BIND_NOT_FOR_TYPE) { element(5).put("bind", "start") }
        refused(SkinError.BIND_NOT_FOR_TYPE) { element(1).put("bind", "keypad2") }
        refused(SkinError.BIND_NOT_FOR_TYPE, "layouts.phone-portrait.elements[0].bind") { element(0).put("bind", "up") }
        refused(SkinError.BAD_SHAPE, "layouts.phone-portrait.elements[1].shape") { element(1).put("shape", "star") }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.elements[1].label") { element(1).put("label", 1) }
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.elements[1].colors.pad") { element(1).getJSONObject("colors").put("pad", "#000000") }
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.elements[4].colors.button") { element(4).put("colors", JSONObject().put("button", "#000000")) }
        refused(SkinError.BAD_COLOR, "layouts.phone-portrait.elements[1].colors.letter") { element(1).getJSONObject("colors").put("letter", "#FFF") }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.elements[1].colors.letter") { element(1).getJSONObject("colors").put("letter", 1) }
        refused(SkinError.BAD_ID, "layouts.phone-portrait.elements[1].image") { element(1).put("image", "a.png") }
    }

    @Test fun aDpadsBindIsImpliedOrDpad() {
        val withBind = json().apply { element(0).put("bind", "dpad") }.toString()
        assertEquals("dpad", SkinFormat.parse(withBind).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[0].bind)
        assertEquals("dpad", SkinFormat.parse(SkinFormat.toJson(full)).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[0].bind)
        // Only the D-pad's own bind is left out on writing.
        assertFalse("\"bind\": \"dpad\"" in SkinFormat.toJson(full))
    }

    @Test fun aSecondDpadKeepsItsBind() {
        val second = json().apply { element(0).put("bind", "dpad2") }.toString()
        val skin = SkinFormat.parse(second)
        assertEquals("dpad2", skin.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[0].bind)
        // Written back with its bind, so it reads as the second D-pad again.
        assertTrue("\"bind\": \"dpad2\"" in SkinFormat.toJson(skin))
        assertEquals(skin, SkinFormat.parse(SkinFormat.toJson(skin)))
        // A button's name is still not a D-pad's.
        refused(SkinError.BIND_NOT_FOR_TYPE, "layouts.phone-portrait.elements[0].bind") { element(0).put("bind", "a") }
        refused(SkinError.BIND_NOT_FOR_TYPE, "layouts.phone-portrait.elements[1].bind") { element(1).put("bind", "dpad2") }
    }

    @Test fun aColourPartSetToNullReadsAsLeftOut() {
        val text = json().apply { element(1).put("colors", JSONObject().put("button", JSONObject.NULL).put("letter", "#FFFFFF")) }.toString()
        val a = SkinFormat.parse(text).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[1]
        assertEquals(mapOf("letter" to 0xFFFFFFFF.toInt()), a.colors)
    }

    @Test fun colourPartsComeOutInTheTypesOrderAndAlphaIsKept() {
        val text = json().apply { element(1).put("colors", JSONObject().put("letter", "#ffffff").put("button", "#00000080")) }.toString()
        val a = SkinFormat.parse(text).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[1]
        assertEquals(listOf("button", "letter"), a.colors.keys.toList())
        assertEquals(0x80000000.toInt(), a.colors["button"])
        assertEquals(0xFFFFFFFF.toInt(), a.colors["letter"])
    }

    @Test fun unknownKeysAreIgnored() {
        val text = json().apply {
            put("author", "someone")
            layout().put("notes", JSONArray())
            element(1).put("haptics", true)
        }.toString()
        assertEquals(full, SkinFormat.parse(text))
        // A null reads as the key left out.
        val nulled = json().apply { element(1).put("label", JSONObject.NULL) }.toString()
        assertNull(SkinFormat.parse(nulled).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements[1].label)
    }

    @Test fun eachTypeTakesItsOwnBinds() {
        assertEquals(setOf("dpad", "dpad2"), SkinFormat.bindsFor(SkinElementType.DPAD))
        assertEquals(setOf("analogStick", "rightAnalogStick"), SkinFormat.bindsFor(SkinElementType.STICK))
        assertEquals(12, SkinFormat.bindsFor(SkinElementType.KEYPAD).size)
        assertTrue("keypadStar" in SkinFormat.bindsFor(SkinElementType.KEYPAD) && "keypad0" in SkinFormat.bindsFor(SkinElementType.KEYPAD))
        assertTrue("slowMotion" in SkinFormat.bindsFor(SkinElementType.ACTION) && "screens" in SkinFormat.bindsFor(SkinElementType.ACTION))
        // A button takes what a Delta or Manic skin may name, quick actions included.
        assertTrue(listOf("a", "l1", "cUp", "mode", "quickSave", "slowMotion").all { it in SkinFormat.bindsFor(SkinElementType.BUTTON) })
        assertFalse("analogStick" in SkinFormat.bindsFor(SkinElementType.BUTTON))
    }

    @Test fun theDocumentsExampleIsAValidSkin() {
        // Gradle runs the unit tests from the module's folder, where docs/ is.
        val doc = File("docs/skin-format.md").readText()
        val example = doc.substringAfter("```json\n").substringBefore("```")
        val skin = SkinFormat.parse(example)
        assertEquals(Console.GBA, skin.console)
        assertEquals(listOf(SkinForm.PHONE), skin.forms)
        assertEquals(5, skin.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements.size)
        // Every error kind is in the document's table.
        SkinError.entries.forEach { assertTrue(it.name, "| `${it.name}` |" in doc) }
    }

    @Test fun theErrorSaysWhatAndWhere() {
        assertEquals("BAD_COLOR at layouts.x.color: red", SkinFormatException(SkinError.BAD_COLOR, "layouts.x.color", "red").message)
        assertEquals("NO_SKIN_JSON at skin", SkinFormatException(SkinError.NO_SKIN_JSON, "").message)
    }

    @Test fun theEnumsLookUpByTheirIds() {
        assertEquals(SkinElementType.KEYPAD, SkinElementType.byId("keypad"))
        assertEquals(SkinShape.PILL, SkinShape.byId("pill"))
        assertEquals(SkinIconTone.LIGHT, SkinIconTone.byId("light"))
        assertNull(SkinShape.byId("Pill"))
        assertTrue(SkinRect(0f, 0f, 10f, 10f).inside(SkinSize(10, 10)))
        assertFalse(SkinRect(0f, 0f, 10.5f, 10f).inside(SkinSize(10, 10)))
    }

    // Issue 772: a layout's keypad page.

    private val keypadPage = SkinKeypadPage(
        listOf(
            SkinElement("dpad", SkinElementType.DPAD, "dpad", rect(60f, 1300f, 400f, 400f)),
            SkinElement("key-1", SkinElementType.KEYPAD, "keypad1", rect(600f, 1300f, 120f, 100f), "keypad", SkinShape.RECT, "1"),
            SkinElement("key-star", SkinElementType.KEYPAD, "keypadStar", rect(600f, 1420f, 120f, 100f), label = "CLR"),
            SkinElement("keypad-toggle", SkinElementType.BUTTON, SkinFormat.KEYPAD_TOGGLE, rect(500f, 2100f, 160f, 60f), "center", SkinShape.PILL, "CONTROLS"),
        ),
        SkinBackground(0xFF101010.toInt()),
    )

    private val withKeypad = full.copy(
        layouts = full.layouts + (SkinLayoutId.PHONE_PORTRAIT to full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).copy(keypad = keypadPage)),
    )

    private fun JSONObject.keypad() = layout().getJSONObject("keypad")

    @Test fun aKeypadPageReadsBackTheSame() {
        assertEquals(withKeypad, SkinFormat.parse(SkinFormat.toJson(withKeypad)))
        val noBackground = withKeypad.copy(layouts = mapOf(SkinLayoutId.PHONE_PORTRAIT to
            withKeypad.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).copy(keypad = keypadPage.copy(background = null))))
        assertEquals(noBackground, SkinFormat.parse(SkinFormat.toJson(noBackground)))
        val text = SkinFormat.toJson(withKeypad)
        // After the layout's controls, its background before its own controls.
        assertTrue(text.indexOf("\"keypad\": {") > text.indexOf("\"elements\""))
        assertTrue("\"bind\": \"keypadToggle\"" in text)
        // A layout with no keypad page writes none.
        assertFalse("\"keypad\": {" in SkinFormat.toJson(full))
    }

    @Test fun anEmptyKeypadBackgroundIsTheLayouts() {
        val skin = SkinFormat.parse(json(withKeypad).apply { keypad().put("background", JSONObject()) }.toString())
        val layout = skin.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT)
        assertNull(layout.keypad!!.background)
        assertEquals(layout.background, layout.background(keypadPage = true))
        assertEquals(keypadPage.background, withKeypad.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).background(keypadPage = true))
        assertEquals(layout.background, layout.background(keypadPage = false))
        // An image of its own and no colour: the layout's colour behind it.
        val imageOnly = layout.copy(keypad = SkinKeypadPage(emptyList(), SkinBackground(image = "kp")))
        assertEquals(SkinBackground(layout.background.color, "kp"), imageOnly.background(keypadPage = true))
    }

    @Test fun thePageShownGivesItsControls() {
        val layout = withKeypad.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT)
        assertEquals(keypadPage.elements, layout.elements(keypadPage = true))
        assertEquals(layout.elements, layout.elements(keypadPage = false))
        // A layout with none has no keypad controls.
        assertEquals(emptyList<SkinElement>(), full.layouts.getValue(SkinLayoutId.FOLD_LANDSCAPE).elements(keypadPage = true))
    }

    @Test fun aKeypadPageWithoutItsToggleIsNotClosable() {
        assertTrue(keypadPage.closable)
        assertFalse(SkinKeypadPage(keypadPage.elements.filter { it.bind != SkinFormat.KEYPAD_TOGGLE }).closable)
    }

    @Test fun aKeypadPageIsCheckedLikeTheLayout() {
        fun refusedKeypad(error: SkinError, path: String, edit: JSONObject.() -> Unit) =
            refusedText(error, path) { json(withKeypad).apply(edit).toString() }
        refusedKeypad(SkinError.MISSING_KEY, "layouts.phone-portrait.keypad.elements") { keypad().remove("elements") }
        refusedKeypad(SkinError.BAD_VALUE, "layouts.phone-portrait.keypad") { layout().put("keypad", "yes") }
        refusedKeypad(SkinError.DUPLICATE_ID, "layouts.phone-portrait.keypad.elements[2].id") {
            keypad().getJSONArray("elements").getJSONObject(2).put("id", "key-1")
        }
        refusedKeypad(SkinError.DUPLICATE_ID, "layouts.phone-portrait.keypad.elements[2]") {
            keypad().getJSONArray("elements").getJSONObject(2).put("image", "key-1")
        }
        refusedKeypad(SkinError.DUPLICATE_ID, "layouts.phone-portrait.keypad.elements[1]") {
            keypad().put("background", JSONObject().put("image", "key-1"))
        }
        refusedKeypad(SkinError.OUT_OF_LAYOUT, "layouts.phone-portrait.keypad.elements[1]") {
            keypad().getJSONArray("elements").getJSONObject(1).put("x", 5000)
        }
        refusedKeypad(SkinError.BIND_NOT_FOR_TYPE, "layouts.phone-portrait.keypad.elements[1].bind") {
            keypad().getJSONArray("elements").getJSONObject(1).put("bind", SkinFormat.KEYPAD_TOGGLE)
        }
        refusedKeypad(SkinError.BAD_COLOR, "layouts.phone-portrait.keypad.background.color") {
            keypad().put("background", JSONObject().put("color", "red"))
        }
        // The page's ids and images are its own: the layout's "dpad" again is no clash.
        assertEquals("dpad", SkinFormat.parse(json(withKeypad).toString()).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).keypad!!.elements[0].id)
    }

    @Test fun aKeypadPagesImagesAreInItsFolder() {
        val p = SkinLayoutId.PHONE_PORTRAIT
        val pkg = SkinFormat.readFolder(folder(withKeypad, "phone-portrait/bg-dark.png", "phone-portrait/keypad/background.png",
            "phone-portrait/keypad/key-1.png", "phone-portrait/key-star.png"))
        val page = withKeypad.layouts.getValue(p).keypad!!
        assertEquals("phone-portrait/keypad/background.png", pkg.background(p, keypadPage = true))
        assertEquals("phone-portrait/bg-dark.png", pkg.background(p, keypadPage = false))
        assertEquals(listOf("phone-portrait/keypad/key-1.png"), pkg.images(p, page.elements[1], keypadPage = true))
        // A file in the layout's folder is not the page's.
        assertEquals(listOf<String?>(null), pkg.images(p, page.elements[2], keypadPage = true))
        assertEquals(listOf<String?>(null), pkg.images(p, page.elements[1], keypadPage = false))
        assertNull(pkg.keypadImage(p, "frame.png"))
        // No background of its own: the layout's, from the layout's folder.
        val shared = withKeypad.copy(layouts = mapOf(p to withKeypad.layouts.getValue(p).copy(keypad = page.copy(background = null))))
        val pkg2 = SkinFormat.readFolder(folder(shared, "phone-portrait/bg-dark.png"))
        assertEquals("phone-portrait/bg-dark.png", pkg2.background(p, keypadPage = true))
        // A layout with no keypad page: the layout's.
        assertNull(pkg2.background(SkinLayoutId.FOLD_LANDSCAPE, keypadPage = true))
    }

    // Issue 807: an NDS layout's screen-layout pages.

    private val dsFrame = SkinFrame(rect(0f, 0f, 1080f, 900f), SkinFrameColors(frame = 0xFF202020.toInt()))

    private val screenPages = mapOf(
        "top" to SkinScreenPage(
            listOf(rect(60f, 100f, 960f, 720f)), SkinBackground(image = "top-bg"),
            SkinFrame(rect(40f, 80f, 1000f, 760f), SkinFrameColors(frame = 0xFF303030.toInt())),
            listOf(SkinElement("screens", SkinElementType.ACTION, "screens", rect(20f, 20f, 60f, 60f))),
        ),
        "bottom" to SkinScreenPage(listOf(rect(60f, 100f, 960f, 720f))),
        "side" to SkinScreenPage(
            listOf(rect(0f, 300f, 540f, 405f), rect(540f, 300f, 540f, 405f)), SkinBackground(0xFF445566.toInt()),
            elements = listOf(SkinElement("a", SkinElementType.BUTTON, "a", rect(800f, 1600f, 160f, 160f))),
        ),
    )

    private val ds = OpenEmuxSkin(
        Console.NDS, "DS",
        mapOf(
            SkinLayoutId.PHONE_PORTRAIT to SkinLayout(
                SkinSize(1080, 2340), listOf(rect(156f, 60f, 768f, 576f), rect(156f, 636f, 768f, 576f)),
                SkinBackground(0xFF101010.toInt()), dsFrame,
                listOf(SkinElement("a", SkinElementType.BUTTON, "a", rect(800f, 1600f, 160f, 160f))),
                screenLayouts = screenPages,
            ),
        ),
    )

    private fun JSONObject.pages() = layout().getJSONObject("screenLayouts")

    private fun refusedDs(error: SkinError, path: String, edit: JSONObject.() -> Unit) =
        refusedText(error, path) { json(ds).apply(edit).toString() }

    @Test fun screenLayoutPagesReadBackTheSame() {
        assertEquals(ds, SkinFormat.parse(SkinFormat.toJson(ds)))
        val text = SkinFormat.toJson(ds)
        // After the layout's controls, in the cycle's order whatever the file's.
        assertTrue(text.indexOf("\"screenLayouts\": {") > text.indexOf("\"elements\""))
        val reordered = json(ds).apply {
            val pages = pages()
            layout().put("screenLayouts", JSONObject().put("side", pages.get("side")).put("top", pages.get("top")).put("bottom", pages.get("bottom")))
        }
        assertEquals(SkinScreenPage.IDS, SkinFormat.parse(reordered.toString()).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screenLayouts.keys.toList())
        // A page with only its screens writes only them and an empty controls list.
        assertEquals(setOf("screens", "elements"), json(ds).pages().getJSONObject("bottom").keys().asSequence().toSet())
        // A layout with none writes none.
        assertFalse("screenLayouts" in SkinFormat.toJson(full))
        assertEquals(emptyMap<String, SkinScreenPage>(), full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screenLayouts)
    }

    @Test fun aScreenLayoutPageIsALayoutOfItsOwn() {
        val layout = ds.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT)
        val top = layout.screenPage("top")!!
        assertEquals(layout.size, top.size)
        assertEquals(screenPages.getValue("top").screens, top.screens)
        assertEquals(screenPages.getValue("top").frame, top.frame)
        assertEquals(screenPages.getValue("top").elements, top.elements)
        // An image of its own and no colour: the layout's colour behind it.
        assertEquals(SkinBackground(0xFF101010.toInt(), "top-bg"), top.background)
        // No background of its own: the layout's; no frame of its own: none.
        val bottom = layout.screenPage("bottom")!!
        assertEquals(layout.background, bottom.background)
        assertNull(bottom.frame)
        assertEquals(emptyList<SkinElement>(), bottom.elements)
        assertEquals(SkinBackground(0xFF445566.toInt()), layout.screenPage("side")!!.background)
        assertTrue(top.screenLayouts.isEmpty())
        // The layout itself, both screens one over the other, is no page of its own.
        assertNull(layout.screenPage("stacked"))
        assertNull(full.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screenPage("top"))
    }

    @Test fun anEmptyScreenPageBackgroundIsTheLayouts() {
        val skin = SkinFormat.parse(json(ds).apply { pages().getJSONObject("side").put("background", JSONObject()) }.toString())
        assertNull(skin.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screenLayouts.getValue("side").background)
    }

    @Test fun screenLayoutPagesAreChecked() {
        val pages = "layouts.phone-portrait.screenLayouts"
        refusedDs(SkinError.UNKNOWN_SCREEN_LAYOUT, "$pages.stacked") { pages().put("stacked", pages().get("top")) }
        refusedDs(SkinError.INCOMPLETE_SCREEN_LAYOUTS, "$pages.side") { pages().remove("side") }
        refusedDs(SkinError.INCOMPLETE_SCREEN_LAYOUTS, "$pages.top") { layout().put("screenLayouts", JSONObject()) }
        refusedDs(SkinError.BAD_VALUE, pages) { layout().put("screenLayouts", "yes") }
        refusedDs(SkinError.BAD_SCREENS, "$pages.top.screens") {
            pages().getJSONObject("top").getJSONArray("screens").put(JSONObject().put("x", 0).put("y", 0).put("width", 10).put("height", 10))
        }
        refusedDs(SkinError.BAD_SCREENS, "$pages.side.screens") { pages().getJSONObject("side").getJSONArray("screens").remove(1) }
        refusedDs(SkinError.MISSING_KEY, "$pages.bottom.screens") { pages().getJSONObject("bottom").remove("screens") }
        refusedDs(SkinError.OUT_OF_LAYOUT, "$pages.side.screens[1]") {
            pages().getJSONObject("side").getJSONArray("screens").getJSONObject(1).put("x", 1000)
        }
        refusedDs(SkinError.OUT_OF_LAYOUT, "$pages.top.frame") { pages().getJSONObject("top").getJSONObject("frame").put("width", 5000) }
        refusedDs(SkinError.BAD_COLOR, "$pages.side.background.color") { pages().getJSONObject("side").put("background", JSONObject().put("color", "red")) }
        refusedDs(SkinError.UNKNOWN_BIND, "$pages.side.elements[0].bind") {
            pages().getJSONObject("side").getJSONArray("elements").getJSONObject(0).put("bind", "nothing")
        }
        refusedDs(SkinError.DUPLICATE_ID, "$pages.top.frame") { pages().getJSONObject("top").getJSONObject("frame").put("image", "top-bg") }
        refusedDs(SkinError.DUPLICATE_ID, "$pages.top.elements[0]") {
            pages().getJSONObject("top").getJSONArray("elements").getJSONObject(0).put("image", "frame")
        }
        // On any other console the key is refused, wherever it is.
        val gba = json(ds).apply { put("console", "GBA"); layout().put("screens", JSONArray().put(layout().getJSONArray("screens").get(0))) }
        refusedText(SkinError.SCREEN_LAYOUTS_NOT_NDS, pages) { gba.toString() }
        // The 3DS has two screens too (issue 1391): its skins take the same pages.
        val n3ds = ds.copy(console = Console.N3DS)
        assertEquals(n3ds, SkinFormat.parse(SkinFormat.toJson(n3ds)))
        // The page's ids and images are its own: the layout's "a" again is no clash.
        assertEquals("a", SkinFormat.parse(json(ds).toString()).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).screenLayouts.getValue("side").elements[0].id)
    }

    @Test fun aScreenLayoutPagesImagesAreInItsFolder() {
        val p = SkinLayoutId.PHONE_PORTRAIT
        val pkg = SkinFormat.readFolder(folder(ds, "phone-portrait/background.png", "phone-portrait/frame.png", "phone-portrait/a.png",
            "phone-portrait/top/top-bg.png", "phone-portrait/top/frame.png", "phone-portrait/top/screens.png", "phone-portrait/side/background.png"))
        val pages = ds.layouts.getValue(p).screenLayouts
        assertEquals("phone-portrait/top/top-bg.png", pkg.screenBackground(p, "top"))
        assertEquals("phone-portrait/top/frame.png", pkg.screenFrame(p, "top"))
        assertEquals(listOf("phone-portrait/top/screens.png"), pkg.screenImages(p, "top", pages.getValue("top").elements[0]))
        // No background of its own: the layout's; no frame: none.
        assertEquals("phone-portrait/background.png", pkg.screenBackground(p, "bottom"))
        assertNull(pkg.screenFrame(p, "bottom"))
        // A background of its own that the package lacks: none (its colour is drawn), never the layout's.
        assertNull(SkinFormat.readFolder(folder(ds, "phone-portrait/background.png")).screenBackground(p, "top"))
        // The layout's own files are not the page's.
        assertEquals(listOf<String?>(null), pkg.screenImages(p, "side", pages.getValue("side").elements[0]))
        assertEquals("phone-portrait/side/background.png", pkg.screenImage(p, "side", "background.png"))
        // A layout with no pages, or none in the skin: the layout's background, no frame.
        assertNull(pkg.screenBackground(SkinLayoutId.FOLD_LANDSCAPE, "top"))
        assertNull(pkg.screenFrame(SkinLayoutId.FOLD_LANDSCAPE, "top"))
    }

    @Test fun theNewErrorsAreNamed() {
        assertEquals(SkinError.UNKNOWN_SCREEN_LAYOUT, SkinError.valueOf("UNKNOWN_SCREEN_LAYOUT"))
        assertEquals(listOf("top", "bottom", "side"), SkinScreenPage.IDS)
        assertEquals(mapOf("top" to 1, "bottom" to 1, "side" to 2), SkinScreenPage.SCREENS)
    }

    // A control's relief, its turn, its label's place, and how much of them its image holds.

    /** Each of those keys set somewhere: a raised D-pad and button, a turned shoulder, a word under its pill, a rounded frame. */
    private val shaped = OpenEmuxSkin(
        Console.GBA, "Shaped",
        mapOf(
            SkinLayoutId.PHONE_PORTRAIT to SkinLayout(
                SkinSize(1080, 2340),
                listOf(rect(0f, 120f, 1080f, 720f)),
                frame = SkinFrame(rect(0f, 100f, 1080f, 840f), radius = 30f),
                elements = listOf(
                    SkinElement("dpad", SkinElementType.DPAD, "dpad", rect(60f, 1300f, 400f, 412f), depth = 12f, art = SkinArt.FACE,
                        colors = mapOf("pad" to 0xFF333333.toInt(), "relief" to 0xFF111111.toInt(), "letter" to 0xFFAAAAAA.toInt())),
                    SkinElement("a", SkinElementType.BUTTON, "a", rect(800f, 1350f, 180f, 192f), shape = SkinShape.CIRCLE, label = "A", depth = 12f,
                        colors = mapOf("button" to 0xFF7C4DFF.toInt(), "relief" to 0xFF472C94.toInt())),
                    SkinElement("l", SkinElementType.BUTTON, "l", rect(60f, 1000f, 200f, 120f), shape = SkinShape.RECT, label = "L", radius = 16.5f, rotation = -12f),
                    SkinElement("start", SkinElementType.BUTTON, "start", rect(560f, 2100f, 160f, 66f), shape = SkinShape.PILL, label = "START",
                        depth = 6f, labelSize = 30f, labelOffset = SkinPoint(0f, 66f), art = SkinArt.KEY),
                    SkinElement("key-1", SkinElementType.KEYPAD, "keypad1", rect(400f, 1900f, 80f, 80f), label = "1", radius = 0f, labelOffset = SkinPoint(-2.5f, 0f)),
                ),
            ),
        ),
    )

    @Test fun theReliefTheTurnAndTheLabelsPlaceReadBackTheSame() {
        assertEquals(shaped, SkinFormat.parse(SkinFormat.toJson(shaped)))
        val text = SkinFormat.toJson(shaped)
        val root = JSONObject(text)
        // Whole numbers without decimals, the others as they are; square corners asked for are said (left out is not square).
        assertTrue("\"depth\": 12," in text)
        assertTrue("\"radius\": 16.5," in text)
        assertTrue("\"rotation\": -12," in text)
        assertTrue("\"radius\": 0," in text)
        assertEquals(30, root.layout().getJSONObject("frame").getInt("radius"))
        val under = root.element(3).getJSONObject("labelOffset")
        assertEquals(listOf<Any>(0, 66), listOf(under.get("x"), under.get("y")))
        assertEquals(-2.5, root.element(4).getJSONObject("labelOffset").getDouble("x"), 0.0)
        assertEquals("key", root.element(3).getString("art"))
        assertEquals("face", root.element(0).getString("art"))
        // The whole image is the default: it is not said, and neither is anything else left unset.
        assertFalse(root.element(1).has("art") || root.element(1).has("radius") || root.element(1).has("rotation") || root.element(1).has("labelSize") || root.element(1).has("labelOffset"))
        assertFalse(root.element(2).has("depth"))
        assertFalse(Regex("\"(radius|rotation|depth|labelSize|labelOffset|art)\"").containsMatchIn(SkinFormat.toJson(full)))
    }

    @Test fun theWriterPutsThoseKeysWhereTheDocumentsTablesDo() {
        val text = SkinFormat.toJson(shaped)
        fun inOrder(chunk: String, vararg keys: String) {
            val at = keys.map { chunk.indexOf("\"$it\":") }
            assertTrue("${keys.toList()} at $at", at.all { it >= 0 } && at == at.sorted())
        }
        fun element(id: String, next: String) = text.substringAfter("\"id\": \"$id\"").substringBefore("\"id\": \"$next\"")
        inOrder(element("dpad", "a"), "height", "depth", "colors", "art")
        inOrder(element("l", "start"), "shape", "radius", "rotation", "label")
        inOrder(element("start", "key-1"), "shape", "depth", "label", "labelSize", "labelOffset", "art")
        inOrder(text.substringAfter("\"frame\": {").substringBefore("\"elements\""), "height", "radius")
        // The frame's radius before its colours and its image.
        val coloured = shaped.layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).let { it.copy(frame = it.frame!!.copy(colors = SkinFrameColors(frame = 1), image = "bezel")) }
        val frame = SkinFormat.toJson(shaped.copy(layouts = mapOf(SkinLayoutId.PHONE_PORTRAIT to coloured))).substringAfter("\"frame\": {").substringBefore("\"elements\"")
        inOrder(frame, "radius", "colors", "image")
    }

    @Test fun aControlsReliefTurnAndLabelAreChecked() {
        val e = "layouts.phone-portrait.elements[2]"
        refused(SkinError.BAD_VALUE, "$e.radius") { element(2).put("radius", -1) }
        refused(SkinError.BAD_VALUE, "$e.radius") { element(2).put("radius", "round") }
        refused(SkinError.BAD_VALUE, "$e.rotation") { element(2).put("rotation", 40.5) }
        refused(SkinError.BAD_VALUE, "$e.rotation") { element(2).put("rotation", -41) }
        refused(SkinError.BAD_VALUE, "$e.rotation") { element(2).put("rotation", "left") }
        refused(SkinError.BAD_VALUE, "$e.depth") { element(2).put("depth", -1) }
        // Start is 60 tall: its relief may take 45 of them and no more, or there would be no face left to press.
        refused(SkinError.BAD_VALUE, "$e.depth") { element(2).put("depth", 45.5) }
        refused(SkinError.BAD_VALUE, "$e.depth") { element(2).put("depth", 60) }
        refused(SkinError.BAD_VALUE, "$e.depth") { element(2).put("depth", true) }
        refused(SkinError.BAD_VALUE, "$e.labelSize") { element(2).put("labelSize", 0) }
        refused(SkinError.BAD_VALUE, "$e.labelSize") { element(2).put("labelSize", -12) }
        refused(SkinError.BAD_VALUE, "$e.labelSize") { element(2).put("labelSize", "big") }
        refused(SkinError.BAD_VALUE, "$e.labelOffset") { element(2).put("labelOffset", 12) }
        refused(SkinError.MISSING_KEY, "$e.labelOffset.y") { element(2).put("labelOffset", JSONObject().put("x", 0)) }
        refused(SkinError.MISSING_KEY, "$e.labelOffset.x") { element(2).put("labelOffset", JSONObject()) }
        refused(SkinError.BAD_VALUE, "$e.labelOffset.x") { element(2).put("labelOffset", JSONObject().put("x", "left").put("y", 0)) }
        refused(SkinError.BAD_VALUE, "$e.art") { element(2).put("art", "half") }
        refused(SkinError.BAD_VALUE, "$e.art") { element(2).put("art", "FULL") }
        refused(SkinError.BAD_VALUE, "$e.art") { element(2).put("art", 1) }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.frame.radius") { layout().getJSONObject("frame").put("radius", -0.5) }
        refused(SkinError.BAD_VALUE, "layouts.phone-portrait.frame.radius") { layout().getJSONObject("frame").put("radius", "round") }
        // On a keypad page too, with its own path.
        refusedText(SkinError.BAD_VALUE, "layouts.phone-portrait.keypad.elements[1].depth") {
            json(withKeypad).apply { keypad().getJSONArray("elements").getJSONObject(1).put("depth", 100) }.toString()
        }
    }

    @Test fun theLimitsThemselvesAreTaken() {
        val text = json().apply {
            element(1).put("rotation", 40).put("art", "face")
            element(2).put("radius", 0).put("rotation", -40).put("depth", 45).put("labelSize", 0.5).put("art", "full")
                .put("labelOffset", JSONObject().put("x", -5000).put("y", 0.25))
            layout().getJSONObject("frame").put("radius", 0)
        }.toString()
        val layout = SkinFormat.parse(text).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT)
        assertEquals(40f, layout.elements[1].rotation, 0f)
        assertEquals(SkinArt.FACE, layout.elements[1].art)
        val start = layout.elements[2]
        assertEquals(0f, start.radius)
        assertEquals(-40f, start.rotation, 0f)
        assertEquals(45f, start.depth, 0f)
        assertEquals(0.5f, start.labelSize)
        assertEquals(SkinArt.FULL, start.art)
        // A label may be put anywhere, off the layout too: it is the control's rect that has to be inside.
        assertEquals(SkinPoint(-5000f, 0.25f), start.labelOffset)
        assertEquals(0f, layout.frame!!.radius, 0f)
        // Each of them set to null reads as left out, like any other key.
        val nulled = json().apply {
            listOf("radius", "rotation", "depth", "labelSize", "labelOffset", "art").forEach { element(2).put(it, JSONObject.NULL) }
            layout().getJSONObject("frame").put("radius", JSONObject.NULL)
        }.toString()
        assertEquals(full, SkinFormat.parse(nulled))
    }

    @Test fun whatIsRaisedHasAReliefToPaintAndTheDpadItsArrows() {
        assertEquals(listOf(SkinElementType.BUTTON, SkinElementType.DPAD, SkinElementType.KEYPAD), SkinElementType.entries.filter { it.raised })
        val text = json().apply {
            element(0).put("colors", JSONObject().put("letter", "#111111").put("relief", "#222222").put("ball", "#333333").put("pad", "#444444"))
            element(1).put("colors", JSONObject().put("letter", "#111111").put("relief", "#222222").put("button", "#444444"))
            element(5).put("colors", JSONObject().put("relief", "#222222"))
        }.toString()
        val e = SkinFormat.parse(text).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT).elements
        // In the type's order, whatever the file's.
        assertEquals(listOf("pad", "ball", "relief", "letter"), e[0].colors.keys.toList())
        assertEquals(listOf("button", "relief", "letter"), e[1].colors.keys.toList())
        assertEquals(mapOf("relief" to 0xFF222222.toInt()), e[5].colors)
        // A stick and a quick action are flat, and a stick has no arrows.
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.elements[3].colors.relief") { element(3).getJSONObject("colors").put("relief", "#000000") }
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.elements[3].colors.letter") { element(3).getJSONObject("colors").put("letter", "#000000") }
        refused(SkinError.UNKNOWN_COLOR_PART, "layouts.phone-portrait.elements[4].colors.relief") { element(4).put("colors", JSONObject().put("relief", "#000000")) }
    }

    @Test fun artSaysHowMuchOfTheControlItsImageHolds() {
        assertEquals(listOf("full", "key", "face"), SkinArt.entries.map { it.id })
        SkinArt.entries.forEach { assertEquals(it, SkinArt.byId(it.id)) }
        assertNull(SkinArt.byId("Face"))
        assertNull(SkinArt.byId(""))
        // Left out, the image is the whole control: what every skin made before the key meant.
        assertEquals(SkinArt.FULL, SkinElement("a", SkinElementType.BUTTON, "a", rect(0f, 0f, 1f, 1f)).art)
    }

    @Test fun theFaceIsTheControlWithoutTheReliefUnderIt() {
        val e = SkinElement("a", SkinElementType.BUTTON, "a", rect(10f, 20f, 100f, 80f))
        assertEquals(e.rect, e.face)
        assertEquals(rect(10f, 20f, 100f, 60f), e.copy(depth = 20f).face)
        // The deepest the format takes: a quarter of the control is left.
        assertEquals(rect(10f, 20f, 100f, 20f), e.copy(depth = 60f).face)
        // Whatever a depth says (the model can be built without the reader), the face keeps that quarter.
        assertEquals(rect(10f, 20f, 100f, 20f), e.copy(depth = 70f).face)
        assertEquals(rect(10f, 20f, 100f, 20f), e.copy(depth = 500f).face)
    }

    @Test fun aControlResizedKeepsItsProportions() {
        val e = SkinElement(
            "a", SkinElementType.BUTTON, "a", rect(100f, 100f, 100f, 80f), label = "A",
            radius = 8f, rotation = 10f, depth = 12f, labelSize = 30f, labelOffset = SkinPoint(4f, -60f), art = SkinArt.KEY,
        )
        // Moved, it is the same control somewhere else.
        assertEquals(e.copy(rect = rect(300f, 500f, 100f, 80f)), e.at(rect(300f, 500f, 100f, 80f)))
        // Twice as wide: what is measured in units doubles; a turn is an angle, and what the image holds is the image's.
        assertEquals(
            e.copy(rect = rect(0f, 0f, 200f, 160f), radius = 16f, depth = 24f, labelSize = 60f, labelOffset = SkinPoint(8f, -120f)),
            e.at(rect(0f, 0f, 200f, 160f)),
        )
        // What the skin left to the app stays left to it; and it is the width that decides.
        val plain = SkinElement("b", SkinElementType.BUTTON, "b", rect(0f, 0f, 100f, 80f), depth = 12f)
        assertEquals(plain.copy(rect = rect(0f, 0f, 50f, 80f), depth = 6f), plain.at(rect(0f, 0f, 50f, 80f)))
        assertEquals(plain.copy(rect = rect(0f, 0f, 100f, 40f)), plain.at(rect(0f, 0f, 100f, 40f)))
    }

    @Test fun aRectKnowsWhatIsInIt() {
        val r = rect(10f, 20f, 100f, 50f)
        // Its edges are in it.
        assertTrue(r.contains(10f, 20f) && r.contains(110f, 70f) && r.contains(60f, 45f))
        assertFalse(r.contains(9.9f, 45f) || r.contains(110.1f, 45f) || r.contains(60f, 19.9f) || r.contains(60f, 70.1f))
        assertTrue(rect(20f, 30f, 10f, 10f).within(r))
        assertTrue(r.within(r))
        listOf(rect(5f, 30f, 10f, 10f), rect(105f, 30f, 10f, 10f), rect(20f, 15f, 10f, 10f), rect(20f, 65f, 10f, 10f)).forEach { assertFalse("$it", it.within(r)) }
        assertFalse(r.within(rect(20f, 30f, 10f, 10f)))
    }

    @Test fun aWebpImageGoesByItsPngNameInTheModel() {
        assertEquals("phone-portrait/a.png", SkinFormat.modelName("phone-portrait/a.webp"))
        assertEquals("phone-portrait/a.png", SkinFormat.modelName("phone-portrait/a.png"))
        assertEquals("phone-portrait/keypad/key-1.png", SkinFormat.modelName("phone-portrait/keypad/key-1.webp"))
        // Only an image's extension: anything else keeps its name.
        assertEquals("skin.json", SkinFormat.modelName("skin.json"))
        assertEquals("phone-portrait/webp.txt", SkinFormat.modelName("phone-portrait/webp.txt"))
        // And back: the model's name is the first a package is looked up by, the WebP the second.
        assertEquals(listOf("p/a.png", "p/a.webp"), SkinFormat.imageNames(SkinFormat.modelName("p/a.webp")))
        assertEquals(setOf("skin.json", "p/a.png", "p/b.png"), SkinFormat.modelFiles(setOf("skin.json", "p/a.webp", "p/b.png")))
        assertTrue(SkinFormat.modelFiles(emptySet()).isEmpty())
    }

    @Test fun theDocumentsExampleShowsAReliefAndAWordBesideItsKey() {
        val doc = File("docs/skin-format.md").readText()
        val layout = SkinFormat.parse(doc.substringAfter("```json\n").substringBefore("```")).layouts.getValue(SkinLayoutId.PHONE_PORTRAIT)
        assertEquals(30f, layout.frame!!.radius, 0f)
        val byId = layout.elements.associateBy { it.id }
        assertEquals(12f, byId.getValue("dpad").depth, 0f)
        assertEquals(setOf("pad", "ball", "relief", "letter"), byId.getValue("dpad").colors.keys)
        assertEquals(12f, byId.getValue("a").depth, 0f)
        val start = byId.getValue("start")
        assertEquals(SkinArt.KEY, start.art)
        assertEquals(30f, start.labelSize)
        assertEquals(SkinPoint(0f, 66f), start.labelOffset)
        assertTrue(SkinLabels.beside(start))
        // B sets none of it: flat, its image (if it has one) the whole button.
        assertEquals(byId.getValue("b").copy(depth = 0f, art = SkinArt.FULL, labelSize = null, labelOffset = null, radius = null, rotation = 0f), byId.getValue("b"))
        // What the reader refuses of those keys is in the table's BAD_VALUE row.
        val row = doc.lines().single { it.startsWith("| `BAD_VALUE` |") }
        listOf("`art`", "`radius`", "`depth`", "`rotation`", "`labelSize`").forEach { assertTrue(it, it in row) }
    }
}
