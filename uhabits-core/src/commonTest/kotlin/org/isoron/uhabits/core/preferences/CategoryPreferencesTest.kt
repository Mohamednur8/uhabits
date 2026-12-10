package org.isoron.uhabits.core.preferences

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CategoryPreferencesTest {

    @Test
    fun testStringSetRoundTrip() {
        val sets = listOf(
            emptySet(),
            setOf(""),
            setOf("Health"),
            setOf("", "Health", "Mind & Body", "a,b;c")
        )
        for (set in sets) {
            assertEquals(set, decodeStringSet(encodeStringSet(set)))
        }
    }

    @Test
    fun testCategoryFilterAndCollapsed() {
        val prefs = Preferences(MemoryStorage())
        assertEquals(emptySet(), prefs.categoryFilter)
        assertEquals(emptySet(), prefs.collapsedCategories)

        prefs.categoryFilter = setOf("Health", "")
        prefs.collapsedCategories = setOf("Work")
        assertEquals(setOf("Health", ""), prefs.categoryFilter)
        assertEquals(setOf("Work"), prefs.collapsedCategories)
    }

    @Test
    fun testCategoryWidget() {
        val widgets = WidgetPreferences(MemoryStorage())
        assertNull(widgets.getCategoryFromWidgetId(7))

        widgets.addCategoryWidget(7, "Health: daily", WidgetPreferences.CATEGORY_BOOLEAN_ONLY)
        assertEquals(
            "Health: daily" to WidgetPreferences.CATEGORY_BOOLEAN_ONLY,
            widgets.getCategoryFromWidgetId(7)
        )

        // Picking individual habits replaces the category
        widgets.addWidget(7, longArrayOf(1L, 2L))
        assertNull(widgets.getCategoryFromWidgetId(7))

        widgets.addCategoryWidget(7, "Mind", WidgetPreferences.CATEGORY_ALL_TYPES)
        widgets.removeWidget(7)
        assertNull(widgets.getCategoryFromWidgetId(7))
    }
}
