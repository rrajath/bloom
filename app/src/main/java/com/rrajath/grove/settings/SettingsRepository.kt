package com.rrajath.grove.settings

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rrajath.grove.org.ClockOutPolicy
import com.rrajath.grove.org.DateLocales
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.VaultConfigCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import java.time.LocalTime

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { listOf(VaultConfigMigration) },
)

/** Whether a [PinnedItem] pins a notebook file or a folder. */
enum class PinKind(val tag: Char) { FILE('f'), FOLDER('d') }

/**
 * One entry in the unified, chronologically-ordered pin list ([GroveSettings.pinnedItems]).
 *
 * Persisted as a single token `<tag><path>` with no separator: the first char is
 * [PinKind.tag] (`f`/`d`), the rest is the raw vault-relative path. A path can
 * contain `:` but never `;` (the list separator), so a fixed 1-char prefix is
 * unambiguous where a `d:`-style prefix would not be.
 */
data class PinnedItem(val kind: PinKind, val path: String) {
    fun encode(): String = "${kind.tag}$path"

    companion object {
        fun decode(token: String): PinnedItem? {
            if (token.length < 2) return null
            val kind = PinKind.entries.firstOrNull { it.tag == token[0] } ?: return null
            return PinnedItem(kind, token.substring(1))
        }

        /**
         * Fold the two legacy per-type pin lists into one unified list. The old
         * lists carry no cross-order, so this reproduces what the strip showed
         * before: folders first, then files.
         */
        fun fromLegacy(pinnedNotebooks: List<String>, pinnedFolders: List<String>): List<PinnedItem> =
            pinnedFolders.map { PinnedItem(PinKind.FOLDER, it) } +
                pinnedNotebooks.map { PinnedItem(PinKind.FILE, it) }
    }
}

