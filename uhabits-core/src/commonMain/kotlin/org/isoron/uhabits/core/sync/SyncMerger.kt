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

package org.isoron.uhabits.core.sync

import me.tatarka.inject.annotations.Inject
import org.isoron.platform.io.Database
import org.isoron.platform.io.DatabaseOpener
import org.isoron.platform.io.FileOpener
import org.isoron.platform.io.PreparedStatement
import org.isoron.platform.io.StepResult
import org.isoron.platform.io.format
import org.isoron.platform.io.getVersion
import org.isoron.platform.io.migrateTo
import org.isoron.platform.time.LocalDate
import org.isoron.uhabits.core.DATABASE_VERSION
import org.isoron.uhabits.core.commands.CreateHabitCommand
import org.isoron.uhabits.core.commands.EditHabitCommand
import org.isoron.uhabits.core.database.HabitData
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.ModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLiteHabitList

/**
 * Merges the contents of another device's database file into the local database.
 *
 * Every habit and every entry carries a `modified_at` timestamp, and deleted habits leave a
 * tombstone in `DeletedHabits`. Merging is last-writer-wins per record: a remote habit
 * replaces the local one only if it was modified more recently, and likewise for each entry
 * (habit + day). Habits are matched across devices by their UUID. Habit positions are
 * considered a per-device layout detail and are never synced.
 *
 * Merging is idempotent and commutative, so devices that repeatedly exchange their files
 * converge to the same state.
 */
