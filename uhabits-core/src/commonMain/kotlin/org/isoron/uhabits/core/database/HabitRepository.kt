package org.isoron.uhabits.core.database

import org.isoron.platform.io.Database
import org.isoron.platform.io.PreparedStatement
import org.isoron.platform.io.StepResult
import org.isoron.platform.io.queryLong
import org.isoron.platform.io.run

data class HabitData(
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    var question: String = "",
    var freqNum: Int = 1,
    var freqDen: Int = 1,
    var color: Int = 0,
    var position: Int = 0,
    var reminderHour: Int? = null,
    var reminderMin: Int? = null,
    var reminderDays: Int = 0,
    var highlight: Int = 0,
    var archived: Int = 0,
    var type: Int = 0,
    var targetValue: Double = 0.0,
    var targetType: Int = 0,
    var unit: String = "",
    var uuid: String? = null,
    var category: String = ""
)

class HabitRepository(private val db: Database) {
    private val findAllStmt by lazy {
        db.prepareStatement(
            """SELECT id, name, description, question, freq_num, freq_den, color,
               position, reminder_hour, reminder_min, reminder_days, highlight,
               archived, type, target_value, target_type, unit, uuid, category
               FROM Habits ORDER BY position"""
        )
    }

    private val insertStmt by lazy {
        db.prepareStatement(
            """INSERT INTO Habits(name, description, question, freq_num, freq_den,
               color, position, reminder_hour, reminder_min, reminder_days,
               highlight, archived, type, target_value, target_type, unit, uuid, category)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"""
        )
    }

    private val insertWithIdStmt by lazy {
        db.prepareStatement(
            """INSERT INTO Habits(id, name, description, question, freq_num, freq_den,
               color, position, reminder_hour, reminder_min, reminder_days,
               highlight, archived, type, target_value, target_type, unit, uuid, category)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"""
        )
    }

    private val updateStmt by lazy {
        db.prepareStatement(
            """UPDATE Habits SET name=?, description=?, question=?, freq_num=?,
               freq_den=?, color=?, position=?, reminder_hour=?, reminder_min=?,
               reminder_days=?, highlight=?, archived=?, type=?, target_value=?,
               target_type=?, unit=?, uuid=?, category=? WHERE id=?"""
        )
    }

    private val deleteStmt by lazy {
        db.prepareStatement("DELETE FROM Habits WHERE id = ?")
    }

    private val findByIdStmt by lazy {
        db.prepareStatement(
            """SELECT id, name, description, question, freq_num, freq_den, color,
               position, reminder_hour, reminder_min, reminder_days, highlight,
               archived, type, target_value, target_type, unit, uuid, category
               FROM Habits WHERE id = ?"""
        )
    }

    private val touchStmt by lazy {
        db.prepareStatement("UPDATE Habits SET modified_at = ? WHERE id = ?")
    }

    private val tombstoneStmt by lazy {
        db.prepareStatement(
            """INSERT OR REPLACE INTO DeletedHabits(uuid, deleted_at)
               SELECT uuid, ? FROM Habits WHERE id = ? AND uuid IS NOT NULL"""
        )
    }

    fun findAll(): List<HabitData> {
        findAllStmt.reset()
        val results = mutableListOf<HabitData>()
        while (findAllStmt.step() == StepResult.ROW) {
            results.add(readRow(findAllStmt))
        }
        return results
    }

    fun insert(data: HabitData): Long {
        if (data.id != null) {
            insertWithIdStmt.reset()
            insertWithIdStmt.bindLong(1, data.id!!)
            bindForInsert(insertWithIdStmt, data, offset = 1)
            insertWithIdStmt.step()
            touch(data.id!!)
            return data.id!!
        }
        insertStmt.reset()
        bindForInsert(insertStmt, data)
        insertStmt.step()
        val id = db.queryLong("SELECT last_insert_rowid()")
        touch(id)
        return id
    }

