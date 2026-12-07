package com.openemux.mobile.data

import com.openemux.mobile.data.RomNaming.MAX_NAME_BYTES
import com.openemux.mobile.data.RomNaming.baseTitle
import com.openemux.mobile.data.RomNaming.hackVersionFromFileName
import com.openemux.mobile.data.RomNaming.hasHackTag
import com.openemux.mobile.data.RomNaming.isHackVersion
import com.openemux.mobile.data.RomNaming.keptTags
import com.openemux.mobile.data.RomNaming.nameFromMetadata
import com.openemux.mobile.data.RomNaming.versionFromFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The desktop's tests/test_rom_naming.py, case for case (issue 1146): both apps build the same names. */
class RomNamingTest {
    @Test fun versionsFromFileNames() {
        assertEquals("Rev 1", versionFromFileName("Contra (USA) (Rev 1)"))
        assertEquals("1.1", versionFromFileName("Zelda (v1.1) [!]"))
        assertEquals("Version 1.2", versionFromFileName("Game (Version 1.2)"))
        assertEquals("1.2", versionFromFileName("Pokemon - Monomyth v1.2"))
        assertEquals("1.2", versionFromFileName("monomyth_v1_2"))
        assertEquals("2b", versionFromFileName("Monomyth-v2b"))
        for (stem in listOf("Contra (USA)", "Mega Man 2", "", "Elevator")) assertEquals(stem, "", versionFromFileName(stem))
    }

    @Test fun hackTags() {
        for (stem in listOf("Mario (Hack)", "Mario (USA) (Hack by Me)", "Mario [h]", "Mario [h1C]")) assertTrue(stem, hasHackTag(stem))
        for (stem in listOf("Mario (USA)", "Shack Attack", "Mario [!]", "")) assertFalse(stem, hasHackTag(stem))
    }

    @Test fun baseTitles() {
        assertEquals("Contra", baseTitle("Contra (USA) (Rev 1) [!]"))
        assertEquals("monomyth", baseTitle("monomyth_v1_2"))
        assertEquals("Pokemon - Monomyth", baseTitle("Pokemon - Monomyth v1.2 (Hack)"))
        assertEquals("(USA)", baseTitle("(USA)"))
        assertEquals("", baseTitle(""))
    }

    @Test fun noIntroOrder() {
        val fields = mapOf("title" to "Contra", "subtitle" to "Alien Wars", "region" to "USA", "version" to "Rev 1")
        assertEquals("Contra - Alien Wars (USA) (Rev 1)", nameFromMetadata("whatever", fields))
    }

    @Test fun aHackKeepsItsVersion() {
        val fields = mapOf("title" to "Pokemon - Monomyth", "region" to "USA", "hack_version" to "1.2", "rom_hack" to "1")
        assertEquals("Pokemon - Monomyth (USA) (v1.2)", nameFromMetadata("monomyth_v1_2", fields))
        assertEquals("monomyth (v1.2)", nameFromMetadata("monomyth_v1_2", mapOf("hack_version" to "1.2")))
    }

    @Test fun versionsAreNotDoubled() {
        assertEquals("Game (v1.1)", nameFromMetadata("x", mapOf("title" to "Game", "version" to "1.1", "hack_version" to "1.1")))
    }

    @Test fun subtitles() {
        assertEquals("Zelda - A Link to the Past", nameFromMetadata("x", mapOf("title" to "Zelda - A Link to the Past", "subtitle" to "a link to the past")))
        assertEquals("Part 2", nameFromMetadata("", mapOf("subtitle" to "Part 2")))
    }

    @Test fun withoutATitleTheFileNameGivesIt() {
        assertEquals("Contra (Japan) (Rev 1)", nameFromMetadata("Contra (USA) (Rev 1)", mapOf("region" to "Japan")))
        assertEquals("", nameFromMetadata("Contra (USA) (Rev 1)", emptyMap()))
        assertEquals("", nameFromMetadata("Contra (USA)", mapOf("genre" to "Action")))
    }

    @Test fun charactersAFileNameCannotHold() {
        assertEquals("Who What Me (U S A)", nameFromMetadata("x", mapOf("title" to "Who? / What: \"Me\"*", "region" to "U<S>A|\u0007")))
        assertEquals("", nameFromMetadata("", mapOf("region" to "USA")))
        assertEquals("", nameFromMetadata("", mapOf("title" to " / ")))
    }

    @Test fun longNamesAreCappedInBytesKeepingTheTagsWhole() {
        val name = nameFromMetadata("x", mapOf("title" to "A".repeat(400), "region" to "USA"))
        assertEquals(MAX_NAME_BYTES, name.toByteArray().size)
        assertTrue(name.endsWith("A (USA)"))
        val wide = nameFromMetadata("x", mapOf("title" to "漢".repeat(150), "region" to "Europe"))
        assertTrue(wide.toByteArray().size <= MAX_NAME_BYTES)
        assertTrue(wide.endsWith("漢 (Europe)"))
        assertEquals("A".repeat(MAX_NAME_BYTES - 1), nameFromMetadata("x", mapOf("title" to "A".repeat(MAX_NAME_BYTES - 1) + " B")))
        assertEquals("Z ", nameFromMetadata("x", mapOf("title" to "Zed", "region" to "R".repeat(300))).take(2))
        assertEquals("", nameFromMetadata("x", mapOf("title" to ".Zed", "region" to "R".repeat(300))))
    }

    @Test fun tagsTheMetadataDoesNotRebuildStay() {
        val stem = "Test Game (USA) (En,Fr,De) (Rev 1) (Disc 1) [!]"
        assertEquals("Zelda (USA) (En,Fr,De) (Rev 1) (Disc 1) [!]", nameFromMetadata(stem, mapOf("title" to "Zelda")))
        assertEquals(
            "Zelda (Japan) (En,Fr,De) (Disc 1) (Rev 2) [!]",
            nameFromMetadata(stem, mapOf("title" to "Zelda", "region" to "Japan", "version" to "Rev 2")),
        )
        assertNotEquals(nameFromMetadata("FF7 (USA) (Disc 1)", mapOf("title" to "FF7")), nameFromMetadata("FF7 (USA) (Disc 2)", mapOf("title" to "FF7")))
    }

    @Test fun keptTagsAndHackVersions() {
        assertEquals(listOf("(Beta)") to listOf("[h1]"), keptTags("Game (USA, Europe) (Beta) [h1] [] ()"))
        assertEquals(listOf("(USA, Europe)", "(v1.1)") to emptyList<String>(), keptTags("Game (USA, Europe) (v1.1)", region = false, version = false))
        assertEquals(emptyList<String>() to emptyList<String>(), keptTags("Game"))
        assertTrue(isHackVersion("1.2"))
        assertTrue(isHackVersion("v1_2b"))
        assertFalse(isHackVersion("Rev 1"))
        assertEquals("", hackVersionFromFileName("SMW (USA) (Rev 1) [h1]"))
        assertEquals("1.3", hackVersionFromFileName("X (Rev 1) (v1.3)"))
        assertEquals("1.2", hackVersionFromFileName("monomyth_v1_2"))
    }
}
