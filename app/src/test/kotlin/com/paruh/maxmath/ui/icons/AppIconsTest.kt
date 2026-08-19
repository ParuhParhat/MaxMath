package com.paruh.maxmath.ui.icons

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconsTest {

    @Test
    fun catalogContainsThirtyThreeUniquelyNamedIcons() {
        assertEquals(33, AppIcons.all.size)

        val names = AppIcons.all.map { it.name }
        assertEquals(names.size, names.distinct().size)
        assertTrue(names.all { it.isNotBlank() })
    }

    @Test
    fun moduleCatalogContainsEightIcons() {
        assertEquals(8, AppIcons.Module.all.size)
    }

    @Test
    fun regenerateAndRetryAreDistinctActionIcons() {
        assertEquals("AppActionRegenerate", AppIcons.Action.Regenerate.name)
        assertEquals("AppActionRetry", AppIcons.Action.Retry.name)
    }

    @Test
    fun everyIconUsesTheSharedCanvas() {
        AppIcons.all.forEach { icon ->
            assertEquals("${icon.name} viewportWidth", 24f, icon.viewportWidth)
            assertEquals("${icon.name} viewportHeight", 24f, icon.viewportHeight)
            assertEquals("${icon.name} defaultWidth", 24.dp, icon.defaultWidth)
            assertEquals("${icon.name} defaultHeight", 24.dp, icon.defaultHeight)
        }
    }

    @Test
    fun backIconMirrorsInRightToLeftLayouts() {
        assertTrue(AppIcons.Navigation.Back.autoMirror)
    }
}
