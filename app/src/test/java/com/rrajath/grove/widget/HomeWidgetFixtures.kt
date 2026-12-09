package com.rrajath.grove.widget

import android.view.View
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.data.NoteEntity
import com.rrajath.grove.data.NotebookEntity
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Standard content and render helpers for the Capture, Agenda (ledger) and Clock
 * widgets, next to [CalendarWidgetFixtures.render]. These widgets read
 * [GroveApplication] directly, so their content is seeded into the Robolectric
 * app's index (run under `TestGroveApplication`) rather than injected.
 */
internal object HomeWidgetFixtures {
    /** Default placed sizes, from each widget's provider info: Capture and Clock 2x1, Agenda 4x3. */
    val CAPTURE_SIZE = DpSize(110.dp, 57.dp)
    val AGENDA_SIZE = DpSize(360.dp, 298.dp)
    val CLOCK_SIZE: DpSize = ClockWidget.COMPACT

    const val CLOCK_TITLE = "Write the view budget test"

    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE", Locale.ENGLISH)

    private fun ts(day: LocalDate) = "<${day.format(DAY)}>"

    private fun note(
        lineIndex: Int,
        title: String,
        scheduled: String? = null,
        deadline: String? = null,
        clockStart: String? = null,
    ) = NoteEntity(
        fileName = "budget.org", lineIndex = lineIndex, level = 1, title = title,
        keyword = "TODO", priority = null, tags = "", inheritedTags = "",
        scheduled = scheduled, deadline = deadline, closed = null, activeTimestamps = null,
        orgId = null, customId = null, createdAt = null, body = "",
        isDone = false, lastModified = 0L, clockStart = clockStart,
    )

    /**
     * The Agenda's standard content, dated from [today] (the widget reads the real
     * date): 4 overdue deadlines, then 8 tasks today and 6 on each of two later
     * days, more than the first page of [WidgetPaging.PAGE] rows holds. The first
     * task today runs a clock, the Clock widget's content.
     */
    fun agendaNotes(today: LocalDate): List<NoteEntity> {
        var i = 0
        val overdue = (1..4).map { note(i++, "Overdue task $it", deadline = ts(today.minusDays(it.toLong()))) }
        val todays = (1..8).map { n ->
            val title = if (n == 1) CLOCK_TITLE else "Today task $n"
            val clock = if (n == 1) LocalDateTime.of(today, java.time.LocalTime.of(9, 0)).toString() else null
            note(i++, title, scheduled = ts(today), clockStart = clock)
        }
        val later = listOf(2L, 3L).flatMap { d -> (1..6).map { note(i++, "Later task $d.$it", scheduled = ts(today.plusDays(d))) } }
        return overdue + todays + later
    }

    /** Writes [agendaNotes] into the app's index, replacing anything seeded before. */
    fun seed(app: GroveApplication, today: LocalDate = LocalDate.now()) = runBlocking {
        val notes = agendaNotes(today)
        app.database.indexDao().replaceNotebook(NotebookEntity("budget.org", "rev", notes.size, 0L, conflictFileName = null), notes)
    }

    fun renderCapture(app: GroveApplication, glanceId: GlanceId): View =
        CalendarWidgetFixtures.renderWidget(app, CaptureWidget(), glanceId, CAPTURE_SIZE)

    fun renderAgenda(app: GroveApplication, glanceId: GlanceId): View =
        CalendarWidgetFixtures.renderWidget(app, LedgerWidget(), glanceId, AGENDA_SIZE)

    fun renderClock(app: GroveApplication, glanceId: GlanceId): View =
        CalendarWidgetFixtures.renderWidget(app, ClockWidget(), glanceId, CLOCK_SIZE)
}
