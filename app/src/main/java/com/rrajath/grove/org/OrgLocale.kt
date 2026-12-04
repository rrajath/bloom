package com.rrajath.grove.org

import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Runtime locale overrides for the two date-language settings:
 * - [orgOverride]: day and month names written into `.org` files (timestamps,
 *   datetree headings, capture `%month`/`%day`).
 * - [uiOverride]: reader-facing dates shown in the UI, widgets, and notifications.
 *
 * `null` follows the device's format locale (`Locale.getDefault()`), which is
 * the default and matches Emacs's `format-time-string`. Kept in sync by
 * `SettingsRepository` and `GroveApplication`.
 */
object DateLocales {
    @Volatile
    var orgOverride: Locale? = null

    @Volatile
    var uiOverride: Locale? = null
}

/**
 * Locale for day and month names written into `.org` files (timestamp day
 * abbreviations, datetree headings, `%month`/`%day`). Follows the device's
 * format locale by default (matching Emacs's `format-time-string`: a German
 * setup writes `<2026-10-26 Mo>` and `2026-10 Oktober`), or English when set
 * in Settings > Notes.
 */
// Locale.Category needs API 24; on Android the plain default is the same locale.
fun orgLocale(): Locale = DateLocales.orgOverride ?: Locale.getDefault()

/**
 * Locale for reader-facing dates shown in the UI (Agenda headers, calendar
 * weekday headers, Read-mode human timestamps, etc.). Follows the device's
 * format locale by default, or English when set in Settings > Look and Feel.
 */
fun uiDateLocale(): Locale = DateLocales.uiOverride ?: Locale.getDefault()

/**
 * Reader-facing dates in [uiDateLocale]'s own word order ("Mon, Oct 26" in
 * English, "Mo., 26. Okt." in German), built from CLDR skeletons such as
 * `EEEMMMd`.
 */
object LocalDates {
    /**
     * Resolves a skeleton to the locale's best pattern, or null. Android
     * installs `DateFormat.getBestDateTimePattern` at startup; plain JVM code
     * (unit tests) gets null and falls back to the caller's English pattern.
     */
    @Volatile
    var bestPattern: (Locale, String) -> String? = { _, _ -> null }
        set(value) {
            field = value
            cache.clear()
        }

    private val cache = ConcurrentHashMap<Pair<Locale, String>, DateTimeFormatter>()

    /** [skeleton] resolved for [uiDateLocale]; [fallback] when no pattern is found or it won't compile. */
    fun formatter(skeleton: String, fallback: String): DateTimeFormatter {
        val locale = uiDateLocale()
        return cache.getOrPut(locale to skeleton) {
            val pattern = bestPattern(locale, skeleton)
            pattern?.let { runCatching { DateTimeFormatter.ofPattern(it, locale) }.getOrNull() }
                ?: DateTimeFormatter.ofPattern(fallback, locale)
        }
    }

    fun format(value: TemporalAccessor, skeleton: String, fallback: String): String =
        formatter(skeleton, fallback).format(value)

    /** A time of day as `14:05` or `2:05 PM`, per the device's 24-hour setting. */
    fun clock(is24Hour: Boolean): DateTimeFormatter =
        if (is24Hour) formatter("HHmm", "HH:mm") else formatter("hmma", "h:mm a")
}
