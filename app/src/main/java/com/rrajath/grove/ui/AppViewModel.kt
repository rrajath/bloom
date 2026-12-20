package com.rrajath.grove.ui

import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.FileWrite
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.ui.clock.ClockAction
import com.rrajath.grove.ui.clock.ClockActions
import com.rrajath.grove.ui.components.clock.LiveClock
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.vault.OutlineSnack
import com.rrajath.grove.data.FavoriteNote
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.reminders.ExactAlarmPrompt
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.AgendaCalendarWeekColumns
import com.rrajath.grove.settings.AgendaSwipeAction
import com.rrajath.grove.settings.ClockCardPlacement
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.DateLocalePreference
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.settings.NoteOpenMode
import com.rrajath.grove.settings.NotebookDisplayNameMode
import com.rrajath.grove.settings.OutlineToggle
import com.rrajath.grove.settings.ReminderLeadTime
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.settings.BackupSection
import com.rrajath.grove.settings.sections
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.settings.ThemeMode
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.newbadge.NewBadgeState
import com.rrajath.grove.ui.editor.LinkSearchItem
import com.rrajath.grove.ui.vault.RefileNotebook
import com.rrajath.grove.ui.vault.RefileUiState
import com.rrajath.grove.ui.vault.sortedFolderDirs
import com.rrajath.grove.ui.vault.loadRefileSearchIndex
import com.rrajath.grove.ui.vault.withSearchHit
import com.rrajath.grove.ui.vault.headlineAtLine
import com.rrajath.grove.vault.Vault
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import com.rrajath.grove.whatsnew.ChangelogParser
import com.rrajath.grove.whatsnew.ChangelogVersion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A just-saved Roam capture file, offering a "Visit file" snackbar action (~4.2s, like [com.rrajath.grove.ui.vault.OutlineSnack]). */
/** [ignored]: the ignore rules hide [filePath], so the message says it won't show in the app. */
data class CaptureSavedSnack(val filePath: String, val id: Long, val ignored: Boolean = false)

/**
 * The capture "Saved" snackbar's text: `Saved "name.org"`, plus the ignored sentence
 * ([com.rrajath.grove.ui.vault.IgnoredTarget]) when the file is ignored.
 */
fun captureSavedMessage(snack: CaptureSavedSnack): UiText {
    val normal = UiText.res(R.string.nav_capture_saved_file, snack.filePath.substringAfterLast('/'))
    return if (snack.ignored) com.rrajath.grove.ui.vault.IgnoredTarget.ignoredMessage(normal) else normal
}

