package com.rrajath.grove.testing

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Nothing one test does to [TestGroveApplication] may reach the next: its settings (a leftover
 * ignore list hides the next test's notes) or its coroutines. The two tests run in name order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class TestGroveApplicationIsolationTest {

    private val app get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()

    @Test
    fun `1 a test changes settings and starts the app scope`() = runBlocking {
        app.settingsRepository.setIgnoreList("*")
        earlierScope = app.appScope
    }

    @Test
    fun `2 the next test sees neither`() = runBlocking {
        assertEquals("", app.settingsRepository.current().ignoreList)
        assertFalse("the earlier app's coroutines are still running", earlierScope!!.isActive)
    }

    private companion object {
        var earlierScope: CoroutineScope? = null
    }
}
