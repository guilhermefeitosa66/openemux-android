package com.openemux.mobile.ui

import com.openemux.mobile.data.GameInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Table view's settings (issue 1028): the view and up to two fields, whatever was stored. */
class LibraryTableTest {
    @Test
    fun `a stored view is read back, anything else opens on cartridges`() {
        ViewMode.entries.forEach { assertEquals(it, ViewMode.parse(it.id)) }
        assertEquals(ViewMode.Carts, ViewMode.parse(null))
        assertEquals(ViewMode.Carts, ViewMode.parse("list"))
        assertEquals("table", ViewMode.Table.id)
    }

    @Test
    fun `stored fields keep known table fields, once each, two at most`() {
        assertEquals(emptyList<String>(), parseTableFields(null))
        assertEquals(emptyList<String>(), parseTableFields(""))
        assertEquals(listOf("region", "developer"), parseTableFields(" region ,notes,region,bogus,developer,version"))
    }

    @Test
    fun `ticking adds up to two, unticking removes, a third is refused`() {
        val one = toggleTableField(emptyList(), "developer")
        assertEquals(listOf("developer"), one)
        val two = toggleTableField(one, "region")
        assertEquals(listOf("developer", "region"), two)
        assertEquals(two, toggleTableField(two, "version"))
        assertEquals(listOf("region"), toggleTableField(two, "developer"))
        assertEquals(one, toggleTableField(one, GameInfo.NOTES))
    }

    @Test
    fun `an empty value shows as a dash`() {
        val info = mapOf("developer" to "Game Freak", "region" to " ")
        assertEquals("Game Freak", tableValue(info, "developer"))
        assertEquals("—", tableValue(info, "region"))
        assertEquals("—", tableValue(info, "version"))
    }

    @Test
    fun `every field and section has a name`() {
        val labels = GameInfo.FIELDS.map { gameInfoLabel(it) }
        assertEquals(labels.size, labels.toSet().size)
        assertEquals(GameInfo.Group.entries.size, GameInfo.Group.entries.map { gameInfoSection(it) }.toSet().size)
    }
}
