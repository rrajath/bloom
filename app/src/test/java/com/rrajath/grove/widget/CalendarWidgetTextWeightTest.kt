package com.rrajath.grove.widget

import android.app.Application
import android.content.Context
import android.text.Spanned
import android.text.style.MetricAffectingSpan
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Column
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The weights the calendar widgets ask for reach the launcher's TextView. Glance
 * renders `FontWeight.Medium` as a weight-500 TextAppearanceSpan, but an explicit
 * `fontFamily` adds a TypefaceSpan after it that resets the weight to 400, so Medium
 * text drew at regular weight next to the mockup's semibold titles and date numbers.
 */
private class WeightPreviewWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
        Column {
            Text("medium", style = calendarTextStyle(Color.Black, 13f, weight = FontWeight.Medium))
            Text("normal", style = calendarTextStyle(Color.Black, 13f, weight = FontWeight.Normal))
            Text("mono", style = calendarTextStyle(Color.Black, 13f, mono = true, weight = FontWeight.Normal))
            // An accent date number: mono Bold (widget-view-budget).
            Text("monobold", style = calendarTextStyle(Color.Black, 13f, mono = true, weight = FontWeight.Bold))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "mdpi")
class CalendarWidgetTextWeightTest {

    private fun View.textViews(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).textViews() }
        else -> emptyList()
    }

    private fun render(): Map<String, CharSequence> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val remoteViews = runBlocking { WeightPreviewWidget().compose(context, size = DpSize(200.dp, 200.dp)) }
        val host = FrameLayout(context)
        host.addView(remoteViews.apply(context, host))
        return host.textViews().associate { it.text.toString() to it.text }
    }


    /** The weight the text draws at: every span applied to a paint in order, as TextView does. */
    private fun CharSequence.weight(): Int {
        val paint = android.text.TextPaint()
        (this as Spanned).getSpans(0, length, MetricAffectingSpan::class.java)
            .sortedBy { this.getSpanStart(it) }.forEach { it.updateMeasureState(paint) }
        return paint.typeface?.weight ?: -1
    }

    @Test
    fun mediumTextDrawsAtMediumWeight() {
        val texts = render()
        assertEquals(500, texts.getValue("medium").weight())
        assertEquals(400, texts.getValue("normal").weight())
        assertEquals(400, texts.getValue("mono").weight())
        assertEquals(700, texts.getValue("monobold").weight())
    }
}
