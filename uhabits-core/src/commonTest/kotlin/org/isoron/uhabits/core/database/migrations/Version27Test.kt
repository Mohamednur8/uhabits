package org.isoron.uhabits.core.database.migrations

import kotlinx.coroutines.test.runTest
import org.isoron.platform.io.Database
import org.isoron.platform.io.format
import org.isoron.platform.io.migrateTo
import org.isoron.platform.io.query
import org.isoron.uhabits.core.BaseUnitTest
import kotlin.test.Test
import kotlin.test.assertEquals

class Version27Test : BaseUnitTest() {

    private lateinit var db: Database

    private suspend fun migrateTo(version: Int) {
        db.migrateTo(version) { v ->
            val path = "migrations/${format("%02d.sql", v)}"
            fileOpener.openResourceFile(path).lines().joinToString("\n")
        }
    }

    private fun dbTest(block: suspend () -> Unit) = runTest {
        db = openDatabaseResource("/databases/022.db")
        block()
    }

    @Test
    fun testMigrateTo27AddsModifiedAtColumns() = dbTest {
        migrateTo(27)
        db.query("select modified_at from Habits") { stmt ->
            assertEquals(0L, stmt.getLong(0))
        }
        db.query("select modified_at from Repetitions") { stmt ->
            assertEquals(0L, stmt.getLong(0))
        }
    }

    @Test
    fun testMigrateTo27CreatesDeletedHabitsTable() = dbTest {
        migrateTo(27)
        db.query("select uuid, deleted_at from DeletedHabits") {}
    }
}
