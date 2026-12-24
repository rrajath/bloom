package com.rrajath.grove.ui.nav

import com.rrajath.grove.settings.AgendaCalendarView
import java.net.URLEncoder
import java.time.LocalDate

/**
 * Navigation route table (CLAUDE.md / PRD §13). Pure Kotlin so the builders are
 * JVM-unit-testable. IDs are URL-encoded because notebook ids are file names.
 */
object Routes {
    const val ONBOARDING = "onboarding"
    const val NOTEBOOKS = "notebooks"
    /**
     * [auto] is `true` when the outline was reached by opening the notebook itself
     * (Notebooks list, a `[[file:]]` link, a search file match): with the Roam
     * "open small files as one note" toggle on, a file under the line limit then
     * skips the outline and lands on [FILE] instead. Breadcrumbs and the file
     * view's own filename tap ask for the outline explicitly and leave it off.
     * [reveal] is a heading's line index to scroll to and briefly highlight
     * (Search's "show in notebook").
     */
    const val OUTLINE = "outline/{notebookId}?narrowTo={narrowTo}&auto={auto}&reveal={reveal}"
    /** [clockIn] (`true`) starts a clock-in on the heading once Read mode shows it (reminder Clock in).
     *  [revealLine] is a 0-based body line index to scroll to and briefly highlight (Search text match). */
    const val NOTE = "note/{noteId}?mode={mode}&isNew={isNew}&clockIn={clockIn}&revealLine={revealLine}"
    /**
     * The whole `.org` file as one note: preface, intro and every heading in one
     * Read scroll, or the entire buffer in one editor. Gated on the file's line
     * count (`WHOLE_FILE_LINE_LIMIT`) so a huge file can't freeze the editor.
     */
    const val FILE = "file/{fileName}?mode={mode}"
    /** A file's preamble (everything before its first heading), opened by double-tapping
     *  Outline's PREFACE section; scoped to just that region, unlike NOTE. */
    const val PREFACE = "preface/{fileName}"
    /** A single metadata drawer, opened by double-tapping it: [kind] is `fileProps`
     *  (file-level `:PROPERTIES:`), `headingProps` or `headingLog`; [noteId] is the
     *  encoded NoteRef of the owning heading (absent for `fileProps`). */
    const val DRAWER = "drawer/{fileName}?kind={kind}&noteId={noteId}"
    /** A single `#+BEGIN_x … #+END_x` block, opened by double-tapping it in Read mode;
     *  [line] is the absolute doc line of its `#+BEGIN` (or first affiliated line). */
    const val BLOCK = "block/{fileName}?line={line}"
    const val CAPTURE = "capture"
    const val CAPTURE_TEMPLATE = "capture/{templateId}"
    const val SEARCH = "search?q={q}&notebook={notebook}"
    const val AGENDA = "agenda"
    /**
     * Deep link only (the calendar widgets), registered on the [AGENDA] destination:
     * the Calendar tab in [view] (an `AgendaCalendarView.storageKey`) at ISO [date],
     * with that day's Day Detail sheet open when [sheet] is `true`.
     */
    const val AGENDA_CALENDAR = "agenda/calendar?view={view}&date={date}&sheet={sheet}"
    const val CONFLICT = "conflict/{notebookId}"
    const val SETTINGS = "settings"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_NOTEBOOKS = "settings/notebooks"
    const val SETTINGS_CAPTURE_TEMPLATES = "settings/templates"
    const val SETTINGS_SYNC = "settings/sync"
    /** The WebDAV server's setup form. Registered only in builds with remote vaults. */
    const val SETTINGS_WEBDAV = "settings/webdav"
    /** Moves the vault from its server into a local folder. Registered only in builds with remote vaults. */
    const val SETTINGS_MOVE_OFF = "settings/move-off"
    /** Dialog: a new password for the vault's server. Registered only in builds with remote vaults. */
    const val SERVER_SIGN_IN = "server/sign-in"
    /** Files that don't sync because their names collide. Registered only in builds with remote vaults. */
    const val SERVER_SKIPPED_FILES = "server/skipped-files"
    const val SETTINGS_NOTES = "settings/notes"
    const val SETTINGS_AGENDA = "settings/agenda"
    const val SETTINGS_CLOCKING = "settings/clocking"
    const val SETTINGS_WIDGET = "settings/widget"
    const val SETTINGS_REMINDERS = "settings/reminders"
    const val SETTINGS_SHARING = "settings/sharing"
    /** Experimental Roam-style features: backlinks bar, auto-link suggestions while typing. */
    const val SETTINGS_LINKED_NOTES = "settings/linked-notes"
    /** Experimental attachments: photo size and default image width */
    const val SETTINGS_ATTACHMENTS = "settings/attachments"
    /**
     * Full-screen image viewer (attachments 1h): [path] is the image's vault
     * path, [title] the filename shown in the top chrome.
     */
    const val ATTACHMENT_VIEWER = "attachment/view?path={path}&title={title}"
    /** A daily journal note; [date] is ISO yyyy-MM-dd, absent = today. */
    const val DAILIES = "dailies?date={date}"
    const val SETTINGS_BACKUP = "settings/backup"
    const val SETTINGS_BUG_REPORT = "settings/bug"
    const val SETTINGS_TIPS = "settings/tips"
    const val SETTINGS_WHATS_NEW = "settings/whatsnew"

