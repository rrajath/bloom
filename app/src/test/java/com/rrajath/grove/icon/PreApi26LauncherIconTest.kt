package com.rrajath.grove.icon

import android.app.Application
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.VectorDrawable
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class PreApi26LauncherIconTest {

    @Test
    @Config(application = Application::class, sdk = [25])
    fun `API 25 launcher icons resolve as 48dp VectorDrawables`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val expectedPx = (48f * context.resources.displayMetrics.density).roundToInt()

        for (resId in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val drawable = ContextCompat.getDrawable(context, resId)
            assertTrue("Expected VectorDrawable for $resId on API 25, got $drawable", drawable is VectorDrawable)
            assertEquals("Expected 48dp intrinsic width", expectedPx, drawable!!.intrinsicWidth)
            assertEquals("Expected 48dp intrinsic height", expectedPx, drawable.intrinsicHeight)
        }
    }

    @Test
    @Config(application = Application::class, sdk = [26])
    fun `API 26+ launcher icons still resolve as AdaptiveIconDrawables`() {
        val context = ApplicationProvider.getApplicationContext<Application>()

        for (resId in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val drawable = ContextCompat.getDrawable(context, resId)
            assertTrue("Expected AdaptiveIconDrawable for $resId on API 26, got $drawable", drawable is AdaptiveIconDrawable)
        }
    }
}
