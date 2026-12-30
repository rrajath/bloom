package com.rrajath.grove.testing.support

import android.annotation.SuppressLint
import androidx.work.impl.WorkManagerImpl
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.settings.SyncMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GroveTestApplicationTest {

    /** Startup schedules periodic sync; it must work even when no earlier test set up WorkManager. */
    @SuppressLint("RestrictedApi")
    @Test
    fun `the booted app can schedule periodic sync with no WorkManager set up`() {
        val app = RuntimeEnvironment.getApplication() as GroveApplication
        WorkManagerImpl.setDelegate(null)

        app.syncManager.schedulePeriodic(SyncMode.PERIODIC, 15)
    }
}
