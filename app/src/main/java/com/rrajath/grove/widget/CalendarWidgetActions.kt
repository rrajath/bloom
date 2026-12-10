package com.rrajath.grove.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.rrajath.grove.ui.components.systemFirstDayOfWeek
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

private const val TAG = "GroveCalendarWidget" // i18n: log tag

/** A calendar widget's own page, picked day and last-tap time, in its Glance preferences. */
internal object CalendarWidgetKeys {
    val ANCHOR = stringPreferencesKey("calendar_anchor")
    val SELECTED = stringPreferencesKey("calendar_selected")
    val TOUCHED_AT = longPreferencesKey("calendar_touched_at")

    fun read(prefs: Preferences) = StoredCalendarWidgetState(
        anchor = prefs[ANCHOR]?.let(::parseDate),
        selected = prefs[SELECTED]?.let(::parseDate),
        touchedAtMillis = prefs[TOUCHED_AT],
    )

    fun write(prefs: MutablePreferences, state: StoredCalendarWidgetState) {
        state.anchor?.let { prefs[ANCHOR] = it.toString() } ?: prefs.remove(ANCHOR)
        state.selected?.let { prefs[SELECTED] = it.toString() } ?: prefs.remove(SELECTED)
        state.touchedAtMillis?.let { prefs[TOUCHED_AT] = it } ?: prefs.remove(TOUCHED_AT)
    }

    fun clear(prefs: MutablePreferences) = write(prefs, StoredCalendarWidgetState())

    private fun parseDate(raw: String): LocalDate? = runCatching { LocalDate.parse(raw) }.getOrNull()
}

/** Parameters the calendar widget's actions carry. */
object CalendarWidgetParams {
    /** The tapped widget's [CalendarWidgetLayout.storageKey]: it sets the paging step. */
    val LAYOUT = ActionParameters.Key<String>("calendarLayout")

    /** Pages to move: -1 for previous, +1 for next. */
    val DELTA = ActionParameters.Key<Int>("calendarDelta")

    /** The tapped day, ISO `yyyy-MM-dd`. */
    val DATE = ActionParameters.Key<String>("calendarDate")
}

/**
 * Shared state writes for the calendar widget actions and the snap-back worker.
 * [clock] is replaced in tests.
 */
internal object CalendarWidgetStore {

    /**
     * The system clock in the device's zone at each read. `Clock.systemDefaultZone()`
     * keeps the zone it was made in, so after a timezone change a running process
     * went on drawing today in the old zone.
     */
    val systemClock: Clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneId.systemDefault()
        override fun withZone(zone: ZoneId): Clock = system(zone)
        override fun instant(): Instant = Instant.now()
    }

    @Volatile
    var clock: Clock = systemClock

    /**
     * Applies [change] to the widget's page as it is drawn now (so a tap on a
     * widget that should already have snapped back starts from today), stamps the
     * tap, redraws the widget and restarts its snap-back wait.
     */
    suspend fun touch(
        context: Context,
        glanceId: GlanceId,
        layout: CalendarWidgetLayout,
        change: (CalendarWidgetPage) -> StoredCalendarWidgetState,
    ) {
        val now = ZonedDateTime.now(clock)
        updateAppWidgetState(context, glanceId) { prefs ->
            // The week start only shapes the drawn rows, never the stored dates.
            val page = CalendarWidgetState.resolve(CalendarWidgetKeys.read(prefs), now, systemFirstDayOfWeek(), layout)
            CalendarWidgetKeys.write(prefs, change(page).copy(touchedAtMillis = now.toInstant().toEpochMilli()))
        }
        Widgets.updateCalendar(context, glanceId)
        CalendarWidgetSnapBack.schedule(context, GlanceAppWidgetManager(context).getAppWidgetId(glanceId))
    }

    suspend fun read(context: Context, glanceId: GlanceId): StoredCalendarWidgetState =
        CalendarWidgetKeys.read(getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId))

    /** Forgets the widget's page and picked day, so it draws today. No-op when nothing is stored. */
    suspend fun clear(context: Context, glanceId: GlanceId) {
        if (read(context, glanceId) == StoredCalendarWidgetState()) return
        updateAppWidgetState(context, glanceId) { CalendarWidgetKeys.clear(it) }
    }
}

private fun ActionParameters.layout(): CalendarWidgetLayout? =
    CalendarWidgetLayout.fromStorage(this[CalendarWidgetParams.LAYOUT])
        ?: run { Log.w(TAG, "no or unknown calendar layout parameter"); null }

/**
 * Previous or next on a calendar widget's header. Kept by proguard-rules.pro's
 * ActionCallback rule (Glance calls the no-arg constructor reflectively).
 */
class CalendarPageAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val layout = parameters.layout() ?: return
        val delta = parameters[CalendarWidgetParams.DELTA] ?: return run { Log.w(TAG, "no delta parameter") }
        CalendarWidgetStore.touch(context, glanceId, layout) { CalendarWidgetState.paged(it, delta) }
    }
}

