package com.rrajath.grove.widget

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.size
import androidx.glance.unit.ColorProvider
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The calendar widgets' shape drawables (task 1.3) go through a real Glance
 * composition: `GlanceAppWidget.compose` builds the RemoteViews a launcher would
 * get, and the test applies them to a view tree. API 23 is the minSdk, where
 * `cornerRadius` does nothing and these drawables are the only rounding;
 * API 34 runs with native graphics so the drawn pixels can be checked.
 */
private val PREVIEW_SIZE = DpSize(24.dp, 144.dp)
private const val CELL = 24 // px per item at mdpi (1dp = 1px)

/** Every calendar-widget drawable, one 24dp cell each, top to bottom, all tinted red. */
private class DrawablePreviewWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
        val red = ColorFilter.tint(ColorProvider(Color.Red))
        Column {
            Image(ImageProvider(R.drawable.widget_arrow_prev), null, GlanceModifier.size(24.dp), colorFilter = red)
            Image(ImageProvider(R.drawable.widget_arrow_next), null, GlanceModifier.size(24.dp), colorFilter = red)
            listOf(R.drawable.widget_circle, R.drawable.widget_fill_r8, R.drawable.widget_stroke_r8, R.drawable.widget_stroke_r11)
                .forEach { res ->
                    Box(GlanceModifier.size(24.dp).background(ImageProvider(res), colorFilter = red)) {}
                }
        }
    }
}

private fun renderPreview(rtl: Boolean): View {
    val context = ApplicationProvider.getApplicationContext<Application>()
    val remoteViews = runBlocking { DrawablePreviewWidget().compose(context, size = PREVIEW_SIZE) }
    val host = FrameLayout(context).apply {
        layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }
    val view = remoteViews.apply(context, host)
    host.addView(view)
    val w = View.MeasureSpec.makeMeasureSpec(CELL, View.MeasureSpec.EXACTLY)
    val h = View.MeasureSpec.makeMeasureSpec(CELL * 6, View.MeasureSpec.EXACTLY)
    host.measure(w, h)
    host.layout(0, 0, CELL, CELL * 6)
    return host
}

private fun View.imageViews(): List<ImageView> = when (this) {
    is ImageView -> listOf(this)
    is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).imageViews() }
    else -> emptyList()
}

/** Each drawable reaches the RemoteViews as an inflated, tinted image. */
private fun assertAllDrawablesInflated(root: View) {
    val images = root.imageViews().filter { it.drawable != null }
    assertEquals("one image per drawable", 6, images.size)
    images.forEach { assertTrue("tint applied to ${it.drawable}", it.colorFilter != null || it.imageTintList != null) }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23], qualifiers = "mdpi")
class CalendarWidgetDrawablesApi23Test {
    @Test
    fun everyDrawableRendersInAGlanceCompositionOnMinSdk() {
        assertAllDrawablesInflated(renderPreview(rtl = false))
        assertAllDrawablesInflated(renderPreview(rtl = true))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "mdpi")
class CalendarWidgetDrawablesApi34Test {

    private fun pixels(rtl: Boolean): Bitmap {
        val root = renderPreview(rtl)
        assertAllDrawablesInflated(root)
        return Bitmap.createBitmap(CELL, CELL * 6, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }

    private fun Bitmap.isRed(x: Int, y: Int): Boolean {
        val p = getPixel(x, y)
        return android.graphics.Color.alpha(p) > 128 && android.graphics.Color.red(p) > 200 &&
            android.graphics.Color.green(p) < 60 && android.graphics.Color.blue(p) < 60
    }

    private fun Bitmap.isClear(x: Int, y: Int) = android.graphics.Color.alpha(getPixel(x, y)) < 40

    @Test
    fun shapesDrawTintedAndRounded() {
        val b = pixels(rtl = false)
        // widget_circle, cell 2: filled center, empty corner.
        assertTrue(b.isRed(12, 2 * CELL + 12))
        assertTrue(b.isClear(1, 2 * CELL + 1))
        // widget_fill_r8, cell 3: filled center, the 8dp corner cut away.
        assertTrue(b.isRed(12, 3 * CELL + 12))
        assertTrue(b.isClear(0, 3 * CELL))
        // widget_stroke_r8 / r11, cells 4 and 5: an outline with an empty middle.
        for (cell in 4..5) {
            assertTrue("stroke edge, cell $cell", b.isRed(12, cell * CELL))
            assertTrue("stroke middle, cell $cell", b.isClear(12, cell * CELL + 12))
        }
    }

    @Test
    fun arrowsPointTheirWayAndMirrorInRtl() {
        val ltr = pixels(rtl = false)
        // "<" has its tip at x=9 and its arms at x=15; ">" the reverse.
        assertTrue(ltr.isRed(9, 12))
        assertTrue(ltr.isClear(15, 12))
        assertTrue(ltr.isRed(15, CELL + 12))
        assertTrue(ltr.isClear(9, CELL + 12))

        val rtl = pixels(rtl = true)
        assertTrue("previous flips to point right in RTL", rtl.isRed(14, 12))
        assertTrue(rtl.isClear(8, 12))
        assertTrue("next flips to point left in RTL", rtl.isRed(8, CELL + 12))
        assertTrue(rtl.isClear(14, CELL + 12))
    }
}
