package com.rrajath.grove.testing.lifecycle

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.res.Configuration
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.widget.CalendarMonthWidgetReceiver
import com.rrajath.grove.widget.CalendarWeekAgendaWidgetReceiver
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The calendar widgets are drawn with the theme, language and direction of the
 * moment: a change to any of them must redraw every placed calendar widget, each
 * through its own receiver (task 5.3). Observed as the Glance session work each
 * redraw enqueues; the work is never run, so only the request is checked.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class CalendarWidgetConfigRedrawTest(private val change: String) {

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun changes() = listOf("night mode", "language", "RTL direction")
    }

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()

    @Before
    fun setUp() {
        // An executor that never runs work: the session worker would compose for real.
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app,
            androidx.work.Configuration.Builder().setExecutor { }.build(),
        )
    }

    /**
     * Cancels the queued sessions while WorkManager's database is still open. A worker
     * left pending is finalized by the GC later, and its future then writes to a closed
     * database, failing whichever test is running at that moment.
     */
    @After
    fun tearDown() {
        WorkManager.getInstance(app).cancelAllWork().result.get()
    }

    private fun place(id: Int, receiver: Class<*>) =
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(
            id,
            AppWidgetProviderInfo().apply { provider = ComponentName(app, receiver) },
        )

    private fun redrawRequested(id: Int) =
        WorkManager.getInstance(app).getWorkInfosForUniqueWork("appWidget-$id").get().isNotEmpty()

    @Test
    fun `a config change redraws every placed calendar widget`() {
        place(61, CalendarMonthWidgetReceiver::class.java)
        place(62, CalendarWeekAgendaWidgetReceiver::class.java)
        assertTrue(!redrawRequested(61) && !redrawRequested(62))

        val config = Configuration(app.resources.configuration).apply {
            when (change) {
                "night mode" -> uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                "language" -> setLocale(Locale.GERMAN)
                else -> setLayoutDirection(Locale.forLanguageTag("ar"))
            }
        }
        if (change == "RTL direction") assertTrue(config.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        app.onConfigurationChanged(config)

        // onConfigurationChanged redraws on the app scope (Dispatchers.Default): wait for the requests.
        val deadline = System.currentTimeMillis() + 10_000
        while (!(redrawRequested(61) && redrawRequested(62)) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("month grid widget not redrawn after a $change change", redrawRequested(61))
        assertTrue("week agenda widget not redrawn after a $change change", redrawRequested(62))
    }
}
