package com.rrajath.grove.settings

import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TemplateSerializer
import com.rrajath.grove.data.FavoriteNote
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.search.SavedSearch
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

/**
 * Human-readable JSON backup of the user's preferences (PRD §11 settings).
 *
 * Pure Kotlin (no android imports), so the mapping is JVM-testable. Device- and
 * install-specific state (the SAF vault URI and the onboarding flag) is
 * deliberately left out: a folder grant can't travel to another device, so an
 * import keeps whatever folder the current install already points at.
 *
 * Since v17 the file also carries the capture templates, favorites and saved
 * searches (Quick Start overrides included). Each is optional: an older file
 * leaves that section out, and import then leaves the device's list alone.
 */
object SettingsSerialization {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun export(
        settings: GroveSettings,
        captureTemplates: List<CaptureTemplate>? = null,
        favorites: List<FavoriteNote>? = null,
        savedSearches: List<SavedSearch>? = null,
        /** The linked notes folder [captureTemplates]' node folders are relative to; null while they're vault paths. */
        captureTemplatesFoldersRelativeTo: String? = null,
    ): String = json.encodeToString(
        SettingsExport.serializer(),
        SettingsExport.fromSettings(settings).copy(
            captureTemplates = captureTemplates?.let(TemplateSerializer::toJsonArray),
            captureTemplatesFoldersRelativeTo = captureTemplatesFoldersRelativeTo.takeIf { captureTemplates != null },
            favorites = favorites,
            savedSearches = savedSearches,
        ),
    )

    /**
     * Parse a whole backup file: [Backup.settings] layered over [base] as in [import],
     * plus whichever list sections the file has (null when absent). Throws if [text]
     * isn't valid JSON for this schema, including a malformed list section.
     */
    fun parse(text: String, base: GroveSettings = GroveSettings()): Backup {
        val export = json.decodeFromString(SettingsExport.serializer(), text)
        return Backup(
            settings = export.applyTo(base),
            captureTemplates = export.captureTemplates?.let(TemplateSerializer::fromJsonArray),
            captureTemplatesFoldersRelativeTo = export.captureTemplatesFoldersRelativeTo.takeIf { export.captureTemplates != null },
            favorites = export.favorites,
            savedSearches = export.savedSearches,
        )
    }

    /**
     * Parse a previously exported document, layering its values over [base] so
     * the non-portable fields (vault folder, onboarding) survive untouched.
     * Throws if [text] isn't valid JSON for this schema.
     */
    fun import(text: String, base: GroveSettings = GroveSettings()): GroveSettings =
        json.decodeFromString(SettingsExport.serializer(), text).applyTo(base)
}

/** A parsed backup file; a null list means the file has no such section. */
data class Backup(
    val settings: GroveSettings,
    val captureTemplates: List<CaptureTemplate>?,
    val favorites: List<FavoriteNote>?,
    val savedSearches: List<SavedSearch>?,
    /**
     * The linked notes folder [captureTemplates]' Roam node folders are relative to
     * (`TemplatesRepository.foldersRelativeTo`), or null when they're vault paths.
     */
    val captureTemplatesFoldersRelativeTo: String? = null,
)

/** One checkbox in the import dialog: a part of a [Backup] that can be applied on its own. */
enum class BackupSection { SETTINGS, CAPTURE_TEMPLATES, FAVORITES, SAVED_SEARCHES }

