package com.rrajath.grove.ui.newbadge

import com.rrajath.grove.BuildConfig

/**
 * One newly-shipped part of the app that should carry a "NEW" badge on every
 * navigational element leading to it, until the user reaches it.
 *
 * The badge shows only for installs that were already on an *older* build than
 * [since] — i.e. app updates, never fresh installs (see [NewBadgeState]).
 *
 * @param id stable identifier; also the token stored in
 *   [com.rrajath.grove.settings.GroveSettings.seenNewFeatures].
 * @param since the `versionCode` this feature shipped in (the numeric form of
 *   `versionName`, `MAJOR*10000 + MINOR*100 + PATCH` — see CHANGELOG.md).
 * @param anchors every anchor key that should show the badge (drawer item,
 *   settings row, the destination itself, …).
 * @param destination the anchor whose appearance on screen retires the feature:
 *   once the user reaches it, the badge clears from every anchor at once.
 */
data class NewFeature(
    val id: String,
    val since: Int,
    val anchors: Set<String>,
    val destination: String,
)

/**
 * Anchor keys a [NewDot] can attach to. Plain strings so any composable — even
 * a deep one that knows nothing about the feature registry — can render a dot
 * for one.
 */
object NewAnchors {
    const val DRAWER_SETTINGS = "drawer.settings"

    const val SETTINGS_TIPS = "settings.tips"

    /** The search field at the top of the Settings hub. */
    const val SETTINGS_SEARCH = "settings.search"

    /** The CONNECT section label on the Settings hub (Star on GitHub, Follow me). */
    const val SETTINGS_CONNECT = "settings.connect"

    /** The Website row in the Settings hub's ABOUT section. */
    const val SETTINGS_ABOUT_WEBSITE = "settings.about.website"

    /** The Settings hub row leading to the Look and Feel page. */
    const val SETTINGS_APPEARANCE = "settings.appearance"

    /** The "Theme" picker block inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_THEME = "settings.appearance.theme"

    /** The app-wide "Text size" block inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_TEXT_SIZE = "settings.appearance.textSize"

    /** The "Date language" dropdown inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_DATE_LANGUAGE = "settings.appearance.dateLanguage"

    /** The Settings hub row leading to the Notes page. */
    const val SETTINGS_NOTES = "settings.notes"

    /** The "Timestamp date language" dropdown inside Settings § Notes. */
    const val SETTINGS_NOTES_DATE_LANGUAGE = "settings.notes.dateLanguage"

    /** The "New note cursor" row inside Settings § Notes. */
    const val SETTINGS_NOTES_NEW_NOTE_CURSOR = "settings.notes.newNoteCursor"

    /** The "Auto-save notes" toggle inside Settings § Notes. */
    const val SETTINGS_NOTES_AUTO_SAVE = "settings.notes.autoSave"

    /** The "Auto-capitalize headings" toggle inside Settings § Notes. */
    const val SETTINGS_NOTES_CAPITALIZE_HEADINGS = "settings.notes.capitalizeHeadings"

    /** The "Highlight current line" toggle inside Settings § Notes. */
    const val SETTINGS_NOTES_HIGHLIGHT_LINE = "settings.notes.highlightLine"

    /** The "Show line numbers" toggle inside Settings § Notes. */
    const val SETTINGS_NOTES_LINE_NUMBERS = "settings.notes.lineNumbers"

    /** The Settings hub row leading to the Backup page. */
    const val SETTINGS_BACKUP = "settings.backup"

    /** The "Back up automatically" toggle inside Settings § Backup. */
    const val SETTINGS_BACKUP_AUTO = "settings.backup.auto"

    /** The Settings hub row leading to the Capture Templates page. */
    const val SETTINGS_CAPTURE_TEMPLATES = "settings.captureTemplates"

    /** The "Capture link" section on a template's editor (bloom:// link + Add to Homescreen). */
    const val SETTINGS_CAPTURE_TEMPLATES_LINK = "settings.captureTemplates.captureLink"

    /** The Settings hub row leading to the Agenda page. */
    const val SETTINGS_AGENDA = "settings.agenda"

