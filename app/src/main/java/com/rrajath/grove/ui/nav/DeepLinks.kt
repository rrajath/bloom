package com.rrajath.grove.ui.nav

import androidx.navigation.NavDeepLink
import androidx.navigation.navDeepLink
import com.rrajath.grove.settings.AgendaCalendarView
import java.time.LocalDate

/**
 * The app's own deep links (widgets, notifications, launcher shortcuts, a
 * template's capture link). New links use [SCHEME]; [LEGACY_SCHEME] is the
 * pre-rename `grove://` and stays accepted for good, so pinned shortcuts and
 * automations made before the rename keep working.
 *
 * Every deep-link path equals its [Routes] pattern. Build URIs with the helpers
 * here rather than spelling out a scheme.
 */
object DeepLinks {
    const val SCHEME = "bloom"
    const val LEGACY_SCHEME = "grove"
    val SCHEMES = listOf(SCHEME, LEGACY_SCHEME)

    fun isAppScheme(scheme: String?): Boolean = scheme == SCHEME || scheme == LEGACY_SCHEME

    /** One [NavDeepLink] per accepted scheme for a NavHost destination's [routePattern]. */
    fun navDeepLinks(routePattern: String): List<NavDeepLink> =
        SCHEMES.map { scheme -> navDeepLink { uriPattern = "$scheme://$routePattern" } }

    fun capture(): String = "$SCHEME://${Routes.capture()}"

    /** Settings › Capture templates, opened from the share sheet's no-templates card. */
    fun captureTemplatesSettings(): String = "$SCHEME://${Routes.SETTINGS_CAPTURE_TEMPLATES}"

    /**
     * A settings page by its [Routes.settingsPage] route (optionally with a `highlight`
     * row), opened from outside the NavHost. The page's destination must be registered
     * with `deepLink = true`.
     */
    fun settingsPage(pageRoute: String): String = "$SCHEME://$pageRoute"

    /** [templateId] is a template id or a name slug (`templateSlug`). */
    fun captureTemplate(templateId: String): String = "$SCHEME://${Routes.capture(templateId)}"

    /** The dialog that asks for a remote vault's password again (the sync problem notification). */
    fun serverSignIn(): String = "$SCHEME://${Routes.SERVER_SIGN_IN}"

    fun agenda(): String = "$SCHEME://${Routes.AGENDA}"

    /** The Agenda destination's links: plain [agenda] and the calendar widgets' [calendar]. */
    fun agendaNavDeepLinks(): List<NavDeepLink> = navDeepLinks(Routes.AGENDA) + navDeepLinks(Routes.AGENDA_CALENDAR)

    /**
     * Agenda on the Calendar tab in [view] at [date], with [date]'s Day Detail
     * sheet open when [sheet]. Each date makes a different URI, so widget
     * PendingIntents for different cells don't collapse into one.
     */
    fun calendar(view: AgendaCalendarView, date: LocalDate, sheet: Boolean): String =
        "$SCHEME://${Routes.agendaCalendar(view, date, sheet)}"

    /** The Search screen with [query] already run (the Agenda widget's saved-search view). */
    fun search(query: String): String = "$SCHEME://${Routes.search(query)}"

    /** [encodedNoteId] is already [Routes.encode]d. */
    fun note(encodedNoteId: String, mode: String, isNew: Boolean): String =
        "$SCHEME://note/$encodedNoteId?mode=$mode&isNew=$isNew"

    /** [clockIn]: the reminder's Clock in action, which clocks in on the heading once it opens. */
    fun reminder(fileName: String, headingPath: String, level: Int, clockIn: Boolean = false): String =
        "$SCHEME://reminder/${Routes.encode(fileName)}" +
            "?headingPath=${Routes.encode(headingPath)}&level=$level" +
            (if (clockIn) "&clockIn=true" else "")
}
