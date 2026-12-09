package com.rrajath.grove.ui.agenda

import com.rrajath.grove.settings.AgendaCalendarView
import java.time.LocalDate

/**
 * A calendar link's arguments (`Routes.AGENDA_CALENDAR`, built by
 * `DeepLinks.calendar`): open the Calendar tab in [view] at [date], with
 * [date]'s Day Detail sheet open when [sheet].
 */
data class CalendarLink(val view: AgendaCalendarView, val date: LocalDate, val sheet: Boolean) {
    companion object {
        const val ARG_VIEW = "view"
        const val ARG_DATE = "date"
        const val ARG_SHEET = "sheet"

        /**
         * The link in a destination's raw (string) arguments, or null when this
         * is not a calendar link or its view or date doesn't parse: the Agenda
         * then opens as it would from any other entry point.
         */
        fun parse(view: String?, date: String?, sheet: String?): CalendarLink? {
            val parsedView = AgendaCalendarView.entries.firstOrNull { it.storageKey == view } ?: return null
            val parsedDate = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
            return CalendarLink(parsedView, parsedDate, sheet.toBoolean())
        }
    }
}
