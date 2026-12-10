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

package org.isoron.uhabits.activities.habits.list.views

import android.content.Context
import android.view.Gravity
import android.view.View.MeasureSpec.EXACTLY
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import org.isoron.uhabits.R
import org.isoron.uhabits.core.ui.screens.habits.list.CategoryStats
import org.isoron.uhabits.utils.dim
import org.isoron.uhabits.utils.dp
import org.isoron.uhabits.utils.sres
import org.isoron.uhabits.utils.toMeasureSpec

/**
 * @param collapsed whether the habits of this category are hidden
 * @param hiddenCount number of habits hidden while collapsed
 * @param stats summary of the category, or null to show none
 */
data class CategoryViewState(
    val text: String,
    val collapsed: Boolean = false,
    val hiddenCount: Int = 0,
    val stats: CategoryStats? = null
)

/**
 * Header shown above the habits of a category. Tapping it collapses or expands the category;
 * long-pressing it renames the category.
 */
class CategoryView(context: Context) : LinearLayout(context) {

    private var state = CategoryViewState("")
    private val chevron: TextView
    private val label: TextView
    private val details: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padding = dp(3f).toInt()
        setPadding(padding, 0, padding, 0)
        isClickable = true
        isFocusable = true
        val color = sres.getColor(R.attr.contrast80)
        chevron = TextView(context).apply {
            setTextColor(color)
            layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                leftMargin = dp(8f).toInt()
            }
        }
        label = TextView(context).apply {
            setTextColor(color)
            layoutParams = LayoutParams(0, WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6f).toInt()
            }
            maxLines = 1
        }
        details = TextView(context).apply {
            setTextColor(sres.getColor(R.attr.contrast60))
            layoutParams = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                rightMargin = dp(12f).toInt()
            }
            maxLines = 1
        }
        addView(chevron)
        addView(label)
        addView(details)
    }

    fun setState(newState: CategoryViewState) {
        state = newState
        chevron.text = if (newState.collapsed) "▸" else "▾"
        label.text = newState.text
        val parts = mutableListOf<String>()
        if (newState.collapsed && newState.hiddenCount > 0) {
            parts.add(resources.getString(R.string.category_collapsed_count, newState.hiddenCount))
        }
        newState.stats?.let {
            parts.add(resources.getString(R.string.category_stats, it.percent))
        }
        details.text = parts.joinToString(" · ")
        contentDescription = listOf(newState.text, details.text).joinToString(", ")
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = dim(R.dimen.checkmarkHeight).toInt()
        super.onMeasure(widthMeasureSpec, height.toMeasureSpec(EXACTLY))
    }
}
