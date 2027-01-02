package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.data.NotebookEntity
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.widget.CalendarWidgetFixtures.allViews
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The Agenda widget's priority letter sits in the middle of its box, and the box
 * lines up with the keyword pill. Measured on the inflated [LedgerWidget] row, so
 * it covers how Glance turns the modifiers into views, not only the arithmetic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LedgerPriorityBoxTest {

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()

    @Before
    fun setUp() {
        shadowOf(AppWidgetManager.getInstance(app)).addBoundWidget(
            WIDGET_ID,
            AppWidgetProviderInfo().apply { provider = ComponentName(app.packageName, "test.NotAReceiver") },
        )
        val note = HomeWidgetFixtures.agendaNotes(LocalDate.now()).first().copy(priority = "B")
        runBlocking {
            app.database.indexDao().replaceNotebook(NotebookEntity("budget.org", "rev", 1, 0L, conflictFileName = null), listOf(note))
        }
    }

    @After
    fun tearDown() {
        app.database.close()
    }

    @Test
    fun `priority letter is centered in its box`() = assertCentered()

    @Test
    fun `priority letter stays centered at the largest text sizes`() {
        runBlocking { app.settingsRepository.setAgendaWidgetFontSize(FontSizePreference.entries.maxBy { it.scale }) }
        RuntimeEnvironment.setFontScale(1.5f)
        assertCentered()
    }

    private fun assertCentered() {
        val root = HomeWidgetFixtures.renderAgenda(app, GlanceAppWidgetManager(app).getGlanceIdBy(WIDGET_ID)) as ViewGroup
        val letter = root.allViews().filterIsInstance<TextView>().single { it.text.toString() == "B" }
        val pill = root.allViews().filterIsInstance<TextView>().single { it.text.toString() == "TODO" }
        val box = root.boundsOf(generateSequence<View>(letter) { it.parent as? View }.first { it.background != null })

        assertEquals("letter vs box, vertically", box.exactCenterY(), root.capsCenterY(letter), TOLERANCE_PX)
        assertEquals("box vs pill keyword", root.capsCenterY(pill), box.exactCenterY(), PILL_TOLERANCE_PX)
        val line = letter.layout
        val textLeft = root.boundsOf(letter).left + letter.totalPaddingLeft
        assertEquals("letter vs box, horizontally", box.exactCenterX(), textLeft + (line.getLineLeft(0) + line.getLineRight(0)) / 2f, TOLERANCE_PX)
        assertEquals("box is square", box.width(), box.height())
    }

    private fun ViewGroup.boundsOf(view: View): Rect =
        Rect(0, 0, view.width, view.height).also { offsetDescendantRectToMyCoords(view, it) }

    /** Middle of the first line's capitals, in this root's coordinates. */
    private fun ViewGroup.capsCenterY(text: TextView): Float {
        val caps = Rect().also { text.paint.getTextBounds("H", 0, 1, it) }
        return boundsOf(text).top + text.baseline + caps.top / 2f
    }

    private companion object {
        const val WIDGET_ID = 91

        /** Half a dp at xxhdpi: whole-pixel rounding of paddings and baselines. */
        const val TOLERANCE_PX = 1.5f

        /** One dp: the box and the pill each round several offsets on their own. */
        const val PILL_TOLERANCE_PX = 3f
    }
}
