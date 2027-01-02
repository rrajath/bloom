package com.rrajath.grove.ui.support

import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class)
class RobolectricScreenTestEnvTest {

    /**
     * The env's scope runs eager Room queries (ClockService's running clocks).
     * Closing the database while one is in flight threw "Connection pool is
     * closed" on an IO thread, which runTest (and the v2 compose rule) rethrows
     * as a test failure: NotebooksScreenRobolectricTest flaked in CI this way.
     * A single close can miss the window, so this closes many fresh envs.
     */
    @Test
    fun closingRightAfterConstructionLeavesNoQueryOnTheClosedDatabase() = runTest {
        repeat(300) { RobolectricScreenTestEnv().close() }
    }
}
