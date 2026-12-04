package com.rrajath.grove

import android.content.res.Configuration
import android.view.View
import androidx.core.os.ConfigurationCompat
import com.rrajath.grove.ui.theme.isNightMode

/**
 * The parts of the configuration that widgets and ongoing notifications bake
 * in when they're drawn: colors (night mode), strings (locales) and layout
 * direction. Unlike the app's own screens, they don't follow a change on their
 * own, so [GroveApplication.onConfigurationChanged] redraws them when this changes.
 */
internal data class SurfaceConfig(val night: Boolean, val locales: String, val rtl: Boolean) {
    companion object {
        fun of(config: Configuration) = SurfaceConfig(
            night = config.isNightMode(),
            locales = ConfigurationCompat.getLocales(config).toLanguageTags(),
            rtl = config.layoutDirection == View.LAYOUT_DIRECTION_RTL,
        )
    }
}