    /** The Settings hub row leading to the Clocking page, and that page itself. */
    const val SETTINGS_CLOCKING = "settings.clocking"
    const val SETTINGS_CLOCKING_PAGE = "settings.clocking.page"

    /** The "Deadline warning" row inside Settings § Agenda. */
    const val SETTINGS_AGENDA_DEADLINE_WARNING = "settings.agenda.deadlineWarning"

    /** The "Start of week" row inside Settings § Agenda. */
    const val SETTINGS_AGENDA_WEEK_START = "settings.agenda.weekStart"

    /** The Settings hub row leading to the Reminders page. */
    const val SETTINGS_REMINDERS = "settings.reminders"

    /** The "Notify for tasks without a time" toggle inside Settings § Reminders. */
    const val SETTINGS_REMINDERS_UNTIMED = "settings.reminders.untimed"

    /** The Settings hub row leading to the Sharing page. */
    const val SETTINGS_SHARING = "settings.sharing"

    /** The "Fetch link titles" toggle inside Settings § Sharing. */
    const val SETTINGS_SHARING_FETCH_TITLES = "settings.sharing.fetchTitles"

    /** The "Add shared items at" (Top/Bottom) row inside Settings § Sharing. */
    const val SETTINGS_SHARING_PLACEMENT = "settings.sharing.placement"

    /** The Settings hub row leading to the Widget page. */
    const val SETTINGS_WIDGET = "settings.widget"

    /** The Widget settings page itself (home-screen Agenda ledger widget). */
    const val SETTINGS_WIDGET_PAGE = "settings.widget.page"

    /** The "Quick add target" row inside Settings § Widget. */
    const val SETTINGS_WIDGET_QUICK_ADD_TARGET = "settings.widget.quickAddTarget"

    /** The note editor's metadata FAB (the "☰" button, bottom-right of the Read
     *  and Edit note screens). A feature reached through it lists this so the
     *  button carries a corner dot until the feature is seen. */
    const val TOPBAR_MENU = "topbar.menu"

    /** The ACTIVE tab in the tabbed planning-dates editor (bare active timestamps / events). */
    const val PLANNING_DATES_ACTIVE = "planningDates.active"

    /** The Delay (SCHEDULED) / Warn before (DEADLINE) row in the planning-dates editor. */
    const val PLANNING_DATES_COOKIE = "planningDates.cookie"

    /** The Outline's `⋮` overflow menu glyph. */
    const val OUTLINE_MENU = "outline.menu"

    /** The Outline overflow menu's "View file" item; retired on reaching the whole-file view. */
    const val OUTLINE_VIEW_FILE = "outline.viewFile"

    /** The Settings hub row leading to the Linked Notes page. */
    const val SETTINGS_LINKED_NOTES = "settings.linkedNotes"

    /** The Linked Notes settings page itself. */
    const val SETTINGS_LINKED_NOTES_PAGE = "settings.linkedNotes.page"

    /** The "Open small files as one note" toggle inside Settings § Linked Notes. */
    const val SETTINGS_LINKED_NOTES_WHOLE_FILE = "settings.linkedNotes.wholeFile"

    /** The Settings hub row leading to the Notebooks page. */
    const val SETTINGS_NOTEBOOKS = "settings.notebooks"

    /** The "Ignore list" block inside Settings § Notebooks. */
    const val SETTINGS_NOTEBOOKS_IGNORE_LIST = "settings.notebooks.ignoreList"

    /** The Settings hub row leading to the Attachments page. */
    const val SETTINGS_ATTACHMENTS = "settings.attachments"

    /** The Attachments settings page itself (photo size, default image width). */
    const val SETTINGS_ATTACHMENTS_PAGE = "settings.attachments.page"

    /** The "Attachment tag" row inside Settings § Attachments. */
    const val SETTINGS_ATTACHMENTS_AUTO_TAG = "settings.attachments.autoTag"

    /** The editor toolbar's paperclip button. */
    const val EDITOR_ATTACH = "editor.attach"

    /** The attach sheet the paperclip opens; retires the paperclip's dot. */
    const val EDITOR_ATTACH_SHEET = "editor.attach.sheet"

    /** The Settings hub row leading to the Sync page. */
    const val SETTINGS_SYNC = "settings.sync"

