package com.rrajath.grove

import android.app.Application
import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.rrajath.grove.attach.AttachmentImageLoader
import com.rrajath.grove.attach.onConfigChange
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.clock.ClockSurfaces
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockStartSeconds
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.data.RunningClockRow
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.icon.NotificationAppearance
import com.rrajath.grove.org.DateLocales
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.reminders.ExactAlarmAccessWatcher
import com.rrajath.grove.reminders.ReminderDigestScheduler
import com.rrajath.grove.reminders.ReminderReconciler
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.ui.theme.isNightMode
import com.rrajath.grove.ui.theme.systemDarkThemeSupported
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.widget.CaptureNotification
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.TestVaultHook
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.ai.AiKeystoreSecretStore
import com.rrajath.grove.webdav.HttpWebDavClient
import com.rrajath.grove.webdav.WebDavConfig
import com.rrajath.grove.webdav.WebDavKeystoreSecretStore
import com.rrajath.grove.webdav.WebDavMirrorFileStore
import com.rrajath.grove.webdav.WebDavPaths
import com.rrajath.grove.webdav.WebDavSystemProxy
import com.rrajath.grove.webdav.WebDavUrl
import com.rrajath.grove.webdav.WebDavVaultSync
import com.rrajath.grove.widget.ClockWidget
import com.rrajath.grove.widget.LedgerWidget
import java.io.File
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Composition root for app-wide singletons (manual DI; the app is small).
 *
 * `open` only so a Robolectric unit test can subclass it with a no-op
 * [onCreate] (`testing.TestGroveApplication`); production has exactly one
 * instance, created by the framework.
 */
/**
 * Historical ignore-file name from the now-superseded `.orgzlyignore`
 * mechanism (see [com.rrajath.grove.vault.IgnorePatterns]). Hardcoded as a
 * literal rather than a shared constant, since the class that used to own it
 * was deleted once every caller of it was migrated.
 */
private const val LEGACY_IGNORE_FILE_NAME = ".orgzlyignore"

/** Change of WebDAV target is a change of vault, and must rebuild the file store. */
private data class WebDavStoreKey(val enabled: Boolean, val url: String, val username: String)

open class GroveApplication : Application(), SingletonImageLoader.Factory {

    /** Coil's singleton loader, built lazily on the first image request (attachments). */
    override fun newImageLoader(context: PlatformContext): ImageLoader = AttachmentImageLoader.build(context)

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Whether the phone is in dark mode, for app-scope code that resolves the
     * Light/Dark/System theme outside composition. Lazy: resources aren't
     * attached yet while fields initialize. Kept current by [onConfigurationChanged],
     * which only fires while the process is alive; consumers that act later
     * (icon alias at ON_STOP, notifications) read it then.
     */
    val systemNightMode: MutableStateFlow<Boolean> by lazy {
        MutableStateFlow(resources.configuration.isNightMode())
    }

    /** Theme on screen right now: settings resolved against [systemNightMode]. */
    val resolvedSettingsTheme: Flow<Pair<GroveSettings, ThemePreference>> by lazy {
        combine(settingsRepository.settings, systemNightMode) { s, night ->
            s to s.themeSelection.resolve(night, systemDarkThemeSupported)
        }
    }

