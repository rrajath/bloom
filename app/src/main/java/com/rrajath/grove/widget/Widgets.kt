package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll

/**
 * One place to redraw every widget that shows vault data: the Agenda ledger
 * widget and every placed calendar widget. Callers that change what these show
 * (mark-done, quick add, a config or setting change, the debounced index
 * refresh) call [refreshAll] instead of naming widgets one by one, so a new
 * widget family can't be forgotten at one of them.
 */
object Widgets {

    /**
     * The calendar receivers. Every one of them hosts a `CalendarWidget`, so
     * `updateAll` on any single instance would find all their ids and draw them
     * all with that instance's layout. Each receiver's ids are updated through
     * its own widget instead.
     */
    internal fun calendarReceivers(): List<GlanceAppWidgetReceiver> = listOf(
        CalendarMonthWidgetReceiver(),
        CalendarMonthAgendaWidgetReceiver(),
        CalendarWeekAgendaWidgetReceiver(),
        CalendarTwoWeeksWidgetReceiver(),
    )

    suspend fun refreshAll(context: Context) {
        val app = context.applicationContext
        LedgerWidget().updateAll(app)
        refreshCalendars(app)
    }

    /**
     * Redraws one calendar widget through the receiver that hosts it, found from
     * the launcher's provider info. No-op for an id the launcher no longer knows.
     */
    suspend fun updateCalendar(context: Context, glanceId: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        val provider = AppWidgetManager.getInstance(context)?.getAppWidgetInfo(appWidgetId)?.provider ?: return
        calendarReceivers().firstOrNull { it.javaClass.name == provider.className }
            ?.glanceAppWidget?.update(context, glanceId)
    }

    /**
     * The debounced redraw after the index changed. A calendar widget with a live
     * session already redrew from [com.rrajath.grove.GroveApplication.widgetNotes], so only the others
     * are started; the Agenda widget is always redrawn, since its saved-search views
     * don't follow the index on their own.
     */
    suspend fun refreshAfterIndexChange(context: Context) {
        val app = context.applicationContext
        LedgerWidget().updateAll(app)
        refreshCalendars(app, skipLive = true)
    }

    /**
     * Redraws every placed calendar widget, each with its own receiver's layout;
     * with [skipLive], only those without a running session ([WidgetSessions]).
     */
    /** Whether any calendar widget is placed. */
    fun hasCalendarWidgets(context: Context): Boolean {
        val appWidgets = AppWidgetManager.getInstance(context) ?: return false
        return calendarReceivers().any { appWidgets.getAppWidgetIds(ComponentName(context, it.javaClass)).isNotEmpty() }
    }

    suspend fun refreshCalendars(context: Context, skipLive: Boolean = false) {
        val appWidgets = AppWidgetManager.getInstance(context) ?: return
        val glance = GlanceAppWidgetManager(context)
        for (receiver in calendarReceivers()) {
            val ids = appWidgets.getAppWidgetIds(ComponentName(context, receiver.javaClass))
            for (id in ids) {
                val glanceId = glance.getGlanceIdBy(id)
                if (skipLive && WidgetSessions.isLive(glanceId)) continue
                receiver.glanceAppWidget.update(context, glanceId)
            }
        }
    }
}
