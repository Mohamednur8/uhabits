package org.isoron.uhabits.core.sync

import kotlinx.coroutines.test.runTest
import org.isoron.platform.io.Database
import org.isoron.platform.time.LocalDate
import org.isoron.uhabits.core.BaseUnitTest
import org.isoron.uhabits.core.database.SyncClock
import org.isoron.uhabits.core.models.Entry
import org.isoron.uhabits.core.models.Habit
import org.isoron.uhabits.core.models.HabitList
import org.isoron.uhabits.core.models.sqlite.SQLModelFactory
import org.isoron.uhabits.core.models.sqlite.SQLiteHabitList
import org.isoron.uhabits.core.test.HabitFixtures
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncMergerTest : BaseUnitTest() {

    private class Device(val db: Database) {
        val factory = SQLModelFactory(db)
        val habits: HabitList = SQLiteHabitList(factory)
        val fixtures = HabitFixtures(factory, habits)
    }

    private val originalClock = SyncClock.now
    private var clock = 1_000L
    private val today = LocalDate(2015, 1, 25)

    private suspend fun newDevice() = Device(buildMemoryDatabase())

    private fun tick() {
        clock += 1000
    }

    private fun merge(into: Device, from: Device): SyncMerger.Stats {
        val merger = SyncMerger(into.habits, into.factory, NoOpenerNeeded, fileOpener)
        return merger.mergeFrom(from.db)
    }

    private fun Device.find(habit: Habit) = habits.getByUUID(habit.uuid)

    @BeforeTest
    override fun setUp() {
        super.setUp()
        SyncClock.now = { clock }
    }

    @AfterTest
    fun tearDown() {
        SyncClock.now = originalClock
    }

    @Test
    fun testCopiesNewHabitsAndEntries() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit(name = "Run", category = "Health")
        h.originalEntries.add(Entry(today, Entry.YES_MANUAL, "felt good"))

        val stats = merge(into = b, from = a)

        val copy = b.find(h)!!
        assertEquals("Run", copy.name)
        assertEquals("Health", copy.category)
        assertEquals(Entry.YES_MANUAL, copy.originalEntries.get(today).value)
        assertEquals("felt good", copy.originalEntries.get(today).notes)
        assertEquals(1, stats.habitsCreated)
        assertEquals(1, stats.entriesUpdated)
    }

    @Test
    fun testNewerHabitEditWins() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit(name = "Run")
        merge(into = b, from = a)

        tick()
        val onB = b.find(h)!!
        onB.name = "Run 5k"
        b.habits.update(onB)

        // a is older: merging it into b must not revert the rename
        merge(into = b, from = a)
        assertEquals("Run 5k", b.find(h)!!.name)

        // b is newer: merging it into a applies the rename
        merge(into = a, from = b)
        assertEquals("Run 5k", a.find(h)!!.name)
    }

    @Test
    fun testNewerEntryWins() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit()
        h.originalEntries.add(Entry(today, Entry.YES_MANUAL))
        merge(into = b, from = a)

        tick()
        b.find(h)!!.originalEntries.add(Entry(today, Entry.NO))

        merge(into = b, from = a)
        assertEquals(Entry.NO, b.find(h)!!.originalEntries.get(today).value)

        merge(into = a, from = b)
        assertEquals(Entry.NO, a.find(h)!!.originalEntries.get(today).value)
    }

    @Test
    fun testDeletionPropagates() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit()
        merge(into = b, from = a)

        tick()
        b.habits.remove(b.find(h)!!)

        val stats = merge(into = a, from = b)
        assertNull(a.find(h))
        assertEquals(1, stats.habitsDeleted)

        // merging the stale copy back must not resurrect the habit
        merge(into = b, from = a)
        assertNull(b.find(h))
    }

    @Test
    fun testNewerEditBeatsOlderDeletion() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit(name = "Read")
        merge(into = b, from = a)

        tick()
        b.habits.remove(b.find(h)!!)
        tick()
        h.name = "Read 10 pages"
        a.habits.update(h)

        merge(into = a, from = b)
        assertEquals("Read 10 pages", a.find(h)!!.name)
    }

    @Test
    fun testPositionIsNotSynced() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h1 = a.fixtures.createEmptyHabit(name = "One")
        val h2 = a.fixtures.createEmptyHabit(name = "Two")
        merge(into = b, from = a)

        tick()
        a.habits.reorder(h1, h2)
        val stats = merge(into = b, from = a)
        assertFalse(stats.hasChanges)
    }

    @Test
    fun testMergeIsIdempotent() = runTest {
        val a = newDevice()
        val b = newDevice()
        val h = a.fixtures.createEmptyHabit()
        h.originalEntries.add(Entry(today, Entry.YES_MANUAL))
        assertTrue(merge(into = b, from = a).hasChanges)
        assertFalse(merge(into = b, from = a).hasChanges)
        assertFalse(merge(into = a, from = b).hasChanges)
    }

    private object NoOpenerNeeded : org.isoron.platform.io.DatabaseOpener {
        override fun open(path: String): Database = throw UnsupportedOperationException()
    }
}