@Inject
class SyncMerger(
    private val habitList: HabitList,
    private val modelFactory: ModelFactory,
    private val opener: DatabaseOpener,
    private val fileOpener: FileOpener
) {
    private val factory get() = modelFactory as SQLModelFactory
    private val local: Database get() = factory.database
    private val repository get() = factory.habitRepository

    class IncompatibleVersionException(version: Int) :
        Exception("Sync file has version $version, but this app supports up to $DATABASE_VERSION")

    data class Stats(
        var habitsCreated: Int = 0,
        var habitsUpdated: Int = 0,
        var habitsDeleted: Int = 0,
        var entriesUpdated: Int = 0
    ) {
        val hasChanges get() = habitsCreated + habitsUpdated + habitsDeleted + entriesUpdated > 0

        operator fun plusAssign(other: Stats) {
            habitsCreated += other.habitsCreated
            habitsUpdated += other.habitsUpdated
            habitsDeleted += other.habitsDeleted
            entriesUpdated += other.entriesUpdated
        }
    }

    private data class RemoteHabit(val data: HabitData, val modifiedAt: Long)

    /**
     * Merges the database file at [path] into the local database. The file may be migrated
     * in place, so it should be a temporary copy. The caller is responsible for wrapping the
     * call in a transaction on the local database.
     */
    suspend fun mergeFrom(path: String): Stats {
        val remote = opener.open(path)
        try {
            val version = remote.getVersion()
            if (version > DATABASE_VERSION) throw IncompatibleVersionException(version)
            remote.migrateTo(DATABASE_VERSION) { v ->
                fileOpener.openResourceFile("migrations/${format("%02d.sql", v)}")
                    .lines().joinToString("\n")
            }
            return mergeFrom(remote)
        } finally {
            remote.close()
        }
    }

    /** Merges an already opened database, at the current schema version, into the local one. */
    fun mergeFrom(remote: Database): Stats {
        val stats = Stats()
        mergeTombstones(remote, stats)
        val habits = loadRemoteHabits(remote)
        for (rh in habits) {
            val uuid = rh.data.uuid ?: continue
            val deletedAt = localTombstone(uuid)
            if (deletedAt != null && deletedAt >= rh.modifiedAt) continue
            val habit = mergeHabit(rh, stats)
            if (mergeEntries(remote, rh.data.id!!, habit, stats)) habit.recompute()
        }
        if (stats.hasChanges) habitList.resort()
        return stats
    }

    private fun mergeTombstones(remote: Database, stats: Stats) {
        val tombstones = mutableListOf<Pair<String, Long>>()
        remote.forEachRow("SELECT uuid, deleted_at FROM DeletedHabits", {}) {
            tombstones.add(it.getText(0) to it.getLong(1))
        }
        for ((uuid, deletedAt) in tombstones) {
            val habit = habitList.getByUUID(uuid)
            if (habit != null) {
                // A newer local edit wins over an older remote deletion.
                if (localModifiedAt(habit.id!!) > deletedAt) continue
                habitList.remove(habit)
                stats.habitsDeleted++
                setTombstone(uuid, deletedAt)
            } else {
                val existing = localTombstone(uuid)
                if (existing == null || existing < deletedAt) setTombstone(uuid, deletedAt)
            }
        }
    }

    private fun mergeHabit(rh: RemoteHabit, stats: Stats): Habit {
        val existing = habitList.getByUUID(rh.data.uuid)
        if (existing == null) {
            val model = modelFactory.buildHabit()
            SQLiteHabitList.copyTo(rh.data.copy(id = null), model)
            CreateHabitCommand(modelFactory, habitList, model).run()
            val created = habitList.getByUUID(rh.data.uuid)!!
            repository.touch(created.id!!, rh.modifiedAt)
            stats.habitsCreated++
            return created
        }
        if (rh.modifiedAt > localModifiedAt(existing.id!!)) {
            val modified = modelFactory.buildHabit()
            SQLiteHabitList.copyTo(
                rh.data.copy(id = existing.id, position = existing.position),
                modified
            )
            EditHabitCommand(habitList, existing.id!!, modified).run()
            repository.touch(existing.id!!, rh.modifiedAt)
            stats.habitsUpdated++
        }
        return habitList.getByUUID(rh.data.uuid)!!
    }

    /** Returns true if any entry of [habit] was changed. */
    private fun mergeEntries(remote: Database, remoteHabitId: Long, habit: Habit, stats: Stats): Boolean {
        val localId = habit.id!!
        val localModified = HashMap<Long, Long>()
        local.forEachRow(
            "SELECT timestamp, modified_at FROM Repetitions WHERE habit = ?",
            { bindLong(1, localId) }
        ) { localModified[it.getLong(0)] = it.getLong(1) }

        val incoming = mutableListOf<Pair<Entry, Long>>()
        remote.forEachRow(
            "SELECT timestamp, value, notes, modified_at FROM Repetitions WHERE habit = ?",
            { bindLong(1, remoteHabitId) }
        ) { stmt ->
            val timestamp = stmt.getLong(0)
            val modifiedAt = stmt.getLong(3)
            val current = localModified[timestamp]
            if (current == null || modifiedAt > current) {
                val entry = Entry(
                    LocalDate.fromUnixTime(timestamp),
                    stmt.getInt(1),
                    stmt.getTextOrNull(2) ?: ""
                )
                incoming.add(entry to modifiedAt)
            }
        }

        if (incoming.isEmpty()) return false
        val stamp = local.prepareStatement(
            "UPDATE Repetitions SET modified_at = ? WHERE habit = ? AND timestamp = ?"
        )
        try {
            for ((entry, modifiedAt) in incoming) {
                habit.originalEntries.add(entry)
                // Keep the remote timestamp, so the entry does not look newer than it is.
                stamp.reset()
                stamp.bindLong(1, modifiedAt)
                stamp.bindLong(2, localId)
                stamp.bindLong(3, entry.date.unixTime)
                stamp.step()
                stats.entriesUpdated++
            }
        } finally {
            stamp.finalize()
        }
        return true
    }

    private fun loadRemoteHabits(remote: Database): List<RemoteHabit> {
        val result = mutableListOf<RemoteHabit>()
        remote.forEachRow(
            "SELECT id, name, description, question, freq_num, freq_den, color, " +
                "position, reminder_hour, reminder_min, reminder_days, highlight, " +
                "archived, type, target_value, target_type, unit, uuid, category, modified_at " +
                "FROM Habits WHERE uuid IS NOT NULL ORDER BY position",
            {}
        ) { stmt ->
            val data = HabitData(
                id = stmt.getLong(0),
                name = stmt.getTextOrNull(1) ?: "",
                description = stmt.getTextOrNull(2) ?: "",
                question = stmt.getTextOrNull(3) ?: "",
                freqNum = stmt.getIntOrNull(4) ?: 1,
                freqDen = stmt.getIntOrNull(5) ?: 1,
                color = stmt.getIntOrNull(6) ?: 0,
                position = stmt.getIntOrNull(7) ?: 0,
                reminderHour = stmt.getIntOrNull(8),
                reminderMin = stmt.getIntOrNull(9),
                reminderDays = stmt.getIntOrNull(10) ?: 0,
                highlight = stmt.getIntOrNull(11) ?: 0,
                archived = stmt.getIntOrNull(12) ?: 0,
                type = stmt.getIntOrNull(13) ?: 0,
                targetValue = stmt.getRealOrNull(14) ?: 0.0,
                targetType = stmt.getIntOrNull(15) ?: 0,
                unit = stmt.getTextOrNull(16) ?: "",
                uuid = stmt.getTextOrNull(17),
                category = stmt.getTextOrNull(18) ?: ""
            )
            result.add(RemoteHabit(data, stmt.getLongOrNull(19) ?: 0L))
        }
        return result
    }

    private fun localModifiedAt(habitId: Long): Long {
        var result = 0L
        local.forEachRow("SELECT modified_at FROM Habits WHERE id = ?", { bindLong(1, habitId) }) {
            result = it.getLong(0)
        }
        return result
    }

    private fun localTombstone(uuid: String): Long? {
        var result: Long? = null
        local.forEachRow("SELECT deleted_at FROM DeletedHabits WHERE uuid = ?", { bindText(1, uuid) }) {
            result = it.getLong(0)
        }
        return result
    }

    private fun setTombstone(uuid: String, deletedAt: Long) {
        local.execute("INSERT OR REPLACE INTO DeletedHabits(uuid, deleted_at) VALUES (?, ?)") {
            bindText(1, uuid)
            bindLong(2, deletedAt)
        }
    }
}

private inline fun Database.forEachRow(
    sql: String,
    bind: PreparedStatement.() -> Unit,
    block: (PreparedStatement) -> Unit
) {
    val stmt = prepareStatement(sql)
    try {
        stmt.bind()
        while (stmt.step() == StepResult.ROW) block(stmt)
    } finally {
        stmt.finalize()
    }
}

private inline fun Database.execute(sql: String, bind: PreparedStatement.() -> Unit) {
    val stmt = prepareStatement(sql)
    try {
        stmt.bind()
        stmt.step()
    } finally {
        stmt.finalize()
    }
}