/** A day tap in the Month and day agenda or Week strip widget: selects it in the widget. */
class CalendarSelectDayAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val layout = parameters.layout() ?: return
        val day = parameters[CalendarWidgetParams.DATE]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return run { Log.w(TAG, "no or bad date parameter") }
        CalendarWidgetStore.touch(context, glanceId, layout) { CalendarWidgetState.selected(it, day) }
    }
}

/** The header's Today button: back to today's range with today selected, and no snap-back pending. */
class CalendarTodayAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        CalendarWidgetStore.clear(context, glanceId)
        Widgets.updateCalendar(context, glanceId)
        CalendarWidgetSnapBack.cancel(context, GlanceAppWidgetManager(context).getAppWidgetId(glanceId))
    }
}

/** WorkManager jobs that return calendar widgets to today. */
object CalendarWidgetSnapBack {

    internal const val KEY_APP_WIDGET_ID = "appWidgetId"
    const val MIDNIGHT_WORK = "calendar-widgets-midnight"

    fun workName(appWidgetId: Int) = "calendar-widget-snap-back-$appWidgetId"

    /** Restarts [appWidgetId]'s 5-minute wait: a later tap replaces the pending job. */
    fun schedule(context: Context, appWidgetId: Int) {
        val request = OneTimeWorkRequestBuilder<CalendarWidgetSnapBackWorker>()
            .setInitialDelay(CalendarWidgetState.SNAP_BACK.toMillis(), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KEY_APP_WIDGET_ID to appWidgetId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(appWidgetId), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context, appWidgetId: Int) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(appWidgetId))
    }

    /** The WorkManager [scheduleMidnight] last queued on in this process. */
    @Volatile
    private var midnightQueuedOn: WorkManager? = null

    /**
     * Makes sure a redraw of every calendar widget is waiting for the next local
     * midnight. Called on every draw, but queues once per process: the job queues
     * its successor when it runs, and [redrawNow] replaces it after a clock change.
     * [ExistingWorkPolicy.KEEP] leaves a job queued by an earlier process alone, so
     * draws don't keep pushing it back.
     */
    fun scheduleMidnight(context: Context, now: ZonedDateTime = ZonedDateTime.now(CalendarWidgetStore.clock)) {
        val workManager = WorkManager.getInstance(context)
        if (midnightQueuedOn === workManager) return
        workManager.enqueueUniqueWork(MIDNIGHT_WORK, ExistingWorkPolicy.KEEP, midnightRequest(now))
        midnightQueuedOn = workManager
    }

    /**
     * Runs the midnight job now in place of the waiting one: it redraws every
     * calendar widget and queues the next midnight from the current clock.
     */
    fun redrawNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            MIDNIGHT_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<CalendarWidgetSnapBackWorker>().build(),
        )
    }

    /**
     * Queues the next midnight redraw behind the one running now: KEEP would see
     * the running job and drop it, and REPLACE would cancel the running job.
     */
    internal fun scheduleNextMidnight(context: Context, now: ZonedDateTime) {
        WorkManager.getInstance(context)
            .enqueueUniqueWork(MIDNIGHT_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, midnightRequest(now))
    }

    private fun midnightRequest(now: ZonedDateTime): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<CalendarWidgetSnapBackWorker>()
            .setInitialDelay(CalendarWidgetState.untilNextMidnight(now).toMillis(), TimeUnit.MILLISECONDS)
            .build()
}

/**
 * With an app widget id: clears that widget's page and picked day and redraws it
 * (the 5-minute snap-back). Without one: the midnight job, which redraws every
 * calendar widget so today moves to the new date, then queues the next one.
 * Kept by proguard-rules.pro's ListenableWorker rule.
 */
class CalendarWidgetSnapBackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val appWidgetId = inputData.getInt(CalendarWidgetSnapBack.KEY_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            // A failed redraw must still queue the next midnight: draws queue it only
            // once per process ([CalendarWidgetSnapBack.scheduleMidnight]).
            try {
                Widgets.refreshCalendars(context)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "midnight redraw failed", e)
            }
            CalendarWidgetSnapBack.scheduleNextMidnight(context, ZonedDateTime.now(CalendarWidgetStore.clock))
            return Result.success()
        }
        // Throws for an id the launcher no longer knows: the widget was removed, nothing to redraw.
        val glanceId = runCatching { GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId) }.getOrNull()
            ?: return Result.success()
        CalendarWidgetStore.clear(context, glanceId)
        Widgets.updateCalendar(context, glanceId)
        return Result.success()
    }
}

/**
 * A manual clock or timezone change moves local midnight, but the midnight job
 * waits a delay counted from when it was queued. Redraws every calendar widget on
 * the new date and queues the next midnight from the new clock. Both broadcasts are
 * exempt from the implicit-broadcast limits, so this manifest receiver gets them
 * while the app isn't running.
 */
class CalendarWidgetTimeChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_TIME_CHANGED && intent.action != Intent.ACTION_TIMEZONE_CHANGED) return
        if (!Widgets.hasCalendarWidgets(context)) return
        CalendarWidgetSnapBack.redrawNow(context)
    }
}
