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

package org.isoron.uhabits.sync

import android.content.Context
import org.isoron.uhabits.HabitsApplication
import org.isoron.uhabits.core.tasks.Task

/** Runs a [FolderSync] in the background and reports the outcome on the main thread. */
class SyncTask(
    context: Context,
    private val listener: (FolderSync.Outcome) -> Unit = {}
) : Task {
    private val appContext = context.applicationContext
    private var outcome = FolderSync.Outcome(FolderSync.Result.NOT_CONFIGURED)

    override suspend fun doInBackground() {
        val component = (appContext as HabitsApplication).component
        outcome = FolderSync(appContext, component.syncMerger, component.habitList, component.modelFactory).run()
        if (outcome.hasChanges) {
            component.reminderScheduler.scheduleAll()
            component.widgetUpdater.updateWidgets()
        }
    }

    override fun onPostExecute() {
        listener(outcome)
    }
}