class AppViewModel(
    private val settingsRepository: SettingsRepository,
    private val searchRepository: SearchRepository,
    private val favoritesRepository: FavoritesRepository,
    private val database: GroveDatabase,
    private val sync: SyncTrigger,
    private val vaultFlow: StateFlow<Vault?>,
    private val dispatchers: AppDispatchers,
    // Kept for the handful of Android Context APIs with no JVM stub: Toast,
    // asset streams, contentResolver, and getString.
    private val app: GroveApplication,
    private val clockService: ClockService,
    private val templatesRepository: com.rrajath.grove.capture.TemplatesRepository = app.templatesRepository,
    // The vault's store, for the attachment folder move offer; injectable for tests.
    private val attachStore: () -> com.rrajath.grove.vault.FileStore? = { app.fileStore.value },
    // Backup folder tree URI to its automatic-backup document URI (null when absent); injectable for tests.
    private val findAutoBackup: suspend (String) -> String? = { app.autoBackupWriter.find(it) },
    // AutoBackupManager.flush(force) and repairIfMissing(); injectable so tests stay off the app's DataStore.
    private val flushAutoBackup: suspend (Boolean) -> Unit = { app.autoBackupManager.flush(it) },
    private val repairAutoBackup: suspend () -> Unit = { app.autoBackupManager.repairIfMissing() },
    // Which files take part in linked notes; injectable for tests.
    linkedNotesScope: () -> StateFlow<com.rrajath.grove.linkednotes.LinkedNotesScope> = { app.linkedNotesScopeSource.scope },
) : ViewModel() {

    /** Linked notes scope state (Off, no folder, missing folder, active), for Settings § Linked Notes. */
    val linkedNotesScope: StateFlow<com.rrajath.grove.linkednotes.LinkedNotesScope> by lazy(linkedNotesScope)

    /** Node templates the first linked notes folder pick reset to the folder root; shown once, then dismissed. */
    val templateFolderResets: StateFlow<List<com.rrajath.grove.capture.TemplateFolderReset>> =
        templatesRepository.folderResetNotice
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun dismissTemplateFolderResets() = viewModelScope.launch { templatesRepository.dismissFolderResetNotice() }

    /** Open clocks, newest first: the sidebar card and the Notebooks banner show the first. */
    val runningClocks: StateFlow<List<RunningClock>> get() = clockService.running

    /**
     * The running clock with its heading's closed mode-line total, read from its
     * file each time the running clock changes, so the sidebar card and the
     * Notebooks banner can show `0:25:13 · 1:40`.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val liveClock: StateFlow<LiveClock?> = combine(
        clockService.running.map { it.firstOrNull() }.distinctUntilChanged(),
        vaultFlow,
    ) { clock, vault -> clock to vault }
        .distinctUntilChanged()
        .mapLatest { (clock, vault) ->
            clock?.let {
                val doc = withContext(dispatchers.io) {
                    runCatching { vault?.open(it.fileName) }.getOrNull()
                }
                LiveClock(it, ClockActions.runningClosedMinutes(doc, it.start))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var clockSnackId = 0L
    private val _clockSnack = MutableStateFlow<OutlineSnack?>(null)

    /** The sidebar card's and Notebooks banner's Clock out / Cancel message, with Undo. */
    val clockSnack: StateFlow<OutlineSnack?> = _clockSnack

    // What the shown clockSnack's Undo puts back.
    private var clockUndo: List<FileWrite> = emptyList()

    /** Clock out [clock] (sidebar card, Notebooks banner), then offer Undo. */
    fun clockOut(clock: RunningClock) = viewModelScope.launch {
        val result = clockService.clockOut(clock)
        val minutes = (result as? ClockResult.Done)?.writes
            ?.firstOrNull { it.fileName == clock.fileName }
            ?.let { ClockActions.loggedMinutes(it.doc, clock.start) }
        clockDone(ClockAction.OUT, result, minutes)
    }

    /** Cancel [clock] without logging it (sidebar card, Notebooks banner), then offer Undo. */
    fun cancelClock(clock: RunningClock) = viewModelScope.launch {
        clockDone(ClockAction.CANCEL, clockService.cancel(clock), null)
    }

    private fun clockDone(action: ClockAction, result: ClockResult, minutes: Int?) {
        clockUndo = (result as? ClockResult.Done)?.writes.orEmpty()
        ClockActions.message(action, result, minutes)?.let { showClockSnack(it, undoable = result is ClockResult.Done) }
    }

    /**
     * Put back the files the last clock out or cancel wrote, unless one changed
     * since (a sync, another edit): then nothing is written and the snack says so.
     */
    fun undoClock() {
        val writes = clockUndo
        clockUndo = emptyList()
        _clockSnack.value = null
        if (writes.isEmpty()) return
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            val restored = vault.withWriteLock {
                if (writes.any { vault.revision(it.fileName) != it.revisionAfter }) return@withWriteLock false
                writes.forEach {
                    vault.save(it.fileName, it.before)
                    sync.requestReindex(it.fileName, it.before, "clock undo")
                }
                true
            }
            if (!restored) ClockActions.message(ClockAction.OUT, ClockResult.NotFound)?.let { showClockSnack(it, undoable = false) }
        }
    }

    private fun showClockSnack(message: UiText, undoable: Boolean = true) {
        val snack = OutlineSnack(message, ++clockSnackId, undoable)
        _clockSnack.value = snack
        viewModelScope.launch {
            delay(4200)
            if (_clockSnack.value?.id == snack.id) {
                _clockSnack.value = null
                clockUndo = emptyList()
            }
        }
    }

    fun setClockOutWhenDone(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setClockOutWhenDone(enabled) }

    fun setDiscardZeroClocks(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setDiscardZeroClocks(enabled) }

    fun setClockNotification(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setClockNotification(enabled) }

    fun setClockInState(keyword: String?) =
        viewModelScope.launch { settingsRepository.setClockInState(keyword) }

    fun setClockOutState(keyword: String?) =
        viewModelScope.launch { settingsRepository.setClockOutState(keyword) }

    fun setClockCardPlacement(placement: ClockCardPlacement) =
        viewModelScope.launch { settingsRepository.setClockCardPlacement(placement) }

    /** Null until the DataStore emits, so the UI can gate on first load. */
    val settings: StateFlow<GroveSettings?> = settingsRepository.settings
        .map { it as GroveSettings? }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Existing vault directories, for the Dailies location field. */
    val directories: StateFlow<List<String>> = database.indexDao().notebookFileNamesFlow()
        .distinctUntilChanged()
        .map(::sortedFolderDirs)
        .flowOn(dispatchers.default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedSearches: StateFlow<List<SavedSearch>> = searchRepository.savedSearches
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteSavedSearch(id: String) =
        viewModelScope.launch { searchRepository.deleteSearch(id) }

    fun renameSavedSearch(id: String, name: String) =
        viewModelScope.launch { searchRepository.renameSearch(id, name) }

    fun moveSavedSearch(id: String, delta: Int) =
        viewModelScope.launch { searchRepository.moveSearch(id, delta) }

    val favorites: StateFlow<List<FavoriteNote>> = favoritesRepository.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // In-app renames/moves re-key favorites directly (NotebooksViewModel). This catches the
        // rest: a file renamed or moved outside the app (Emacs, then Syncthing) only shows up as
        // an index change, so whenever the indexed file set changes, re-point any favorite whose
        // file is gone at wherever its heading's stable id now lives. Also re-run when the
        // favorites themselves change: a backup import can bring favorites whose paths
        // come from another device's vault. Terminates: relocateMissing writes only when it
        // heals something, and a second pass over healed favorites changes nothing.
        viewModelScope.launch {
            combine(
                database.indexDao().notebooksFlow()
                    .map { list -> list.mapTo(HashSet()) { it.fileName } }
                    .distinctUntilChanged(),
                favoritesRepository.favorites.distinctUntilChanged(),
            ) { files, _ -> files }
                .collect { files ->
                    if (files.isEmpty()) return@collect
                    val dao = database.indexDao()
                    runCatching {
                        favoritesRepository.relocateMissing(files) { id ->
                            dao.noteLocationByOrgId(id) ?: dao.noteLocationByCustomId(id)
                        }
                    }
                }
        }
    }

    private var captureSavedSnackId = 0L
    private val _captureSavedSnack = MutableStateFlow<CaptureSavedSnack?>(null)

    /**
     * Held here (not in [com.rrajath.grove.ui.capture.CaptureViewModel]) because
     * it must outlive the capture screen: the capture route pops off the back
     * stack the moment it fires, so a screen-scoped ViewModel would already be
     * cleared by the time the snackbar needs to render over whatever's
     * revealed underneath.
     */
    val captureSavedSnack: StateFlow<CaptureSavedSnack?> = _captureSavedSnack

    fun showCaptureSavedSnack(filePath: String, ignored: Boolean = false) {
        val snack = CaptureSavedSnack(filePath, ++captureSavedSnackId, ignored)
        _captureSavedSnack.value = snack
        viewModelScope.launch {
            delay(4200)
            if (_captureSavedSnack.value?.id == snack.id) _captureSavedSnack.value = null
        }
    }

    fun dismissCaptureSavedSnack() {
        _captureSavedSnack.value = null
    }

    private val _clockNotificationsOff = MutableStateFlow(false)

    /** The one-time "Clock notifications are off" snackbar (see `ClockPermissionPrompt`) is up. */
    val clockNotificationsOff: StateFlow<Boolean> = _clockNotificationsOff

    fun showClockNotificationsOff() {
        _clockNotificationsOff.value = true
        viewModelScope.launch {
            delay(6000)
            _clockNotificationsOff.value = false
        }
    }

    fun dismissClockNotificationsOff() {
        _clockNotificationsOff.value = false
    }

    /**
     * @param customId the heading's existing or newly-written stable id — see
     *   [com.rrajath.grove.ui.vault.DocumentViewModel.ensureStableId], which the caller
     *   (the currently-open [com.rrajath.grove.ui.vault.DocumentViewModel]) must resolve
     *   first so this favorite can be found again by id instead of by raw line number
     *   (line numbers drift under external edits, which is this app's primary edit path).
     */
    fun addFavorite(fileName: String, lineIndex: Int, title: String, customId: String?) =
        viewModelScope.launch {
            favoritesRepository.addFavorite(FavoriteNote(fileName, lineIndex, title, customId))
        }

    fun removeFavorite(fileName: String, lineIndex: Int, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.removeFavorite(fileName, lineIndex, customId) }

    fun renameFavorite(fileName: String, lineIndex: Int, title: String, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.renameFavorite(fileName, lineIndex, title, customId) }

    fun moveFavorite(fileName: String, lineIndex: Int, delta: Int, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.moveFavorite(fileName, lineIndex, delta, customId) }

    fun setThemeMode(mode: ThemeMode) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(mode = mode) } }

    fun setLightTheme(theme: ThemePreference) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(light = theme) } }

    fun setDarkTheme(theme: ThemePreference) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(dark = theme) } }

    fun setSyncAppIconWithTheme(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setSyncAppIconWithTheme(enabled)
        if (enabled) toast(R.string.settings_app_icon_restart)
    }

    fun setAppFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setAppFontSize(fontSize) }

    fun setReadModeFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setReadModeFontSize(fontSize) }

    fun setEditModeFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setEditModeFontSize(fontSize) }

    fun setDefaultNoteOpenMode(mode: NoteOpenMode) =
        viewModelScope.launch { settingsRepository.setDefaultNoteOpenMode(mode) }

    fun setNewNoteCursor(cursor: com.rrajath.grove.settings.NewNoteCursor) =
        viewModelScope.launch { settingsRepository.setNewNoteCursor(cursor) }

    fun setAutoSaveNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAutoSaveNotes(enabled) }

    fun setCapitalizeHeadings(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setCapitalizeHeadings(enabled) }

    fun setHighlightCurrentLine(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setHighlightCurrentLine(enabled) }

    fun setShowLineNumbers(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowLineNumbers(enabled) }

    fun setShowNotebookFileIcons(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowNotebookFileIcons(enabled) }

    fun setFlattenNotebookFolders(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setFlattenNotebookFolders(enabled) }

    fun setNotebookSortKey(key: com.rrajath.grove.settings.NotebookSortKey) =
        viewModelScope.launch { settingsRepository.setNotebookSortKey(key) }

    fun setNotebooksDockLeft(action: com.rrajath.grove.settings.DockAction) =
        viewModelScope.launch { settingsRepository.setNotebooksDockLeft(action) }

    fun setNotebooksDockRight(action: com.rrajath.grove.settings.DockAction) =
        viewModelScope.launch { settingsRepository.setNotebooksDockRight(action) }

    fun setNotebookSortAscending(ascending: Boolean) =
        viewModelScope.launch { settingsRepository.setNotebookSortAscending(ascending) }

    fun completeOnboarding() = viewModelScope.launch {
        // A brand-new install has nothing "new" to report: stamp the current build as
        // already seen, in the same write that flips onboardingDone, so the What's New
        // modal never fires for someone who just onboarded (see setOnboardingDone).
        settingsRepository.setOnboardingDone(true, com.rrajath.grove.BuildConfig.VERSION_CODE)
    }

    private val _whatsNew = MutableStateFlow<List<ChangelogVersion>>(emptyList())
    val whatsNew: StateFlow<List<ChangelogVersion>> = _whatsNew

    /**
     * Loads CHANGELOG.md's bundled asset and shows whatever's new since the version last
     * recorded as seen. Call once onboarding is confirmed done (see [completeOnboarding]).
     */
    fun checkWhatsNew() = viewModelScope.launch(dispatchers.io) {
        val current = com.rrajath.grove.BuildConfig.VERSION_CODE
        // Read straight from the store rather than settings.value: this runs off a
        // recomposition triggered by onboardingDone flipping, and the cached
        // StateFlow value can still be a step behind the transaction that also
        // stamped lastSeenChangelogBuild on a fresh install.
        val lastSeen = settingsRepository.settings.first().lastSeenChangelogBuild
        if (lastSeen == current) return@launch
        val text = runCatching {
            app.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return@launch
        val entries = if (lastSeen == null) {
            // Existing install seeing this feature for the first time: no recorded baseline to
            // diff against, so show just the newest shipped version instead of the full history.
            ChangelogParser.parse(text)
                .filter { it.subsections.any { s -> s.items.isNotEmpty() } }
                .firstOrNull { it.versionCode != null }
                ?.let { listOf(it) } ?: emptyList()
        } else {
            ChangelogParser.entriesSince(text, lastSeen)
        }
        if (entries.isNotEmpty()) _whatsNew.value = entries
    }

    fun dismissWhatsNew() = markWhatsNewSeen()

    private val _exactAlarmPrompt = MutableStateFlow(false)
    /** The one-time "Get reminders on time" dialog; see [ExactAlarmPrompt] for when. */
    val exactAlarmPrompt: StateFlow<Boolean> = _exactAlarmPrompt

    /** Called on every ON_RESUME (and when What's New closes, so the two never stack). */
    fun checkExactAlarmPrompt() = viewModelScope.launch(dispatchers.io) {
        val s = settingsRepository.settings.first()
        _exactAlarmPrompt.value = ExactAlarmPrompt.shouldShow(
            onboardingDone = s.onboardingDone,
            promptHandled = s.exactAlarmPromptHandled,
            remindersEnabled = s.remindersEnabled,
            morningBriefEnabled = s.morningBriefEnabled,
            hasFutureReminder = database.reminderDao().futureCount(System.currentTimeMillis()) > 0,
            notificationsEnabled = NotificationManagerCompat.from(app).areNotificationsEnabled(),
            canScheduleExact = AlarmScheduler.canScheduleExactAlarms(app),
        )
    }

    /** "Allow": never ask again; the caller opens the system page (needs an Activity context). */
    fun onExactAlarmPromptAllow() {
        _exactAlarmPrompt.value = false
        viewModelScope.launch { settingsRepository.markExactAlarmPromptHandled() }
    }

    /** "Not now" (or back): never ask again, but say where to turn it on later. */
    fun onExactAlarmPromptNotNow() {
        _exactAlarmPrompt.value = false
        viewModelScope.launch {
            settingsRepository.markExactAlarmPromptHandled()
            toast(R.string.settings_exact_alarm_later_hint, duration = android.widget.Toast.LENGTH_LONG)
        }
    }

    /**
     * Full shipped-release history for Settings › About › What's New, loaded once from the
     * bundled CHANGELOG.md asset. Empty until [loadWhatsNewHistory] has run.
     */
    private val _whatsNewHistory = MutableStateFlow<List<ChangelogVersion>>(emptyList())
    val whatsNewHistory: StateFlow<List<ChangelogVersion>> = _whatsNewHistory

    fun loadWhatsNewHistory() = viewModelScope.launch(dispatchers.io) {
        if (_whatsNewHistory.value.isNotEmpty()) return@launch
        val text = runCatching {
            app.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return@launch
        _whatsNewHistory.value = ChangelogParser.shippedReleases(text)
    }

    /**
     * Records the current build as the last one whose changes the user has seen and clears any
     * pending launch-time modal. Called both when that modal is dismissed and when the What's
     * New screen is opened, so seeing it in one place suppresses it in the other.
     */
    fun markWhatsNewSeen() {
        _whatsNew.value = emptyList()
        viewModelScope.launch { settingsRepository.setLastSeenChangelogBuild(com.rrajath.grove.BuildConfig.VERSION_CODE) }
    }

    /** Which "NEW" feature badges are live (see `ui/newbadge`). */
    val newBadgeState: StateFlow<NewBadgeState> = settingsRepository.settings
        .map { NewBadgeState.from(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewBadgeState.EMPTY)

    /** Record the "was I here before this feature?" baseline on first run; a no-op after that. */
    fun ensureNewBadgeBaseline() = viewModelScope.launch {
        settingsRepository.ensureNewBadgeBaseline(com.rrajath.grove.BuildConfig.VERSION_CODE)
    }

    fun markNewFeaturesSeen(ids: List<String>) =
        viewModelScope.launch { settingsRepository.markNewFeaturesSeen(ids) }

    /** Debug menu (Settings › Developer): re-arm every NEW badge for testing. */
    fun resetNewBadges() = viewModelScope.launch { settingsRepository.resetNewBadges() }

    fun setVaultTreeUri(uri: String) =
        viewModelScope.launch { settingsRepository.setVaultTreeUri(uri) }

    /** "Use anyway" on the non-local folder warning: don't ask again for [uri]. */
    fun ackProviderWarning(uri: String) =
        viewModelScope.launch { settingsRepository.ackProviderWarning(uri) }

    fun setSyncMode(mode: SyncMode) =
        viewModelScope.launch { settingsRepository.setSyncMode(mode) }

    fun setPeriodicSyncMinutes(minutes: Int) =
        viewModelScope.launch { settingsRepository.setPeriodicSyncMinutes(minutes) }

    /**
     * Also the target of Settings > Notes' always-visible "Apply (re-indexes all
     * notebooks)" action, so it forces a rebuild even when [config] is unchanged
     * from the persisted value: the DataStore-diff collector in
     * [GroveApplication] that reindexes on an actual keyword-config change
     * wouldn't otherwise fire for a no-op write.
     */
    fun setTodoKeywords(config: String) = viewModelScope.launch {
        settingsRepository.setTodoKeywords(config)
        sync.clearAndResync("todo keywords applied")
    }

    fun setIgnoreList(value: String) = viewModelScope.launch {
        settingsRepository.setIgnoreList(value)
        sync.clearAndResync("ignore list applied")
    }

    fun setDefaultPriority(priority: Char?) =
        viewModelScope.launch { settingsRepository.setDefaultPriority(priority) }

    fun setAddIdToNewNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAddIdToNewNotes(enabled) }

    fun setAddCreatedToNewNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAddCreatedToNewNotes(enabled) }

    fun setCaptureNotification(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setCaptureNotification(enabled) }

    fun setShareInsertPlacement(placement: NotePlacement) =
        viewModelScope.launch { settingsRepository.setShareInsertPlacement(placement) }

    fun setFetchSharedLinkTitles(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setFetchSharedLinkTitles(enabled) }

    private suspend fun toast(
        message: String,
        duration: Int = android.widget.Toast.LENGTH_SHORT,
    ) = withContext(dispatchers.main) {
        android.widget.Toast.makeText(app, message, duration).show()
    }

    private suspend fun toast(
        @StringRes id: Int,
        vararg args: Any,
        duration: Int = android.widget.Toast.LENGTH_SHORT,
    ) = toast(app.getString(id, *args), duration)

    fun setOutlineToggle(toggle: OutlineToggle, enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setOutlineToggle(toggle, enabled) }

    fun setShowPreface(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowPreface(enabled) }

    fun setShowPropertyDrawers(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowPropertyDrawers(enabled) }

    fun setNotebookDisplayNameMode(mode: NotebookDisplayNameMode) =
        viewModelScope.launch { settingsRepository.setNotebookDisplayNameMode(mode) }

    fun setAutoArchiveDoneItems(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAutoArchiveDoneItems(enabled) }

    fun setOrgRoamFolder(folder: String?) =
        viewModelScope.launch { settingsRepository.setOrgRoamFolder(folder) }

    /** A confirmed folder change: the new folder and a cleared Dailies location in one settings edit. */
    fun changeOrgRoamFolder(folder: String) =
        viewModelScope.launch { settingsRepository.changeOrgRoamFolder(folder) }

    fun setLinkedNotesShowBacklinks(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setLinkedNotesShowBacklinks(enabled) }

    fun setLinkedNotesShowSuggestions(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setLinkedNotesShowSuggestions(enabled) }

    fun setAttachPhotoSize(size: com.rrajath.grove.settings.AttachPhotoSize) =
        viewModelScope.launch { settingsRepository.setAttachPhotoSize(size) }

    fun setAttachImageWidth(mode: com.rrajath.grove.settings.AttachImageWidth) =
        viewModelScope.launch { settingsRepository.setAttachImageWidth(mode) }

    fun setAttachImageWidthPx(px: Int) =
        viewModelScope.launch { settingsRepository.setAttachImageWidthPx(px) }

    /** An offer to move attachment folders next to notes into a new vault-root folder (Settings › Attachments). */
    data class AttachFolderMove(
        val from: String,
        val to: String,
        val found: com.rrajath.grove.attach.PerNoteRoots,
        val moving: Boolean = false,
    )

    private val _attachFolderMove = MutableStateFlow<AttachFolderMove?>(null)
    val attachFolderMove: StateFlow<AttachFolderMove?> = _attachFolderMove

    /**
     * Stores the attachment folder. Switching from a folder next to each note
     * (`attach/`) to a vault-root one (`/attach/`) then looks for attachment
     * folders the old setting left next to notes and, when there are any,
     * offers to move them ([attachFolderMove]).
     */
    fun setAttachFolder(folder: String) = viewModelScope.launch {
        val old = settingsRepository.settings.first().attachFolder
        settingsRepository.setAttachFolder(folder)
        val oldConfig = com.rrajath.grove.attach.AttachConfig.forFolder(old)
        val newConfig = com.rrajath.grove.attach.AttachConfig.forFolder(folder)
        if (oldConfig.isVaultRoot || !newConfig.isVaultRoot) return@launch
        val store = attachStore() ?: return@launch
        val found = withContext(dispatchers.io) {
            runCatching {
                // Scan with the old folder; scanning and merging need no ID index.
                com.rrajath.grove.attach.AttachmentLifecycle(store, com.rrajath.grove.attach.IdHolders.None, oldConfig)
                    .perNoteRoots(exclude = newConfig.rootFor(""))
            }.getOrNull()
        }
        if (found != null && !found.isEmpty) _attachFolderMove.value = AttachFolderMove(old, folder, found)
    }

    /** Moves the folders [attachFolderMove] found into the vault-root folder, then toasts how it went. */
    fun moveAttachFolder() {
        val offer = _attachFolderMove.value?.takeIf { !it.moving } ?: return
        _attachFolderMove.value = offer.copy(moving = true)
        viewModelScope.launch {
            val dest = com.rrajath.grove.attach.AttachConfig.forFolder(offer.to).rootFor("")
            val result = withContext(dispatchers.io) {
                runCatching {
                    val lifecycle = app.attachmentLifecycle()
                        ?: attachStore()?.let {
                            com.rrajath.grove.attach.AttachmentLifecycle(
                                it, com.rrajath.grove.attach.IdHolders.None, com.rrajath.grove.attach.AttachConfig.forFolder(offer.to),
                            )
                        }
                    lifecycle?.mergeRootsInto(offer.found.roots, dest)
                }.getOrNull()
            }
            _attachFolderMove.value = null
            when {
                result == null -> toast(R.string.settings_attach_move_failed, duration = android.widget.Toast.LENGTH_LONG)
                result.notMoved == 0 -> toast(R.string.settings_attach_move_done, offer.to)
                else -> toast(
                    app.resources.getQuantityString(R.plurals.settings_attach_move_partial, result.notMoved, result.notMoved, offer.to),
                    duration = android.widget.Toast.LENGTH_LONG,
                )
            }
            sync.requestSync("attachments moved")
        }
    }

    /** Leaves the folders [attachFolderMove] found where they are. Ignored while the move runs. */
    fun keepAttachFolder() {
        if (_attachFolderMove.value?.moving == true) return
        _attachFolderMove.value = null
    }

    fun setAttachAutoTag(tag: String) =
        viewModelScope.launch { settingsRepository.setAttachAutoTag(tag) }

    fun setLinkedNotesOpenWholeFile(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setLinkedNotesOpenWholeFile(enabled) }

    fun setOrgRoamDailiesDirectory(dir: String?) =
        viewModelScope.launch { settingsRepository.setOrgRoamDailiesDirectory(dir) }


    // --- location picker (Settings § Notes' archive location, Settings § Widget's
    // quick-add target): same drill-down flow as RefileSheet, just picking a
    // default destination instead of moving an actual note. ---

    /** Which setting a confirmed [locationPicker] pick is saved to. */
    enum class LocationPickerPurpose { ARCHIVE, QUICK_ADD, SHARE }

    private val _locationPicker = MutableStateFlow<RefileUiState?>(null)
    val locationPicker: StateFlow<RefileUiState?> = _locationPicker
    private var locationPickerPurpose = LocationPickerPurpose.ARCHIVE

    fun startArchiveLocationPick() = startLocationPick(LocationPickerPurpose.ARCHIVE)

    fun startQuickAddTargetPick() = startLocationPick(LocationPickerPurpose.QUICK_ADD)

    fun startShareTargetPick() = startLocationPick(LocationPickerPurpose.SHARE)

    private fun startLocationPick(purpose: LocationPickerPurpose) {
        locationPickerPurpose = purpose
        _locationPicker.value = RefileUiState(sourceLine = -1)
        viewModelScope.launch {
            // From the Room index, not vault.notebooks() (which re-parses every
            // .org file); fileName + noteCount are columns on NotebookEntity.
            val notebooks = database.indexDao().notebooks()
                .sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            _locationPicker.value = _locationPicker.value?.copy(notebooks = notebooks)
        }
        viewModelScope.launch {
            val searchIndex = loadRefileSearchIndex(database.headingOutlines)
            _locationPicker.value = _locationPicker.value?.copy(searchIndex = searchIndex)
        }
    }

    /** A tap on a live-search result: same picker state as picking it in the drill-down (no exclusions here). */
    suspend fun locationSelectSearchResult(item: LinkSearchItem): Boolean {
        if (_locationPicker.value == null) return false
        val doc = vaultFlow.value?.open(item.fileName)
        if (doc == null) {
            toast(R.string.location_open_failed, item.fileName.removeSuffix(".org"))
            return false
        }
        val picker = _locationPicker.value ?: return false
        val next = picker.withSearchHit(item, doc, excluded = emptyList())
        if (next == null) {
            toast(app.getString(R.string.refile_search_stale_heading))
            return false
        }
        _locationPicker.value = next
        return true
    }

    fun locationPickNotebook(fileName: String) {
        viewModelScope.launch {
            val doc = vaultFlow.value?.open(fileName)
            if (doc == null) {
                toast(R.string.location_open_failed, fileName.removeSuffix(".org"))
                return@launch
            }
            _locationPicker.value =
                _locationPicker.value?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf())
        }
    }

    /**
     * The picker's "New file…": creates [name] (a vault-relative path; `.org` is
     * appended when missing) and opens it in the picker, ready to confirm or to
     * pick a heading in once it has one.
     */
    fun locationCreateFile(name: String) {
        val vault = vaultFlow.value ?: return
        val trimmed = name.trim()
        val fileName = if (trimmed.endsWith(".org")) trimmed else "$trimmed.org"
        viewModelScope.launch {
            if (!vault.withWriteLock { vault.createNotebook(fileName) }) {
                toast(R.string.location_notebook_exists)
                return@launch
            }
            sync.requestSync("notebook created")
            _locationPicker.value = _locationPicker.value?.let { picker ->
                picker.copy(
                    notebooks = (picker.notebooks.orEmpty() + RefileNotebook(fileName, 0))
                        .sortedBy { it.fileName }
                        .toImmutableList(),
                )
            }
            locationPickNotebook(fileName)
        }
    }

    fun locationDrillInto(line: Int) {
        _locationPicker.value =
            _locationPicker.value?.let { it.copy(path = (it.path + line).toImmutableList()) }
    }

    fun locationBack() {
        _locationPicker.value = _locationPicker.value?.let {
            if (it.path.isNotEmpty()) it.copy(path = it.path.dropLast(1).toImmutableList())
            else it.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun locationCancel() {
        _locationPicker.value = null
    }

    fun locationConfirm() {
        val picker = _locationPicker.value ?: return
        val fileName = picker.pickedFile ?: return
        val headingPath = picker.path.mapNotNull { picker.pickedDoc?.headlineAtLine(it)?.title }
        _locationPicker.value = null
        viewModelScope.launch {
            when (locationPickerPurpose) {
                LocationPickerPurpose.ARCHIVE -> settingsRepository.setAutoArchiveLocation(fileName, headingPath)
                LocationPickerPurpose.QUICK_ADD -> settingsRepository.setQuickAddTarget(fileName, headingPath)
                LocationPickerPurpose.SHARE -> settingsRepository.setShareTarget(fileName, headingPath)
            }
        }
    }

    fun setRemindersEnabled(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setRemindersEnabled(enabled) }

    fun setMorningBriefEnabled(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setMorningBriefEnabled(enabled) }

    fun setNotifyUntimedTasks(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setNotifyUntimedTasks(enabled) }

    fun setDefaultReminderTime(time: java.time.LocalTime) =
        viewModelScope.launch { settingsRepository.setDefaultReminderTime(time) }

    fun setReminderLeadTime(leadTime: ReminderLeadTime) =
        viewModelScope.launch { settingsRepository.setReminderLeadTime(leadTime) }

    fun setAgendaSwipeLeftAction(action: AgendaSwipeAction) =
        viewModelScope.launch { settingsRepository.setAgendaSwipeLeftAction(action) }

    fun setAgendaSwipeRightAction(action: AgendaSwipeAction) =
        viewModelScope.launch { settingsRepository.setAgendaSwipeRightAction(action) }

    fun setAgendaWidgetTransparency(transparency: Float) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetTransparency(transparency) }

    fun setAgendaDeadlineWarningDays(days: Int) =
        viewModelScope.launch { settingsRepository.setAgendaDeadlineWarningDays(days) }

    fun setWeekStart(weekStart: WeekStart) =
        viewModelScope.launch { settingsRepository.setWeekStart(weekStart) }

    fun setOrgDateLocale(locale: DateLocalePreference) =
        viewModelScope.launch { settingsRepository.setOrgDateLocale(locale) }

    fun setUiDateLocale(locale: DateLocalePreference) =
        viewModelScope.launch { settingsRepository.setUiDateLocale(locale) }

    fun setAgendaCalendarWeekColumns(columns: AgendaCalendarWeekColumns) =
        viewModelScope.launch { settingsRepository.setAgendaCalendarWeekColumns(columns) }

    fun setAgendaCalendarShowDone(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaCalendarShowDone(show) }

    fun setAgendaWidgetDaysAhead(days: Int) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetDaysAhead(days) }

    fun setAgendaWidgetShowFileName(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowFileName(show) }

    fun setAgendaWidgetShowTags(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowTags(show) }

    fun setAgendaWidgetShowPriority(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowPriority(show) }

    fun setAgendaWidgetFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetFontSize(fontSize) }

    /** Write the current preferences, capture templates, favorites and saved searches
     *  as a JSON document to the user-picked [uri]. */
    fun exportSettings(uri: android.net.Uri) = viewModelScope.launch {
        val text = SettingsSerialization.export(
            settings = settingsRepository.settings.first(),
            captureTemplates = templatesRepository.templates.first(),
            favorites = favoritesRepository.favorites.first(),
            savedSearches = searchRepository.savedSearches.first(),
            captureTemplatesFoldersRelativeTo = templatesRepository.foldersRelativeTo(),
        )
        val ok = withContext(dispatchers.io) {
            runCatching {
                app.contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("no output stream")
            }.isSuccess
        }
        toast(if (ok) R.string.settings_backup_exported else R.string.settings_backup_write_failed)
    }

    /** Bumped to re-check whether the automatic-backup file exists (Backup screen entry). */
    private val autoBackupRefresh = MutableStateFlow(0)

    /** Settings > Backup's automatic-backup state; the file check runs only while the screen collects it. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val autoBackup: StateFlow<com.rrajath.grove.ui.screens.settings.AutoBackupUiState> =
        settingsRepository.settings
            .map { s -> com.rrajath.grove.ui.screens.settings.AutoBackupUiState(
                enabled = s.autoBackupEnabled,
                treeUri = s.autoBackupTreeUri,
                lastSuccessAt = s.autoBackupLastSuccessAt,
                error = s.autoBackupLastError,
            ) }
            .distinctUntilChanged()
            .let { states -> combine(states, autoBackupRefresh) { state, _ -> state } }
            .mapLatest { state ->
                val exists = state.treeUri != null && withContext(dispatchers.io) {
                    runCatching { findAutoBackup(state.treeUri) != null }.getOrDefault(false)
                }
                // Written before but gone now (deleted in a file manager): write it again.
                if (!exists && state.enabled && state.lastSuccessAt != null) {
                    viewModelScope.launch { repairAutoBackup() }
                }
                state.copy(fileExists = exists)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.rrajath.grove.ui.screens.settings.AutoBackupUiState())

    fun refreshAutoBackupFile() {
        autoBackupRefresh.value++
    }

    /**
     * A folder holding a backup that doesn't match this device, waiting on the
     * Restore / Replace / Cancel dialog. Nothing is written there until the user picks.
     */
    private val _autoBackupConflict = MutableStateFlow<String?>(null)
    val autoBackupConflict: StateFlow<String?> = _autoBackupConflict

    /** The folder a Restore from [autoBackupConflict] adopts once its import is confirmed. */
    private var adoptAfterImport: String? = null

    /**
     * Toggle the automatic backup; turning it on writes at once so the status confirms it,
     * unless the remembered folder holds a different backup (then ask first).
     */
    fun setAutoBackupEnabled(enabled: Boolean) = viewModelScope.launch {
        if (enabled) {
            val tree = settingsRepository.current().autoBackupTreeUri
            if (tree != null && existingBackupDiffers(tree)) {
                _autoBackupConflict.value = tree
                return@launch
            }
        }
        settingsRepository.setAutoBackupEnabled(enabled)
        if (enabled) flushAutoBackup(false)
    }

    /**
     * The user picked [uri] (grant already persisted). A folder already holding a
     * different backup asks Restore / Replace first; otherwise adopt it and write at once.
     */
    fun pickAutoBackupFolder(uri: String) = viewModelScope.launch {
        if (existingBackupDiffers(uri)) _autoBackupConflict.value = uri else adoptAutoBackupFolder(uri)
    }

    /** The folder picker came back but Android wouldn't persist access to it. */
    fun autoBackupGrantFailed() = viewModelScope.launch { toast(R.string.settings_auto_backup_grant_failed) }

    /** Overwrite the existing backup in the conflicting folder with this device's state. */
    fun replaceExistingAutoBackup() = viewModelScope.launch {
        val uri = _autoBackupConflict.value ?: return@launch
        _autoBackupConflict.value = null
        adoptAutoBackupFolder(uri, force = true)
    }

    /**
     * Restore the conflicting folder's backup: remember the folder (still off), then import.
     * Backups start once the import is applied; cancelling it leaves them off and the file untouched.
     */
    fun restoreExistingAutoBackup() = viewModelScope.launch {
        val uri = _autoBackupConflict.value ?: return@launch
        _autoBackupConflict.value = null
        switchAutoBackupFolder(uri)
        adoptAfterImport = uri
        when (restoreFrom(uri)) {
            ImportOutcome.APPLIED -> adoptPendingAfterImport()
            ImportOutcome.PENDING -> Unit
            ImportOutcome.FAILED -> adoptAfterImport = null
        }
    }

    /** Dismiss the conflict: nothing changes, and a newly picked folder's grant is let go. */
    fun cancelAutoBackupConflict() = viewModelScope.launch {
        val uri = _autoBackupConflict.value ?: return@launch
        _autoBackupConflict.value = null
        // Refuses the current backup folder and the vault, so only a fresh pick is released.
        com.rrajath.grove.settings.backup.BackupFolderPermissions.releaseIfUnused(
            app.contentResolver, uri, settingsRepository.current(),
        )
    }

    /** Point the backup at [uri], turn it on and write at once ([force]: even when the content matches the last write). */
    private suspend fun adoptAutoBackupFolder(uri: String, force: Boolean = false) {
        switchAutoBackupFolder(uri)
        settingsRepository.setAutoBackupEnabled(true)
        flushAutoBackup(force)
    }

    /** Make [uri] the backup folder and release the previous folder's grant unless it's the vault. */
    private suspend fun switchAutoBackupFolder(uri: String) {
        val old = settingsRepository.current().autoBackupTreeUri
        settingsRepository.setAutoBackupTreeUri(uri)
        if (old != null && old != uri) {
            // Read from storage now: a vault switched to the old folder meanwhile stays granted.
            com.rrajath.grove.settings.backup.BackupFolderPermissions.releaseIfUnused(
                app.contentResolver, old, settingsRepository.current(),
            )
        }
    }

    /** Whether [treeUri] holds a backup file whose content differs from what this device would write. */
    private suspend fun existingBackupDiffers(treeUri: String): Boolean {
        val doc = withContext(dispatchers.io) { runCatching { findAutoBackup(treeUri) }.getOrNull() } ?: return false
        // Unreadable counts as different: never overwrite what can't be checked.
        val existing = readText(android.net.Uri.parse(doc)) ?: return true
        return existing != currentExport()
    }

    private suspend fun currentExport(): String = SettingsSerialization.export(
        settings = settingsRepository.current(),
        captureTemplates = templatesRepository.templates.first(),
        favorites = favoritesRepository.favorites.first(),
        savedSearches = searchRepository.savedSearches.first(),
        captureTemplatesFoldersRelativeTo = templatesRepository.foldersRelativeTo(),
    )

    private suspend fun adoptPendingAfterImport() {
        val uri = adoptAfterImport ?: return
        adoptAfterImport = null
        if (settingsRepository.current().autoBackupTreeUri != uri) return
        settingsRepository.setAutoBackupEnabled(true)
        flushAutoBackup(true)
    }

    /**
     * A parsed backup that carries list sections, waiting on the import dialog's
     * checklist ([confirmImport] / [cancelImport]). A settings-only file (older
     * export) skips the dialog and applies straight away.
     */
    private val _pendingImport = MutableStateFlow<com.rrajath.grove.settings.Backup?>(null)
    val pendingImport: StateFlow<com.rrajath.grove.settings.Backup?> = _pendingImport

    /** Read a JSON document from [uri]: apply a settings-only file at once, otherwise ask which sections to import. */
    fun importSettings(uri: android.net.Uri) = viewModelScope.launch {
        importFromText(readText(uri))
    }

    /**
     * Settings > Backup > Restore from automatic backup: read the backup file in the
     * chosen folder and route it through the same import path (dialog, validation, toasts).
     * The manager then writes the restored state back, a no-op when the content matches.
     */
    fun restoreAutoBackup() = viewModelScope.launch {
        val treeUri = settingsRepository.current().autoBackupTreeUri ?: return@launch
        restoreFrom(treeUri)
    }

    private enum class ImportOutcome { APPLIED, PENDING, FAILED }

    private suspend fun restoreFrom(treeUri: String): ImportOutcome {
        val doc = withContext(dispatchers.io) { runCatching { findAutoBackup(treeUri) }.getOrNull() }
        if (doc == null) {
            // Deleted since the screen checked: re-check so Restore disables itself.
            refreshAutoBackupFile()
            toast(R.string.settings_backup_read_failed)
            return ImportOutcome.FAILED
        }
        return importFromText(readText(android.net.Uri.parse(doc)))
    }

    private suspend fun readText(uri: android.net.Uri): String? = withContext(dispatchers.io) {
        runCatching {
            app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
    }

    /** Apply a settings-only [text] at once, otherwise ask which sections to import; null means the read failed. */
    private suspend fun importFromText(text: String?): ImportOutcome {
        if (text == null) {
            toast(R.string.settings_backup_read_failed)
            return ImportOutcome.FAILED
        }
        val current = settingsRepository.settings.first()
        val backup = runCatching { SettingsSerialization.parse(text, current) }.getOrNull()
        if (backup == null) {
            toast(R.string.settings_backup_invalid_file, app.getString(R.string.app_name))
            return ImportOutcome.FAILED
        }
        return if (backup.sections() == listOf(BackupSection.SETTINGS)) {
            settingsRepository.applyImported(backup.settings)
            toast(R.string.settings_backup_settings_imported)
            ImportOutcome.APPLIED
        } else {
            _pendingImport.value = backup
            ImportOutcome.PENDING
        }
    }

    /** Apply the checked [sections] of the pending backup; each replaces what's on the device. */
    fun confirmImport(sections: Set<BackupSection>) = viewModelScope.launch {
        val backup = _pendingImport.value ?: return@launch
        _pendingImport.value = null
        if (BackupSection.SETTINGS in sections) settingsRepository.applyImported(backup.settings)
        if (BackupSection.CAPTURE_TEMPLATES in sections) backup.captureTemplates?.let {
            templatesRepository.restore(it, backup.captureTemplatesFoldersRelativeTo)
        }
        if (BackupSection.FAVORITES in sections) backup.favorites?.let { favoritesRepository.replaceAll(it) }
        if (BackupSection.SAVED_SEARCHES in sections) backup.savedSearches?.let { searchRepository.replaceAll(it) }
        toast(R.string.settings_backup_imported)
        adoptPendingAfterImport()
    }

    fun cancelImport() {
        _pendingImport.value = null
        // A Restore from an existing backup that's dismissed leaves backups off and the file as it was.
        adoptAfterImport = null
    }

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                        as GroveApplication
                return AppViewModel(
                    app.settingsRepository,
                    app.searchRepository,
                    app.favoritesRepository,
                    app.database,
                    app.syncManager,
                    app.vault,
                    app.dispatchers,
                    app,
                    app.clockService,
                ) as T
            }
        }
    }
}
