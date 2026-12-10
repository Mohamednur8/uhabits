/*
 * Copyright (C) 2016-2025 Álinson Santos Xavier <git@axavier.org>
 *
 * This file is part of Loop Habit Tracker.
 *
 * Loop Habit Tracker is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * Loop Habit Tracker is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.isoron.uhabits.core.preferences

import me.tatarka.inject.annotations.Inject
import org.isoron.platform.io.format
import org.isoron.uhabits.core.AppScope

@AppScope
@Inject
open class WidgetPreferences(private val storage: Preferences.Storage) {
    open fun addWidget(widgetId: Int, habitIds: LongArray) {
        storage.putLongArray(getHabitIdKey(widgetId), habitIds)
        storage.remove(getCategoryKey(widgetId))
    }

    open fun getHabitIdsFromWidgetId(widgetId: Int): LongArray {
        val habitIdKey = getHabitIdKey(widgetId)
        return try {
            storage.getLongArray(habitIdKey, longArrayOf())
        } catch (e: ClassCastException) {
            // Up to Loop 1.7.11, this preference was not an array, but a single
            // long. Trying to read the old preference causes a cast exception.
            when (val habitId = storage.getLong(habitIdKey, -1)) {
                -1L -> longArrayOf()
                else -> longArrayOf(habitId)
            }
        }
    }

    open fun removeWidget(id: Int) {
        val habitIdKey = getHabitIdKey(id)
        storage.remove(habitIdKey)
        storage.remove(getCategoryKey(id))
    }

    open fun getSnoozeTime(id: Long): Long {
        return storage.getLong(getSnoozeKey(id), 0)
    }

    private fun getHabitIdKey(id: Int): String {
        return format("widget-%06d-habit", id)
    }

    /**
     * Configures the widget to show every active habit in [category]. Unlike [addWidget], the
     * habits are resolved each time the widget is drawn, so habits added to the category later
     * also appear. [typeFilter] is one of the CATEGORY_* constants.
     */
    open fun addCategoryWidget(widgetId: Int, category: String, typeFilter: Int) {
        storage.putLongArray(getHabitIdKey(widgetId), longArrayOf())
        storage.putString(getCategoryKey(widgetId), "$typeFilter:$category")
    }

    /** Returns the category shown by the widget and its type filter, or null if none. */
    open fun getCategoryFromWidgetId(widgetId: Int): Pair<String, Int>? {
        val value = storage.getString(getCategoryKey(widgetId), "")
        if (value.isEmpty()) return null
        val separator = value.indexOf(':')
        if (separator < 0) return null
        val typeFilter = value.substring(0, separator).toIntOrNull() ?: return null
        return value.substring(separator + 1) to typeFilter
    }

    private fun getCategoryKey(id: Int): String {
        return format("widget-%06d-category", id)
    }

    private fun getSnoozeKey(id: Long): String {
        return format("snooze-%06d", id.toInt())
    }

    open fun removeSnoozeTime(id: Long) {
        storage.putLong(getSnoozeKey(id), 0)
    }

    open fun setSnoozeTime(id: Long, time: Long) {
        storage.putLong(getSnoozeKey(id), time)
    }

    companion object {
        const val CATEGORY_ALL_TYPES = 0
        const val CATEGORY_BOOLEAN_ONLY = 1
        const val CATEGORY_NUMERICAL_ONLY = 2
    }
}