    /** The WebDAV server choice inside Settings § Sync. */
    const val SETTINGS_SYNC_WEBDAV = "settings.sync.webdav"

    /** A Tips & Tricks section, keyed by its [TipGroup] id. */
    fun tipsGroup(id: String) = "tips.group.$id"

    /** A single Tips & Tricks row, keyed by its [TipGroup] id and the tip's own id. */
    fun tipsItem(groupId: String, tipId: String) = "tips.item.$groupId.$tipId"

    /** The Search button in the Notebooks screen's bottom dock. */
    const val DOCK_SEARCH = "dock.search"

    /** The "Left button" / "Right button" dock pickers inside Settings § Notebooks. */
    const val SETTINGS_NOTEBOOKS_DOCK = "settings.notebooks.dock"

    /** The Search screen's scope row (Headings / Filenames pills). */
    const val SEARCH_SCOPES = "search.scopes"

    /** The Agenda row in the navigation drawer. */
    const val DRAWER_AGENDA = "drawer.agenda"

    /** The Calendar segment of the Agenda's Today | Upcoming | Calendar tabs. */
    const val AGENDA_TAB_CALENDAR = "agenda.tab.calendar"
}

/**
 * The registry of features that currently carry a NEW badge. Add an entry when a
 * release ships something worth pointing at; drop it a release or two later, once
 * every updating user has had a chance to see it.
 */