    /** What the widgets and ongoing notifications were last drawn with; set in [onCreate]. */
    private var surfaceConfig: SurfaceConfig? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemNightMode.value = newConfig.isNightMode()
        val config = SurfaceConfig.of(newConfig)
        if (config == surfaceConfig) return
        surfaceConfig = config
        // Widgets resolve colors, strings and direction when drawn, and so do the
        // clock and quick-capture notifications: a live widget session recomposes
        // on its own for night mode, but nothing redraws any of them for a new
        // language or direction (MainActivity handles both changes itself).
        appScope.launch {
            LedgerWidget().updateAll(this@GroveApplication)
            ClockWidget().updateAll(this@GroveApplication)
            clockSurfaces.refresh()
            if (settingsRepository.settings.first().captureNotification) {
                CaptureNotification.show(this@GroveApplication)
            }
        }
    }

    /** Real dispatchers, injected into ViewModels so tests can swap in a test one. */
    val dispatchers = AppDispatchers()

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this, appScope) }

    /** WebDAV password, encrypted with an Android Keystore key (never in DataStore/backups). */
    val webDavSecrets: WebDavKeystoreSecretStore by lazy { WebDavKeystoreSecretStore(this) }

    /** AI provider API key, encrypted with its own Android Keystore key. */
    val aiSecrets: AiKeystoreSecretStore by lazy { AiKeystoreSecretStore(this) }

    /** Base directory holding one mirror subdirectory per WebDAV collection/account. */
    val webDavMirrorBase: File by lazy { File(filesDir, "webdav/mirror").apply { mkdirs() } }

    /** Mirror for one configured WebDAV collection; the password is irrelevant to the key. */
    fun webDavMirrorRoot(config: WebDavConfig): File = WebDavPaths.mirrorRoot(webDavMirrorBase, config)

    private fun webDavMirrorRoot(url: String, username: String): File =
        webDavMirrorRoot(WebDavConfig(WebDavUrl.normalize(url) ?: url, username, ""))

    /**
     * Two-way WebDAV sync. Reads its config on every pass, so changing the URL,
     * credentials or the enable switch takes effect without rebuilding the graph.
     * Both the baseline and the mirror are keyed by URL+username, so switching
     * collections never uploads one vault's mirror into another vault.
     */
    val webDavSync: WebDavVaultSync by lazy {
        WebDavVaultSync(
            scope = appScope,
            mirrorRoot = webDavMirrorBase,
            mirrorRootForConfig = { webDavMirrorRoot(it) },
            stateDir = File(filesDir, "webdav/state"),
            configProvider = {
                val settings = settingsRepository.settings.first()
                if (!settings.webdavEnabled) null
                else {
                    val password = runCatching { webDavSecrets.load() }.getOrNull()
                    val url = WebDavUrl.normalize(settings.webdavUrl)
                    if (url == null || password.isNullOrEmpty() || settings.webdavUsername.isBlank()) null
                    else WebDavConfig(url, settings.webdavUsername, password)
                }
            },
            // Honour the Wi-Fi proxy configured in Android settings; without
            // this OkHttp connects directly even when the browser uses a proxy.
            clientFactory = { HttpWebDavClient(it, WebDavSystemProxy.current(this)) },
            onLog = { android.util.Log.i("webdav", it) },
        )
    }

    val templatesRepository: TemplatesRepository by lazy { TemplatesRepository(this) }

    val searchRepository: SearchRepository by lazy { SearchRepository(this) }

    val favoritesRepository: FavoritesRepository by lazy { FavoritesRepository(this) }

    /** Writes `<app name>-settings.json` (`bloom-settings.json`) into the backup folder (Restore reads it back through [find][com.rrajath.grove.settings.backup.SafBackupWriter.find]). */
    val autoBackupWriter: com.rrajath.grove.settings.backup.SafBackupWriter by lazy {
        com.rrajath.grove.settings.backup.SafBackupWriter(
            com.rrajath.grove.settings.backup.SafBackupDocuments(contentResolver),
            com.rrajath.grove.settings.backup.SafBackupWriter.fileNameFor(getString(R.string.app_name)),
        )
    }

    /** Settings > Backup > Automatic backup: change-driven, started in [onCreate], flushed on app background. */
    val autoBackupManager: com.rrajath.grove.settings.backup.AutoBackupManager by lazy {
        com.rrajath.grove.settings.backup.AutoBackupManager(
            scope = appScope,
            settings = settingsRepository,
            templates = templatesRepository.templates,
            favorites = favoritesRepository.favorites,
            savedSearches = searchRepository.savedSearches,
            writer = autoBackupWriter,
            status = settingsRepository,
            dispatchers = dispatchers,
        )
    }

    /**
     * Content shared into the app (PRD §10). Observed by the UI so it can be
     * routed into the configured file even when the app was already running.
     */
    val pendingShare = kotlinx.coroutines.flow.MutableStateFlow<SharedPayload?>(null)

    val database: GroveDatabase by lazy { GroveDatabase.build(this) }

    /** Every `:ID:` Grove writes comes from here: checked against the index for vault uniqueness. */
    val orgIdAllocator: com.rrajath.grove.org.OrgIdAllocator by lazy {
        com.rrajath.grove.org.OrgIdAllocator(taken = { database.indexDao().orgIdTaken(it) })
    }

    /** Current TODO keyword config; parser consumers read this. */
    val keywords: StateFlow<OrgKeywords> by lazy {
        settingsRepository.settings
            .map { it.todoKeywords }
            .distinctUntilChanged()
            .map { OrgKeywords.parse(it) }
            .stateIn(appScope, SharingStarted.Eagerly, OrgKeywords.DEFAULT)
    }

    /**
     * Tint for notification small icons, following "Sync App Icon with Theme".
     * Eagerly shared so notification builders running in a receiver can read
     * `.value` without suspending (see `icon/NotificationAppearance.kt`).
     *
     * [onCreate] touches this so the DataStore read starts at process start
     * rather than on the first notification: `stateIn` hands out its seed until
     * the upstream first emits, so a lazily-created flow would tint the very
     * first notification with the default mark regardless of the setting.
     */
    val notificationMarkColor: StateFlow<Int> by lazy {
        resolvedSettingsTheme
            .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
            .distinctUntilChanged()
            .stateIn(
                appScope,
                SharingStarted.Eagerly,
                AppIconManager.markColor(enabled = false, theme = ThemePreference.LIGHT),
            )
    }

    val reminderReconciler: ReminderReconciler by lazy {
        ReminderReconciler(this, database.reminderDao())
    }

    val exactAlarmAccessWatcher: ExactAlarmAccessWatcher by lazy {
        ExactAlarmAccessWatcher(
            canScheduleExact = { AlarmScheduler.canScheduleExactAlarms(this) },
            lastKnown = { settingsRepository.settings.first().exactAlarmAccessLastKnown },
            storeLastKnown = { settingsRepository.setExactAlarmAccessLastKnown(it) },
            rearm = {
                reminderReconciler.rearmFuture()
                val settings = settingsRepository.settings.first()
                if (settings.remindersEnabled && settings.morningBriefEnabled) {
                    ReminderDigestScheduler.scheduleNext(this, settings.defaultReminderTime)
                }
            },
        )
    }

    // Coalesces bursts of onSyncCompleted calls (e.g. a run of outline swipes,
    // each now a single-file reindex per PERFORMANCE_AUDIT_2026-09-16 D2) into
    // at most one widget IPC push per second (D3), instead of one per edit.
    private val widgetRefreshRequests =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val syncManager: SyncManager by lazy {
        SyncManager(
            this, appScope, database,
            keywords = { keywords.value },
            onNotebookIndexed = ::onFileIndexed,
            onSyncCompleted = { result ->
                // Only prune on a real directory-diffed pass that actually saw a
                // removal: a null result means the sync failed (or was a targeted
                // single-file reindex), and an empty/stale notebook list there
                // would wrongly cancel live reminders.
                if (result != null && result.removed.isNotEmpty()) {
                    reminderReconciler.pruneRemovedFiles(
                        database.indexDao().notebooks().mapTo(HashSet()) { it.fileName },
                    )
                }
                // catchUpOverdue reconciles day-boundary rollover, not per-edit
                // state — reconcileFileReminders (onNotebookIndexed above)
                // already re-derives the touched file's own reminders on every
                // pass, reindex included. Only worth paying for on a full sync
                // that actually pulled something new.
                if (result != null && result.pulled.isNotEmpty()) {
                    reminderReconciler.catchUpOverdue()
                }
                widgetRefreshRequests.tryEmit(Unit)
            },
            withVaultWriteLock = { block -> vault.value?.withWriteLock { block() } ?: block() },
            // Reconcile the WebDAV mirror with the server BEFORE the local index
            // pass, so every trigger (foreground/background, periodic work,
            // continuous poll, manual) both pushes and pulls remote changes.
            beforeSync = { webDavSync.sync() },
            // A single-note save uses the cheap reindex path; schedule a debounced
            // remote push for it. Manual-only mode stays manual: those users push
            // with the WebDAV page's "Sync now" (or the next explicit sync).
            afterLocalWrite = {
                appScope.launch {
                    val current = settingsRepository.settings.first()
                    if (current.webdavEnabled &&
                        current.syncMode != com.rrajath.grove.settings.SyncMode.MANUAL
                    ) {
                        webDavSync.requestSync("local edit")
                    }
                }
            },
        )
    }

    /**
     * The active vault file store, swapping whenever the configured tree URI
     * changes. [TestVaultHook.root] is a test-only override (null in any
     * `release` build — the path is R8-stripped) that forces a plain-directory
     * store for Maestro / the macrobenchmark module; see `debug.DebugTestVault`.
     */
    val fileStore: StateFlow<FileStore?> by lazy {
        // One key flow keeps combine() at five typed flows and, more importantly,
        // makes a URL/account switch emit a brand-new mirror store so the index
        // is rebuilt from the newly selected collection.
        val webDavKey = settingsRepository.settings
            .map { WebDavStoreKey(it.webdavEnabled, it.webdavUrl, it.webdavUsername) }
            .distinctUntilChanged()
        combine(
            settingsRepository.settings.map { it.vaultTreeUri }.distinctUntilChanged(),
            settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            // Like the ignore list, a new config builds a new store: fresh listing caches, and
            // SyncManager.attach requests the sync that reindexes under the new shard skip.
            // Null until settings load, so a store never exists under a stand-in config.
            attachConfigSource.config,
            webDavKey,
        ) { uriString, ignoreListText, testRoot, attachConfig, webdav ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { com.rrajath.grove.attach.AttachSkipRoots.of(it) }
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(testRoot, ignore, attachRoots = attachRoots)
                webdav.enabled -> {
                    val mirrorRoot = webDavMirrorRoot(webdav.url, webdav.username)
                    WebDavMirrorFileStore(
                        delegate = JvmFileStore(
                            mirrorRoot,
                            ignore,
                            // The mirror carries attachments too: shard dirs must be visible
                            // to the app (and to the walker that uploads them).
                            skipAttachShards = false,
                            attachRoots = attachRoots,
                        ),
                        context = this,
                        mirrorRoot = mirrorRoot,
                    )
                }
                uriString != null -> SafFileStore(this, uriString.toUri(), ignore, attachRoots = attachRoots)
                else -> null
            }?.let(::LineEndingFileStore)
        }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    val vault: StateFlow<Vault?> by lazy {
        combine(fileStore, keywords) { store, kw -> store?.let { Vault(it, kw) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /**
     * Runs attach copies on the main thread with I/O
     * on [AppDispatchers.io], so a copy finishes even after its editor closed;
     * then the links go into the file on disk instead of the editor buffer.
     */
    val attachmentCopyManager: com.rrajath.grove.attach.AttachmentCopyManager by lazy {
        com.rrajath.grove.attach.AttachmentCopyManager(
            scope = CoroutineScope(appScope.coroutineContext + dispatchers.main),
            io = dispatchers.io,
            store = { fileStore.value },
            opener = { uri -> contentResolver.openInputStream(uri.toUri()) },
            fallback = { done -> applyAttachToFile(done) },
            notify = { message ->
                android.widget.Toast.makeText(this, message.resolve(this), android.widget.Toast.LENGTH_SHORT).show()
            },
            photoProcessor = com.rrajath.grove.attach.ImageTranscoder(java.io.File(cacheDir, "attach-transcode")),
            photoLongEdge = { settingsRepository.settings.first().attachPhotoSize.longEdge },
            onFilesAdded = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.invalidateMissing() },
        )
    }

    /**
     * The org-attach config (Settings § Attachments' attachment folder) every
     * attachment resolver, lookup and lifecycle uses.
     */
    val attachConfigSource: com.rrajath.grove.attach.AttachConfigSource by lazy {
        com.rrajath.grove.attach.SettingsAttachConfigSource(
            settingsRepository.settings.map { it.attachFolder },
            appScope,
        )
    }

    /**
     * Read-mode attachment existence and image-size cache. Each finished sync drops its Missing entries, so a file that
     * Syncthing delivers later appears without reopening the note. Everything
     * is dropped when the app comes back to the foreground (files may have
     * changed outside it), after attachment moves and deletes, and Missing
     * entries after an attach copies files in.
     */
    private val attachmentStatusCacheLazy = lazy {
        com.rrajath.grove.attach.AttachmentStatusCache().also { cache ->
            appScope.launch {
                syncManager.lastResult.drop(1).collect {
                    fileStore.value?.dropRawSnapshots()
                    cache.invalidateMissing()
                }
            }
            // Every cached answer was resolved under the old config.
            attachConfigSource.onConfigChange(appScope) { cache.clear() }
        }
    }
    val attachmentStatusCache: com.rrajath.grove.attach.AttachmentStatusCache by attachmentStatusCacheLazy

    /** Existence checks for outline and search attachment chips; shares [attachmentStatusCache]. */
    val previewChipChecker: com.rrajath.grove.attach.PreviewChipChecker by lazy {
        com.rrajath.grove.attach.PreviewChipChecker(
            store = { fileStore.value },
            config = { attachConfigSource.current() },
            cache = attachmentStatusCache,
            loadDoc = { file -> vault.value?.open(file) },
            io = dispatchers.io,
        )
    }

    /**
     * Keeps attach dirs with their notes on notebook/folder moves and deletes,
     * heading deletes, and refiles (null before a vault is picked). One instance per store, so its
     * operations stay serialized. Read synchronously from [fileStore]'s current
     * value; see [com.rrajath.grove.attach.AttachmentLifecycleSource] for why it
     * is not a StateFlow.
     */
    fun attachmentLifecycle(): com.rrajath.grove.attach.AttachmentLifecycle? = attachmentLifecycles.current()

    private val attachmentLifecycles = com.rrajath.grove.attach.AttachmentLifecycleSource(
        enabled = true,
        store = { fileStore.value },
        config = { attachConfigSource.current() },
        create = { store, config ->
            com.rrajath.grove.attach.AttachmentLifecycle(
                store, roomIdHolders, config,
                onChanged = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.clear() },
            )
        },
    )

    private val roomIdHolders = com.rrajath.grove.attach.IdHolders { ids ->
        ids.distinct().chunked(400)
            .flatMap { database.indexDao().filesHoldingOrgIds(it) }
            .groupBy({ it.orgId }, { it.fileName })
            .mapValues { it.value.toSet() }
    }

    /** Moves attach dirs after refiles and archives across directories; see [attachmentLifecycle]. */
    val attachmentFollow: com.rrajath.grove.attach.AttachmentFollow =
        com.rrajath.grove.attach.AttachmentFollow { writes, action ->
            appScope.launch {
                val lifecycle = attachmentLifecycle() ?: return@launch
                // The lifecycle's onChanged drops the status cache.
                val result = runCatching { lifecycle.followMovedOwners(writes) }.getOrNull() ?: return@launch
                if (result.failed > 0) {
                    val text = resources.getQuantityString(action.failedRes, result.failed, result.failed)
                    withContext(dispatchers.main) {
                        android.widget.Toast.makeText(
                            this@GroveApplication, text, android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }

    /** Moves attach dirs after an editor save changed a `:DIR:`; see [com.rrajath.grove.attach.AttachDirChange]. */
    val attachDirMoves: com.rrajath.grove.attach.AttachDirMoves = object : com.rrajath.grove.attach.AttachDirMoves {
        override suspend fun detect(
            orgFile: String,
            baseline: List<com.rrajath.grove.attach.AttachOwner>,
            after: com.rrajath.grove.org.OrgDocument,
        ): List<com.rrajath.grove.attach.AttachDirChange> {
            val store = fileStore.value ?: return emptyList()
            return withContext(dispatchers.io) {
                runCatching {
                    com.rrajath.grove.attach.AttachDirChangeDetector(
                        com.rrajath.grove.attach.AttachmentFiles(store),
                        attachConfigSource.current(),
                        indexedOwners = { database.indexDao().attachOwners() },
                    ).detect(orgFile, baseline, after)
                }.getOrDefault(emptyList())
            }
        }

        override suspend fun apply(
            changes: List<com.rrajath.grove.attach.AttachDirChange>,
        ): com.rrajath.grove.attach.AttachMoveOutcome {
            if (changes.none { it is com.rrajath.grove.attach.AttachDirChange.Move }) {
                return com.rrajath.grove.attach.AttachMoveOutcome()
            }
            // The app scope owns the work, so leaving the editor can't cancel a half-done move.
            val job = appScope.async(dispatchers.io) {
                val lifecycle = attachmentLifecycle() ?: return@async com.rrajath.grove.attach.AttachMoveOutcome(failed = changes.size)
                // The lifecycle's onChanged drops the status cache.
                runCatching { lifecycle.applyDirChanges(changes) }
                    .getOrElse { com.rrajath.grove.attach.AttachMoveOutcome(failed = changes.size) }
            }
            val outcome = job.await()
            if (outcome.failed > 0) {
                val text = resources.getQuantityString(R.plurals.attach_move_failed, outcome.failed, outcome.failed)
                withContext(dispatchers.main) {
                    android.widget.Toast.makeText(
                        this@GroveApplication, text, android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            return outcome
        }
    }

    private suspend fun applyAttachToFile(done: com.rrajath.grove.attach.AttachDone): UiText? =
        com.rrajath.grove.attach.applyAttachDoneToFile(vault.value, done) { file, text ->
            syncManager.requestReindex(file, text, "attach")
        }

    /** Today's daily note, warmed when the drawer opens so Dailies renders at once. */
    val dailyNoteLookup: com.rrajath.grove.dailies.DailyNoteLookup by lazy {
        com.rrajath.grove.dailies.DailyNoteLookup(vault, settingsRepository, appScope, dispatchers.io)
    }

    private val fileIndexedEvents =
        MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * The name of every file just (re)indexed: by a full sync pass, a
     * single-file reindex, or [reindexNow]. A screen holding a parsed document
     * reloads it from here, so a write it didn't make (the clock notification,
     * the widget, Syncthing) can't be overwritten by its next edit.
     */
    val fileIndexed: SharedFlow<String> get() = fileIndexedEvents

    private suspend fun onFileIndexed(fileName: String, doc: com.rrajath.grove.org.OrgDocument) {
        reconcileFileReminders(fileName, doc)
        fileIndexedEvents.tryEmit(fileName)
    }

    /**
     * The index's open-clock rows, one Room observer shared by [clockService],
     * [clockSurfaces] and live Clock widgets, so each index write re-runs the
     * query once rather than once per collector. Decisions read the DAO fresh.
     */
    val runningClockRows: SharedFlow<List<RunningClockRow>> by lazy {
        database.indexDao().runningClocks().shareIn(appScope, SharingStarted.WhileSubscribed(), replay = 1)
    }

    /** The one running clock (see `clock` package); every clock edit goes through it. */
    val clockService: ClockService by lazy {
        ClockService(
            vault = vault,
            runningRows = runningClockRows,
            readRunningRows = { database.indexDao().runningClocks().first() },
            settings = settingsRepository,
            reindex = { fileName, text, doc, written ->
                // Straight into Room, so the notification and widget follow even
                // before the sync engine attaches. One parse per write: a queued
                // syncManager.requestReindex would index the same text again, so
                // only its agenda-widget nudge is kept.
                reindexNow(fileName, text, parsed = doc, written = written)
                widgetRefreshRequests.tryEmit(Unit)
            },
            scope = appScope,
            startSeconds = ClockStartSeconds(ClockStartSeconds.PrefsStore(this)),
        )
    }

    private suspend fun reconcileFileReminders(fileName: String, doc: com.rrajath.grove.org.OrgDocument) {
        val settings = settingsRepository.settings.first()
        reminderReconciler.reconcileFile(
            fileName, doc, settings.defaultReminderTime, settings.remindersEnabled,
            settings.reminderLeadTime, settings.notifyUntimedTasks,
        )
    }

    /**
     * Indexes [fileName] into Room right now from [text] the caller just wrote to
     * the vault, instead of waiting on [syncManager]'s async, revision-diffed
     * sync pass. That pass is fire-and-forget ([SyncManager.requestSync] returns
     * before it finishes) and, worse, a complete no-op if it runs before
     * [syncManager] has been `attach`ed yet - which a widget action can easily
     * hit, since it may be reviving a process Android had killed in the
     * background, racing [fileStore]'s async DataStore read. The ledger widget's
     * mark-done/quick-add actions call this right after [Vault.save] so their
     * own immediate `LedgerWidget().updateAll()` is guaranteed to see the edit,
     * rather than depending on a sync pass that might not land for a while, or
     * at all.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private suspend fun collectWidgetRefreshRequests() {
        widgetRefreshRequests.debounce(1_000).collect {
            LedgerWidget().updateAll(this@GroveApplication)
        }
    }

    /**
     * Index [fileName] as [text] now. [parsed], when given, is [text]'s parse and
     * [written] the entry stat'd right after writing it, so neither is redone.
     */
    suspend fun reindexNow(
        fileName: String,
        text: String,
        parsed: OrgDocument? = null,
        written: com.rrajath.grove.vault.FileEntry? = null,
    ) {
        // Non-.org files (an `agenda.org_archive` archive target) stay out of the index, like a full sync.
        if (!fileName.endsWith(".org")) return
        val store = fileStore.value
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: fileStore null for $fileName") }
        val stat = written ?: store.stat(fileName)
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: stat null for $fileName") }
        // stat's name is the real spelling on a case-insensitive store.
        val conflictFileName = database.indexDao().conflictFileNameFor(stat.name)
        RoomNoteIndex(database, keywords = { keywords.value }, onIndexed = ::onFileIndexed).indexNotebook(
            fileName = stat.name,
            revision = "${stat.lastModified}:${stat.size}",
            text = text,
            lastModified = stat.lastModified,
            conflictFileName = conflictFileName,
            parsed = parsed,
        )
    }

    /** The clock notification and widget, following the index's open clocks (see `clock` package). */
    val clockSurfaces: ClockSurfaces by lazy {
        ClockSurfaces(
            running = runningClockRows.map { rows -> rows.toRunningClocks() },
            notificationEnabled = settingsRepository.settings.map { it.clockNotification },
            openDoc = { fileName ->
                val v = vault.value ?: withTimeoutOrNull(5_000) { vault.filterNotNull().first() }
                v?.open(fileName)
            },
            renderer = ClockSurfaces.androidRenderer(this),
        )
    }

    override fun onCreate() {
        super.onCreate()
        surfaceConfig = SurfaceConfig.of(resources.configuration)

        // Warm the notification tint before anything can post a notification.
        notificationMarkColor

        // Reader-facing dates follow the device locale's word order (or English when chosen).
        LocalDates.bestPattern = { locale, skeleton -> DateFormat.getBestDateTimePattern(locale, skeleton) }
        appScope.launch {
            settingsRepository.settings.collect { s ->
                DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
                DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
            }
        }

        appScope.launch { collectWidgetRefreshRequests() }

        appScope.launch {
            // .orgzlyignore is superseded by the ignoreList setting (see
            // IgnorePatterns). Import its lines into
            // ignoreList exactly once, then never read the file again — the file
            // itself is left on disk, untouched.
            val store = fileStore.filterNotNull().first()
            val settings = settingsRepository.settings.first()
            if (!settings.ignoreListImportCheckDone) {
                val legacyText = runCatching { store.read(LEGACY_IGNORE_FILE_NAME) }.getOrNull()
                val imported = legacyText
                    ?.lineSequence()
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
                    ?.toList()
                    ?: emptyList()
                // Always write both flags explicitly (not just on the true
                // branch) so this corrects any stale value left over from a
                // prior buggy run — e.g. an older build that unconditionally
                // marked ignoreListImportedFromFile true regardless of outcome.
                // This block only ever runs once per install (guarded by
                // ignoreListImportCheckDone above), so it's the one chance to
                // make the persisted flags authoritative.
                settingsRepository.setIgnoreListImportedFromFile(imported.isNotEmpty())
                settingsRepository.setIgnoreListLegacyFileEmpty(imported.isEmpty() && legacyText != null)
                if (imported.isNotEmpty()) {
                    val merged = (settings.ignoreList.lineSequence().filter { it.isNotBlank() } + imported)
                        .distinct()
                        .joinToString("\n")
                    settingsRepository.setIgnoreList(merged)
                }
                settingsRepository.markIgnoreListImportCheckDone()
            }
        }

        appScope.launch {
            // Notifications bake in their color at post time, so a theme switch
            // would otherwise leave everything already in the shade wearing the
            // previous theme's mark while the launcher icon had moved on.
            // Read off the settings flow directly (not [notificationMarkColor]):
            // that flow is eagerly seeded with a hardcoded light/disabled color
            // before settings ever load, so for anyone whose actual settings
            // differ from that seed, its first *real* emission is a second
            // distinct value that drop(1) wouldn't catch, re-tinting every
            // notification-eligible asset on every cold start. The settings
            // flow's first emission is genuinely the persisted startup value,
            // which drop(1) here correctly skips.
            resolvedSettingsTheme
                .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
                .distinctUntilChanged()
                .drop(1)
                .collect { NotificationAppearance.retintActive(this@GroveApplication) }
        }

        appScope.launch {
            // Wait for a real settings read before wiring up sync triggers.
            // [fileStore] and [keywords] are independent `stateIn` flows each
            // doing their own async DataStore read; without this wait,
            // [syncManager.attach] can fire (and index every notebook) while
            // [keywords] is still on its `OrgKeywords.DEFAULT` seed, baking a
            // wrong `keyword`/`isDone` into Room for any custom TODO keyword
            // until the next full reindex.
            //
            // Awaiting `settings.first()` alone is NOT enough (this was the gap
            // in the previous fix, commits 343f65b/fd1dc85): it only guarantees
            // DataStore's Preferences are cached in memory. [keywords] is a
            // separate `by lazy` `stateIn(..., Eagerly, OrgKeywords.DEFAULT)`
            // that nothing here has touched yet - [syncManager]'s constructor
            // only stores the `{ keywords.value }` closure, it doesn't call it.
            // That closure's first-ever invocation happens synchronously deep
            // inside `RoomNoteIndex.indexNotebook`, during the very sync this
            // `attach` triggers, with no suspension point in between. `stateIn`
            // hands out its `DEFAULT` seed the instant the flow is *created*,
            // regardless of how much wall-clock time has passed - so a purely
            // time-based "it'll probably have caught up by then" assumption
            // (which is all the previous fix provided) is still a race. Block
            // explicitly on [keywords] itself until it has actually emitted the
            // value derived from the settings just read, so every reader from
            // this point on (including this sync's indexing pass) sees the real
            // config instead of the seed.
            val settings = settingsRepository.settings.first()
            // Timeout is a belt-and-suspenders fallback only (e.g. settings
            // changing again in the split second between the two reads above
            // would otherwise wait for an [OrgKeywords] value that never
            // arrives); it should resolve almost immediately since DataStore's
            // Preferences are already cached by the read above.
            withTimeoutOrNull(5_000) {
                keywords.first { it == OrgKeywords.parse(settings.todoKeywords) }
            }
            fileStore.collect { syncManager.attach(it) }
        }
        appScope.launch {
            // Keyword config changes how files parse; rebuild the index.
            // Read off the settings flow directly (not [keywords]): that flow
            // is eagerly seeded with OrgKeywords.DEFAULT before settings ever
            // load, so for anyone whose todoKeywords differs from the compiled
            // default, its first *real* emission is a second distinct value
            // that drop(1) wouldn't catch, wiping and rebuilding the whole
            // index on every cold start. The settings flow itself has no seed
            // to trip over: its first emission is genuinely the persisted
            // startup value, which drop(1) here correctly skips.
            settingsRepository.settings
                .map { it.todoKeywords }
                .distinctUntilChanged()
                .drop(1)
                .collect { syncManager.clearAndResync("keyword config changed") }
        }
        appScope.launch {
            settingsRepository.settings
                .map { it.syncMode to it.periodicSyncMinutes }
                .distinctUntilChanged()
                .collect { (mode, minutes) -> syncManager.schedulePeriodic(mode, minutes) }
        }

        // Re-posts the clock notification on every app start the index shows an open clock.
        appScope.launch { clockSurfaces.follow() }
        // Reminders still showing get the Clock in that matches the clocks now open.
        appScope.launch {
            com.rrajath.grove.reminders.ReminderClockInRefresh(
                running = clockService.running,
                shownIds = { com.rrajath.grove.reminders.ReminderClockInRefresh.shownIds(this@GroveApplication) },
                reminders = { database.reminderDao().all() },
                repost = { reminder, clocks ->
                    com.rrajath.grove.reminders.ReminderNotification.show(this@GroveApplication, reminder, clocks, quiet = true)
                },
            ).follow()
        }

        appScope.launch {
            settingsRepository.settings
                .map { it.captureNotification }
                .distinctUntilChanged()
                .collect { enabled ->
                    if (enabled) CaptureNotification.show(this@GroveApplication)
                    else CaptureNotification.hide(this@GroveApplication)
                }
        }

        // App-start safety net: fire anything overdue that was missed while the
        // process was dead, and pick up reminders that were only waiting on a
        // permission grant. DB-only: doesn't need the vault to be ready.
        appScope.launch {
            reminderReconciler.onAppStart(database.indexDao().notebooks().mapTo(HashSet()) { it.fileName })
            exactAlarmAccessWatcher.check()
        }

        appScope.launch {
            // "Enable reminders" toggled off cancels everything immediately rather
            // than waiting for the next per-file reconcile; toggled back on (or the
            // default reminder time / lead time changing, both of which affect
            // trigger times, or the "notify for tasks without a time" toggle) re-scans
            // every already-indexed notebook.
            settingsRepository.settings
                .map {
                    ReminderReconcileKeys(
                        it.remindersEnabled, it.defaultReminderTime, it.reminderLeadTime, it.notifyUntimedTasks,
                    )
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { (enabled, defaultTime, leadTime, notifyUntimed) ->
                    if (!enabled) {
                        reminderReconciler.disableAll()
                    } else {
                        val vault = vault.value ?: return@collect
                        val documents = database.indexDao().notebooks()
                            .mapNotNull { nb -> vault.open(nb.fileName)?.let { nb.fileName to it } }
                            .toMap()
                        reminderReconciler.reconcileAll(documents, defaultTime, enabled, leadTime, notifyUntimed)
                    }
                }
        }

        appScope.launch {
            // The Agenda ledger widget only redraws when explicitly told to (see
            // LedgerWidget's provideGlance doc); transparency/days-ahead are purely
            // cosmetic to it, so nudge it here instead of waiting for the next sync.
            settingsRepository.settings
                .map { Triple(it.agendaWidgetTransparency, it.agendaWidgetDaysAhead, it.uiDateLocale) }
                .distinctUntilChanged()
                .drop(1)
                .collect { LedgerWidget().updateAll(this@GroveApplication) }
        }

        appScope.launch {
            // The daily digest ("You have X tasks due today") is a single alarm
            // independent of the per-heading ones above, no drop(1): the very
            // first emission (current settings on cold start) must (re)arm it too,
            // since AlarmManager alarms don't survive a process being killed.
            settingsRepository.settings
                .map { Triple(it.remindersEnabled, it.morningBriefEnabled, it.defaultReminderTime) }
                .distinctUntilChanged()
                .collect { (remindersEnabled, morningBriefEnabled, defaultTime) ->
                    if (remindersEnabled && morningBriefEnabled) {
                        ReminderDigestScheduler.scheduleNext(this@GroveApplication, defaultTime)
                    } else {
                        ReminderDigestScheduler.cancel(this@GroveApplication)
                    }
                }
        }

        appScope.launch {
            // Long-press launcher shortcuts mirror the configured capture
            // templates, so add/edit/delete/reorder in Settings is reflected
            // immediately (including DataStore's initial emission on cold start).
            // Shortcut icon colors follow the same theme + sync-with-icon gate
            // as the launcher icon itself (AppIconManager), so both stay in sync.
            combine(
                templatesRepository.templates,
                resolvedSettingsTheme
                    .map { (s, theme) -> theme to s.syncAppIconWithTheme }
                    .distinctUntilChanged(),
            ) { templates, (theme, iconThemed) -> Triple(templates, theme, iconThemed) }
                .distinctUntilChanged()
                .collect { (templates, theme, iconThemed) ->
                    ShortcutSyncer.sync(this@GroveApplication, templates, theme, iconThemed)
                }
        }

        autoBackupManager.start()

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                appScope.launch {
                    syncManager.onAppForeground(settingsRepository.settings.first().syncMode)
                }
                // Back from system Settings (or anywhere) with exact-alarm access
                // changed: re-arm so existing alarms switch exact/inexact.
                appScope.launch { exactAlarmAccessWatcher.check() }
                // The clock notification may have been swiped away (Android 14+
                // allows it even while ongoing) with nothing since to put it back.
                appScope.launch { clockSurfaces.refresh() }
                // Attachments may have changed while we were away; re-check them.
                if (attachmentStatusCacheLazy.isInitialized()) {
                    fileStore.value?.dropRawSnapshots()
                    attachmentStatusCache.clear()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                appScope.launch {
                    syncManager.onAppBackground(settingsRepository.settings.first().syncMode)
                }
                // A change still inside the 2 s debounce would be lost if the process dies now.
                appScope.launch { autoBackupManager.flush() }
            }
        })
    }
}

/** The settings whose change forces a full re-scan of every notebook's reminders. */
private data class ReminderReconcileKeys(
    val enabled: Boolean,
    val defaultTime: java.time.LocalTime,
    val leadTime: com.rrajath.grove.settings.ReminderLeadTime,
    val notifyUntimed: Boolean,
)