/** The sections this backup can apply, in dialog order. Settings are always present. */
fun Backup.sections(): List<BackupSection> = buildList {
    add(BackupSection.SETTINGS)
    if (captureTemplates != null) add(BackupSection.CAPTURE_TEMPLATES)
    if (favorites != null) add(BackupSection.FAVORITES)
    if (savedSearches != null) add(BackupSection.SAVED_SEARCHES)
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SettingsExport(
    val version: Int = CURRENT_VERSION,
    /**
     * Pre-v11 single theme. Still written (as the theme the selection shows in
     * light/dark mode) so an older Bloom importing this file gets a sensible
     * theme; on import it's used only when [themeMode] is absent.
     */
    val theme: String = ThemePreference.LIGHT.storageKey,
    val themeMode: String? = null,
    val lightTheme: String? = null,
    val darkTheme: String? = null,
    val syncAppIconWithTheme: Boolean = false,
    /**
     * Retired app-wide font-size lever. Kept only so a pre-split export still
     * imports: its value seeds both [readModeFontSize] and [editModeFontSize] when
     * those are absent. Never written back out.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val fontSize: String? = null,
    val appFontSize: String = FontSizePreference.MEDIUM.storageKey,
    val readModeFontSize: String? = null,
    val editModeFontSize: String? = null,
    val defaultNoteOpenMode: String = NoteOpenMode.READ.storageKey,
    val syncMode: String = SyncMode.ON_OPEN_CLOSE.storageKey,
    val periodicSyncMinutes: Int = 30,
    val todoKeywords: String = GroveSettings.DEFAULT_TODO_KEYWORDS,
    val ignoreList: String = "",
    val defaultPriority: String? = null,
    val addIdToNewNotes: Boolean = false,
    val addCreatedToNewNotes: Boolean = true,
    val newNoteCursor: String = NewNoteCursor.BODY.storageKey,
    val autoSaveNotes: Boolean = true,
    val capitalizeHeadings: Boolean = true,
    val highlightCurrentLine: Boolean = true,
    val showLineNumbers: Boolean = false,
    val notebookModes: Map<String, String> = emptyMap(),
    val notebookColors: Map<String, String> = emptyMap(),
    val folderColors: Map<String, String> = emptyMap(),
    val captureNotification: Boolean = false,
    val shareTargetFile: String = GroveSettings.DEFAULT_SHARE_TARGET,
    val shareTargetHeadingPath: String = "",
    val shareInsertPlacement: String = NotePlacement.BOTTOM.storageKey,
    val fetchSharedLinkTitles: Boolean = true,
    val showTagsInOutline: Boolean = true,
    val showTimestampsInOutline: Boolean = true,
    val showKeywordsInOutline: Boolean = true,
    /**
     * Unified ordered pin list: `<tag><path>` tokens (`f`/`d` prefix, see
     * [PinnedItem]). [pinnedNotebooks] / [pinnedFolders] are kept alongside it,
     * written for older builds to read and read back when an older export (which
     * has no [pinnedItems]) is imported.
     */
    val pinnedItems: List<String> = emptyList(),
    val pinnedNotebooks: List<String> = emptyList(),
    val pinnedFolders: List<String> = emptyList(),
    val showPreface: Boolean = true,
    val showPropertyDrawers: Boolean = true,
    val notebookDisplayNameMode: String = NotebookDisplayNameMode.FILENAME.storageKey,
    val showNotebookFileIcons: Boolean = true,
    val flattenNotebookFolders: Boolean = false,
    val notebookSortKey: String = NotebookSortKey.ALPHABETICAL.storageKey,
    val notebookSortAscending: Boolean = true,
    /** v26. Unknown or absent values import as the slot's default. */
    val notebooksDockLeft: String = DockAction.DEFAULT_LEFT.storageKey,
    val notebooksDockRight: String = DockAction.DEFAULT_RIGHT.storageKey,
    val remindersEnabled: Boolean = true,
    val morningBriefEnabled: Boolean = true,
    val notifyUntimedTasks: Boolean = false,
    /** "HH:mm", e.g. "09:00". */
    val defaultReminderTime: String = "09:00",
    val reminderLeadTime: String = ReminderLeadTime.AT_TIME.storageKey,
    val agendaSwipeLeftAction: String = AgendaSwipeAction.MARK_DONE.storageKey,
    val agendaSwipeRightAction: String = AgendaSwipeAction.SET_SCHEDULED.storageKey,
    val agendaGroupingToday: String = AgendaGrouping.DATE.storageKey,
    val agendaGroupingUpcoming: String = AgendaGrouping.DATE.storageKey,
    val agendaStateFilterToday: String = AgendaStateFilter.Open.storageKey,
    val agendaStateFilterUpcoming: String = AgendaStateFilter.Open.storageKey,
    val agendaShowTags: Boolean = true,
    val agendaShowFile: Boolean = false,
    val agendaShowTimestamps: Boolean = false,
    val agendaCalendarView: String = AgendaCalendarView.MONTH.storageKey,
    val agendaCalendarWeekColumns: String = AgendaCalendarWeekColumns.FIVE.storageKey,
    val agendaCalendarShowDone: Boolean = false,
    val agendaDeadlineWarningDays: Int = GroveSettings.DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
    val weekStart: String = WeekStart.SYSTEM.storageKey,
    val orgDateLocale: String = DateLocalePreference.SYSTEM.storageKey,
    val uiDateLocale: String = DateLocalePreference.SYSTEM.storageKey,
    val agendaWidgetTransparency: Float = 0f,
    val agendaWidgetDaysAhead: Int = GroveSettings.DEFAULT_AGENDA_WIDGET_DAYS_AHEAD,
    val agendaWidgetShowFileName: Boolean = false,
    val agendaWidgetShowTags: Boolean = true,
    val agendaWidgetShowPriority: Boolean = true,
    val agendaWidgetFontSize: String = FontSizePreference.MEDIUM.storageKey,
    val quickAddTargetFile: String? = null,
    val quickAddHeadingPath: String = "",
    val autoArchiveDoneItems: Boolean = false,
    val autoArchiveFile: String? = null,
    val autoArchiveHeadingPath: String = "",
    val clockOutWhenDone: Boolean = true,
    val discardZeroClocks: Boolean = true,
    val clockNotification: Boolean = true,
    val clockInState: String? = null,
    val clockOutState: String? = null,
    /** v21+: a [ClockCardPlacement] storage key; null in older exports, which use [showClockOnNotebooks]. */
    val clockCardPlacement: String? = null,
    /** v20 only: the pre-placement toggle, mapped by [ClockCardPlacement.fromStorage]. Never written now. */
    val showClockOnNotebooks: Boolean? = null,
    val lastRefileFile: String? = null,
    val lastRefileHeadingPath: String = "",
    /**
     * v24 only: the removed Off / Org-roam system choice. Kept so v24 files decode; never
     * written and never read on import (the picked folder alone turns Linked Notes on).
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val linkedNotesSystem: String? = null,
    /** v24+: vault-relative, "" for the whole vault, null when not picked. */
    val orgRoamFolder: String? = null,
    /** Relative to [orgRoamFolder]; absent (null) = not set, "" = the folder itself. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val orgRoamDailiesDirectory: String? = null,
    val linkedNotesShowBacklinks: Boolean = false,
    val linkedNotesShowSuggestions: Boolean = false,
    val linkedNotesOpenWholeFile: Boolean = true,
    val attachPhotoSize: String = AttachPhotoSize.ORIGINAL.storageKey,
    val attachImageWidth: String = AttachImageWidth.FIT.storageKey,
    val attachImageWidthPx: Int = AttachImageWidth.DEFAULT_PX,
    val attachFolder: String = AttachFolder.DEFAULT,
    val attachAutoTag: String = AttachAutoTag.DEFAULT,
    // v17 list sections, null when absent (older files). Templates travel as raw JSON so
    // import runs them through TemplateSerializer's legacy migrations.
    val captureTemplates: JsonArray? = null,
    /** v24: the linked notes folder [captureTemplates]' node folders are relative to; absent = vault paths. */
    val captureTemplatesFoldersRelativeTo: String? = null,
    val favorites: List<FavoriteNote>? = null,
    val savedSearches: List<SavedSearch>? = null,
) {
    private fun themeSelection(): ThemeSelection =
        ThemeSelection.fromStorage(themeMode, lightTheme, darkTheme)
            ?: ThemeSelection.fromLegacy(ThemePreference.fromStorage(theme))

    /** Map back onto [base], using the enums' tolerant `fromStorage` fallbacks. */
    fun applyTo(base: GroveSettings): GroveSettings = base.copy(
        themeSelection = themeSelection(),
        syncAppIconWithTheme = syncAppIconWithTheme,
        appFontSize = FontSizePreference.fromStorage(appFontSize),
        // A pre-split export carries only `fontSize`; seed both new fields from it.
        readModeFontSize = FontSizePreference.fromStorage(readModeFontSize ?: fontSize),
        editModeFontSize = FontSizePreference.fromStorage(editModeFontSize ?: fontSize),
        defaultNoteOpenMode = NoteOpenMode.fromStorage(defaultNoteOpenMode),
        syncMode = SyncMode.fromStorage(syncMode),
        periodicSyncMinutes = periodicSyncMinutes,
        todoKeywords = todoKeywords,
        ignoreList = ignoreList,
        defaultPriority = defaultPriority?.firstOrNull(),
        addIdToNewNotes = addIdToNewNotes,
        addCreatedToNewNotes = addCreatedToNewNotes,
        newNoteCursor = NewNoteCursor.fromStorage(newNoteCursor),
        autoSaveNotes = autoSaveNotes,
        capitalizeHeadings = capitalizeHeadings,
        highlightCurrentLine = highlightCurrentLine,
        showLineNumbers = showLineNumbers,
        notebookModes = notebookModes,
        notebookColors = notebookColors,
        folderColors = folderColors,
        captureNotification = captureNotification,
        shareTargetFile = shareTargetFile,
        shareTargetHeadingPath = shareTargetHeadingPath,
        shareInsertPlacement = NotePlacement.fromStorage(shareInsertPlacement),
        fetchSharedLinkTitles = fetchSharedLinkTitles,
        showTagsInOutline = showTagsInOutline,
        showTimestampsInOutline = showTimestampsInOutline,
        showKeywordsInOutline = showKeywordsInOutline,
        pinnedItems = if (pinnedItems.isNotEmpty()) {
            pinnedItems.mapNotNull { PinnedItem.decode(it) }
        } else {
            PinnedItem.fromLegacy(pinnedNotebooks, pinnedFolders)
        },
        showPreface = showPreface,
        showPropertyDrawers = showPropertyDrawers,
        notebookDisplayNameMode = NotebookDisplayNameMode.fromStorage(notebookDisplayNameMode),
        showNotebookFileIcons = showNotebookFileIcons,
        flattenNotebookFolders = flattenNotebookFolders,
        notebookSortKey = NotebookSortKey.fromStorage(notebookSortKey),
        notebookSortAscending = notebookSortAscending,
        notebooksDockLeft = DockAction.fromStorage(notebooksDockLeft, DockAction.DEFAULT_LEFT),
        notebooksDockRight = DockAction.fromStorage(notebooksDockRight, DockAction.DEFAULT_RIGHT),
        remindersEnabled = remindersEnabled,
        morningBriefEnabled = morningBriefEnabled,
        notifyUntimedTasks = notifyUntimedTasks,
        defaultReminderTime = runCatching { java.time.LocalTime.parse(defaultReminderTime) }
            .getOrDefault(GroveSettings.DEFAULT_REMINDER_TIME),
        reminderLeadTime = ReminderLeadTime.fromStorage(reminderLeadTime),
        agendaSwipeLeftAction = AgendaSwipeAction.fromStorage(agendaSwipeLeftAction, AgendaSwipeAction.MARK_DONE),
        agendaSwipeRightAction = AgendaSwipeAction.fromStorage(agendaSwipeRightAction, AgendaSwipeAction.SET_SCHEDULED),
        agendaGroupingToday = AgendaGrouping.fromStorage(agendaGroupingToday),
        agendaGroupingUpcoming = AgendaGrouping.fromStorage(agendaGroupingUpcoming),
        agendaStateFilterToday = AgendaStateFilter.fromStorage(agendaStateFilterToday),
        agendaStateFilterUpcoming = AgendaStateFilter.fromStorage(agendaStateFilterUpcoming),
        agendaShowTags = agendaShowTags,
        agendaShowFile = agendaShowFile,
        agendaShowTimestamps = agendaShowTimestamps,
        agendaCalendarView = AgendaCalendarView.fromStorage(agendaCalendarView),
        agendaCalendarWeekColumns = AgendaCalendarWeekColumns.fromStorage(agendaCalendarWeekColumns),
        agendaCalendarShowDone = agendaCalendarShowDone,
        agendaDeadlineWarningDays = agendaDeadlineWarningDays.coerceIn(0, GroveSettings.MAX_AGENDA_DEADLINE_WARNING_DAYS),
        weekStart = WeekStart.fromStorage(weekStart),
        orgDateLocale = DateLocalePreference.fromStorage(orgDateLocale),
        uiDateLocale = DateLocalePreference.fromStorage(uiDateLocale),
        agendaWidgetTransparency = agendaWidgetTransparency.coerceIn(0f, 1f),
        agendaWidgetDaysAhead = agendaWidgetDaysAhead.coerceAtLeast(2),
        agendaWidgetShowFileName = agendaWidgetShowFileName,
        agendaWidgetShowTags = agendaWidgetShowTags,
        agendaWidgetShowPriority = agendaWidgetShowPriority,
        agendaWidgetFontSize = FontSizePreference.fromStorage(agendaWidgetFontSize),
        quickAddTargetFile = quickAddTargetFile,
        quickAddHeadingPath = quickAddHeadingPath,
        autoArchiveDoneItems = autoArchiveDoneItems,
        autoArchiveFile = autoArchiveFile,
        autoArchiveHeadingPath = autoArchiveHeadingPath,
        clockOutWhenDone = clockOutWhenDone,
        discardZeroClocks = discardZeroClocks,
        clockNotification = clockNotification,
        clockInState = clockInState,
        clockOutState = clockOutState,
        clockCardPlacement = ClockCardPlacement.fromStorage(clockCardPlacement, showClockOnNotebooks),
        lastRefileFile = lastRefileFile,
        lastRefileHeadingPath = lastRefileHeadingPath,
        orgRoamFolder = orgRoamFolder?.trim('/'),
        orgRoamDailiesDirectory = orgRoamDailiesDirectory?.trim()?.trim('/'),
        linkedNotesShowBacklinks = linkedNotesShowBacklinks,
        linkedNotesShowSuggestions = linkedNotesShowSuggestions,
        linkedNotesOpenWholeFile = linkedNotesOpenWholeFile,
        attachPhotoSize = AttachPhotoSize.fromStorage(attachPhotoSize),
        attachImageWidth = AttachImageWidth.fromStorage(attachImageWidth),
        attachImageWidthPx = AttachImageWidth.clampPx(attachImageWidthPx),
        attachFolder = AttachFolder.sanitize(attachFolder),
        attachAutoTag = AttachAutoTag.sanitize(attachAutoTag),
    )

    companion object {
        // v2: the single `fontSize` lever was split into `readModeFontSize` +
        // `editModeFontSize`. v1 exports still import (fontSize seeds both).
        // v3: added the app-wide `appFontSize` baseline. Additive — older exports
        // omit it and import as MEDIUM.
        // v4: added the widget-only agendaWidgetShow*/agendaWidgetFontSize levers.
        // Additive — older exports omit them and import at their defaults
        // (mirroring today's widget behavior).
        // v5: added agendaShowTimestamps. Additive — older exports omit it and
        // import at its default (off), matching today's behavior.
        // v6: added the Roam Features toggles (roamFeaturesEnabled/roamShowBacklinks/
        // roamShowSuggestions). Additive — older exports omit them and import at
        // their default (off, experimental features stay opt-in).
        // v7: added roamOpenWholeFile (Roam Features › open small files as one
        // note). Additive — older exports omit it and import at its default (off).
        // v8: added ignoreList (Settings § Notebooks). Additive — older exports
        // omit it and import at its default (empty list).
        // v9: added the Dailies fields (dailiesDirectory/dailiesFilenamePattern/
        // dailiesHeaderTemplate). Additive — older exports omit them and import
        // at their defaults (vault root, %<%Y-%m-%d>.org, the ID+title template).
        // dailiesFilenamePattern/dailiesHeaderTemplate were later dropped (the
        // first Dailies capture template owns them now); exports that still carry
        // them import fine because unknown keys are ignored.
        // v10: added the widget quick-add target (quickAddTargetFile/
        // quickAddHeadingPath). Additive: older exports omit them and import as
        // null/empty, which keeps quick-add following the share target.
        // v11: the single `theme` became themeMode/lightTheme/darkTheme. Older
        // exports carry only `theme`, which maps onto the matching mode + slot.
        // v12: added the Attachments settings (attachPhotoSize/attachImageWidth/
        // attachImageWidthPx). Additive: older exports omit them and import at
        // their defaults (Original, Fit column, 320 px). Unknown enum values fall
        // back to the default and the px value is clamped to 120..1200.
        // v13: added the attachment folder (attachFolder). Additive: older
        // exports omit it and import as data/; an invalid value also imports as data/.
        // v14: added the attachment tag (attachAutoTag). Additive: older exports
        // omit it and import as ATTACH; an invalid value also imports as ATTACH,
        // and an empty one stays empty (no tag).
        // v15: added the share target heading and placement (shareTargetHeadingPath/
        // shareInsertPlacement). Additive: older exports omit them and import as
        // the file's top level and bottom, the behavior before they existed.
        // v16: added highlightCurrentLine. Additive: older exports omit it and
        // import as on, the default.
        // v17: added the captureTemplates, favorites and savedSearches sections (Quick
        // Start card overrides live in savedSearches). Additive: older exports omit them
        // and import leaves those lists untouched; present ones replace the device's.
        // v18: added weekStart (Settings § Agenda). Additive: older exports omit
        // it and import as System default; an unknown value also imports as that.
        // v19: added showLineNumbers (Settings § Notes). Additive: older exports omit
        // it and import as off, the default.
        // v20: added the Clocking fields (clockOutWhenDone/discardZeroClocks/
        // clockNotification/clockInState/clockOutState/showClockOnNotebooks). Additive: older exports
        // omit them and import at their defaults.
        // v21: clockCardPlacement (none/notebooks/sidebar/both) replaces showClockOnNotebooks.
        // A v20 export's showClockOnNotebooks imports as both (true) or sidebar (false).
        // v22: added orgDateLocale (Settings § Notes) and uiDateLocale (Settings § Look and Feel).
        // Additive: older exports omit them and import as System default (phone's locale).
        // v23: added the Agenda Calendar tab fields (agendaCalendarView/agendaCalendarWeekColumns/
        // agendaCalendarShowDone). Additive: older exports omit them and import as Month,
        // 5 columns and done hidden; an unknown enum value also imports as its default.
        // v24: Roam Features became Linked Notes (linkedNotesSystem/orgRoamFolder/
        // orgRoamDailiesDirectory/linkedNotesShow*/linkedNotesOpenWholeFile). The roam*
        // and dailiesDirectory keys never shipped in a release, so they are dropped, not
        // migrated: older exports import with Linked Notes Off and no folder. Also added
        // captureTemplatesFoldersRelativeTo: the folder the templates' node folders are
        // relative to; absent means vault paths, which the first folder pick rewrites.
        // orgRoamDailiesDirectory is left out while not set ("" is the folder itself).
        // v25: linkedNotesSystem dropped; a picked orgRoamFolder alone turns Linked Notes on.
        // A v24 export's linkedNotesSystem is ignored, so one with "off" and a folder
        // imports with Linked Notes active.
        // v26: notebooksDockLeft / notebooksDockRight (Notebooks dock side buttons). An
        // unknown value imports as that slot's default; older builds ignore both keys.
        const val CURRENT_VERSION = 26

        fun fromSettings(s: GroveSettings): SettingsExport = SettingsExport(
            theme = s.themeSelection.let { if (it.mode == ThemeMode.DARK) it.dark else it.light }.storageKey,
            themeMode = s.themeSelection.mode.storageKey,
            lightTheme = s.themeSelection.light.storageKey,
            darkTheme = s.themeSelection.dark.storageKey,
            syncAppIconWithTheme = s.syncAppIconWithTheme,
            appFontSize = s.appFontSize.storageKey,
            readModeFontSize = s.readModeFontSize.storageKey,
            editModeFontSize = s.editModeFontSize.storageKey,
            defaultNoteOpenMode = s.defaultNoteOpenMode.storageKey,
            syncMode = s.syncMode.storageKey,
            periodicSyncMinutes = s.periodicSyncMinutes,
            todoKeywords = s.todoKeywords,
            ignoreList = s.ignoreList,
            defaultPriority = s.defaultPriority?.toString(),
            addIdToNewNotes = s.addIdToNewNotes,
            addCreatedToNewNotes = s.addCreatedToNewNotes,
            newNoteCursor = s.newNoteCursor.storageKey,
            autoSaveNotes = s.autoSaveNotes,
            capitalizeHeadings = s.capitalizeHeadings,
            highlightCurrentLine = s.highlightCurrentLine,
            showLineNumbers = s.showLineNumbers,
            notebookModes = s.notebookModes,
            notebookColors = s.notebookColors,
            folderColors = s.folderColors,
            captureNotification = s.captureNotification,
            shareTargetFile = s.shareTargetFile,
            shareTargetHeadingPath = s.shareTargetHeadingPath,
            shareInsertPlacement = s.shareInsertPlacement.storageKey,
            fetchSharedLinkTitles = s.fetchSharedLinkTitles,
            showTagsInOutline = s.showTagsInOutline,
            showTimestampsInOutline = s.showTimestampsInOutline,
            showKeywordsInOutline = s.showKeywordsInOutline,
            pinnedItems = s.pinnedItems.map { it.encode() },
            pinnedNotebooks = s.pinnedNotebooks,
            pinnedFolders = s.pinnedFolders,
            showPreface = s.showPreface,
            showPropertyDrawers = s.showPropertyDrawers,
            notebookDisplayNameMode = s.notebookDisplayNameMode.storageKey,
            showNotebookFileIcons = s.showNotebookFileIcons,
            flattenNotebookFolders = s.flattenNotebookFolders,
            notebookSortKey = s.notebookSortKey.storageKey,
            notebookSortAscending = s.notebookSortAscending,
            notebooksDockLeft = s.notebooksDockLeft.storageKey,
            notebooksDockRight = s.notebooksDockRight.storageKey,
            remindersEnabled = s.remindersEnabled,
            morningBriefEnabled = s.morningBriefEnabled,
            notifyUntimedTasks = s.notifyUntimedTasks,
            defaultReminderTime = s.defaultReminderTime.toString(),
            reminderLeadTime = s.reminderLeadTime.storageKey,
            agendaSwipeLeftAction = s.agendaSwipeLeftAction.storageKey,
            agendaSwipeRightAction = s.agendaSwipeRightAction.storageKey,
            agendaGroupingToday = s.agendaGroupingToday.storageKey,
            agendaGroupingUpcoming = s.agendaGroupingUpcoming.storageKey,
            agendaStateFilterToday = s.agendaStateFilterToday.storageKey,
            agendaStateFilterUpcoming = s.agendaStateFilterUpcoming.storageKey,
            agendaShowTags = s.agendaShowTags,
            agendaShowFile = s.agendaShowFile,
            agendaShowTimestamps = s.agendaShowTimestamps,
            agendaCalendarView = s.agendaCalendarView.storageKey,
            agendaCalendarWeekColumns = s.agendaCalendarWeekColumns.storageKey,
            agendaCalendarShowDone = s.agendaCalendarShowDone,
            agendaDeadlineWarningDays = s.agendaDeadlineWarningDays,
            weekStart = s.weekStart.storageKey,
            orgDateLocale = s.orgDateLocale.storageKey,
            uiDateLocale = s.uiDateLocale.storageKey,
            agendaWidgetTransparency = s.agendaWidgetTransparency,
            agendaWidgetDaysAhead = s.agendaWidgetDaysAhead,
            agendaWidgetShowFileName = s.agendaWidgetShowFileName,
            agendaWidgetShowTags = s.agendaWidgetShowTags,
            agendaWidgetShowPriority = s.agendaWidgetShowPriority,
            agendaWidgetFontSize = s.agendaWidgetFontSize.storageKey,
            quickAddTargetFile = s.quickAddTargetFile,
            quickAddHeadingPath = s.quickAddHeadingPath,
            autoArchiveDoneItems = s.autoArchiveDoneItems,
            autoArchiveFile = s.autoArchiveFile,
            autoArchiveHeadingPath = s.autoArchiveHeadingPath,
            clockOutWhenDone = s.clockOutWhenDone,
            discardZeroClocks = s.discardZeroClocks,
            clockNotification = s.clockNotification,
            clockInState = s.clockInState,
            clockOutState = s.clockOutState,
            clockCardPlacement = s.clockCardPlacement.storageKey,
            lastRefileFile = s.lastRefileFile,
            lastRefileHeadingPath = s.lastRefileHeadingPath,
            orgRoamFolder = s.orgRoamFolder,
            orgRoamDailiesDirectory = s.orgRoamDailiesDirectory,
            linkedNotesShowBacklinks = s.linkedNotesShowBacklinks,
            linkedNotesShowSuggestions = s.linkedNotesShowSuggestions,
            linkedNotesOpenWholeFile = s.linkedNotesOpenWholeFile,
            attachPhotoSize = s.attachPhotoSize.storageKey,
            attachImageWidth = s.attachImageWidth.storageKey,
            attachImageWidthPx = s.attachImageWidthPx,
            attachFolder = s.attachFolder,
            attachAutoTag = s.attachAutoTag,
        )
    }
}