val NEW_FEATURES: List<NewFeature> = listOf(
    NewFeature(
        // The "Links" group is new to Tips & Tricks; point updating users at it.
        // `since` is the versionCode of the release that ships this framework —
        // bump it to match `gradle.properties` versionName when cutting the release.
        id = "tips-links-group",
        since = 10300,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("links"),
        ),
        destination = NewAnchors.tipsGroup("links"),
    ),
    NewFeature(
        // Settings § Notes gained a "New note cursor" lever (heading vs body).
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "notes-new-note-cursor",
        since = 10400,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_NEW_NOTE_CURSOR,
        ),
        destination = NewAnchors.SETTINGS_NOTES_NEW_NOTE_CURSOR,
    ),
    NewFeature(
        // Settings § Look and Feel gained an app-wide "Text size" lever
        // (Small/Medium/Large) that scales every text in the app.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "app-text-size",
        since = 10400,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_TEXT_SIZE,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_TEXT_SIZE,
    ),
    NewFeature(
        // Settings § Notes gained an "Auto-save notes" switch. Off means an editor
        // never writes on its own: no 5s idle save, and switching to Read no longer
        // saves either (Read renders the unsaved buffer instead).
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "notes-auto-save",
        since = 10500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_AUTO_SAVE,
        ),
        destination = NewAnchors.SETTINGS_NOTES_AUTO_SAVE,
    ),
    NewFeature(
        // Read-mode checkboxes now toggle done on tap and in-progress on
        // long-press (the "Checklist states" setting is gone). Point updating
        // users at the Tips & Tricks entry that spells the gestures out.
        // `since` is the versionCode of the release that ships it.
        id = "checklist-gestures",
        since = 10400,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("checklists"),
        ),
        destination = NewAnchors.tipsGroup("checklists"),
    ),
    NewFeature(
        // A capture template's editor gained a "Capture link" section: a live
        // bloom://capture/<slug> deep link (tap to copy) plus an "Add to
        // Homescreen" button that pins a shortcut straight to that template.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "template-capture-link",
        since = 10500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_CAPTURE_TEMPLATES,
            NewAnchors.SETTINGS_CAPTURE_TEMPLATES_LINK,
        ),
        destination = NewAnchors.SETTINGS_CAPTURE_TEMPLATES_LINK,
    ),
    NewFeature(
        // Settings gained a dedicated Widget page: Filename/Tags/Priority toggles,
        // a Font size lever, and a live preview for the home-screen Agenda ledger
        // widget.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "agenda-widget-settings",
        since = 10500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_WIDGET,
            NewAnchors.SETTINGS_WIDGET_PAGE,
        ),
        destination = NewAnchors.SETTINGS_WIDGET_PAGE,
    ),
    NewFeature(
        // Bare active timestamps: a heading can now carry plain `<date>` event
        // stamps (single or a range), managed on the new ACTIVE tab of the
        // planning-dates editor. They show on the agenda, in read mode / outline
        // as a violet dot chip, are searchable with `a.` filters, and fire
        // reminders like SCHEDULED/DEADLINE.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "bare-active-timestamps",
        since = 10600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.PLANNING_DATES_ACTIVE,
        ),
        destination = NewAnchors.PLANNING_DATES_ACTIVE,
    ),
    NewFeature(
        // Settings § Reminders gained a "Notify for tasks without a time" toggle:
        // a separate notification for every SCHEDULED/DEADLINE/active timestamp
        // that lands on a day with no time of day, fired at the reminder time.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "reminders-notify-untimed",
        since = 10600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_REMINDERS,
            NewAnchors.SETTINGS_REMINDERS_UNTIMED,
        ),
        destination = NewAnchors.SETTINGS_REMINDERS_UNTIMED,
    ),
    NewFeature(
        // Long-pressing the toolbar's clock button now opens the full date/time
        // picker (prefilled with right now) instead of just adding a time to
        // today's date.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "timestamp-longpress-picker",
        since = 10601,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("writing"),
            NewAnchors.tipsItem("writing", "date"),
        ),
        destination = NewAnchors.tipsItem("writing", "date"),
    ),
    NewFeature(
        // Long-pressing the toolbar's link button now opens a full-height picker
        // with live search across the whole vault (files + headings), instead of
        // the old drill-down-only browser starting from the current file.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "link-picker-live-search",
        since = 10700,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("links"),
            NewAnchors.tipsItem("links", "link-picker"),
        ),
        destination = NewAnchors.tipsItem("links", "link-picker"),
    ),
    NewFeature(
        // The Outline overflow menu gained "View file": the whole file (preface,
        // intro, every heading) as one Read/Edit note, for files under the line limit.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "outline-view-file",
        since = 10700,
        anchors = setOf(
            NewAnchors.OUTLINE_MENU,
            NewAnchors.OUTLINE_VIEW_FILE,
        ),
        destination = NewAnchors.OUTLINE_VIEW_FILE,
    ),
    NewFeature(
        // Settings § Notebooks gained an Ignore list: files, folders and patterns
        // to skip entirely, never scanned or indexed.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "notebooks-ignore-list",
        since = 10700,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTEBOOKS,
            NewAnchors.SETTINGS_NOTEBOOKS_IGNORE_LIST,
        ),
        destination = NewAnchors.SETTINGS_NOTEBOOKS_IGNORE_LIST,
    ),
    NewFeature(
        // Editors offer a chip for `<q` / `<e` / `<s` (any case) that swaps the
        // shorthand for a quote/example/src block. Points at its Tips & Tricks entry.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "block-shorthand-chips",
        since = 10800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("writing"),
            NewAnchors.tipsItem("writing", "block-shorthand"),
        ),
        destination = NewAnchors.tipsItem("writing", "block-shorthand"),
    ),
    NewFeature(
        // Editors offer a chip for `:PRO` / `:LOG` (any case) that swaps the
        // shorthand for a :PROPERTIES: / :LOGBOOK: drawer. Points at its Tips & Tricks entry.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "drawer-shorthand-chips",
        since = 10800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("writing"),
            NewAnchors.tipsItem("writing", "drawer-shorthand"),
        ),
        destination = NewAnchors.tipsItem("writing", "drawer-shorthand"),
    ),
    NewFeature(
        // Archive locations accept `%s` for the current file name, as in Emacs.
        // Points at the Tips & Tricks entry that explains ARCHIVE / #+ARCHIVE:.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "archive-location-tip",
        since = 10800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("capture-automation"),
            NewAnchors.tipsItem("capture-automation", "archive-location"),
        ),
        destination = NewAnchors.tipsItem("capture-automation", "archive-location"),
    ),
    NewFeature(
        // Settings § Sharing gained a "Fetch link titles" switch (on by default):
        // off means a shared link is saved without any network request.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "sharing-fetch-link-titles",
        since = 10801,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_SHARING,
            NewAnchors.SETTINGS_SHARING_FETCH_TITLES,
        ),
        destination = NewAnchors.SETTINGS_SHARING_FETCH_TITLES,
    ),
    NewFeature(
        // Settings § Widget gained a "Quick add target" row: the widget's + now
        // saves to its own file or heading instead of the share target.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "widget-quick-add-target",
        since = 11000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_WIDGET,
            NewAnchors.SETTINGS_WIDGET_QUICK_ADD_TARGET,
        ),
        destination = NewAnchors.SETTINGS_WIDGET_QUICK_ADD_TARGET,
    ),
    NewFeature(
        // Settings § Look and Feel's theme picker gained Bloom Light and Bloom Dark.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "bloom-themes",
        since = 11100,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_THEME,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_THEME,
    ),
    NewFeature(
        // Settings § Look and Feel gained a Light/Dark/System theme mode with a
        // light and a dark theme slot. `since` is the versionCode of the release
        // that ships it: bump it to match `gradle.properties` versionName when
        // cutting the release.
        id = "theme-mode",
        since = 11200,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_THEME,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_THEME,
    ),
    NewFeature(
        // Settings § Agenda gained a "Deadline warning" row: how many days ahead
        // a deadline shows under Today's Due soon. `since` is the versionCode of
        // the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "agenda-deadline-warning",
        since = 11300,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_AGENDA,
            NewAnchors.SETTINGS_AGENDA_DEADLINE_WARNING,
        ),
        destination = NewAnchors.SETTINGS_AGENDA_DEADLINE_WARNING,
    ),
    NewFeature(
        // Attachments left the debug-only gate: Settings gained an Attachments
        // page (photo size, default image width). `since` is the versionCode of
        // the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "attachments-settings",
        since = 11400,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_ATTACHMENTS,
            NewAnchors.SETTINGS_ATTACHMENTS_PAGE,
        ),
        destination = NewAnchors.SETTINGS_ATTACHMENTS_PAGE,
    ),
    NewFeature(
        // The editor toolbar gained a paperclip that opens the attach sheet:
        // add photos and files to the note, or insert existing attachments.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "attachments-editor",
        since = 11400,
        anchors = setOf(NewAnchors.EDITOR_ATTACH, NewAnchors.EDITOR_ATTACH_SHEET),
        destination = NewAnchors.EDITOR_ATTACH_SHEET,
    ),
    NewFeature(
        // Double-tapping the blank space under the Outline's last row opens the
        // whole-file view. Points at the Tips & Tricks entry that explains it.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "outline-double-tap-view-file",
        since = 11500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("outline"),
            NewAnchors.tipsItem("outline", "outline-view-file"),
        ),
        destination = NewAnchors.tipsItem("outline", "outline-view-file"),
    ),
    NewFeature(
        // Settings § Notes gained an "Auto-capitalize headings" switch (on by
        // default): off leaves a heading's first letter to the keyboard.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "notes-capitalize-headings",
        since = 11500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_CAPITALIZE_HEADINGS,
        ),
        destination = NewAnchors.SETTINGS_NOTES_CAPITALIZE_HEADINGS,
    ),
    NewFeature(
        // Settings § Attachments gained an "Attachment tag" row: the tag
        // (org-attach-auto-tag, ATTACH by default) a heading gets when files are
        // attached to it; empty adds none. `since` is the versionCode of the
        // release that ships it: bump it to match `gradle.properties` versionName
        // when cutting the release.
        id = "attachments-auto-tag",
        since = 11500,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_ATTACHMENTS,
            NewAnchors.SETTINGS_ATTACHMENTS_AUTO_TAG,
        ),
        destination = NewAnchors.SETTINGS_ATTACHMENTS_AUTO_TAG,
    ),
    NewFeature(
        // Settings § Sharing's target became a file-or-heading picker and gained
        // an "Add shared items at" Top/Bottom row. `since` is the versionCode of
        // the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "sharing-target-placement",
        since = 11600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_SHARING,
            NewAnchors.SETTINGS_SHARING_PLACEMENT,
        ),
        destination = NewAnchors.SETTINGS_SHARING_PLACEMENT,
    ),
    NewFeature(
        // Settings § Notes gained a "Highlight current line" switch (on by
        // default): every editor shades the logical line holding the caret.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "notes-highlight-current-line",
        since = 11600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_HIGHLIGHT_LINE,
        ),
        destination = NewAnchors.SETTINGS_NOTES_HIGHLIGHT_LINE,
    ),
    NewFeature(
        // Settings § Agenda gained a "Start of week" row (System default,
        // Sunday or Monday) for every month calendar. `since` is the versionCode
        // of the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "agenda-week-start",
        since = 11600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_AGENDA,
            NewAnchors.SETTINGS_AGENDA_WEEK_START,
        ),
        destination = NewAnchors.SETTINGS_AGENDA_WEEK_START,
    ),
    NewFeature(
        // Typing `:` inside a :PROPERTIES: drawer offers the vault's property
        // keys as chips. Points at its Tips & Tricks entry. `since` is the
        // versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "property-key-suggestions",
        since = 11600,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("writing"),
            NewAnchors.tipsItem("writing", "property-keys"),
        ),
        destination = NewAnchors.tipsItem("writing", "property-keys"),
    ),
    NewFeature(
        // Settings § Notes gained a "Show line numbers" switch (off by default):
        // the file-backed editors show the buffer's real file line numbers in a
        // gutter. `since` is the versionCode of the release that ships it: bump it
        // to match `gradle.properties` versionName when cutting the release.
        id = "notes-line-numbers",
        since = 11700,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_LINE_NUMBERS,
        ),
        destination = NewAnchors.SETTINGS_NOTES_LINE_NUMBERS,
    ),
    NewFeature(
        // A search field at the top of the Settings hub finds any setting and
        // changes toggles and segmented controls in place. Reaching the hub
        // retires it. `since` is the versionCode of the release that ships it:
        // bump it to match `gradle.properties` versionName when cutting the release.
        id = "settings-search",
        since = 11700,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_SEARCH,
        ),
        destination = NewAnchors.SETTINGS_SEARCH,
    ),
    NewFeature(
        // Settings § Backup gained an Automatic backup group: a settings JSON
        // file kept up to date in a folder the user picks, plus Restore. `since`
        // is the versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "automatic-backup",
        since = 11700,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_BACKUP,
            NewAnchors.SETTINGS_BACKUP_AUTO,
        ),
        destination = NewAnchors.SETTINGS_BACKUP_AUTO,
    ),
    NewFeature(
        // Org clocking: Settings gained a Clocking page. Visiting it retires the
        // dot. `since` is the versionCode of the release that ships it: bump it
        // to match `gradle.properties` versionName when cutting the release.
        id = "org-clocking",
        since = 11800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_CLOCKING,
            NewAnchors.SETTINGS_CLOCKING_PAGE,
        ),
        destination = NewAnchors.SETTINGS_CLOCKING_PAGE,
    ),
    NewFeature(
        // Search scopes: Headings / Filenames pills under the search field.
        // Seeing the scope row retires the dot. `since` is the versionCode of
        // the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "search-scopes",
        since = 11800,
        anchors = setOf(
            NewAnchors.DOCK_SEARCH,
            NewAnchors.SEARCH_SCOPES,
        ),
        destination = NewAnchors.SEARCH_SCOPES,
    ),
    NewFeature(
        // Planning dates: a Delay row on the SCHEDULED tab and a Warn before row
        // on the DEADLINE tab edit the org cookie (-2d, --2d, -3d). Seeing the row
        // retires the dot. `since` is the versionCode of the release that ships
        // it: bump it to match `gradle.properties` versionName when cutting the release.
        id = "planning-dates-cookies",
        since = 11800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.PLANNING_DATES_COOKIE,
        ),
        destination = NewAnchors.PLANNING_DATES_COOKIE,
    ),
    NewFeature(
        // Settings § Look and Feel gained a "Date language" dropdown (Phone's
        // locale or English) for UI dates. `since` is the versionCode of the
        // release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "appearance-date-language",
        since = 11800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_DATE_LANGUAGE,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_DATE_LANGUAGE,
    ),
    NewFeature(
        // Settings § Notes gained a "Timestamp date language" dropdown (Phone's
        // locale or English) for dates written into .org files. `since` is the
        // versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "notes-date-language",
        since = 11800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTES,
            NewAnchors.SETTINGS_NOTES_DATE_LANGUAGE,
        ),
        destination = NewAnchors.SETTINGS_NOTES_DATE_LANGUAGE,
    ),
    NewFeature(
        // Tips & Tricks gained a Writing entry explaining how to tap or drag the
        // editor's line numbers to select a line or a range of lines. `since` is
        // the versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "line-number-select-tip",
        since = 11800,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("writing"),
            NewAnchors.tipsItem("writing", "line-number-select"),
        ),
        destination = NewAnchors.tipsItem("writing", "line-number-select"),
    ),
    NewFeature(
        // The Agenda gained a Calendar tab (Month, 2 Weeks and Week views, plus a
        // Day Detail sheet). Leaving the tab after visiting it retires the dot.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "agenda-calendar-tab",
        since = 11900,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_AGENDA,
            NewAnchors.AGENDA_TAB_CALENDAR,
        ),
        destination = NewAnchors.AGENDA_TAB_CALENDAR,
    ),
    NewFeature(
        // The Settings hub gained a CONNECT section: Star on GitHub, plus a
        // Follow me row with GitHub and Mastodon buttons. The links leave the
        // app, so leaving the hub after it has shown the section retires the dot.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "settings-connect",
        since = 11900,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_CONNECT,
        ),
        destination = NewAnchors.SETTINGS_CONNECT,
    ),
    NewFeature(
        // Settings § About gained a Website row that opens the app's website.
        // Leaving the hub after it has shown the row retires the dot. `since` is
        // the versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "settings-about-website",
        since = 11900,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_ABOUT_WEBSITE,
        ),
        destination = NewAnchors.SETTINGS_ABOUT_WEBSITE,
    ),
) + listOfNotNull(
    // Linked Notes (org-roam backlinks, link suggestions, Dailies): turned on by picking
    // a folder in Settings › Linked Notes. Leaving that page retires the dot.
    // `since` is the versionCode of the release that ships it: bump it to match
    // `gradle.properties` versionName when cutting the release.
    NewFeature(
        id = "linked-notes",
        since = 12000,
        anchors = setOf(
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_LINKED_NOTES,
            NewAnchors.SETTINGS_LINKED_NOTES_PAGE,
        ),
        destination = NewAnchors.SETTINGS_LINKED_NOTES_PAGE,
    ),
    // Tips & Tricks gained a Linked Notes section; its entry on creating a roam node from
    // selected text carries the dot.
    // `since` is the versionCode of the release that ships it: bump it to match
    // `gradle.properties` versionName when cutting the release.
    NewFeature(
        id = "linked-notes-node-from-selection-tip",
        since = 12000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_TIPS,
            NewAnchors.tipsGroup("linked-notes"),
            NewAnchors.tipsItem("linked-notes", "node-from-selection"),
        ),
        destination = NewAnchors.tipsItem("linked-notes", "node-from-selection"),
    ),
    // Linked Notes Lookup: a dock button that opens a sheet for jumping to a linked
    // notes node by title. The dot leads only to the Settings › Notebooks dock
    // section (never the dock buttons); visiting that page retires it.
    // `since` is the versionCode of the release that ships it: bump it to match
    // `gradle.properties` versionName when cutting the release.
    NewFeature(
        id = "linked-notes-lookup",
        since = 12000,
        anchors = setOf(
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_NOTEBOOKS,
            NewAnchors.SETTINGS_NOTEBOOKS_DOCK,
        ),
        destination = NewAnchors.SETTINGS_NOTEBOOKS_DOCK,
    ),
    // Settings § Sync gained a WebDAV server choice. Leaving that page retires the dot.
    // Not registered in a build without remote vaults, which has no row to reach.
    // `since` is the versionCode of the release that ships it: bump it to match
    // `gradle.properties` versionName when cutting the release.
    NewFeature(
        id = "remote-vaults",
        since = 12100,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_SYNC,
            NewAnchors.SETTINGS_SYNC_WEBDAV,
        ),
        destination = NewAnchors.SETTINGS_SYNC_WEBDAV,
    ).takeIf { BuildConfig.REMOTE_VAULTS },
)
