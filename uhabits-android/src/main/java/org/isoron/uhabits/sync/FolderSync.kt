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
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.preference.PreferenceManager
import org.isoron.platform.io.begin
import org.isoron.platform.io.commit
import org.isoron.platform.io.run
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.ModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLiteHabitList
import org.isoron.uhabits.core.sync.SyncMerger
import org.isoron.uhabits.utils.DatabaseUtils
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Account-free sync through a folder chosen by the user (for example a Google Drive or
 * Syncthing folder that some other app keeps in sync between devices).
 *
 * Each device owns exactly one file in the folder, `Habits Sync <device id>.db`, which is a
 * copy of its database. A device never writes to another device's file, so the file-syncing
 * app never has to resolve conflicts. Syncing means: merge every other device's file into the
 * local database (see [SyncMerger]), then publish the result as this device's file.
 */
class FolderSync(
    private val context: Context,
    private val merger: SyncMerger,
    private val habitList: HabitList,
    private val modelFactory: ModelFactory
) {
    enum class Result { NOT_CONFIGURED, FOLDER_UNAVAILABLE, SUCCESS, FAILED }

    class Outcome(val result: Result, val hasChanges: Boolean = false)

    private val prefs: SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    private val deviceId: String
        get() {
            prefs.getString(KEY_DEVICE_ID, null)?.let { return it }
            val id = UUID.randomUUID().toString().substring(0, 8)
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            return id
        }

    private val ownFileName get() = "$FILE_PREFIX$deviceId.db"

    /**
     * Runs a full sync. Must not be called on the main thread. If another sync is already
     * running, returns immediately with [Result.SUCCESS] and no changes.
     */
    suspend fun run(): Outcome {
        val uriString = prefs.getString(KEY_FOLDER, null) ?: return Outcome(Result.NOT_CONFIGURED)
        if (!running.compareAndSet(false, true)) return Outcome(Result.SUCCESS)
        try {
            val dir = openFolder(Uri.parse(uriString))
            if (dir == null || !dir.canWrite()) return Outcome(Result.FOLDER_UNAVAILABLE)
            val hasChanges = mergeOtherDevices(dir)
            publishOwnFile(dir)
            prefs.edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()
            return Outcome(Result.SUCCESS, hasChanges)
        } catch (e: Exception) {
            Log.e(TAG, "Sync failed", e)
            return Outcome(Result.FAILED)
        } finally {
            running.set(false)
        }
    }

    private fun openFolder(uri: Uri): DocumentFile? {
        return if (uri.scheme == "content") {
            DocumentFile.fromTreeUri(context, uri)
        } else {
            DocumentFile.fromFile(File(uri.path!!))
        }
    }

    private suspend fun mergeOtherDevices(dir: DocumentFile): Boolean {
        val db = (modelFactory as SQLModelFactory).database
        var hasChanges = false
        val others = dir.listFiles().filter { file ->
            val name = file.name ?: return@filter false
            file.isFile && FILE_PATTERN.matches(name) && name != ownFileName
        }
        for (file in others) {
            val name = file.name!!
            val seenKey = "$KEY_SEEN_PREFIX$name"
            if (prefs.getLong(seenKey, -1L) == file.lastModified()) continue

            val temp = File.createTempFile("sync", ".db", context.cacheDir)
            try {
                context.contentResolver.openInputStream(file.uri)?.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                } ?: continue
                db.begin()
                try {
                    val stats = merger.mergeFrom(temp.absolutePath)
                    db.commit()
                    Log.i(TAG, "Merged $name: $stats")
                    if (stats.hasChanges) hasChanges = true
                } catch (e: SyncMerger.IncompatibleVersionException) {
                    db.run("ROLLBACK")
                    Log.w(TAG, "Skipping $name: ${e.message}")
                    continue
                } catch (e: Exception) {
                    db.run("ROLLBACK")
                    // The in-memory models may hold changes that were just rolled back.
                    (habitList as? SQLiteHabitList)?.reload()
                    throw e
                }
                prefs.edit().putLong(seenKey, file.lastModified()).apply()
            } finally {
                temp.delete()
            }
        }
        return hasChanges
    }

    private fun publishOwnFile(dir: DocumentFile) {
        val target = dir.findFile(ownFileName)
            ?: dir.createFile("application/octet-stream", ownFileName)
            ?: throw IllegalStateException("Unable to create $ownFileName")
        FileInputStream(DatabaseUtils.getDatabaseFile(context)).use { input ->
            context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
                input.copyTo(output)
            } ?: throw IllegalStateException("Unable to write $ownFileName")
        }
    }

    companion object {
        private const val TAG = "FolderSync"
        private val running = AtomicBoolean(false)
        const val KEY_FOLDER = "syncFolder"
        const val KEY_LAST_SYNC = "syncLastTime"
        private const val KEY_DEVICE_ID = "syncDeviceId"
        private const val KEY_SEEN_PREFIX = "syncSeen:"
        private const val FILE_PREFIX = "Habits Sync "
        private val FILE_PATTERN = Regex("^Habits Sync [A-Za-z0-9-]+\\.db$")
    }
}
