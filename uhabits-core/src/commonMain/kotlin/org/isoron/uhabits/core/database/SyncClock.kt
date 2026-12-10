package org.isoron.uhabits.core.database

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Wall-clock source used to stamp `modified_at` columns, so that changes made on different
 * devices can be ordered when syncing. Replaceable in tests.
 */
object SyncClock {
    @OptIn(ExperimentalTime::class)
    var now: () -> Long = { Clock.System.now().toEpochMilliseconds() }
}