    /**
     * Updates the habit. The `modified_at` timestamp is bumped only when a synced field
     * changes; the position is a per-device layout detail and does not count as a change.
     */
    fun update(data: HabitData) {
        val previous = findById(data.id!!)
        updateStmt.reset()
        bindForInsert(updateStmt, data)
        updateStmt.bindLong(19, data.id!!)
        updateStmt.step()
        if (previous == null || previous.copy(position = data.position) != data) {
            touch(data.id!!)
        }
    }

    fun findById(id: Long): HabitData? {
        findByIdStmt.reset()
        findByIdStmt.bindLong(1, id)
        if (findByIdStmt.step() != StepResult.ROW) return null
        return readRow(findByIdStmt)
    }

    /** Sets the habit's `modified_at` timestamp (defaults to now). */
    fun touch(id: Long, timestamp: Long = SyncClock.now()) {
        touchStmt.reset()
        touchStmt.bindLong(1, timestamp)
        touchStmt.bindLong(2, id)
        touchStmt.step()
    }

    /**
     * Deletes the habit, leaving a tombstone in `DeletedHabits` so that the deletion
     * reaches other devices when syncing.
     */
    fun delete(id: Long, deletedAt: Long = SyncClock.now()) {
        tombstoneStmt.reset()
        tombstoneStmt.bindLong(1, deletedAt)
        tombstoneStmt.bindLong(2, id)
        tombstoneStmt.step()
        deleteStmt.reset()
        deleteStmt.bindLong(1, id)
        deleteStmt.step()
    }

    fun execSQL(sql: String) = db.run(sql)

    fun execSQL(sql: String, bind: PreparedStatement.() -> Unit) = db.run(sql, bind)

    private fun bindForInsert(stmt: PreparedStatement, data: HabitData, offset: Int = 0) {
        val o = offset
        stmt.bindText(1 + o, data.name)
        stmt.bindText(2 + o, data.description)
        stmt.bindText(3 + o, data.question)
        stmt.bindInt(4 + o, data.freqNum)
        stmt.bindInt(5 + o, data.freqDen)
        stmt.bindInt(6 + o, data.color)
        stmt.bindInt(7 + o, data.position)
        if (data.reminderHour != null) stmt.bindInt(8 + o, data.reminderHour!!) else stmt.bindNull(8 + o)
        if (data.reminderMin != null) stmt.bindInt(9 + o, data.reminderMin!!) else stmt.bindNull(9 + o)
        stmt.bindInt(10 + o, data.reminderDays)
        stmt.bindInt(11 + o, data.highlight)
        stmt.bindInt(12 + o, data.archived)
        stmt.bindInt(13 + o, data.type)
        stmt.bindReal(14 + o, data.targetValue)
        stmt.bindInt(15 + o, data.targetType)
        stmt.bindText(16 + o, data.unit)
        if (data.uuid != null) stmt.bindText(17 + o, data.uuid!!) else stmt.bindNull(17 + o)
        stmt.bindText(18 + o, data.category)
    }

    private fun readRow(stmt: PreparedStatement): HabitData {
        return HabitData(
            id = stmt.getLong(0),
            name = stmt.getText(1),
            description = stmt.getText(2),
            question = stmt.getText(3),
            freqNum = stmt.getInt(4),
            freqDen = stmt.getInt(5),
            color = stmt.getInt(6),
            position = stmt.getInt(7),
            reminderHour = stmt.getIntOrNull(8),
            reminderMin = stmt.getIntOrNull(9),
            reminderDays = stmt.getInt(10),
            highlight = stmt.getInt(11),
            archived = stmt.getInt(12),
            type = stmt.getInt(13),
            targetValue = stmt.getReal(14),
            targetType = stmt.getInt(15),
            unit = stmt.getText(16),
            uuid = stmt.getTextOrNull(17),
            category = stmt.getText(18)
        )
    }
}
