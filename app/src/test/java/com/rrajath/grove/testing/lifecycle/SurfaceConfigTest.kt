package com.rrajath.grove.testing.lifecycle

import android.content.res.Configuration
import android.os.LocaleList
import com.rrajath.grove.SurfaceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * M5 configuration changes: MainActivity handles night mode, locale and layout
 * direction itself, so the app's screens follow them live, but widgets and the
 * clock and quick-capture notifications keep whatever they were drawn with.
 * [SurfaceConfig] is what decides they need a redraw.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class SurfaceConfigTest {

    private fun config(
        night: Boolean = false,
        locale: Locale = Locale.US,
        fontScale: Float = 1f,
    ) = Configuration().apply {
        uiMode = (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO) or
            Configuration.UI_MODE_TYPE_NORMAL
        setLocales(LocaleList(locale))
        setLayoutDirection(locale)
        this.fontScale = fontScale
    }

    @Test
    fun `night mode, language and direction each call for a redraw`() {
        val base = SurfaceConfig.of(config())
        assertNotEquals(base, SurfaceConfig.of(config(night = true)))
        assertNotEquals(base, SurfaceConfig.of(config(locale = Locale.GERMANY)))
        val arabic = SurfaceConfig.of(config(locale = Locale.forLanguageTag("ar")))
        assertEquals(true, arabic.rtl)
        assertNotEquals(base, arabic)
    }

    @Test
    fun `a change none of them draw with doesn't`() {
        assertEquals(SurfaceConfig.of(config()), SurfaceConfig.of(config(fontScale = 1.3f)))
    }
}
