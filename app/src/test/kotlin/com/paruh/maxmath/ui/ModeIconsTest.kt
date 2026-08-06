package com.paruh.maxmath.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeIconsTest {

    @Test
    fun allSevenModeIconsShareConsistentGeometry() {
        assertEquals(7, ModeIcons.all.size)
        val names = ModeIcons.all.map { it.name }
        assertEquals(names.size, names.distinct().size)
        ModeIcons.all.forEach { icon ->
            assertEquals("viewportWidth", 24f, icon.viewportWidth)
            assertEquals("viewportHeight", 24f, icon.viewportHeight)
            assertEquals("defaultWidth", 24.dp, icon.defaultWidth)
            assertEquals("defaultHeight", 24.dp, icon.defaultHeight)
        }
    }

    @Test
    fun languageGlobeHasGeometry() {
        assertEquals(24f, ModeIcons.LanguageGlobe.viewportWidth)
        assertEquals(24f, ModeIcons.LanguageGlobe.viewportHeight)
        assertTrue(ModeIcons.LanguageGlobe.name.isNotBlank())
    }
}