data class GroveSettings(
    /** Light/Dark/System mode plus the chosen light and dark themes; resolve it for the screen. */
    val themeSelection: ThemeSelection = ThemeSelection(),
    /** When true, the launcher icon and drawer logo follow the resolved theme; otherwise they stay the default light mark. */
    val syncAppIconWithTheme: Boolean = false,
    /**
     * App-wide text-size baseline (Settings § Look and Feel). Scales every `sp`-sized
     * text in the app from a single lever. [readModeFontSize] / [editModeFontSize]
     * compound on top of this for note content only, so App=Large + Read=Large ≈
     * 1.12 × 1.12.
     */
    val appFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Read mode: scales the rendered note (Settings § Notes). App chrome is unaffected. */
    val readModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Edit mode: scales the editor text field (Settings § Notes). App chrome is unaffected. */
    val editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    val defaultNoteOpenMode: NoteOpenMode = NoteOpenMode.READ,
    val onboardingDone: Boolean = false,
    /**
     * `BuildConfig.VERSION_CODE` last shown by the What's New modal; device-specific like
     * [onboardingDone], so deliberately left out of [com.rrajath.grove.settings.SettingsSerialization].
     * Keyed on versionCode (the numeric form of versionName, see CHANGELOG.md's "Versioning"
     * section) rather than the version string so the "seen since" comparison stays plain integer
     * ordering.
     */
    val lastSeenChangelogBuild: Int? = null,
    /**
     * `BuildConfig.VERSION_CODE` the "NEW" feature-badge framework was first seeded at
     * (see [SettingsRepository.ensureNewBadgeBaseline]). A feature badges only for
     * installs already on an *older* build than the feature shipped in — i.e. updates,
     * never fresh installs. Written once and never moved after; device-specific like
     * [lastSeenChangelogBuild], so deliberately left out of [SettingsSerialization].
     */
    val newBadgeBaseline: Int? = null,
    /**
     * Ids of `ui/newbadge` features the user has already reached; their badges no
     * longer show. Device-specific, like [newBadgeBaseline] — not exported.
     */
    val seenNewFeatures: Set<String> = emptySet(),
    /**
     * Exact-alarm access ("Alarms & reminders") as last seen by
     * [com.rrajath.grove.reminders.ExactAlarmAccessWatcher]; null until the first check.
     * A difference from the live value means every future reminder's alarm must be
     * re-armed. Device-specific, like [onboardingDone]: not exported.
     */
    val exactAlarmAccessLastKnown: Boolean? = null,
    /**
     * True once the one-time "Get reminders on time" dialog was answered (Allow or Not now);
     * it never shows again after that. Device-specific, like [onboardingDone]: not exported.
     */
    val exactAlarmPromptHandled: Boolean = false,
    /**
     * True once the first clock-in asked for notification access (granted or not), so the
     * system prompt shows at most once. Device-specific, like [onboardingDone]: not exported.
     */
    val clockNotificationPermissionAsked: Boolean = false,
    /**
     * The one-time "Clock notifications are off" hint was shown (a clock ran with
     * notifications blocked after the permission prompt had been used). Device-specific: not exported.
     */
    val clockNotificationsOffHintShown: Boolean = false,
    /**
     * The one-time "Turn on Live Updates" dialog was shown (Android 16+, a clock ran with
     * notifications on but Live Updates off for the app). Device-specific: not exported.
     */
    val clockLiveUpdatesPromptShown: Boolean = false,
    /**
     * The vault URI whose "this folder isn't on your device" warning was answered with
     * Use anyway. A different non-local folder warns again. Device-specific: not exported.
     */
    val providerWarningAckedUri: String? = null,
    /** The vault URI whose Notebooks provider banner was dismissed. Device-specific: not exported. */
    val providerBannerDismissedUri: String? = null,
    /**
     * The configured vaults: empty until the user picks one, and at most one today.
     * Device-specific: not exported.
     */
    val vaults: List<VaultConfig> = emptyList(),
    /** Settings > Backup: keep `<app name>-settings.json` up to date in [autoBackupTreeUri]. Device-specific: not exported. */
    val autoBackupEnabled: Boolean = false,
    /** Persisted SAF tree URI of the automatic-backup folder; kept when the toggle goes off. Device-specific: not exported. */
    val autoBackupTreeUri: String? = null,
    /** Epoch millis of the last successful automatic-backup write; drives the status line. Device-specific: not exported. */
    val autoBackupLastSuccessAt: Long? = null,
    /** True after a failed automatic-backup write, cleared by the next success. Device-specific: not exported. */
    val autoBackupLastError: Boolean = false,
    /**
     * SHA-256 of the JSON last written by the automatic backup, so a cold start doesn't
     * rewrite unchanged content. Device-specific: not exported.
     */
    val autoBackupLastHash: String? = null,
    val syncMode: SyncMode = SyncMode.ON_OPEN_CLOSE,
    val periodicSyncMinutes: Int = 30,
    /** Org TODO keyword config, `|` splits done-type ("TODO IN-PROGRESS | DONE CANCELLED"). */
    val todoKeywords: String = DEFAULT_TODO_KEYWORDS,
    /** Settings § Notebooks: newline-separated file/folder/pattern entries, never descended into or indexed. */
    val ignoreList: String = "",
    /**
     * Device-local: true once the one-time `.orgzlyignore` check has run, so it
     * never re-runs — regardless of what it found. Guards against re-importing
     * (or re-flagging empty/missing) after the user clears the list. Not
     * included in SettingsSerialization — same treatment as [onboardingDone].
     */
    val ignoreListImportCheckDone: Boolean = false,
    /**
     * Device-local: true only if the one-time `.orgzlyignore` check actually
     * found the file *and* it had at least one importable pattern, which was
     * then merged into [ignoreList]. False for both "no `.orgzlyignore` file at
     * all" and "found but empty" — see [ignoreListLegacyFileEmpty] for the
     * latter. Not included in SettingsSerialization — same treatment as
     * [onboardingDone].
     */
    val ignoreListImportedFromFile: Boolean = false,
    /**
     * Device-local: true if the one-time `.orgzlyignore` check found the file
     * but it had no importable patterns (blank/comment/negated lines only), so
     * [ignoreList] was left untouched. Distinguishes "found but empty" from "no
     * `.orgzlyignore` file at all" for the Settings § Notebooks messaging. Not
     * included in SettingsSerialization — same treatment as [onboardingDone].
     */
    val ignoreListLegacyFileEmpty: Boolean = false,
    /**
     * Device-local: the vault's `.orgzlyignore` as a sync last read it (BOM dropped, LF line
     * ends), or null when the vault had no such file. The store's ignore rules are these lines
     * followed by [ignoreList]. Not exported: it belongs to the vault, not to Bloom.
     */
    val orgzlyIgnoreText: String? = null,
    /**
     * Device-local: epoch millis when a sync last read `.orgzlyignore` and found a result
     * different from [orgzlyIgnoreText] (or read it for the first time); null when never read.
     * Not bumped on unchanged reads, so a sync pass doesn't write settings. Not exported.
     */
    val orgzlyIgnoreReadAt: Long? = null,
    /**
     * Device-local: true once the one-time step that drops lines the old import copied from
     * `.orgzlyignore` into [ignoreList] has run (whether or not it removed anything). Not exported.
     */
    val ignoreListLiveMigrationDone: Boolean = false,
    /** Default priority for the metadata sheet; null = none. */
    val defaultPriority: Char? = null,
    val addIdToNewNotes: Boolean = false,
    val addCreatedToNewNotes: Boolean = true,
    /** Where the caret lands in a note created for immediate editing (outline "+" FAB). */
    val newNoteCursor: NewNoteCursor = NewNoteCursor.BODY,
    /**
     * Whether an editor writes the buffer to disk on its own after a 5s pause in
     * typing. Off means the file changes only when the user asks: the floppy icon,
     * or Save in the leave-with-unsaved-changes dialog.
     */
    val autoSaveNotes: Boolean = true,
    /**
     * Whether the editors uppercase the first letter typed into an org heading
     * (including right after a TODO keyword). Off leaves capitalization to the keyboard.
     */
    val capitalizeHeadings: Boolean = true,
    /**
     * Whether the editors tint the logical line holding the caret, so a line that
     * soft-wraps reads as one line. On by default.
     */
    val highlightCurrentLine: Boolean = true,
    /**
     * Whether the file-backed editors show a gutter of the buffer's real file line
     * numbers (tap one to select its line, drag to select a range). Off by default.
     */
    val showLineNumbers: Boolean = false,
    /** Per-notebook last-used note mode overrides: "file.org" → "read"/"edit". */
    val notebookModes: Map<String, String> = emptyMap(),
    /** Per-notebook monogram color overrides: "file.org" → palette key ("green"…). */
    val notebookColors: Map<String, String> = emptyMap(),
    /** Per-folder icon color overrides, keyed by vault-relative dir: "projects/clients" → palette key. */
    val folderColors: Map<String, String> = emptyMap(),
    val captureNotification: Boolean = false,
    /** .org file that receives content shared into Grove from other apps. */
    val shareTargetFile: String = DEFAULT_SHARE_TARGET,
    /** '/'-separated heading path within [shareTargetFile]; empty = the file's top level. */
    val shareTargetHeadingPath: String = "",
    /** Whether shared items become the first or the last child of the share target. */
    val shareInsertPlacement: NotePlacement = NotePlacement.BOTTOM,
    /** Fetch a shared link's page title over the network (plain HTTP, then a hidden-WebView fallback). */
    val fetchSharedLinkTitles: Boolean = true,
    // Outline display toggles (PRD §5.3)
    val showTagsInOutline: Boolean = true,
    val showTimestampsInOutline: Boolean = true,
    val showKeywordsInOutline: Boolean = true,
    /**
     * Single chronologically-ordered pin list across both notebooks and folders;
     * first = topmost. Order in this list is the display order of the Pinned
     * strip (append on pin, remove on unpin).
     */
    val pinnedItems: List<PinnedItem> = emptyList(),
    /** Read mode: show a collapsible section for file-level `#+` keyword lines. */
    val showPreface: Boolean = true,
    /** Read mode: show collapsible sections for `:PROPERTIES:` drawers. */
    val showPropertyDrawers: Boolean = true,
    /** Notebook list label: raw file name, or the `#+TITLE:` cached in the index. */
    val notebookDisplayNameMode: NotebookDisplayNameMode = NotebookDisplayNameMode.FILENAME,
    /** Notebook list: show the per-file icon tile at the start of each row. */
    val showNotebookFileIcons: Boolean = true,
    /**
     * Notebook list: collapse the folder tree to a flat file list. Every `.org`
     * file shows as its own row with its folder path as a subtitle; folder rows,
     * the drill-down view, and expand/collapse all are hidden.
     */
    val flattenNotebookFolders: Boolean = false,
    /** Notebook list sort key; pinned notebooks/folders keep their pin order regardless. */
    val notebookSortKey: NotebookSortKey = NotebookSortKey.ALPHABETICAL,
    /** Notebook list sort direction (pairs with [notebookSortKey]); true = A→Z / oldest→newest. */
    val notebookSortAscending: Boolean = true,
    /** Saved choice for the Notebooks dock's start-side button; the dock shows [resolveDock]'s result. */
    val notebooksDockLeft: DockAction = DockAction.DEFAULT_LEFT,
    /** Saved choice for the Notebooks dock's end-side button; the dock shows [resolveDock]'s result. */
    val notebooksDockRight: DockAction = DockAction.DEFAULT_RIGHT,
    /** Destination file of the most recent successful refile; null until one has happened. */
    val lastRefileFile: String? = null,
    /** '/'-separated heading path within [lastRefileFile]; empty = top level. */
    val lastRefileHeadingPath: String = "",
    /** Auto-refile a task to [autoArchiveFile] the moment it's marked with a done-type keyword. */
    val autoArchiveDoneItems: Boolean = false,
    /** Fallback archive destination used when a heading has no `ARCHIVE` property/keyword of its own. */
    val autoArchiveFile: String? = null,
    /** '/'-separated heading path within [autoArchiveFile]; empty = top level. */
    val autoArchiveHeadingPath: String = "",
    /** Marking a heading done closes a clock running on it (`org-clock-out-when-done`). */
    val clockOutWhenDone: Boolean = true,
    /** A clock closed at `0:00` is deleted, not logged (`org-clock-out-remove-zero-time-clocks`). */
    val discardZeroClocks: Boolean = true,
    /** Ongoing notification for the running clock (see `clock` package). */
    val clockNotification: Boolean = true,
    /** Keyword a heading switches to when clocked in (`org-clock-in-switch-to-state`); null = unchanged. */
    val clockInState: String? = null,
    /** Keyword a heading switches to when clocked out (`org-clock-out-switch-to-state`); null = unchanged. */
    val clockOutState: String? = null,
    /** Where the running clock's card shows: Notebooks banner, drawer card, both or neither (Settings › Clocking). */
    val clockCardPlacement: ClockCardPlacement = ClockCardPlacement.BOTH,
    /** SCHEDULED/DEADLINE reminder notifications (see `reminders` package). */
    val remindersEnabled: Boolean = true,
    /** Daily digest ("You have X tasks due today") opt-in; requires [remindersEnabled] too. */
    val morningBriefEnabled: Boolean = true,
    /**
     * Fire a separate notification for every task/event whose SCHEDULED, DEADLINE
     * or active timestamp lands on a day with no time-of-day, at
     * [defaultReminderTime] on that day. Off by default (those rows only feed the
     * daily digest); requires [remindersEnabled] too.
     */
    val notifyUntimedTasks: Boolean = false,
    /** Time of day used for date-only SCHEDULED/DEADLINE/active stamps (no time-of-day). */
    val defaultReminderTime: LocalTime = LocalTime.of(9, 0),
    /** How far ahead of a timestamp's own time-of-day the "due" notification fires. */
    val reminderLeadTime: ReminderLeadTime = ReminderLeadTime.AT_TIME,
    /** Agenda row swipe-left/swipe-right gestures (Settings § Agenda). */
    val agendaSwipeLeftAction: AgendaSwipeAction = AgendaSwipeAction.MARK_DONE,
    val agendaSwipeRightAction: AgendaSwipeAction = AgendaSwipeAction.SET_SCHEDULED,
    // Agenda levers panel: sticky across visits, unlike the Today/Upcoming tab
    // itself. Tracked separately per tab so picking e.g. "Tag" grouping while on
    // Today doesn't silently re-bucket Upcoming (and vice versa) — each tab
    // remembers its own choice, with Upcoming's own default staying "Date".
    val agendaGroupingToday: AgendaGrouping = AgendaGrouping.DATE,
    val agendaGroupingUpcoming: AgendaGrouping = AgendaGrouping.DATE,
    val agendaStateFilterToday: AgendaStateFilter = AgendaStateFilter.Open,
    val agendaStateFilterUpcoming: AgendaStateFilter = AgendaStateFilter.Open,
    val agendaShowTags: Boolean = true,
    val agendaShowFile: Boolean = false,
    /**
     * Adds the SCHEDULED date chip and the bare-active-timestamp `●` chip
     * alongside whatever DEADLINE indicators a row already always shows.
     */
    val agendaShowTimestamps: Boolean = false,
    /** Agenda Calendar tab span, picked with the tab's Week / 2 Weeks / Month control. */
    val agendaCalendarView: AgendaCalendarView = AgendaCalendarView.MONTH,
    /** Agenda Calendar tab, Week view: 5 columns with a horizontal scroll, or all 7. */
    val agendaCalendarWeekColumns: AgendaCalendarWeekColumns = AgendaCalendarWeekColumns.FIVE,
    /** Agenda Calendar tab: also place done headings on their planned dates. */
    val agendaCalendarShowDone: Boolean = false,
    /**
     * How many days before a DEADLINE the Agenda's Today tab starts listing it
     * under "Due soon" (Emacs's `org-deadline-warning-days`). A deadline's own
     * `-Nd` cookie overrides it; 0 turns prewarnings off.
     */
    val agendaDeadlineWarningDays: Int = DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
    /** First column of month calendars (planning sheet, insert timestamp, Dailies picker). */
    val weekStart: WeekStart = WeekStart.SYSTEM,
    /** Language for day/month names written into `.org` files (timestamps, datetrees, `%month`/`%day`). */
    val orgDateLocale: DateLocalePreference = DateLocalePreference.SYSTEM,
    /** Language for reader-facing dates displayed in the UI, widgets, and notifications. */
    val uiDateLocale: DateLocalePreference = DateLocalePreference.SYSTEM,
    /** Agenda ledger home-screen widget background transparency: 0 = opaque, 1 = fully transparent. */
    val agendaWidgetTransparency: Float = 0f,
    /** How many days ahead the Agenda ledger widget shows, beyond Overdue/Today. */
    val agendaWidgetDaysAhead: Int = 14,
    /**
     * Widget-only appearance toggles, deliberately separate from [agendaShowTags] /
     * [agendaShowFile] (the in-app Agenda screen's own levers): changing how the
     * widget looks should never silently change the in-app screen too.
     */
    val agendaWidgetShowFileName: Boolean = false,
    val agendaWidgetShowTags: Boolean = true,
    val agendaWidgetShowPriority: Boolean = true,
    val agendaWidgetFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /**
     * Where the widget's quick-add composer saves a task. null = follow
     * [shareTargetFile], which is what the composer always used before this
     * lever existed, so an update never moves anyone's tasks on its own.
     */
    val quickAddTargetFile: String? = null,
    /** '/'-separated heading path within [quickAddTargetFile]; empty = bottom of the file. */
    val quickAddHeadingPath: String = "",
    /**
     * Notebooks screen: directory paths whose folder rows are expanded in the
     * inline tree. Device-specific view state, like [onboardingDone] — deliberately
     * left out of [com.rrajath.grove.settings.SettingsSerialization] and
     * [applyImported].
     */
    val expandedFolders: Set<String> = emptySet(),
    /** True once the first-open folder-expansion heuristic has run for this vault. */
    val notebooksTreeDefaultsApplied: Boolean = false,
    /**
     * Org-roam's folder (org-roam-directory), vault-relative. null = not picked yet,
     * so linked-notes features stay inactive; "" = the whole vault. Picking it is
     * the only Linked Notes on switch; once picked it can be changed, not cleared.
     */
    val orgRoamFolder: String? = null,
    /**
     * Org-roam Dailies location, relative to [orgRoamFolder]. null = not set yet, so the
     * Dailies screen and Dailies capture ask for one and write nothing; "" = the folder
     * itself. Stored as an absent key while not set, never as "".
     */
    val orgRoamDailiesDirectory: String? = null,
    /** Linked Notes toggle: show the Backlinks bar in Outline/Read/Edit. */
    val linkedNotesShowBacklinks: Boolean = false,
    /** Linked Notes toggle: show file/heading link suggestions while typing in Edit mode. */
    val linkedNotesShowSuggestions: Boolean = false,
    /**
     * Linked Notes toggle: opening a notebook (Notebooks list, a `[[file:]]`
     * link, a search file match) whose file is under the whole-file line limit
     * skips the outline and opens the file as one note (`Routes.FILE`). On by
     * default, unlike the other Linked Notes toggles.
     */
    val linkedNotesOpenWholeFile: Boolean = true,
    /** Settings § Attachments (experimental): resize target for Camera and Photos images. */
    val attachPhotoSize: AttachPhotoSize = AttachPhotoSize.ORIGINAL,
    /** Settings § Attachments: default read-mode image width mode. */
    val attachImageWidth: AttachImageWidth = AttachImageWidth.FIT,
    /** Settings § Attachments: image width in px when [attachImageWidth] is FIXED. */
    val attachImageWidthPx: Int = AttachImageWidth.DEFAULT_PX,
    /** Settings § Attachments: the attachment folder, always valid with one trailing `/` ([AttachFolder]). */
    val attachFolder: String = AttachFolder.DEFAULT,
    /** Settings § Attachments: tag added to headings files are attached to, no colons; empty for none ([AttachAutoTag]). */
    val attachAutoTag: String = AttachAutoTag.DEFAULT,
) {
    /** Pinned notebook file names in pin order — derived view of [pinnedItems]. */
    val pinnedNotebooks: List<String>
        get() = pinnedItems.filter { it.kind == PinKind.FILE }.map { it.path }

    /** Pinned folder paths (vault-relative dirs) in pin order — derived view of [pinnedItems]. */
    val pinnedFolders: List<String>
        get() = pinnedItems.filter { it.kind == PinKind.FOLDER }.map { it.path }

    /** What closing a clock does, from [clockOutWhenDone] and [discardZeroClocks]. */
    val clockOutPolicy: ClockOutPolicy
        get() = ClockOutPolicy(whenDone = clockOutWhenDone, removeZero = discardZeroClocks)

    /**
     * A linked notes folder is picked, from settings alone: what the Linked Notes
     * page shows. Feature gates must use
     * `linkednotes/LinkedNotesFeatures` instead, which also turns everything
     * off while the picked folder is missing.
     */
    val linkedNotesEnabled: Boolean
        get() = orgRoamFolder != null

    /** Backlinks are both enabled and visible; the backlinks scan runs only then. */
    val linkedNotesBacklinksActive: Boolean
        get() = linkedNotesEnabled && linkedNotesShowBacklinks

    /** Typing suggestions are both enabled and visible; the suggestion index loads eagerly only then. */
    val linkedNotesSuggestionsActive: Boolean
        get() = linkedNotesEnabled && linkedNotesShowSuggestions

    /** The vault the app has open, or null before one is configured. */
    val vault: VaultConfig? get() = vaults.firstOrNull()

    /** The SAF tree URI of a vault in a folder on the device; null for a remote vault or none. */
    val vaultTreeUri: String? get() = (vault?.backend as? VaultBackend.Local)?.treeUri

    companion object {
        const val DEFAULT_TODO_KEYWORDS = "TODO IN-PROGRESS | DONE CANCELLED"  // i18n: org keywords, never translate
        const val DEFAULT_SHARE_TARGET = "inbox.org"
        val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(9, 0)
        const val DEFAULT_AGENDA_WIDGET_DAYS_AHEAD = 14
        const val DEFAULT_AGENDA_DEADLINE_WARNING_DAYS = 14
        const val MAX_AGENDA_DEADLINE_WARNING_DAYS = 365
    }
}

