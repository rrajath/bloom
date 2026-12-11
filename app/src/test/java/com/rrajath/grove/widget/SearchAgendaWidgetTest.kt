package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.widget.CalendarWidgetFixtures.texts
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Issue #103: an Agenda widget switched to a saved search with `ad.N` draws it
 * as an agenda (day section headers, the agenda subtitle), not as one flat list.
 * Rendered through [LedgerWidget] itself over [HomeWidgetFixtures]' content:
 * 4 overdue deadlines, 8 tasks today, 6 two days out and 6 three days out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "xhdpi")
class SearchAgendaWidgetTest {

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val today = LocalDate.now()
    private lateinit var glanceId: GlanceId

    @Before
    fun setUp() {
        val appWidgetId = 90
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(
            appWidgetId,
            AppWidgetProviderInfo().apply { provider = ComponentName(app.packageName, "test.NotAReceiver") },
        )
        glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
        HomeWidgetFixtures.seed(app, today)
    }

    @After
    fun tearDown() {
        app.database.close()
    }

    private fun renderSearch(query: String): List<String> {
        runBlocking {
            app.searchRepository.replaceAll(listOf(SavedSearch(SEARCH_ID, "My agenda", query)))
            updateAppWidgetState(app, glanceId) { it[WIDGET_VIEW_KEY] = SEARCH_ID }
        }
        // Tall enough that the list lays out every section, not just what a 4x3 tile shows.
        return CalendarWidgetFixtures.renderWidget(app, LedgerWidget(), glanceId, DpSize(360.dp, 2400.dp)).texts()
    }

    private fun header(day: LocalDate) = LedgerBuckets.dayHeader(day, today).resolve(app).uppercaseForWidget(app.resources)

    @Test
    fun `an ad_N saved search draws the agenda's day sections and subtitle`() {
        val texts = renderSearch("ad.7")

        val overdue = app.getString(R.string.agenda_section_overdue).uppercaseForWidget(app.resources)
        val headers = listOf(overdue, header(today), header(today.plusDays(2)), header(today.plusDays(3)))
        assertEquals("day headers in order: $texts", headers, texts.filter { it in headers })
        assertTrue(
            "agenda subtitle: $texts",
            agendaSubtitle(app.resources, todayCount = 8, totalCount = 24, windowDays = 7) in texts,
        )
        assertTrue("rows still drawn: $texts", "Overdue task 1" in texts && "Later task 3.6" in texts)
    }

    @Test
    fun `a search without ad_N stays one flat list`() {
        val texts = renderSearch("i.todo")

        val overdue = app.getString(R.string.agenda_section_overdue).uppercaseForWidget(app.resources)
        assertTrue("no day headers: $texts", overdue !in texts && header(today) !in texts)
        assertTrue(
            "result count subtitle: $texts",
            app.resources.getQuantityString(R.plurals.widget_result_count, 24, 24) in texts,
        )
    }

    private companion object {
        const val SEARCH_ID = "s-my-agenda"
    }
}
