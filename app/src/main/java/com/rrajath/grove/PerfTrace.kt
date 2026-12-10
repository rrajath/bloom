package com.rrajath.grove

import android.os.Trace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

/**
 * System trace markers that count how often the planned-notes query runs, how
 * often a widget projects, and how often a widget draws, per vault write
 * (internal/perf-audit, 2026-12-09 plan, data item D2). Read them from a
 * Perfetto capture with `atrace_apps` set to this package; each [mark] is a
 * zero-length slice, so a count of slices by name is the count of events.
 */
internal object PerfTrace {
    // i18n-begin: systrace section names, never shown
    const val AGENDA_NOTES = "PlannedNotes:agenda"
    const val CALENDAR_WIDGET_NOTES = "PlannedNotes:calendarWidget"
    const val LEDGER_WIDGET_NOTES = "PlannedNotes:ledgerWidget"
    const val WIDGET_NOTES = "PlannedNotes:widgets"
    const val CALENDAR_WIDGET_PROJECTION = "CalendarWidget:projection"
    const val CALENDAR_WIDGET_DRAW = "CalendarWidget:draw"
    const val LEDGER_WIDGET_DRAW = "LedgerWidget:draw"
    // i18n-end

    /** A zero-length slice named [name]; a no-op unless the app is being traced. */
    fun mark(name: String) {
        Trace.beginSection(name)
        Trace.endSection()
    }

    /** Runs [block] inside a section named [name]. */
    inline fun <T> section(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }
}

/** Marks every emission (one Room query each) with [name], see [PerfTrace]. */
internal fun <T> Flow<T>.traceEmissions(name: String): Flow<T> = onEach { PerfTrace.mark(name) }
