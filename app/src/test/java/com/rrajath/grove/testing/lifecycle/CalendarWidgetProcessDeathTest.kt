package com.rrajath.grove.testing.lifecycle

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.widget.CalendarPageAction
import com.rrajath.grove.widget.CalendarWidget
import com.rrajath.grove.widget.CalendarWidgetLayout
import com.rrajath.grove.widget.CalendarWidgetParams
import com.rrajath.grove.widget.CalendarWidgetSource
import com.rrajath.grove.widget.CalendarWidgetStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Calendar widgets hold their page in Glance state across process death (spec
 * "Per-widget state › Process death"), and a widget with nothing stored, or with
 * a page older than the snap-back window, draws today first. Each check builds a
 * brand-new [CalendarWidget] and composes it over the state read back from the
 * widget's Glance store, the way a new session does after the process was killed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CalendarWidgetProcessDeathTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("America/Los_Angeles")
    private val today = LocalDate.of(2026, 12, 8)
    private val appWidgetId = 7
    private lateinit var glanceId: GlanceId

    /** The default 4x6 Month grid, near the mockup's size. */
    private val size = DpSize(340.dp, 520.dp)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        setClock("09:00")
        // Not a calendar receiver, so the page action's own redraw doesn't start a
        // Glance session over the real app: only the composition below draws.
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            appWidgetId,
            AppWidgetProviderInfo().apply { provider = ComponentName(context.packageName, "test.NotACalendarReceiver") },
        )
        glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        // Glance caches each widget's DataStore in-process, so a previous test's page would leak in.
        runBlocking { updateAppWidgetState(context, glanceId) { it.clear() } }
    }

    @After
    fun tearDown() {
        setClock(null)
    }

    private fun setClock(time: String?) {
        CalendarWidgetStore.clock = time?.let { Clock.fixed(ZonedDateTime.of(today, LocalTime.parse(it), zone).toInstant(), zone) }
            ?: Clock.systemDefaultZone()
    }

    private fun tapNext() = runBlocking {
        CalendarPageAction().onAction(
            context,
            glanceId,
            actionParametersOf(
                CalendarWidgetParams.LAYOUT to CalendarWidgetLayout.MONTH_GRID.storageKey,
                CalendarWidgetParams.DELTA to 1,
            ),
        )
    }

    /** A fresh widget's first frame, composed over the state read back from its store. */
    private fun firstFrameTexts(): List<String> = runBlocking {
        val source = CalendarWidgetSource.fromRows(
            settings = flowOf(GroveSettings()),
            plannedNotes = flowOf(emptyList()),
            systemNightMode = MutableStateFlow(false),
        )
        val widget = CalendarWidget(CalendarWidgetLayout.MONTH_GRID) { source }
        val state = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        val views = widget.compose(context, glanceId, size = size, state = state)
        views.apply(context, FrameLayout(context)).texts()
    }

    private fun View.texts(): List<String> = when (this) {
        is TextView -> listOf(text.toString())
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).texts() }
        else -> emptyList()
    }

    @Test
    fun aPagedWidgetStillShowsItsPageAfterProcessDeath() {
        tapNext()
        setClock("09:03") // the process died and the widget is drawn again within the window

        val texts = firstFrameTexts()

        assertTrue("first frame shows the paged month: $texts", "January 2027" in texts)
        assertFalse("December 2026" in texts)
    }

    @Test
    fun aWidgetWithNoStateDrawsTodayFirst() {
        val texts = firstFrameTexts()

        assertTrue("first frame shows today's month: $texts", "December 2026" in texts)
    }

    @Test
    fun aWidgetDrawnAfterTheSnapBackWindowDrawsTodayFirst() {
        tapNext()
        setClock("09:20") // the snap-back job never ran (the process was dead)

        val texts = firstFrameTexts()

        assertTrue("first frame shows today's month: $texts", "December 2026" in texts)
        assertFalse("January 2027" in texts)
    }

}