    /** Debug-only: reset the "NEW" feature badges and other dev actions (see [SETTINGS] gate). */
    const val SETTINGS_DEVELOPER = "settings/developer"
    /**
     * Template editor. [kind] (a [com.rrajath.grove.capture.TemplateKind] name) is read only
     * when templateId is [NEW_TEMPLATE_ID]: it is the section whose "+ Add" opened the editor,
     * and the template keeps that kind for good. An existing template's kind comes from it.
     */
    const val TEMPLATE_EDIT = "template/{templateId}?kind={kind}"
    const val SYNC_LOG = "settings/synclog"
    /**
     * Tapping a reminder notification's *body*: the heading is identified by its
     * composite key, which has to be resolved against the vault to get a line
     * index, so it lands here first and is then handed off to NOTE in read mode.
     * (The "Reschedule" action does not come through here; it opens
     * `RescheduleActivity` in its own task instead of entering the app.)
     * [clockIn] is set by the reminder's Clock in action when another clock
     * runs, and carried on to NOTE.
     */
    const val REMINDER = "reminder/{fileName}?headingPath={headingPath}&level={level}&clockIn={clockIn}"

    /** Sentinel templateId that opens the editor in create mode. */
    const val NEW_TEMPLATE_ID = "new"

    /**
     * Percent-encode a route segment/arg so it survives `NavDeepLink`'s decoding.
     * `URLEncoder` alone encodes a space as `+`, but androidx.navigation decodes
     * path args via `Uri.decode` and query args via `Uri.getQueryParameters`;
     * neither undoes `+`→space, so `"Buy milk"` would round-trip as `"Buy+milk"`
     * and break exact-string matching (e.g. reminder reschedule deep links,
     * multi-word note ids, search queries). Emitting `%20` for spaces round-trips
     * correctly through `Uri.decode` while keeping this object pure-JVM testable
     * (no `android.net.Uri` dependency). Every other char `URLEncoder` escapes as
     * `%XX` already round-trips through `Uri.decode` unchanged.
     */
    fun encode(id: String): String = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    /**
     * [narrowTo] is a heading's line index, set when navigating here from a
     * Read Mode breadcrumb, so the Outline shows only that heading's subtree
     * (org-narrow-to-subtree semantics) until the user taps "widen".
     */
    fun outline(notebookId: String, narrowTo: Int? = null, autoOpen: Boolean = false, reveal: Int? = null): String {
        val params = listOfNotNull(
            narrowTo?.let { "narrowTo=$it" },
            "auto=true".takeIf { autoOpen },
            reveal?.let { "reveal=$it" },
        )
        return "outline/${encode(notebookId)}" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
    }

    fun note(
        noteId: String,
        mode: String = "read",
        isNew: Boolean = false,
        clockIn: Boolean = false,
        revealLine: Int? = null,
    ) = "note/${encode(noteId)}?mode=$mode&isNew=$isNew" +
        (if (clockIn) "&clockIn=true" else "") +
        (revealLine?.let { "&revealLine=$it" } ?: "")
    fun file(fileName: String, mode: String = "read") = "file/${encode(fileName)}?mode=$mode"
    fun preface(fileName: String) = "preface/${encode(fileName)}"
    fun drawer(fileName: String, kind: String, noteId: String? = null) =
        "drawer/${encode(fileName)}?kind=$kind" + (noteId?.let { "&noteId=${encode(it)}" } ?: "")
    fun block(fileName: String, line: Int) = "block/${encode(fileName)}?line=$line"
    fun capture(templateId: String? = null) =
        if (templateId == null) CAPTURE else "capture/${encode(templateId)}"
    fun conflict(notebookId: String) = "conflict/${encode(notebookId)}"
    fun templateEdit(templateId: String) = "template/${encode(templateId)}"
    fun newTemplate(kind: com.rrajath.grove.capture.TemplateKind) = "template/$NEW_TEMPLATE_ID?kind=${kind.name}"
    /**
     * [notebook] pins the search's notebook facet to one file: used by the
     * Outline's search action, which searches inside the notebook you're
     * already looking at. The user can still widen it back to all notebooks
     * from the Filters sheet.
     */
    fun agendaCalendar(view: AgendaCalendarView, date: LocalDate, sheet: Boolean) =
        "agenda/calendar?view=${view.storageKey}&date=$date&sheet=$sheet"
    fun search(query: String? = null, notebook: String? = null) =
        "search?q=" + (if (query.isNullOrBlank()) "" else encode(query)) +
                (if (notebook.isNullOrBlank()) "" else "&notebook=${encode(notebook)}")
    fun reminder(fileName: String, headingPath: String, level: Int) =
        "reminder/${encode(fileName)}?headingPath=${encode(headingPath)}&level=$level"
    fun attachmentViewer(path: String, title: String) =
        "attachment/view?path=${encode(path)}&title=${encode(title)}"
    /**
     * A settings page, optionally scrolled to and flashing one setting (Settings search):
     * [highlight] is a `SettingSpec` id. [route] is one of the `SETTINGS_*` constants.
     */
    fun settingsPage(route: String, highlight: String? = null) =
        if (highlight == null) route else "$route?highlight=${encode(highlight)}"

    /** The NavHost pattern for [settingsPage]: [route] plus an optional `highlight` argument. */
    fun settingsPagePattern(route: String) = "$route?highlight={highlight}"

    fun dailies(date: String? = null) ="dailies" + (date?.let { "?date=${encode(it)}" } ?: "")
}