/**
 * Moves the single vault folder URI into [GroveSettings.vaults], giving that vault its ID.
 * Runs inside DataStore before the first read, so no reader sees a vault without one.
 *
 * Also runs when the old key holds a different folder than the stored local vault: only a build
 * from before the vault list writes the old key alone, so its folder is the newer choice.
 */
internal object VaultConfigMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean {
        val legacyUri = currentData[SettingsRepository.Keys.legacyVaultTreeUri] ?: return false
        return when (val backend = stored(currentData)?.backend) {
            null -> true
            is VaultBackend.Local -> backend.treeUri != legacyUri
            is VaultBackend.Remote -> false
        }
    }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val legacyUri = currentData[SettingsRepository.Keys.legacyVaultTreeUri] ?: return currentData
        val vault = VaultConfig.local(legacyUri, previous = stored(currentData))
        return currentData.toMutablePreferences()
            .apply { this[SettingsRepository.Keys.vaults] = VaultConfigCodec.encode(listOf(vault)) }
            .toPreferences()
    }

    override suspend fun cleanUp() = Unit

    private fun stored(prefs: Preferences): VaultConfig? =
        VaultConfigCodec.decode(prefs[SettingsRepository.Keys.vaults]).firstOrNull()
}

class SettingsRepository(
    private val context: Context,
    private val scope: CoroutineScope,
    /**
     * The app's process-wide `settings` store by default. Tests pass their own
     * (`IsolatedPreferencesDataStore`): a coroutine leaked by one test can wedge
     * the shared store's write actor and hang every later edit in the JVM.
     */
    private val dataStore: DataStore<Preferences> = context.settingsDataStore,
) : SettingsSource, com.rrajath.grove.settings.backup.AutoBackupStatusSink {

    internal object Keys {
        /** Retired single-theme key: read only to migrate into [themeMode]/[lightTheme]/[darkTheme]. */
        val legacyTheme = stringPreferencesKey("theme")
        val themeMode = stringPreferencesKey("theme_mode")
        val lightTheme = stringPreferencesKey("theme_light")
        val darkTheme = stringPreferencesKey("theme_dark")
        val syncAppIconWithTheme = booleanPreferencesKey("sync_app_icon_with_theme")

        /**
         * Retired: the single app-wide font-size lever (scaled the whole Material
         * typography). Read only to seed [readModeFontSize] / [editModeFontSize] the
         * first time; every write purges it.
         */
        val legacyFontSize = stringPreferencesKey("font_size")
        val appFontSize = stringPreferencesKey("app_font_size")
        val readModeFontSize = stringPreferencesKey("read_mode_font_size")
        val editModeFontSize = stringPreferencesKey("edit_mode_font_size")
        val noteOpenMode = stringPreferencesKey("note_open_mode")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val lastSeenChangelogBuild = intPreferencesKey("last_seen_changelog_build")
        val newBadgeBaseline = intPreferencesKey("new_badge_baseline")
        val seenNewFeatures = stringPreferencesKey("seen_new_features")
        val exactAlarmAccessLastKnown = booleanPreferencesKey("exact_alarm_access_last_known")
        val exactAlarmPromptHandled = booleanPreferencesKey("exact_alarm_prompt_handled")
        val clockNotificationPermissionAsked = booleanPreferencesKey("clock_notification_permission_asked")
        val clockNotificationsOffHintShown = booleanPreferencesKey("clock_notifications_off_hint_shown")
        val clockLiveUpdatesPromptShown = booleanPreferencesKey("clock_live_updates_prompt_shown")
        val providerWarningAckedUri = stringPreferencesKey("provider_warning_acked_uri")
        val providerBannerDismissedUri = stringPreferencesKey("provider_banner_dismissed_uri")
        val vaults = stringPreferencesKey("vaults")
        /**
         * The single-folder setting [vaults] replaced. Still written for a local vault, never
         * read outside [VaultConfigMigration], so a build from before [vaults] keeps its folder.
         */
        val legacyVaultTreeUri = stringPreferencesKey("vault_tree_uri")
        val autoBackupEnabled = booleanPreferencesKey("auto_backup_enabled")
        val autoBackupTreeUri = stringPreferencesKey("auto_backup_tree_uri")
        val autoBackupLastSuccessAt = longPreferencesKey("auto_backup_last_success_at")
        val autoBackupLastError = booleanPreferencesKey("auto_backup_last_error")
        val autoBackupLastHash = stringPreferencesKey("auto_backup_last_hash")
        val syncMode = stringPreferencesKey("sync_mode")
        val periodicSyncMinutes = intPreferencesKey("periodic_sync_minutes")
        val todoKeywords = stringPreferencesKey("todo_keywords")
        val ignoreList = stringPreferencesKey("ignore_list")
        val ignoreListImportCheckDone = booleanPreferencesKey("ignore_list_import_check_done")
        val ignoreListImportedFromFile = booleanPreferencesKey("ignore_list_imported_from_file")
        val ignoreListLegacyFileEmpty = booleanPreferencesKey("ignore_list_legacy_file_empty")
        val orgzlyIgnoreText = stringPreferencesKey("orgzly_ignore_text")
        val orgzlyIgnoreReadAt = longPreferencesKey("orgzly_ignore_read_at")
        val ignoreListLiveMigrationDone = booleanPreferencesKey("ignore_list_live_migration_done")
        val defaultPriority = stringPreferencesKey("default_priority")
        val addIdToNewNotes = booleanPreferencesKey("add_id_to_new_notes")
        val addCreatedToNewNotes = booleanPreferencesKey("add_created_to_new_notes")
        val newNoteCursor = stringPreferencesKey("new_note_cursor")
        val autoSaveNotes = booleanPreferencesKey("auto_save_notes")
        val capitalizeHeadings = booleanPreferencesKey("capitalize_headings")
        val highlightCurrentLine = booleanPreferencesKey("highlight_current_line")
        val showLineNumbers = booleanPreferencesKey("show_line_numbers")
        val notebookModes = stringPreferencesKey("notebook_modes")

        /**
         * Retired: per-notebook glyph picks from before monogram icons. Kept only so
         * notebook-style writes can purge any value a pre-monogram install left behind.
         */
        val notebookIcons = stringPreferencesKey("notebook_icons")
        val notebookColors = stringPreferencesKey("notebook_colors")
        val folderColors = stringPreferencesKey("folder_colors")
        val captureNotification = booleanPreferencesKey("capture_notification")
        val shareTargetFile = stringPreferencesKey("share_target_file")
        val shareTargetHeadingPath = stringPreferencesKey("share_target_heading_path")
        val shareInsertPlacement = stringPreferencesKey("share_insert_placement")
        val fetchSharedLinkTitles = booleanPreferencesKey("fetch_shared_link_titles")
        val showTagsInOutline = booleanPreferencesKey("show_tags_in_outline")
        val showTimestampsInOutline = booleanPreferencesKey("show_timestamps_in_outline")
        val showKeywordsInOutline = booleanPreferencesKey("show_keywords_in_outline")
        /** Unified ordered pin list; `;`-joined `<tag><path>` tokens (see [PinnedItem]). */
        val pinnedItems = stringPreferencesKey("pinned_items")

        /**
         * Retired: the two separate per-type pin lists. Read only for the one-time
         * migration into [pinnedItems]; every write purges them.
         */
        val pinnedNotebooks = stringPreferencesKey("pinned_notebooks")
        val pinnedFolders = stringPreferencesKey("pinned_folders")
        val showPreface = booleanPreferencesKey("show_preface")
        val showPropertyDrawers = booleanPreferencesKey("show_property_drawers")
        val notebookDisplayNameMode = stringPreferencesKey("notebook_display_name_mode")
        val showNotebookFileIcons = booleanPreferencesKey("show_notebook_file_icons")
        val flattenNotebookFolders = booleanPreferencesKey("flatten_notebook_folders")
        val notebookSortKey = stringPreferencesKey("notebook_sort_key")
        val notebookSortAscending = booleanPreferencesKey("notebook_sort_ascending")
        val notebooksDockLeft = stringPreferencesKey("notebooks_dock_left")
        val notebooksDockRight = stringPreferencesKey("notebooks_dock_right")
        val lastRefileFile = stringPreferencesKey("last_refile_file")
        val lastRefileHeadingPath = stringPreferencesKey("last_refile_heading_path")
        val autoArchiveDoneItems = booleanPreferencesKey("auto_archive_done_items")
        val autoArchiveFile = stringPreferencesKey("auto_archive_file")
        val autoArchiveHeadingPath = stringPreferencesKey("auto_archive_heading_path")
        val clockOutWhenDone = booleanPreferencesKey("clock_out_when_done")
        val discardZeroClocks = booleanPreferencesKey("discard_zero_clocks")
        val clockNotification = booleanPreferencesKey("clock_notification")
        val clockInState = stringPreferencesKey("clock_in_state")
        val clockOutState = stringPreferencesKey("clock_out_state")
        /** Pre-placement "Show clock on Notebooks" toggle: read only to migrate it into [clockCardPlacement]. */
        val showClockOnNotebooks = booleanPreferencesKey("show_clock_on_notebooks")
        val clockCardPlacement = stringPreferencesKey("clock_card_placement")
        val remindersEnabled = booleanPreferencesKey("reminders_enabled")
        val morningBriefEnabled = booleanPreferencesKey("morning_brief_enabled")
        val notifyUntimedTasks = booleanPreferencesKey("notify_untimed_tasks")
        val defaultReminderTime = stringPreferencesKey("default_reminder_time")
        val reminderLeadTime = stringPreferencesKey("reminder_lead_time")
        val agendaSwipeLeftAction = stringPreferencesKey("agenda_swipe_left_action")
        val agendaSwipeRightAction = stringPreferencesKey("agenda_swipe_right_action")
        val agendaGroupingToday = stringPreferencesKey("agenda_grouping_today")
        val agendaGroupingUpcoming = stringPreferencesKey("agenda_grouping_upcoming")
        val agendaStateFilterToday = stringPreferencesKey("agenda_state_filter_today")
        val agendaStateFilterUpcoming = stringPreferencesKey("agenda_state_filter_upcoming")
        val agendaShowTags = booleanPreferencesKey("agenda_show_tags")
        val agendaShowFile = booleanPreferencesKey("agenda_show_file")
        val agendaShowTimestamps = booleanPreferencesKey("agenda_show_timestamps")
        val agendaCalendarView = stringPreferencesKey("agenda_calendar_view")
        val agendaCalendarWeekColumns = stringPreferencesKey("agenda_calendar_week_columns")
        val agendaCalendarShowDone = booleanPreferencesKey("agenda_calendar_show_done")
        val agendaDeadlineWarningDays = intPreferencesKey("agenda_deadline_warning_days")
        val weekStart = stringPreferencesKey("week_start")
        val orgDateLocale = stringPreferencesKey("org_date_locale")
        val uiDateLocale = stringPreferencesKey("ui_date_locale")
        val agendaWidgetTransparency = floatPreferencesKey("agenda_widget_transparency")
        val agendaWidgetDaysAhead = intPreferencesKey("agenda_widget_days_ahead")
        val agendaWidgetShowFileName = booleanPreferencesKey("agenda_widget_show_file_name")
        val agendaWidgetShowTags = booleanPreferencesKey("agenda_widget_show_tags")
        val agendaWidgetShowPriority = booleanPreferencesKey("agenda_widget_show_priority")
        val agendaWidgetFontSize = stringPreferencesKey("agenda_widget_font_size")
        val quickAddTargetFile = stringPreferencesKey("quick_add_target_file")
        val quickAddHeadingPath = stringPreferencesKey("quick_add_heading_path")
        val expandedFolders = stringPreferencesKey("expanded_folders")
        val notebooksTreeDefaultsApplied = booleanPreferencesKey("notebooks_tree_defaults_applied")
        val orgRoamFolder = stringPreferencesKey("org_roam_folder")
        val orgRoamDailiesDirectory = stringPreferencesKey("org_roam_dailies_directory")
        /** Retired Off / Org-roam choice; never read, purged by [editSettings]. */
        val retiredLinkedNotesSystem = stringPreferencesKey("linked_notes_system")
        val linkedNotesShowBacklinks = booleanPreferencesKey("linked_notes_show_backlinks")
        val linkedNotesShowSuggestions = booleanPreferencesKey("linked_notes_show_suggestions")
        val linkedNotesOpenWholeFile = booleanPreferencesKey("linked_notes_open_whole_file")
        val attachPhotoSize = stringPreferencesKey("attach_photo_size")
        val attachImageWidth = stringPreferencesKey("attach_image_width")
        val attachImageWidthPx = intPreferencesKey("attach_image_width_px")
        val attachFolder = stringPreferencesKey("attach_folder")
        val attachAutoTag = stringPreferencesKey("attach_auto_tag")
    }

    /**
     * Every write goes through here. DataStore runs the transform in the *caller's*
     * context (dispatcher + Job), on its single serial write actor, and the store
     * is a process-wide singleton. A caller on a dispatcher that stops running
     * with a write in flight would park that actor forever and hang every later
     * write in the process (seen in the Robolectric suite, where a finished test's
     * TestDispatcher is never advanced again). Hopping to [Dispatchers.IO] first
     * makes the captured caller context one that always runs.
     */
    /** Every settings write also drops retired keys, so a preview build's leftovers go on the next edit. */
    private suspend fun editSettings(transform: suspend (MutablePreferences) -> Unit): Preferences =
        withContext(Dispatchers.IO) {
            dataStore.edit {
                it.remove(Keys.retiredLinkedNotesSystem)
                transform(it)
            }
        }

    /**
     * Shared, hot: one `GroveSettings` build per DataStore write, fanned out to all
     * ~40 collectors, instead of each collector re-running the (non-trivial) mapper.
     * `replay = 1` with no seed value preserves the "nothing until the first read"
     * semantics that [com.rrajath.grove.ui.AppViewModel] gates first load on.
     */
    override val settings: Flow<GroveSettings> = dataStore.data.map { toSettings(it) }
        .shareIn(scope, SharingStarted.Eagerly, replay = 1)

    /**
     * Straight from DataStore, so it reflects every edit that has returned. [settings]
     * replays through a shared collector that can lag an edit; use this for read-after-write.
     */
    override suspend fun current(): GroveSettings = toSettings(dataStore.data.first())

    private fun toSettings(prefs: Preferences): GroveSettings =
        GroveSettings(
            themeSelection = readThemeSelection(prefs),
            syncAppIconWithTheme = prefs[Keys.syncAppIconWithTheme] ?: false,
            appFontSize = FontSizePreference.fromStorage(prefs[Keys.appFontSize]),
            readModeFontSize = FontSizePreference.fromStorage(
                prefs[Keys.readModeFontSize] ?: prefs[Keys.legacyFontSize]
            ),
            editModeFontSize = FontSizePreference.fromStorage(
                prefs[Keys.editModeFontSize] ?: prefs[Keys.legacyFontSize]
            ),
            defaultNoteOpenMode = NoteOpenMode.fromStorage(prefs[Keys.noteOpenMode]),
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
            lastSeenChangelogBuild = prefs[Keys.lastSeenChangelogBuild],
            newBadgeBaseline = prefs[Keys.newBadgeBaseline],
            seenNewFeatures = decodeStringSet(prefs[Keys.seenNewFeatures]),
            exactAlarmAccessLastKnown = prefs[Keys.exactAlarmAccessLastKnown],
            exactAlarmPromptHandled = prefs[Keys.exactAlarmPromptHandled] ?: false,
            clockNotificationPermissionAsked = prefs[Keys.clockNotificationPermissionAsked] ?: false,
            clockNotificationsOffHintShown = prefs[Keys.clockNotificationsOffHintShown] ?: false,
            clockLiveUpdatesPromptShown = prefs[Keys.clockLiveUpdatesPromptShown] ?: false,
            providerWarningAckedUri = prefs[Keys.providerWarningAckedUri],
            providerBannerDismissedUri = prefs[Keys.providerBannerDismissedUri],
            vaults = VaultConfigCodec.decode(prefs[Keys.vaults]),
            autoBackupEnabled = prefs[Keys.autoBackupEnabled] ?: false,
            autoBackupTreeUri = prefs[Keys.autoBackupTreeUri],
            autoBackupLastSuccessAt = prefs[Keys.autoBackupLastSuccessAt],
            autoBackupLastError = prefs[Keys.autoBackupLastError] ?: false,
            autoBackupLastHash = prefs[Keys.autoBackupLastHash],
            syncMode = SyncMode.fromStorage(prefs[Keys.syncMode]),
            periodicSyncMinutes = prefs[Keys.periodicSyncMinutes] ?: 30,
            todoKeywords = prefs[Keys.todoKeywords] ?: GroveSettings.DEFAULT_TODO_KEYWORDS,
            ignoreList = prefs[Keys.ignoreList] ?: "",
            ignoreListImportCheckDone = prefs[Keys.ignoreListImportCheckDone] ?: false,
            ignoreListImportedFromFile = prefs[Keys.ignoreListImportedFromFile] ?: false,
            ignoreListLegacyFileEmpty = prefs[Keys.ignoreListLegacyFileEmpty] ?: false,
            orgzlyIgnoreText = prefs[Keys.orgzlyIgnoreText],
            orgzlyIgnoreReadAt = prefs[Keys.orgzlyIgnoreReadAt],
            ignoreListLiveMigrationDone = prefs[Keys.ignoreListLiveMigrationDone] ?: false,
            defaultPriority = prefs[Keys.defaultPriority]?.firstOrNull(),
            addIdToNewNotes = prefs[Keys.addIdToNewNotes] ?: false,
            addCreatedToNewNotes = prefs[Keys.addCreatedToNewNotes] ?: true,
            newNoteCursor = NewNoteCursor.fromStorage(prefs[Keys.newNoteCursor]),
            autoSaveNotes = prefs[Keys.autoSaveNotes] ?: true,
            capitalizeHeadings = prefs[Keys.capitalizeHeadings] ?: true,
            highlightCurrentLine = prefs[Keys.highlightCurrentLine] ?: true,
            showLineNumbers = prefs[Keys.showLineNumbers] ?: false,
            notebookModes = decodeModes(prefs[Keys.notebookModes]),
            notebookColors = decodeModes(prefs[Keys.notebookColors]),
            folderColors = decodeModes(prefs[Keys.folderColors]),
            captureNotification = prefs[Keys.captureNotification] ?: false,
            shareTargetFile = prefs[Keys.shareTargetFile] ?: GroveSettings.DEFAULT_SHARE_TARGET,
            shareTargetHeadingPath = prefs[Keys.shareTargetHeadingPath] ?: "",
            shareInsertPlacement = NotePlacement.fromStorage(prefs[Keys.shareInsertPlacement]),
            fetchSharedLinkTitles = prefs[Keys.fetchSharedLinkTitles] ?: true,
            showTagsInOutline = prefs[Keys.showTagsInOutline] ?: true,
            showTimestampsInOutline = prefs[Keys.showTimestampsInOutline] ?: true,
            showKeywordsInOutline = prefs[Keys.showKeywordsInOutline] ?: true,
            pinnedItems = readPinnedItems(prefs),
            showPreface = prefs[Keys.showPreface] ?: true,
            showPropertyDrawers = prefs[Keys.showPropertyDrawers] ?: true,
            notebookDisplayNameMode = NotebookDisplayNameMode.fromStorage(prefs[Keys.notebookDisplayNameMode]),
            showNotebookFileIcons = prefs[Keys.showNotebookFileIcons] ?: true,
            flattenNotebookFolders = prefs[Keys.flattenNotebookFolders] ?: false,
            notebookSortKey = NotebookSortKey.fromStorage(prefs[Keys.notebookSortKey]),
            notebookSortAscending = prefs[Keys.notebookSortAscending] ?: true,
            notebooksDockLeft = DockAction.fromStorage(prefs[Keys.notebooksDockLeft], DockAction.DEFAULT_LEFT),
            notebooksDockRight = DockAction.fromStorage(prefs[Keys.notebooksDockRight], DockAction.DEFAULT_RIGHT),
            lastRefileFile = prefs[Keys.lastRefileFile],
            lastRefileHeadingPath = prefs[Keys.lastRefileHeadingPath] ?: "",
            autoArchiveDoneItems = prefs[Keys.autoArchiveDoneItems] ?: false,
            autoArchiveFile = prefs[Keys.autoArchiveFile],
            autoArchiveHeadingPath = prefs[Keys.autoArchiveHeadingPath] ?: "",
            clockOutWhenDone = prefs[Keys.clockOutWhenDone] ?: true,
            discardZeroClocks = prefs[Keys.discardZeroClocks] ?: true,
            clockNotification = prefs[Keys.clockNotification] ?: true,
            clockInState = prefs[Keys.clockInState],
            clockOutState = prefs[Keys.clockOutState],
            clockCardPlacement = ClockCardPlacement.fromStorage(prefs[Keys.clockCardPlacement], prefs[Keys.showClockOnNotebooks]),
            remindersEnabled = prefs[Keys.remindersEnabled] ?: true,
            morningBriefEnabled = prefs[Keys.morningBriefEnabled] ?: true,
            notifyUntimedTasks = prefs[Keys.notifyUntimedTasks] ?: false,
            defaultReminderTime = decodeTime(prefs[Keys.defaultReminderTime]),
            reminderLeadTime = ReminderLeadTime.fromStorage(prefs[Keys.reminderLeadTime]),
            agendaSwipeLeftAction = AgendaSwipeAction.fromStorage(
                prefs[Keys.agendaSwipeLeftAction], AgendaSwipeAction.MARK_DONE
            ),
            agendaSwipeRightAction = AgendaSwipeAction.fromStorage(
                prefs[Keys.agendaSwipeRightAction], AgendaSwipeAction.SET_SCHEDULED
            ),
            agendaGroupingToday = AgendaGrouping.fromStorage(prefs[Keys.agendaGroupingToday]),
            agendaGroupingUpcoming = AgendaGrouping.fromStorage(prefs[Keys.agendaGroupingUpcoming]),
            agendaStateFilterToday = AgendaStateFilter.fromStorage(prefs[Keys.agendaStateFilterToday]),
            agendaStateFilterUpcoming = AgendaStateFilter.fromStorage(prefs[Keys.agendaStateFilterUpcoming]),
            agendaShowTags = prefs[Keys.agendaShowTags] ?: true,
            agendaShowFile = prefs[Keys.agendaShowFile] ?: false,
            agendaShowTimestamps = prefs[Keys.agendaShowTimestamps] ?: false,
            agendaCalendarView = AgendaCalendarView.fromStorage(prefs[Keys.agendaCalendarView]),
            agendaCalendarWeekColumns = AgendaCalendarWeekColumns.fromStorage(prefs[Keys.agendaCalendarWeekColumns]),
            agendaCalendarShowDone = prefs[Keys.agendaCalendarShowDone] ?: false,
            agendaDeadlineWarningDays = prefs[Keys.agendaDeadlineWarningDays]
                ?: GroveSettings.DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
            weekStart = WeekStart.fromStorage(prefs[Keys.weekStart]),
            orgDateLocale = DateLocalePreference.fromStorage(prefs[Keys.orgDateLocale]),
            uiDateLocale = DateLocalePreference.fromStorage(prefs[Keys.uiDateLocale]),
            agendaWidgetTransparency = prefs[Keys.agendaWidgetTransparency] ?: 0f,
            agendaWidgetDaysAhead = prefs[Keys.agendaWidgetDaysAhead] ?: GroveSettings.DEFAULT_AGENDA_WIDGET_DAYS_AHEAD,
            agendaWidgetShowFileName = prefs[Keys.agendaWidgetShowFileName] ?: false,
            agendaWidgetShowTags = prefs[Keys.agendaWidgetShowTags] ?: true,
            agendaWidgetShowPriority = prefs[Keys.agendaWidgetShowPriority] ?: true,
            agendaWidgetFontSize = FontSizePreference.fromStorage(prefs[Keys.agendaWidgetFontSize]),
            quickAddTargetFile = prefs[Keys.quickAddTargetFile],
            quickAddHeadingPath = prefs[Keys.quickAddHeadingPath] ?: "",
            expandedFolders = decodeFolderSet(prefs[Keys.expandedFolders]),
            notebooksTreeDefaultsApplied = prefs[Keys.notebooksTreeDefaultsApplied] ?: false,
            orgRoamFolder = prefs[Keys.orgRoamFolder],
            orgRoamDailiesDirectory = prefs[Keys.orgRoamDailiesDirectory],
            linkedNotesShowBacklinks = prefs[Keys.linkedNotesShowBacklinks] ?: false,
            linkedNotesShowSuggestions = prefs[Keys.linkedNotesShowSuggestions] ?: false,
            linkedNotesOpenWholeFile = prefs[Keys.linkedNotesOpenWholeFile] ?: true,
            attachPhotoSize = AttachPhotoSize.fromStorage(prefs[Keys.attachPhotoSize]),
            attachImageWidth = AttachImageWidth.fromStorage(prefs[Keys.attachImageWidth]),
            attachImageWidthPx = AttachImageWidth.clampPx(prefs[Keys.attachImageWidthPx] ?: AttachImageWidth.DEFAULT_PX),
            attachFolder = AttachFolder.sanitize(prefs[Keys.attachFolder]),
            attachAutoTag = AttachAutoTag.sanitize(prefs[Keys.attachAutoTag]),
        )

    /** `;`-joined directory paths; `;` can't appear in a path, `/` is the separator. */
    private fun decodeFolderSet(raw: String?): Set<String> =
        raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** `;`-joined token set (feature ids); tokens never contain `;`. */
    private fun decodeStringSet(raw: String?): Set<String> =
        raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    private fun decodeTime(raw: String?): LocalTime =
        raw?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: GroveSettings.DEFAULT_REMINDER_TIME

    private fun encodeTime(time: LocalTime): String = time.toString()

    /** Legacy per-type pin list decode; used only by [readPinnedItems]'s migration path. */
    private fun decodePinnedList(raw: String?): List<String> =
        raw?.split(';')?.filter { it.isNotEmpty() } ?: emptyList()

    private fun decodePinnedItems(raw: String?): List<PinnedItem> =
        raw?.split(';')?.mapNotNull { if (it.isEmpty()) null else PinnedItem.decode(it) } ?: emptyList()

    private fun encodePinnedItems(items: List<PinnedItem>): String =
        items.joinToString(";") { it.encode() }

    /**
     * The unified pin list, migrating the two legacy keys on the fly: if
     * [Keys.pinnedItems] has never been written, fold [Keys.pinnedNotebooks] +
     * [Keys.pinnedFolders] into one (folders first, matching the old strip order).
     */
    private fun readPinnedItems(prefs: Preferences): List<PinnedItem> {
        prefs[Keys.pinnedItems]?.let { return decodePinnedItems(it) }
        return PinnedItem.fromLegacy(
            decodePinnedList(prefs[Keys.pinnedNotebooks]),
            decodePinnedList(prefs[Keys.pinnedFolders]),
        )
    }

    /** Persist [items] as the sole pin list, purging the retired per-type keys. */
    private fun writePinnedItems(prefs: MutablePreferences, items: List<PinnedItem>) {
        prefs[Keys.pinnedItems] = encodePinnedItems(items)
        prefs.remove(Keys.pinnedNotebooks)
        prefs.remove(Keys.pinnedFolders)
    }

    private fun decodeModes(raw: String?): Map<String, String> =
        raw?.split(';')
            ?.mapNotNull { entry ->
                val eq = entry.lastIndexOf('=')
                if (eq <= 0) null else entry.substring(0, eq) to entry.substring(eq + 1)
            }
            ?.toMap()
            ?: emptyMap()

    private fun encodeModes(map: Map<String, String>): String =
        map.entries.joinToString(";") { "${it.key}=${it.value}" }

    /**
     * Bulk-write an imported settings document in one transaction. Leaves the
     * device-specific vault URI, onboarding flag, and Notebooks tree view state
     * ([expandedFolders] / [notebooksTreeDefaultsApplied]) alone: those don't
     * travel with an export (see [SettingsSerialization]).
     */
    suspend fun applyImported(s: GroveSettings) {
        editSettings { p ->
            writeThemeSelection(p, s.themeSelection)
            p[Keys.syncAppIconWithTheme] = s.syncAppIconWithTheme
            p[Keys.appFontSize] = s.appFontSize.storageKey
            p[Keys.readModeFontSize] = s.readModeFontSize.storageKey
            p[Keys.editModeFontSize] = s.editModeFontSize.storageKey
            p.remove(Keys.legacyFontSize)
            p[Keys.noteOpenMode] = s.defaultNoteOpenMode.storageKey
            p[Keys.syncMode] = s.syncMode.storageKey
            p[Keys.periodicSyncMinutes] = s.periodicSyncMinutes
            p[Keys.todoKeywords] = s.todoKeywords
            p[Keys.ignoreList] = s.ignoreList
            if (s.defaultPriority == null) p.remove(Keys.defaultPriority)
            else p[Keys.defaultPriority] = s.defaultPriority.toString()
            p[Keys.addIdToNewNotes] = s.addIdToNewNotes
            p[Keys.addCreatedToNewNotes] = s.addCreatedToNewNotes
            p[Keys.newNoteCursor] = s.newNoteCursor.storageKey
            p[Keys.autoSaveNotes] = s.autoSaveNotes
            p[Keys.capitalizeHeadings] = s.capitalizeHeadings
            p[Keys.highlightCurrentLine] = s.highlightCurrentLine
            p[Keys.showLineNumbers] = s.showLineNumbers
            p[Keys.notebookModes] = encodeModes(s.notebookModes)
            p[Keys.notebookColors] = encodeModes(s.notebookColors)
            p[Keys.folderColors] = encodeModes(s.folderColors)
            p.remove(Keys.notebookIcons)
            p[Keys.captureNotification] = s.captureNotification
            p[Keys.shareTargetFile] = s.shareTargetFile
            p[Keys.shareTargetHeadingPath] = s.shareTargetHeadingPath
            p[Keys.shareInsertPlacement] = s.shareInsertPlacement.storageKey
            p[Keys.fetchSharedLinkTitles] = s.fetchSharedLinkTitles
            p[Keys.showTagsInOutline] = s.showTagsInOutline
            p[Keys.showTimestampsInOutline] = s.showTimestampsInOutline
            p[Keys.showKeywordsInOutline] = s.showKeywordsInOutline
            writePinnedItems(p, s.pinnedItems)
            p[Keys.showPreface] = s.showPreface
            p[Keys.showPropertyDrawers] = s.showPropertyDrawers
            p[Keys.notebookDisplayNameMode] = s.notebookDisplayNameMode.storageKey
            p[Keys.showNotebookFileIcons] = s.showNotebookFileIcons
            p[Keys.flattenNotebookFolders] = s.flattenNotebookFolders
            p[Keys.notebooksDockLeft] = s.notebooksDockLeft.storageKey
            p[Keys.notebooksDockRight] = s.notebooksDockRight.storageKey
            p[Keys.remindersEnabled] = s.remindersEnabled
            p[Keys.morningBriefEnabled] = s.morningBriefEnabled
            p[Keys.notifyUntimedTasks] = s.notifyUntimedTasks
            p[Keys.defaultReminderTime] = encodeTime(s.defaultReminderTime)
            p[Keys.reminderLeadTime] = s.reminderLeadTime.storageKey
            p[Keys.agendaSwipeLeftAction] = s.agendaSwipeLeftAction.storageKey
            p[Keys.agendaSwipeRightAction] = s.agendaSwipeRightAction.storageKey
            p[Keys.agendaGroupingToday] = s.agendaGroupingToday.storageKey
            p[Keys.agendaGroupingUpcoming] = s.agendaGroupingUpcoming.storageKey
            p[Keys.agendaStateFilterToday] = s.agendaStateFilterToday.storageKey
            p[Keys.agendaStateFilterUpcoming] = s.agendaStateFilterUpcoming.storageKey
            p[Keys.agendaShowTags] = s.agendaShowTags
            p[Keys.agendaShowFile] = s.agendaShowFile
            p[Keys.agendaShowTimestamps] = s.agendaShowTimestamps
            p[Keys.agendaCalendarView] = s.agendaCalendarView.storageKey
            p[Keys.agendaCalendarWeekColumns] = s.agendaCalendarWeekColumns.storageKey
            p[Keys.agendaCalendarShowDone] = s.agendaCalendarShowDone
            p[Keys.agendaDeadlineWarningDays] = s.agendaDeadlineWarningDays
            p[Keys.weekStart] = s.weekStart.storageKey
            p[Keys.orgDateLocale] = s.orgDateLocale.storageKey
            p[Keys.uiDateLocale] = s.uiDateLocale.storageKey
            DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
            DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
            p[Keys.agendaWidgetTransparency] = s.agendaWidgetTransparency
            p[Keys.agendaWidgetDaysAhead] = s.agendaWidgetDaysAhead
            p[Keys.agendaWidgetShowFileName] = s.agendaWidgetShowFileName
            p[Keys.agendaWidgetShowTags] = s.agendaWidgetShowTags
            p[Keys.agendaWidgetShowPriority] = s.agendaWidgetShowPriority
            p[Keys.agendaWidgetFontSize] = s.agendaWidgetFontSize.storageKey
            if (s.quickAddTargetFile == null) p.remove(Keys.quickAddTargetFile)
            else p[Keys.quickAddTargetFile] = s.quickAddTargetFile
            p[Keys.quickAddHeadingPath] = s.quickAddHeadingPath
            p[Keys.autoArchiveDoneItems] = s.autoArchiveDoneItems
            if (s.autoArchiveFile == null) p.remove(Keys.autoArchiveFile)
            else p[Keys.autoArchiveFile] = s.autoArchiveFile
            p[Keys.autoArchiveHeadingPath] = s.autoArchiveHeadingPath
            p[Keys.clockOutWhenDone] = s.clockOutWhenDone
            p[Keys.discardZeroClocks] = s.discardZeroClocks
            p[Keys.clockNotification] = s.clockNotification
            if (s.clockInState == null) p.remove(Keys.clockInState) else p[Keys.clockInState] = s.clockInState
            if (s.clockOutState == null) p.remove(Keys.clockOutState) else p[Keys.clockOutState] = s.clockOutState
            p[Keys.clockCardPlacement] = s.clockCardPlacement.storageKey
            p.remove(Keys.showClockOnNotebooks)
            if (s.lastRefileFile == null) p.remove(Keys.lastRefileFile)
            else p[Keys.lastRefileFile] = s.lastRefileFile
            p[Keys.lastRefileHeadingPath] = s.lastRefileHeadingPath
            if (s.orgRoamFolder == null) p.remove(Keys.orgRoamFolder) else p[Keys.orgRoamFolder] = s.orgRoamFolder
            if (s.orgRoamDailiesDirectory == null) p.remove(Keys.orgRoamDailiesDirectory)
            else p[Keys.orgRoamDailiesDirectory] = s.orgRoamDailiesDirectory
            p[Keys.linkedNotesShowBacklinks] = s.linkedNotesShowBacklinks
            p[Keys.linkedNotesShowSuggestions] = s.linkedNotesShowSuggestions
            p[Keys.linkedNotesOpenWholeFile] = s.linkedNotesOpenWholeFile
            p[Keys.attachPhotoSize] = s.attachPhotoSize.storageKey
            p[Keys.attachImageWidth] = s.attachImageWidth.storageKey
            p[Keys.attachImageWidthPx] = AttachImageWidth.clampPx(s.attachImageWidthPx)
            p[Keys.attachFolder] = AttachFolder.sanitize(s.attachFolder)
            p[Keys.attachAutoTag] = AttachAutoTag.sanitize(s.attachAutoTag)
        }
    }

    /**
     * Always writes all three theme keys: a migrated install has none of them
     * yet, and writing one slot alone would leave the legacy key in charge.
     */
    suspend fun updateThemeSelection(transform: (ThemeSelection) -> ThemeSelection) {
        editSettings { writeThemeSelection(it, transform(readThemeSelection(it))) }
    }

    private fun readThemeSelection(prefs: Preferences): ThemeSelection =
        ThemeSelection.fromStorage(
            mode = prefs[Keys.themeMode],
            light = prefs[Keys.lightTheme],
            dark = prefs[Keys.darkTheme],
            legacyTheme = prefs[Keys.legacyTheme],
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
        )

    private fun writeThemeSelection(p: MutablePreferences, selection: ThemeSelection) {
        val s = selection.sanitized()
        p[Keys.themeMode] = s.mode.storageKey
        p[Keys.lightTheme] = s.light.storageKey
        p[Keys.darkTheme] = s.dark.storageKey
        // Keys.legacyTheme is left as-is: themeMode wins once present, and a
        // downgraded install still finds the theme it last had.
    }

    suspend fun setSyncAppIconWithTheme(enabled: Boolean) {
        editSettings { it[Keys.syncAppIconWithTheme] = enabled }
    }

    suspend fun setAppFontSize(fontSize: FontSizePreference) {
        editSettings { it[Keys.appFontSize] = fontSize.storageKey }
    }

    suspend fun setReadModeFontSize(fontSize: FontSizePreference) {
        editSettings { it[Keys.readModeFontSize] = fontSize.storageKey }
    }

    suspend fun setEditModeFontSize(fontSize: FontSizePreference) {
        editSettings { it[Keys.editModeFontSize] = fontSize.storageKey }
    }

    suspend fun setDefaultNoteOpenMode(mode: NoteOpenMode) {
        editSettings { it[Keys.noteOpenMode] = mode.storageKey }
    }

    suspend fun setNewNoteCursor(cursor: NewNoteCursor) {
        editSettings { it[Keys.newNoteCursor] = cursor.storageKey }
    }

    suspend fun setAutoSaveNotes(enabled: Boolean) {
        editSettings { it[Keys.autoSaveNotes] = enabled }
    }

    suspend fun setCapitalizeHeadings(enabled: Boolean) {
        editSettings { it[Keys.capitalizeHeadings] = enabled }
    }

    suspend fun setHighlightCurrentLine(enabled: Boolean) {
        editSettings { it[Keys.highlightCurrentLine] = enabled }
    }

    suspend fun setShowLineNumbers(enabled: Boolean) {
        editSettings { it[Keys.showLineNumbers] = enabled }
    }

    /**
     * [seenChangelogBuild], when given, is stamped in the *same* transaction as
     * [onboardingDone]. Onboarding completion is the one moment we want both flags
     * to flip together: the What's New check keys off `onboardingDone` becoming
     * true, and a fresh install has nothing "new" to report, so writing them
     * separately leaves a window where the check sees `onboardingDone == true` but
     * `lastSeenChangelogBuild == null` and wrongly pops the modal.
     */
    suspend fun setOnboardingDone(done: Boolean, seenChangelogBuild: Int? = null) {
        editSettings {
            // Pin the fresh-install default before flipping the flag: an unset
            // theme on an onboarded install reads as the legacy default instead.
            if (done && it[Keys.themeMode] == null && it[Keys.legacyTheme] == null) {
                writeThemeSelection(it, ThemeSelection.defaultFor(onboardingDone = false))
            }
            it[Keys.onboardingDone] = done
            if (seenChangelogBuild != null) it[Keys.lastSeenChangelogBuild] = seenChangelogBuild
        }
    }

    suspend fun setLastSeenChangelogBuild(build: Int) {
        editSettings { it[Keys.lastSeenChangelogBuild] = build }
    }

    suspend fun setExactAlarmAccessLastKnown(granted: Boolean) {
        editSettings { it[Keys.exactAlarmAccessLastKnown] = granted }
    }

    suspend fun markExactAlarmPromptHandled() {
        editSettings { it[Keys.exactAlarmPromptHandled] = true }
    }

    suspend fun markClockNotificationPermissionAsked() {
        editSettings { it[Keys.clockNotificationPermissionAsked] = true }
    }

    suspend fun markClockNotificationsOffHintShown() {
        editSettings { it[Keys.clockNotificationsOffHintShown] = true }
    }

    suspend fun markClockLiveUpdatesPromptShown() {
        editSettings { it[Keys.clockLiveUpdatesPromptShown] = true }
    }

    /**
     * Seed [GroveSettings.newBadgeBaseline] the first time the "NEW" badge framework
     * runs, then never touch it again. A fresh install has already stamped
     * [Keys.lastSeenChangelogBuild] with [currentBuild] during onboarding, so the
     * baseline lands on the current build and nothing is badged; an updating install
     * carries its older last-seen build, so features newer than that show a badge.
     * (A rare pre-[Keys.lastSeenChangelogBuild] install seeds to [currentBuild] and
     * misses this one release's badges — the same tradeoff the What's New check makes.)
     */
    suspend fun ensureNewBadgeBaseline(currentBuild: Int) {
        editSettings { prefs ->
            if (prefs[Keys.newBadgeBaseline] == null) {
                prefs[Keys.newBadgeBaseline] = prefs[Keys.lastSeenChangelogBuild] ?: currentBuild
            }
        }
    }

    /** Retire the badges for [ids] — the user has reached those features. */
    suspend fun markNewFeaturesSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        editSettings { prefs ->
            val merged = decodeStringSet(prefs[Keys.seenNewFeatures]) + ids
            prefs[Keys.seenNewFeatures] = merged.joinToString(";")
        }
    }

    /** Debug only: re-arm every NEW badge (clear the seen set, drop the baseline to 0). */
    suspend fun resetNewBadges() {
        editSettings { prefs ->
            prefs.remove(Keys.seenNewFeatures)
            prefs[Keys.newBadgeBaseline] = 0
        }
    }

    /** Put the vault in the folder at [uri]. A vault that is in a folder already keeps its ID. */
    suspend fun setVaultTreeUri(uri: String) {
        editSettings { prefs ->
            val current = VaultConfigCodec.decode(prefs[Keys.vaults]).firstOrNull()
            storeVault(prefs, VaultConfig.local(uri, previous = current))
        }
    }

    /** Makes [vault] the configured one, in place of whichever is. */
    suspend fun setVault(vault: VaultConfig) = editSettings { prefs -> storeVault(prefs, vault) }

    private fun storeVault(prefs: MutablePreferences, vault: VaultConfig) {
        prefs[Keys.vaults] = VaultConfigCodec.encode(listOf(vault))
        // For a vault on a server the last folder stays under the old key, where only a build from
        // before the vault list would find it.
        (vault.backend as? VaultBackend.Local)?.let { prefs[Keys.legacyVaultTreeUri] = it.treeUri }
    }

    /** Leaves the app without a vault, as before the first one was picked. */
    suspend fun clearVault() {
        editSettings { prefs ->
            prefs.remove(Keys.vaults)
            prefs.remove(Keys.legacyVaultTreeUri) // Else [VaultConfigMigration] would bring an old folder back.
        }
    }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        editSettings { it[Keys.autoBackupEnabled] = enabled }
    }

    /**
     * Point the automatic backup at [uri]. A different folder has never been written,
     * so the status and last-write hash reset: the next write is never skipped as unchanged.
     */
    suspend fun setAutoBackupTreeUri(uri: String?) {
        editSettings { prefs ->
            if (prefs[Keys.autoBackupTreeUri] == uri) return@editSettings
            if (uri == null) prefs.remove(Keys.autoBackupTreeUri) else prefs[Keys.autoBackupTreeUri] = uri
            prefs.remove(Keys.autoBackupLastSuccessAt)
            prefs.remove(Keys.autoBackupLastHash)
            prefs[Keys.autoBackupLastError] = false
        }
    }

    override suspend fun recordAutoBackupSuccess(treeUri: String, at: Long, hash: String) {
        editSettings { prefs ->
            // A write that finished after the user switched folders isn't this folder's status.
            if (prefs[Keys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[Keys.autoBackupLastSuccessAt] = at
            prefs[Keys.autoBackupLastHash] = hash
            prefs[Keys.autoBackupLastError] = false
        }
    }

    /** A failed write: show the error and forget the hash so the next attempt isn't skipped. */
    override suspend fun recordAutoBackupFailure(treeUri: String) {
        editSettings { prefs ->
            if (prefs[Keys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[Keys.autoBackupLastError] = true
            prefs.remove(Keys.autoBackupLastHash)
        }
    }

    suspend fun ackProviderWarning(uri: String) {
        editSettings { it[Keys.providerWarningAckedUri] = uri }
    }

    suspend fun dismissProviderBanner(uri: String) {
        editSettings { it[Keys.providerBannerDismissedUri] = uri }
    }

    suspend fun setSyncMode(mode: SyncMode) {
        editSettings { it[Keys.syncMode] = mode.storageKey }
    }

    suspend fun setPeriodicSyncMinutes(minutes: Int) {
        editSettings { it[Keys.periodicSyncMinutes] = minutes }
    }

    suspend fun setTodoKeywords(config: String) {
        editSettings { it[Keys.todoKeywords] = config }
    }

    suspend fun setIgnoreList(value: String) {
        editSettings { it[Keys.ignoreList] = value }
    }

    suspend fun markIgnoreListImportCheckDone() {
        editSettings { it[Keys.ignoreListImportCheckDone] = true }
    }

    /** Debug only (Settings › Developer): flip the one-time import-check flag back to re-trigger it. */
    suspend fun setIgnoreListImportCheckDone(value: Boolean) {
        editSettings { it[Keys.ignoreListImportCheckDone] = value }
    }

    suspend fun setIgnoreListImportedFromFile(value: Boolean) {
        editSettings { it[Keys.ignoreListImportedFromFile] = value }
    }

    suspend fun setIgnoreListLegacyFileEmpty(value: Boolean) {
        editSettings { it[Keys.ignoreListLegacyFileEmpty] = value }
    }

    /** Caches a sync's read of `.orgzlyignore`: its normalized [text], or null when the file is absent. */
    suspend fun setOrgzlyIgnoreCache(text: String?, readAt: Long) {
        editSettings { p ->
            if (text == null) p.remove(Keys.orgzlyIgnoreText) else p[Keys.orgzlyIgnoreText] = text
            p[Keys.orgzlyIgnoreReadAt] = readAt
        }
    }

    /**
     * Finishes the one-time live-`.orgzlyignore` migration in one edit: stores [ignoreList]
     * when non-null and marks the step done.
     */
    suspend fun completeIgnoreListLiveMigration(ignoreList: String?) {
        editSettings { p ->
            if (ignoreList != null) p[Keys.ignoreList] = ignoreList
            p[Keys.ignoreListLiveMigrationDone] = true
        }
    }

    /** Debug and tests: lets the live-`.orgzlyignore` migration run again. */
    suspend fun setIgnoreListLiveMigrationDone(value: Boolean) {
        editSettings { it[Keys.ignoreListLiveMigrationDone] = value }
    }

    suspend fun setDefaultPriority(priority: Char?) {
        editSettings {
            if (priority == null) it.remove(Keys.defaultPriority)
            else it[Keys.defaultPriority] = priority.toString()
        }
    }

    suspend fun setAddIdToNewNotes(enabled: Boolean) {
        editSettings { it[Keys.addIdToNewNotes] = enabled }
    }

    suspend fun setAddCreatedToNewNotes(enabled: Boolean) {
        editSettings { it[Keys.addCreatedToNewNotes] = enabled }
    }

    suspend fun setCaptureNotification(enabled: Boolean) {
        editSettings { it[Keys.captureNotification] = enabled }
    }

    suspend fun setShareTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.shareTargetFile] = fileName
            prefs[Keys.shareTargetHeadingPath] = headingPath.joinToString("/")
        }
    }

    suspend fun setShareInsertPlacement(placement: NotePlacement) {
        editSettings { it[Keys.shareInsertPlacement] = placement.storageKey }
    }

    suspend fun setFetchSharedLinkTitles(enabled: Boolean) {
        editSettings { it[Keys.fetchSharedLinkTitles] = enabled }
    }

    suspend fun setOutlineToggle(key: OutlineToggle, enabled: Boolean) {
        editSettings {
            it[
                when (key) {
                    OutlineToggle.TAGS -> Keys.showTagsInOutline
                    OutlineToggle.TIMESTAMPS -> Keys.showTimestampsInOutline
                    OutlineToggle.KEYWORDS -> Keys.showKeywordsInOutline
                }
            ] = enabled
        }
    }

    suspend fun setShowPreface(enabled: Boolean) {
        editSettings { it[Keys.showPreface] = enabled }
    }

    suspend fun setShowPropertyDrawers(enabled: Boolean) {
        editSettings { it[Keys.showPropertyDrawers] = enabled }
    }

    suspend fun setNotebookDisplayNameMode(mode: NotebookDisplayNameMode) {
        editSettings { it[Keys.notebookDisplayNameMode] = mode.storageKey }
    }

    suspend fun setShowNotebookFileIcons(enabled: Boolean) {
        editSettings { it[Keys.showNotebookFileIcons] = enabled }
    }

    suspend fun setFlattenNotebookFolders(enabled: Boolean) {
        editSettings { it[Keys.flattenNotebookFolders] = enabled }
    }

    suspend fun setNotebookSortKey(key: NotebookSortKey) {
        editSettings { it[Keys.notebookSortKey] = key.storageKey }
    }

    suspend fun setNotebooksDockLeft(action: DockAction) {
        editSettings { it[Keys.notebooksDockLeft] = action.storageKey }
    }

    suspend fun setNotebooksDockRight(action: DockAction) {
        editSettings { it[Keys.notebooksDockRight] = action.storageKey }
    }

    suspend fun setNotebookSortAscending(ascending: Boolean) {
        editSettings { it[Keys.notebookSortAscending] = ascending }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        editSettings { it[Keys.remindersEnabled] = enabled }
    }

    suspend fun setMorningBriefEnabled(enabled: Boolean) {
        editSettings { it[Keys.morningBriefEnabled] = enabled }
    }

    suspend fun setNotifyUntimedTasks(enabled: Boolean) {
        editSettings { it[Keys.notifyUntimedTasks] = enabled }
    }

    suspend fun setDefaultReminderTime(time: LocalTime) {
        editSettings { it[Keys.defaultReminderTime] = encodeTime(time) }
    }

    suspend fun setReminderLeadTime(leadTime: ReminderLeadTime) {
        editSettings { it[Keys.reminderLeadTime] = leadTime.storageKey }
    }

    suspend fun setAgendaSwipeLeftAction(action: AgendaSwipeAction) {
        editSettings { it[Keys.agendaSwipeLeftAction] = action.storageKey }
    }

    suspend fun setAgendaSwipeRightAction(action: AgendaSwipeAction) {
        editSettings { it[Keys.agendaSwipeRightAction] = action.storageKey }
    }

    suspend fun setAgendaGroupingToday(grouping: AgendaGrouping) {
        editSettings { it[Keys.agendaGroupingToday] = grouping.storageKey }
    }

    suspend fun setAgendaGroupingUpcoming(grouping: AgendaGrouping) {
        editSettings { it[Keys.agendaGroupingUpcoming] = grouping.storageKey }
    }

    suspend fun setAgendaStateFilterToday(filter: AgendaStateFilter) {
        editSettings { it[Keys.agendaStateFilterToday] = filter.storageKey }
    }

    suspend fun setAgendaStateFilterUpcoming(filter: AgendaStateFilter) {
        editSettings { it[Keys.agendaStateFilterUpcoming] = filter.storageKey }
    }

    suspend fun setAgendaShowTags(show: Boolean) {
        editSettings { it[Keys.agendaShowTags] = show }
    }

    suspend fun setAgendaShowFile(show: Boolean) {
        editSettings { it[Keys.agendaShowFile] = show }
    }

    suspend fun setAgendaShowTimestamps(show: Boolean) {
        editSettings { it[Keys.agendaShowTimestamps] = show }
    }

    suspend fun setAgendaCalendarView(view: AgendaCalendarView) {
        editSettings { it[Keys.agendaCalendarView] = view.storageKey }
    }

    suspend fun setAgendaCalendarWeekColumns(columns: AgendaCalendarWeekColumns) {
        editSettings { it[Keys.agendaCalendarWeekColumns] = columns.storageKey }
    }

    suspend fun setAgendaCalendarShowDone(show: Boolean) {
        editSettings { it[Keys.agendaCalendarShowDone] = show }
    }

    suspend fun setAgendaDeadlineWarningDays(days: Int) {
        editSettings {
            it[Keys.agendaDeadlineWarningDays] = days.coerceIn(0, GroveSettings.MAX_AGENDA_DEADLINE_WARNING_DAYS)
        }
    }

    suspend fun setWeekStart(weekStart: WeekStart) {
        editSettings { it[Keys.weekStart] = weekStart.storageKey }
    }

    suspend fun setOrgDateLocale(locale: DateLocalePreference) {
        DateLocales.orgOverride = locale.toLocaleOverride()
        editSettings { it[Keys.orgDateLocale] = locale.storageKey }
    }

    suspend fun setUiDateLocale(locale: DateLocalePreference) {
        DateLocales.uiOverride = locale.toLocaleOverride()
        editSettings { it[Keys.uiDateLocale] = locale.storageKey }
    }

    suspend fun setAgendaWidgetTransparency(transparency: Float) {
        editSettings { it[Keys.agendaWidgetTransparency] = transparency.coerceIn(0f, 1f) }
    }

    suspend fun setAgendaWidgetDaysAhead(days: Int) {
        editSettings { it[Keys.agendaWidgetDaysAhead] = days.coerceAtLeast(2) }
    }

    suspend fun setAgendaWidgetShowFileName(show: Boolean) {
        editSettings { it[Keys.agendaWidgetShowFileName] = show }
    }

    suspend fun setAgendaWidgetShowTags(show: Boolean) {
        editSettings { it[Keys.agendaWidgetShowTags] = show }
    }

    suspend fun setAgendaWidgetShowPriority(show: Boolean) {
        editSettings { it[Keys.agendaWidgetShowPriority] = show }
    }

    suspend fun setAgendaWidgetFontSize(fontSize: FontSizePreference) {
        editSettings { it[Keys.agendaWidgetFontSize] = fontSize.storageKey }
    }

    suspend fun setQuickAddTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.quickAddTargetFile] = fileName
            prefs[Keys.quickAddHeadingPath] = headingPath.joinToString("/")
        }
    }

    /** Replace the whole expanded-folder set (expand-all / collapse-all). */
    suspend fun setExpandedFolders(dirs: Set<String>) {
        editSettings { it[Keys.expandedFolders] = dirs.joinToString(";") }
    }

    /** First-open heuristic result: seed the expanded set and mark the pass done, in one write. */
    suspend fun applyNotebooksTreeDefaults(expanded: Set<String>) {
        editSettings {
            it[Keys.expandedFolders] = expanded.joinToString(";")
            it[Keys.notebooksTreeDefaultsApplied] = true
        }
    }

    suspend fun setLastRefileTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.lastRefileFile] = fileName
            prefs[Keys.lastRefileHeadingPath] = headingPath.joinToString("/")
        }
    }

    suspend fun setAttachPhotoSize(size: AttachPhotoSize) {
        dataStore.edit { it[Keys.attachPhotoSize] = size.storageKey }
    }

    suspend fun setAttachImageWidth(mode: AttachImageWidth) {
        dataStore.edit { it[Keys.attachImageWidth] = mode.storageKey }
    }

    suspend fun setAttachImageWidthPx(px: Int) {
        dataStore.edit { it[Keys.attachImageWidthPx] = AttachImageWidth.clampPx(px) }
    }

    /** Stores [folder] normalized; an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachFolder(folder: String) {
        val normalized = AttachFolder.normalize(folder) ?: return
        dataStore.edit { it[Keys.attachFolder] = normalized }
    }

    /** Stores [tag] trimmed (empty for no tag); an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachAutoTag(tag: String) {
        val normalized = AttachAutoTag.normalize(tag) ?: return
        dataStore.edit { it[Keys.attachAutoTag] = normalized }
    }

    /** [folder] is vault-relative, "" for the whole vault; null clears the choice. */
    suspend fun setOrgRoamFolder(folder: String?) {
        editSettings { if (folder == null) it.remove(Keys.orgRoamFolder) else it[Keys.orgRoamFolder] = folder.trim('/') }
    }

    /** Sets the Dailies location (relative to the folder; "" = the folder itself), or clears it with null. */
    suspend fun setOrgRoamDailiesDirectory(dir: String?) {
        editSettings {
            if (dir == null) it.remove(Keys.orgRoamDailiesDirectory)
            else it[Keys.orgRoamDailiesDirectory] = dir.trim().trim('/')
        }
    }

    /**
     * A confirmed change of the linked notes folder (design §6a): stores [folder] and
     * clears the Dailies location in one edit, so no reader ever sees the new folder
     * with the old location. Node template folders follow through the templates'
     * `foldersRelativeTo` marker (`TemplatesRepository.relativizeFolders`).
     */
    suspend fun changeOrgRoamFolder(folder: String) {
        editSettings {
            it[Keys.orgRoamFolder] = folder.trim('/')
            it.remove(Keys.orgRoamDailiesDirectory)
        }
    }

    suspend fun setLinkedNotesShowBacklinks(enabled: Boolean) {
        editSettings { it[Keys.linkedNotesShowBacklinks] = enabled }
    }

    suspend fun setLinkedNotesShowSuggestions(enabled: Boolean) {
        editSettings { it[Keys.linkedNotesShowSuggestions] = enabled }
    }

    suspend fun setLinkedNotesOpenWholeFile(enabled: Boolean) {
        editSettings { it[Keys.linkedNotesOpenWholeFile] = enabled }
    }

    suspend fun setAutoArchiveDoneItems(enabled: Boolean) {
        editSettings { it[Keys.autoArchiveDoneItems] = enabled }
    }

    suspend fun setClockOutWhenDone(enabled: Boolean) {
        editSettings { it[Keys.clockOutWhenDone] = enabled }
    }

    suspend fun setDiscardZeroClocks(enabled: Boolean) {
        editSettings { it[Keys.discardZeroClocks] = enabled }
    }

    suspend fun setClockNotification(enabled: Boolean) {
        editSettings { it[Keys.clockNotification] = enabled }
    }

    suspend fun setClockInState(keyword: String?) {
        editSettings { if (keyword == null) it.remove(Keys.clockInState) else it[Keys.clockInState] = keyword }
    }

    suspend fun setClockOutState(keyword: String?) {
        editSettings { if (keyword == null) it.remove(Keys.clockOutState) else it[Keys.clockOutState] = keyword }
    }

    suspend fun setClockCardPlacement(placement: ClockCardPlacement) {
        editSettings {
            it[Keys.clockCardPlacement] = placement.storageKey
            it.remove(Keys.showClockOnNotebooks)
        }
    }

    suspend fun setAutoArchiveLocation(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.autoArchiveFile] = fileName
            prefs[Keys.autoArchiveHeadingPath] = headingPath.joinToString("/")
        }
    }

    suspend fun setNotebookColor(fileName: String, colorKey: String) {
        editSettings { prefs ->
            val current = decodeModes(prefs[Keys.notebookColors]).toMutableMap()
            current[fileName] = colorKey
            prefs[Keys.notebookColors] = encodeModes(current)
            // Monogram icons replaced the glyph picker; drop any leftover glyph pick.
            prefs.remove(Keys.notebookIcons)
        }
    }

    private suspend fun editPinnedItems(mutate: (MutableList<PinnedItem>) -> Boolean) {
        editSettings { prefs ->
            val current = readPinnedItems(prefs).toMutableList()
            if (mutate(current)) writePinnedItems(prefs, current)
        }
    }

    suspend fun pinNotebook(fileName: String) = editPinnedItems { items ->
        val entry = PinnedItem(PinKind.FILE, fileName)
        if (entry in items) false else items.add(entry)
    }

    suspend fun unpinNotebook(fileName: String) = editPinnedItems { items ->
        items.remove(PinnedItem(PinKind.FILE, fileName))
    }

    /**
     * Swap two pins' positions in the strip order. Callers pass visible neighbours,
     * so stale pins (to a file or folder that no longer exists) keep their slots
     * and never absorb a Move up/down. No-op if either isn't pinned.
     */
    suspend fun swapPinnedItems(a: PinnedItem, b: PinnedItem) = editPinnedItems { items ->
        val i = items.indexOf(a)
        val j = items.indexOf(b)
        if (i < 0 || j < 0 || i == j) false
        else { items[i] = b; items[j] = a; true }
    }

    /** Keep the chosen monogram color and pin position attached to a notebook across renames. */
    suspend fun moveNotebookStyle(oldFileName: String, newFileName: String) {
        editSettings { prefs ->
            val colors = decodeModes(prefs[Keys.notebookColors]).toMutableMap()
            colors.remove(oldFileName)?.let { value ->
                colors[newFileName] = value
                prefs[Keys.notebookColors] = encodeModes(colors)
            }
            // Monogram icons replaced the glyph picker; drop any leftover glyph pick.
            prefs.remove(Keys.notebookIcons)
            val pinned = readPinnedItems(prefs).toMutableList()
            val pinIdx = pinned.indexOf(PinnedItem(PinKind.FILE, oldFileName))
            if (pinIdx >= 0) {
                pinned[pinIdx] = PinnedItem(PinKind.FILE, newFileName)
                writePinnedItems(prefs, pinned)
            }
        }
    }

    suspend fun setFolderColor(dir: String, colorKey: String) {
        editSettings { prefs ->
            val current = decodeModes(prefs[Keys.folderColors]).toMutableMap()
            current[dir] = colorKey
            prefs[Keys.folderColors] = encodeModes(current)
        }
    }

    suspend fun pinFolder(dir: String) = editPinnedItems { items ->
        val entry = PinnedItem(PinKind.FOLDER, dir)
        if (entry in items) false else items.add(entry)
    }

    suspend fun unpinFolder(dir: String) = editPinnedItems { items ->
        items.remove(PinnedItem(PinKind.FOLDER, dir))
    }

    /**
     * Move the icon colour and pin state of a folder (and every descendant file
     * and sub-folder) from [oldDir] to [newDir] when the folder is renamed. Keys
     * are re-based by prefix: `oldDir` itself and anything under `oldDir/`.
     */
    suspend fun renameFolderStyle(oldDir: String, newDir: String) {
        if (oldDir == newDir) return
        editSettings { prefs ->
            val oldPrefix = "$oldDir/"
            fun rebase(key: String): String? = when {
                key == oldDir -> newDir
                key.startsWith(oldPrefix) -> newDir + "/" + key.removePrefix(oldPrefix)
                else -> null
            }

            val folderColors = decodeModes(prefs[Keys.folderColors]).toMutableMap()
            reKeyByPrefix(folderColors, ::rebase)
            prefs[Keys.folderColors] = encodeModes(folderColors)

            val notebookColors = decodeModes(prefs[Keys.notebookColors]).toMutableMap()
            reKeyByPrefix(notebookColors, ::rebase)
            prefs[Keys.notebookColors] = encodeModes(notebookColors)

            // One unified list: re-base every pinned entry (file or folder) whose
            // path is oldDir or sits under it, keeping list order untouched.
            writePinnedItems(
                prefs,
                readPinnedItems(prefs).map { item ->
                    rebase(item.path)?.let { item.copy(path = it) } ?: item
                },
            )
        }
    }

    /** Drop the icon colour and pin state of [dir] and every descendant when the folder is deleted. */
    suspend fun deleteFolderStyle(dir: String) {
        editSettings { prefs ->
            val prefix = "$dir/"
            fun own(key: String) = key == dir || key.startsWith(prefix)

            val folderColors = decodeModes(prefs[Keys.folderColors]).filterKeys { !own(it) }
            prefs[Keys.folderColors] = encodeModes(folderColors)

            val notebookColors = decodeModes(prefs[Keys.notebookColors]).filterKeys { !own(it) }
            prefs[Keys.notebookColors] = encodeModes(notebookColors)

            writePinnedItems(prefs, readPinnedItems(prefs).filterNot { own(it.path) })
        }
    }

    /** Re-key a map in place: for every key [rebase] resolves, remove the old entry and re-add under the new key. */
    private fun reKeyByPrefix(map: MutableMap<String, String>, rebase: (String) -> String?) {
        val moves = map.keys.mapNotNull { old -> rebase(old)?.let { old to it } }
        moves.forEach { (old, new) -> map.remove(old)?.let { map[new] = it } }
    }
}
