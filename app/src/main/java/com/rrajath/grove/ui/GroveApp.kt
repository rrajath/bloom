package com.rrajath.grove.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.ui.nav.DRAWER_SHEET_CORNER
import com.rrajath.grove.ui.nav.drawerBackdropColor
import com.rrajath.grove.ui.nav.drawerOpenFraction
import com.rrajath.grove.ui.nav.drawerPushBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.animation.AnimatedContentScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.dialog
import com.rrajath.grove.ui.nav.screen
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.agenda.AgendaScreen
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.util.asString
import com.rrajath.grove.ui.editor.EditNoteScreen
import com.rrajath.grove.ui.editor.EditIntroScreen
import com.rrajath.grove.ui.editor.EditPrefaceScreen
import com.rrajath.grove.ui.editor.EditRegion
import com.rrajath.grove.ui.editor.EditRegionScreen
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.editor.DiscardBlankHeadingDialog
import com.rrajath.grove.ui.editor.EmptyHeadingAlertDialog
import com.rrajath.grove.ui.editor.UnsavedNoteDialog
import com.rrajath.grove.ui.capture.CapturePickerSheet
import com.rrajath.grove.ui.capture.TemplateEditScreen
import com.rrajath.grove.ui.components.GroveActionSnackbar
import com.rrajath.grove.ui.components.GroveUndoSnackbar
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.screens.settings.dailiesLocationSettingsRoute
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.theme.groveColorsFor
import com.rrajath.grove.ui.attach.AttachmentViewerScreen
import com.rrajath.grove.ui.newbadge.LocalNewBadges
import com.rrajath.grove.ui.newbadge.NewBadges
import com.rrajath.grove.ui.nav.navEnterTransition
import com.rrajath.grove.ui.nav.navExitTransition
import com.rrajath.grove.ui.nav.navPopEnterTransition
import com.rrajath.grove.ui.nav.navPopExitTransition
import com.rrajath.grove.ui.reminders.ExactAlarmPromptDialog
import com.rrajath.grove.ui.reminders.ReminderAccessIntents
import com.rrajath.grove.ui.reminders.ReminderResolveScreen
import com.rrajath.grove.ui.screens.ConflictScreen
import com.rrajath.grove.ui.screens.GroveDrawerContent
import com.rrajath.grove.ui.screens.NotebooksScreen
import com.rrajath.grove.ui.screens.OnboardingScreen
import com.rrajath.grove.ui.screens.OutlineDisplayFlags
import com.rrajath.grove.ui.screens.OutlineScreen
import com.rrajath.grove.ui.screens.ReadFileScreen
import com.rrajath.grove.ui.screens.ReadNoteScreen
import com.rrajath.grove.ui.screens.RefileSheet
import com.rrajath.grove.ui.search.SearchScreen
import com.rrajath.grove.ui.screens.SettingsScreen
import com.rrajath.grove.ui.screens.settings.SettingsAgendaScreen
import com.rrajath.grove.ui.screens.settings.SettingsClockingScreen
import com.rrajath.grove.ui.screens.settings.SettingsAppearanceScreen
import com.rrajath.grove.ui.screens.settings.SettingsBackupScreen
import com.rrajath.grove.ui.screens.settings.SettingsBugReportScreen
import com.rrajath.grove.ui.screens.settings.SettingsCaptureTemplatesScreen
import com.rrajath.grove.ui.screens.settings.SettingsDeveloperScreen
import com.rrajath.grove.ui.screens.settings.SettingsNotebooksScreen
import com.rrajath.grove.ui.screens.settings.SettingsNotesScreen
import com.rrajath.grove.ui.screens.settings.SettingsRemindersScreen
import com.rrajath.grove.ui.attach.AttachFolderMoveSheet
import com.rrajath.grove.ui.screens.settings.SettingsAttachmentsScreen
import com.rrajath.grove.ui.screens.settings.SettingsLinkedNotesScreen
import com.rrajath.grove.ui.screens.settings.SettingsSharingScreen
import com.rrajath.grove.ui.screens.settings.SettingsSyncScreen
import com.rrajath.grove.ui.screens.settings.LeaveServerDialogs
import com.rrajath.grove.ui.screens.settings.LeaveServerViewModel
import com.rrajath.grove.ui.screens.settings.SettingsWebDavScreen
import com.rrajath.grove.ui.screens.settings.SettingsTipsScreen
import com.rrajath.grove.ui.screens.settings.SettingsWhatsNewScreen
import com.rrajath.grove.ui.screens.settings.SettingsWidgetScreen
import com.rrajath.grove.ui.screens.settings.LocalSettingsHighlight
import com.rrajath.grove.ui.screens.settings.SettingKind
import com.rrajath.grove.ui.screens.settings.inlineControls
import com.rrajath.grove.ui.screens.ServerSignInDialog
import com.rrajath.grove.ui.screens.ServerSyncSheets
import com.rrajath.grove.ui.screens.SkippedFilesScreen
import com.rrajath.grove.ui.screens.SyncLogScreen
import com.rrajath.grove.ui.screens.serverStatusSummary
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.PendingEdit
import com.rrajath.grove.ui.vault.ServerSyncViewModel
import com.rrajath.grove.ui.vault.SignInResult
import com.rrajath.grove.ui.vault.wholeFileLineLimitOverride
import com.rrajath.grove.ui.theme.ContentFontScale
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.resolveForSystem
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.vault.Notebook
import com.rrajath.grove.vault.TestVaultHook
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.matchOpenedFileToNotebook
import com.rrajath.grove.org.LocalDates
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.rrajath.grove.ui.nav.popToNotebooksHome
import kotlinx.coroutines.withContext

@Composable
fun GroveApp(
    deepLinkIntent: android.content.Intent? = null,
    /** Called with the pending [deepLinkIntent] once it has been navigated, so
     *  the host Activity can drop it and it never re-fires on a later
     *  recreation. The Activity ignores the call if a newer Intent has since
     *  arrived. */
    onDeepLinkConsumed: (android.content.Intent) -> Unit = {},
    viewModel: AppViewModel = viewModel(factory = AppViewModel.Factory),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    // Wait for the first DataStore emission so theme and start destination don't flash.
    val loaded = settings ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    // Switching the enabled launcher alias closes the app's task, so defer it
    // until the app goes to the background (ON_STOP) instead of applying it live.
    val syncIcon by rememberUpdatedState(loaded.syncAppIconWithTheme)
    // Resolved against the phone's light/dark state, so in System mode the
    // alias switched at ON_STOP matches whatever the app was showing.
    val activeTheme = loaded.themeSelection.resolveForSystem()
    val iconTheme by rememberUpdatedState(activeTheme)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                val app = context.applicationContext as GroveApplication
                app.appScope.launch {
                    // Off the main thread: applyIcon does synchronous Binder IPC
                    // and ON_STOP runs on the main thread (PERFORMANCE_AUDIT #5).
                    // Runs before the shortcut re-sync, which binds shortcuts to
                    // whichever alias applyIcon enables.
                    AppIconManager.applyIcon(context, syncIcon, iconTheme)
                    // Dynamic shortcuts published while the old alias was still
                    // enabled are now stranded on it; republish against whichever
                    // alias applyIcon just switched to.
                    val templates = app.templatesRepository.templates.first()
                    ShortcutSyncer.sync(app, templates, iconTheme, syncIcon)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    GroveTheme(theme = activeTheme) {
        // App-wide text-size baseline: scales every sp-sized text under one lever.
        // The per-mode read/edit levers nest inside this and compound on top.
        ContentFontScale(loaded.appFontSize) {
            GroveNavigation(loaded, viewModel, deepLinkIntent, onDeepLinkConsumed)
        }
    }
}

/**
 * True while this entry is the one on screen. Guards a dismiss/navigation
 * callback that can fire a second time after the entry is already popped (a fast
 * double back-press): a popped entry drops below RESUMED, so the late callback
 * no-ops instead of popping another entry off the back stack.
 */
private fun androidx.navigation.NavBackStackEntry.isResumed() =
    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

/** Favorites scoped to [fileName], for resolving each row's ★ by customId rather than raw line index. */
private fun favoritesFor(
    favorites: List<com.rrajath.grove.data.FavoriteNote>,
    fileName: String,
): List<com.rrajath.grove.data.FavoriteNote> = favorites.filter { it.fileName == fileName }

/**
 * A projection of [com.rrajath.grove.ui.editor.EditorUiState] carrying only what
 * the NOTE route needs to decide *whether* a pending (unsaved) edit exists —
 * deliberately without [com.rrajath.grove.ui.editor.EditorUiState.buffer], so
 * collecting it doesn't recompose the whole route on every keystroke (see C2,
 * PERFORMANCE_AUDIT 2026-09-16). The buffer itself is read separately, only
 * inside the read-mode branch that actually needs the text.
 */
private data class PendingEditKey(
    val dirty: Boolean,
    val region: EditRegion?,
    val fileName: String,
    val lineIndex: Int,
)

/**
 * The file name of an externally-opened .org file, e.g. from tapping one in a
 * file manager. `content://` URIs from other providers carry a display name
 * via [android.provider.OpenableColumns.DISPLAY_NAME] rather than a usable
 * path segment (the last segment is often an opaque document id); `file://`
 * URIs have no content resolver row, so the path segment is all there is.
 */
private fun externalOrgFileName(context: android.content.Context, uri: android.net.Uri): String? {
    if (uri.scheme == "file") return uri.lastPathSegment
    return runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

/**
 * Where the vault is, for the drawer header: a local vault's folder path
 * ("primary:Documents/org" → "~/Documents/org"), or a remote vault's name.
 */
@Composable
private fun vaultDisplayPath(vault: VaultConfig?): String {
    if (vault == null) return stringResource(R.string.nav_vault_no_folder)
    val treeUri = when (val backend = vault.backend) {
        is VaultBackend.Local -> backend.treeUri
        is VaultBackend.Remote -> return vault.name
    }
    val storageRoot = stringResource(R.string.nav_vault_storage_root)
    val docId = runCatching {
        android.provider.DocumentsContract.getTreeDocumentId(treeUri.toUri())
    }.getOrNull() ?: return treeUri
    val path = docId.substringAfter(':', docId).ifEmpty { storageRoot }
    return if (docId.startsWith("primary:")) "~/$path" else path
}

@Composable
private fun GroveNavigation(
    settings: GroveSettings,
    viewModel: AppViewModel,
    deepLinkIntent: android.content.Intent? = null,
    onDeepLinkConsumed: (android.content.Intent) -> Unit = {},
) {
    val navController = rememberNavController()
    val activity = androidx.activity.compose.LocalActivity.current
    // Set when a bloom://capture or bloom://note deep link (widget, notification,
    // shortcut) arrives with no real prior navigation on the back stack -- see
    // the "hasNoRealBackStack" check below. CAPTURE's onDismiss, CAPTURE_TEMPLATE's
    // onClose/onSaved, and NOTE's leaveNote read this to close by finishing the
    // Activity (back to wherever the user was before Grove) rather than by
    // popping the nav back stack onto Notebooks, which the user never chose to
    // visit. CAPTURE_TEMPLATE and NOTE clear it on disposal (however they're
    // left) so it can never leak into a later, ordinary in-app capture/note; the
    // "Manage templates" escape hatch off the picker clears it explicitly
    // since that's a deliberate trip further into the app, not a close.
    var closeActivityOnExit by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    // Read mode's breadcrumb "Notebooks" segment (see popToNotebooksHome).
    val openNotebooksHome: () -> Unit = { navController.popToNotebooksHome() }
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    // Every linked-notes gate goes through the scope: Off, no folder and a
    // missing folder all hide the same features (linkednotes/LinkedNotesFeatures).
    val linkedNotesScope by viewModel.linkedNotesScope.collectAsStateWithLifecycle()
    val linkedNotes = remember(linkedNotesScope, settings) {
        com.rrajath.grove.linkednotes.LinkedNotesFeatures.of(linkedNotesScope, settings)
    }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
            as com.rrajath.grove.GroveApplication

    // Launcher shortcuts, the capture widget, and the persistent capture
    // notification all launch bloom:// VIEW intents; NavHost doesn't consume
    // the hosting Activity's intent on its own, so route it through here on
    // both cold start and a warm-start onNewIntent (see MainActivity).
    val consumeDeepLink by rememberUpdatedState(onDeepLinkConsumed)
    LaunchedEffect(deepLinkIntent) {
        val intent = deepLinkIntent ?: return@LaunchedEffect
        val uri = intent.data
        try {
            val action = intent.action
            if (uri == null) return@LaunchedEffect
            if (action == android.content.Intent.ACTION_VIEW && DeepLinks.isAppScheme(uri.scheme)) {
                // deepLinkIsColdStart (true process cold start) turned out not to
                // track what actually matters: Grove's singleTask launchMode means
                // a widget/notification tap almost always redelivers onto an
                // *already-running* task via onNewIntent, so that flag was false in
                // the overwhelmingly common case and this never fired. What
                // determines whether "back" out of the target should exit the app
                // (rather than reveal whatever's underneath) is whether the
                // back stack, at the moment this deep link arrives, holds any
                // *real* prior navigation -- i.e. more than just the graph's own
                // mandatory start-destination entry. A size of 1 covers both a
                // genuine cold start and a warm start where the app was merely
                // sitting idle on Notebooks; either way there's nothing the user
                // actually visited to return to, so leaving should exit to
                // wherever the tap came from instead of surfacing Notebooks.
                val hasNoRealBackStack = navController.previousBackStackEntry == null
                if (hasNoRealBackStack && (uri.host == "capture" || uri.host == "note")) {
                    closeActivityOnExit = true
                }
                // A bloom://capture/{templateId} arrival is a launcher shortcut
                // tap; tell the system so it can rank that shortcut by usage.
                if (uri.host == "capture") {
                    uri.pathSegments.firstOrNull()?.let { ShortcutSyncer.reportShortcutUsed(app, it) }
                }
                navController.handleDeepLink(intent)
                return@LaunchedEffect
            }
            // A .org file opened from outside Grove (file manager, "Open with",
            // or Grove set as its default handler; see the file-open intent-filter
            // on MainActivity in the manifest). This isn't one of the bloom://
            // NavDeepLinks above -- there's no route pattern an arbitrary
            // content:// / file:// URI could match -- so it's resolved by hand:
            // match the tapped file's name against a notebook already indexed in
            // the vault and open its outline.
            if ((action == android.content.Intent.ACTION_VIEW || action == android.content.Intent.ACTION_EDIT) &&
                (uri.scheme == "content" || uri.scheme == "file")
            ) {
                val requestedName = externalOrgFileName(app, uri)
                val match = requestedName?.let { name ->
                    // Room index, not vault.notebooks(): this only needs file
                    // names, and the index is already populated without parsing
                    // every notebook (PERFORMANCE_AUDIT_2026-09-16 F7).
                    val known = app.database.indexDao().notebooks()
                        .map { Notebook(it.fileName, it.noteCount, it.lastModified) }
                    matchOpenedFileToNotebook(name, known)
                }
                if (match != null) {
                    navController.navigate(Routes.outline(match.fileName, autoOpen = true)) { launchSingleTop = true }
                } else {
                    android.widget.Toast.makeText(
                        app,
                        if (requestedName != null) {
                            app.getString(R.string.nav_open_file_not_in_vault, requestedName, app.getString(R.string.app_name))
                        } else {
                            app.getString(R.string.nav_open_file_failed, app.getString(R.string.app_name))
                        },
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
            }
        } finally {
            // Navigated (or found nothing to do): the Intent is spent. Clearing
            // it here is what stops a cancelled capture from returning after a
            // process-death recreation or an uncovered configuration change.
            // Passes the exact Intent handled so a newer one that arrived
            // mid-resolve (cancelling this effect) is left untouched.
            consumeDeepLink(intent)
        }
    }

    fun closeDrawerAnd(action: () -> Unit) {
        scope.launch { drawerState.close() }
        action()
    }

    val newBadgeState by viewModel.newBadgeState.collectAsStateWithLifecycle()
    // Memoized on newBadgeState alone: an unrelated settings write (see C1,
    // PERFORMANCE_AUDIT 2026-09-16) must not hand every NewDot/NewDotBadge
    // consumer a fresh NewBadges instance through LocalNewBadges.
    val onFeaturesSeen by rememberUpdatedState(viewModel::markNewFeaturesSeen)
    val newBadges = remember(newBadgeState) { NewBadges(newBadgeState) { ids -> onFeaturesSeen(ids) } }

    val whatsNewHistory by viewModel.whatsNewHistory.collectAsStateWithLifecycle()
    // A dot on Settings › About › What's New while the running build carries changes the user
    // hasn't opened the screen for; opening it stamps the build seen (also killing the launch modal).
    val whatsNewHasUnseen = settings.lastSeenChangelogBuild != com.rrajath.grove.BuildConfig.VERSION_CODE
    LaunchedEffect(Unit) { viewModel.loadWhatsNewHistory() }
    // Resolve today's daily note while the drawer is opening, so a tap on its Dailies
    // row finds the note already parsed (DailyNoteLookup) and renders at once.
    LaunchedEffect(drawerState.targetValue, linkedNotes.dailies) {
        if (drawerState.targetValue == DrawerValue.Open && linkedNotes.dailies) {
            app.dailyNoteLookup.warm()
        }
    }

    val liveClock by viewModel.liveClock.collectAsStateWithLifecycle()
    // ModalNavigationDrawer keeps drawerContent composed offscreen while closed;
    // don't mount SidebarClockCard's 1s ticker and pulse animation until visible.
    val drawerVisible by remember(drawerState) {
        derivedStateOf { drawerState.isOpen || drawerState.isAnimationRunning || drawerState.targetValue == DrawerValue.Open }
    }

    val clockStarts by app.clockService.startSeconds.exact.collectAsStateWithLifecycle()

    // Width of the drawer sheet, so the page behind can shrink in step with it.
    var drawerWidthPx by remember { mutableStateOf(0) }
    // Remembered so GroveApp recompositions don't hand the layer a new lambda; it reads
    // both states itself, in the draw phase.
    val drawerFraction = remember(drawerState) {
        { drawerOpenFraction(drawerState.currentOffset, drawerWidthPx) }
    }

    CompositionLocalProvider(
        LocalNewBadges provides newBadges,
        com.rrajath.grove.ui.components.clock.LocalClockStarts provides clockStarts,
    ) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = currentRoute == Routes.NOTEBOOKS,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.grove.surface,
                // Rounded on the end side only (direction-aware, so the left side in RTL).
                // No Modifier.background here: an unclipped fill squares off these corners.
                drawerShape = RoundedCornerShape(
                    topEnd = DRAWER_SHEET_CORNER,
                    bottomEnd = DRAWER_SHEET_CORNER,
                ),
                modifier = Modifier.onSizeChanged { drawerWidthPx = it.width },
            ) {
                GroveDrawerContent(
                    currentRoute = currentRoute,
                    vaultPath = vaultDisplayPath(settings.vault),
                    savedSearches = viewModel.savedSearches.collectAsStateWithLifecycle().value,
                    favorites = favorites,
                    logoFollowsTheme = settings.syncAppIconWithTheme,
                    showDailies = linkedNotes.dailies,
                    todayShortLabel = remember {
                        LocalDates.format(java.time.LocalDate.now(), "EEEd", "EEE d")
                    },
                    onNavigate = { route -> closeDrawerAnd { navController.navigate(route) } },
                    onDeleteSavedSearch = { viewModel.deleteSavedSearch(it.id) },
                    onRenameSavedSearch = { id, name -> viewModel.renameSavedSearch(id, name) },
                    onMoveSavedSearch = { id, delta -> viewModel.moveSavedSearch(id, delta) },
                    onDeleteFavorite = { viewModel.removeFavorite(it.fileName, it.lineIndex, it.customId) },
                    onRenameFavorite = { fav, title -> viewModel.renameFavorite(fav.fileName, fav.lineIndex, title, fav.customId) },
                    onMoveFavorite = { fav, delta -> viewModel.moveFavorite(fav.fileName, fav.lineIndex, delta, fav.customId) },
                    clock = liveClock?.takeIf { drawerVisible && settings.clockCardPlacement.inSidebar },
                    // Close the drawer first, so its scrim doesn't cover the Undo snackbar.
                    onClockOut = { clock -> closeDrawerAnd { viewModel.clockOut(clock) } },
                    onClockCancel = { clock -> closeDrawerAnd { viewModel.cancelClock(clock) } },
                )
            }
        },
    ) {
    Box(
        Modifier
            .fillMaxSize()
            .drawerPushBack(drawerBackdropColor(MaterialTheme.grove), drawerFraction),
    ) {
        NavHost(
            navController = navController,
            startDestination = if (settings.onboardingDone || TestVaultHook.skipOnboarding) {
                Routes.NOTEBOOKS
            } else {
                Routes.ONBOARDING
            },
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.grove.bg),
            // Predictive-back fade-through (see ui/nav/NavTransitions.kt). NavHost
            // seeks these with the system back gesture's progress, so the previous
            // screen fades in as far as the user has dragged and rewinds on release.
            enterTransition = navEnterTransition,
            exitTransition = navExitTransition,
            popEnterTransition = navPopEnterTransition,
            popExitTransition = navPopExitTransition,
        ) {
            screen(Routes.ONBOARDING) {
                OnboardingScreen(
                    onDone = {
                        viewModel.completeOnboarding()
                        navController.navigate(Routes.NOTEBOOKS) {
                            popUpTo(Routes.ONBOARDING) { inclusive = true }
                        }
                    },
                    onFolderPicked = viewModel::setVaultTreeUri,
                )
            }
            screen(Routes.NOTEBOOKS) {
                val leaveServer = leaveServerViewModel(settings.vault)
                NotebooksScreen(
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onOpenSearch = { navController.navigate(Routes.search()) },
                    onOpenCapture = { navController.navigate(Routes.CAPTURE) },
                    // autoOpen: with Roam's "open small files as one note" on, a
                    // file under the line limit lands on the whole-file view instead.
                    onOpenNotebook = { id -> navController.navigate(Routes.outline(id, autoOpen = true)) },
                    onOpenConflict = { id -> navController.navigate(Routes.conflict(id)) },
                    dock = com.rrajath.grove.settings.resolveDock(settings.notebooksDockLeft, settings.notebooksDockRight, linkedNotes),
                    onOpenAgenda = { navController.navigate(Routes.AGENDA) },
                    onOpenDailies = { navController.navigate(Routes.dailies()) },
                    onOpenLinkedNode = { target -> lookupTargetRoute(target)?.let { navController.navigate(it) } },
                    liveClock = liveClock,
                    showClockBanner = settings.clockCardPlacement.onNotebooks,
                    serverSync = serverSyncViewModel(settings.vault),
                    onOpenSyncLog = { navController.navigate(Routes.SYNC_LOG) },
                    onServerSignIn = { loginMissing -> navController.navigate(serverSignInRoute(loginMissing)) },
                    onSeeSkippedFiles = { navController.navigate(Routes.SERVER_SKIPPED_FILES) },
                    onSwitchToFolder = { leaveServer?.switchToFolder() },
                    onOpenClock = { clock ->
                        navController.navigate(Routes.note(NoteRef(clock.fileName, clock.lineIndex).encode()))
                    },
                    onClockOut = viewModel::clockOut,
                    onClockCancel = viewModel::cancelClock,
                )
                leaveServer?.let { LeaveServerDialogs(it) }
            }
            screen(
                Routes.OUTLINE,
                // Test builds only: bloom://outline/{file} lets the Roam macrobenchmark
                // open a probe note directly instead of scrolling a 10k-file list.
                deepLinks = if (com.rrajath.grove.BuildConfig.TEST_HOOKS) DeepLinks.navDeepLinks(Routes.OUTLINE) else emptyList(),
            ) { entry ->
                val notebookId = entry.arguments?.getString("notebookId").orEmpty()
                val narrowTo = entry.arguments?.getString("narrowTo")?.toIntOrNull()
                val autoOpen = entry.arguments?.getString("auto") == "true"
                val reveal = entry.arguments?.getString("reveal")?.toIntOrNull()
                val wholeFileLineLimit by wholeFileLineLimitOverride.collectAsState()
                OutlineScreen(
                    notebookId = notebookId,
                    narrowLineIndex = narrowTo,
                    revealLineIndex = reveal,
                    onBack = { navController.popBackStack() },
                    onViewFile = { fileName -> navController.navigate(Routes.file(fileName)) },
                    wholeFileLineLimit = wholeFileLineLimit,
                    autoOpenWholeFile = autoOpen && linkedNotes.openWholeFile,
                    linkedNotesScope = linkedNotesScope,
                    onResolveConflict = { navController.navigate(Routes.conflict(notebookId)) },
                    // Replace this outline entry, so Back from the file view returns
                    // to wherever the notebook was opened from, not to an outline
                    // the user never saw.
                    onAutoOpenWholeFile = { fileName ->
                        navController.navigate(Routes.file(fileName, settings.defaultNoteOpenMode.storageKey)) {
                            popUpTo(Routes.OUTLINE) { inclusive = true }
                        }
                    },
                    onWiden = {
                        navController.navigate(Routes.outline(notebookId)) {
                            popUpTo(Routes.OUTLINE) { inclusive = true }
                        }
                    },
                    // Pushed, not replaced: Back returns to the wider outline.
                    onNarrow = { line -> navController.navigate(Routes.outline(notebookId, narrowTo = line)) },
                    onOpenNote = { ref ->
                        // Always open in the mode configured in Settings.
                        navController.navigate(Routes.note(ref.encode(), settings.defaultNoteOpenMode.storageKey))
                    },
                    // A freshly created note opens straight in edit mode (blank heading).
                    onCreateNote = { ref -> navController.navigate(Routes.note(ref.encode(), "edit", isNew = true)) },
                    onSearchInNotebook = { navController.navigate(Routes.search(notebook = notebookId)) },
                    // The outline's ★ swipe action: OutlineScreen decides add vs. remove
                    // itself (it already resolves each row's favorite by customId to draw
                    // the star correctly) and, for adds, resolves a stable id first via
                    // viewModel.ensureStableId before calling onFavorite.
                    onFavorite = { fileName, lineIndex, title, customId ->
                        viewModel.addFavorite(fileName, lineIndex, title, customId)
                    },
                    onUnfavorite = { fileName, lineIndex, customId ->
                        viewModel.removeFavorite(fileName, lineIndex, customId)
                    },
                    favorites = remember(favorites, notebookId) { favoritesFor(favorites, notebookId) },
                    displayFlags = OutlineDisplayFlags(
                        tags = settings.showTagsInOutline,
                        timestamps = settings.showTimestampsInOutline,
                        keywords = settings.showKeywordsInOutline,
                    ),
                    onToggleDisplay = viewModel::setOutlineToggle,
                    showPreface = settings.showPreface,
                    showPropertyDrawers = settings.showPropertyDrawers,
                    showBacklinks = linkedNotes.backlinks,
                    onOpenPreface = { fileName -> navController.navigate(Routes.preface(fileName)) },
                    onOpenFileProperties = { fileName ->
                        navController.navigate(Routes.drawer(fileName, "fileProps"))
                    },
                )
            }
            screen(Routes.PREFACE) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                EditPrefaceScreen(
                    fileName = fileName,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.DRAWER) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                val noteId = entry.arguments?.getString("noteId")
                val region = when (entry.arguments?.getString("kind")) {
                    "headingProps" -> EditRegion.HEADING_PROPERTIES
                    "headingLog" -> EditRegion.HEADING_LOGBOOK
                    else -> EditRegion.FILE_PROPERTIES
                }
                EditRegionScreen(
                    fileName = fileName,
                    region = region,
                    noteId = noteId,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.BLOCK) { entry ->
                EditRegionScreen(
                    fileName = entry.arguments?.getString("fileName").orEmpty(),
                    region = EditRegion.BLOCK,
                    noteId = null,
                    blockLine = entry.arguments?.getString("line")?.toIntOrNull() ?: -1,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.FILE) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                // Local, not a nav argument, for the same reason as NOTE: the
                // Read/Edit toggle must not re-navigate.
                var mode by rememberSaveable(fileName) {
                    mutableStateOf(entry.arguments?.getString("mode") ?: "read")
                }
                // Hoisted, as on NOTE: the Read/Edit toggle never saves, so the
                // editor's unsaved buffer must outlive Edit mode for Read to render it.
                val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory)
                // Only this key at route scope, so typing doesn't recompose the route.
                val pendingKeyFlow = remember(editorViewModel) {
                    editorViewModel.state
                        .map { PendingEditKey(it.dirty, it.region, it.fileName, it.lineIndex) }
                        .distinctUntilChanged()
                }
                val pendingKey by pendingKeyFlow.collectAsStateWithLifecycle(
                    initialValue = PendingEditKey(dirty = false, region = null, fileName = "", lineIndex = -1),
                )
                val hasPendingEdit = pendingKey.dirty && pendingKey.region == EditRegion.WHOLE_FILE &&
                    pendingKey.fileName == fileName
                var confirmLeavePending by remember(fileName) { mutableStateOf(false) }
                // How the confirm dialog finishes leaving: Back, or the breadcrumb's Notebooks.
                var pendingExit by remember(fileName) { mutableStateOf<() -> Unit>({ navController.popBackStack() }) }
                val leaveVia: (() -> Unit) -> Unit = { exit ->
                    if (hasPendingEdit) { pendingExit = exit; confirmLeavePending = true } else exit()
                }
                val leaveRead: () -> Unit = { leaveVia { navController.popBackStack() } }
                androidx.activity.compose.BackHandler(enabled = mode == "read" && hasPendingEdit) { leaveRead() }
                if (confirmLeavePending) {
                    UnsavedNoteDialog(
                        message = stringResource(R.string.nav_whole_file_unsaved),
                        onSave = {
                            confirmLeavePending = false
                            editorViewModel.save { pendingExit() }
                        },
                        onDiscard = {
                            confirmLeavePending = false
                            pendingExit()
                        },
                        onDismiss = { confirmLeavePending = false },
                    )
                }
                if (mode == "edit") {
                    // The whole buffer in one editor. Back returns to the file's
                    // Read view (mirroring the intro editor), never straight out.
                    EditRegionScreen(
                        fileName = fileName,
                        region = EditRegion.WHOLE_FILE,
                        noteId = null,
                        onBack = { mode = "read" },
                        onSwitchToRead = { mode = "read" },
                        editModeFontSize = settings.editModeFontSize,
                        capitalizeHeadings = settings.capitalizeHeadings,
                        highlightCurrentLine = settings.highlightCurrentLine,
                        showLineNumbers = settings.showLineNumbers,
                        showBacklinks = linkedNotes.backlinks,
                        linkedNotesScope = linkedNotesScope,
                        roamSuggestionsEnabled = linkedNotes.suggestions,
                        onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                        viewModel = editorViewModel,
                    )
                } else {
                    // The buffer itself only here, where Read renders it.
                    val editorState by editorViewModel.state.collectAsStateWithLifecycle()
                    val pendingEdit = if (hasPendingEdit) {
                        PendingEdit(editorState.fileName, 0, editorState.buffer, wholeFile = true)
                    } else {
                        null
                    }
                    ReadFileScreen(
                        fileName = fileName,
                        onBack = leaveRead,
                        onEdit = { mode = "edit" },
                        onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                        // Explicit outline (no autoOpen): the filename tap must land
                        // on the outline even when this file would auto-open whole.
                        onOpenOutline = { target -> navController.navigate(Routes.outline(target)) },
                        onOpenNotebooks = { leaveVia(openNotebooksHome) },
                        onOpenDrawer = { kind, drawerRef ->
                            navController.navigate(Routes.drawer(drawerRef.fileName, kind, drawerRef.encode()))
                        },
                        onOpenBlock = { target, line -> navController.navigate(Routes.block(target, line)) },
                        onOpenPreface = { target -> navController.navigate(Routes.preface(target)) },
                        onOpenFileProperties = { target ->
                            navController.navigate(Routes.drawer(target, "fileProps"))
                        },
                        onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                        showPreface = settings.showPreface,
                        showPropertyDrawers = settings.showPropertyDrawers,
                        showBacklinks = linkedNotes.backlinks,
                        linkedNotesScope = linkedNotesScope,
                        readModeFontSize = settings.readModeFontSize,
                        favorites = remember(favorites, fileName) { favoritesFor(favorites, fileName) },
                        pendingEdit = pendingEdit,
                        onPendingBufferChanged = editorViewModel::onBufferChangedExternally,
                        onPendingPersisted = editorViewModel::onBufferPersistedElsewhere,
                        onSavePending = { editorViewModel.save() },
                    )
                }
            }
            // Date-to-date navigation (swipe / nav pill / Today / date picker) happens
            // inside DailyNoteScreen, not by re-navigating this route, so the route's
            // {date} is only the day it opens on.
            screen(Routes.DAILIES) { entry ->
                val dateArg = entry.arguments?.getString("date")
                val date = dateArg?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: java.time.LocalDate.now()
                com.rrajath.grove.ui.dailies.DailyNoteScreen(
                    initialDate = date,
                    onBack = { navController.popBackStack() },
                    onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                    onOpenOutline = { target -> navController.navigate(Routes.outline(target)) },
                    onOpenDailiesSettings = {
                        navController.navigate(dailiesLocationSettingsRoute())
                    },
                    showBacklinks = linkedNotes.backlinks,
                    linkedNotesScope = linkedNotesScope,
                    roamSuggestionsEnabled = linkedNotes.suggestions,
                    showPreface = settings.showPreface,
                    showPropertyDrawers = settings.showPropertyDrawers,
                    readModeFontSize = settings.readModeFontSize,
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                    onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                )
            }
            screen(
                Routes.NOTE,
                deepLinks = DeepLinks.navDeepLinks(Routes.NOTE),
            ) { entry ->
                val noteId = entry.arguments?.getString("noteId").orEmpty()
                val isNew = entry.arguments?.getString("isNew") == "true"
                val clockInOnOpen = entry.arguments?.getString("clockIn") == "true"
                val revealLine = entry.arguments?.getString("revealLine")?.toIntOrNull()
                val ref = NoteRef.decode(noteId)
                if (ref == null) {
                    navController.popBackStack()
                } else {
                    // A bloom://note/{id} deep link opened straight from a widget
                    // tap or notification, with no real prior navigation on the
                    // back stack (see "hasNoRealBackStack" above), puts this
                    // Activity's back stack under this entry to NOTEBOOKS --
                    // Navigation's deep-link synthesis, not anywhere the user
                    // actually visited -- so leaving this note by popping would
                    // surface the Notebooks list instead of returning to the
                    // widget/home screen the task was opened from. Mirrors
                    // closeActivityOnExit's use for CAPTURE/CAPTURE_TEMPLATE above.
                    // Cleared (like TEMPLATE's "Manage templates" escape hatch)
                    // the moment the user deliberately navigates further into the
                    // app from here, so a later back only exits the app for this
                    // one direct landing, not for anything pushed on top of it.
                    androidx.compose.runtime.DisposableEffect(Unit) {
                        onDispose { closeActivityOnExit = false }
                    }
                    val leaveNote: () -> Unit = {
                        if (closeActivityOnExit) activity?.finish() else navController.popBackStack()
                    }
                    // Local, not a nav argument: switching read <-> edit for this
                    // same note must not re-navigate, or it re-triggers the full-screen
                    // enter/exit transition meant for moving between distinct screens.
                    var mode by rememberSaveable(noteId) {
                        mutableStateOf(entry.arguments?.getString("mode") ?: "read")
                    }
                    // Line of the subheading double-tapped in read mode, if any; carried
                    // alongside `mode` (not a nav arg) so the mode toggle keeps not
                    // re-navigating/re-triggering the enter/exit transition.
                    var editTargetLine by rememberSaveable(noteId) { mutableStateOf<Int?>(null) }
                    // Hoisted so read mode can see what the editor is holding: the
                    // Read/Edit toggle writes nothing, so an unsaved buffer has to
                    // survive the switch and be rendered by read mode (PendingEdit).
                    // Same ViewModelStore (this back-stack entry) as the one
                    // EditNoteScreen would create for itself.
                    val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory)
                    // Only this key is collected at route scope (see PendingEditKey):
                    // typing changes editorState.buffer on every keystroke, but not
                    // dirty/region/fileName/lineIndex, so this route no longer
                    // recomposes while the user types in edit mode.
                    val pendingEditKeyFlow = remember(editorViewModel) {
                        editorViewModel.state
                            .map { PendingEditKey(it.dirty, it.region, it.fileName, it.lineIndex) }
                            .distinctUntilChanged()
                    }
                    val pendingKey by pendingEditKeyFlow.collectAsStateWithLifecycle(
                        initialValue = PendingEditKey(dirty = false, region = null, fileName = "", lineIndex = -1),
                    )
                    val hasPendingEdit = pendingKey.dirty && pendingKey.region == null &&
                        pendingKey.fileName == ref.fileName && !ref.isIntro
                    // Leaving the note entirely (not the Read/Edit toggle, which never
                    // validates or writes) mirrors EditNoteScreen's own leave(): a
                    // just-created, never-titled note offers to discard it outright;
                    // any other unsaved buffer asks to save or discard; saving with a
                    // still-blank heading is blocked the same way trySave() blocks it.
                    var confirmLeavePending by remember(noteId) { mutableStateOf(false) }
                    var confirmDiscardBlankHeadingRead by remember(noteId) { mutableStateOf(false) }
                    var showEmptyHeadingAlertRead by remember(noteId) { mutableStateOf(false) }
                    // How the confirm dialogs finish leaving: Back (leaveNote), or the
                    // breadcrumb's Notebooks segment.
                    var pendingExit by remember(noteId) { mutableStateOf(leaveNote) }
                    val leaveVia: (() -> Unit) -> Unit = { exit ->
                        pendingExit = exit
                        when {
                            isNew && editorViewModel.isCurrentHeadingBlank() -> confirmDiscardBlankHeadingRead = true
                            hasPendingEdit -> confirmLeavePending = true
                            else -> exit()
                        }
                    }
                    val leaveRead: () -> Unit = { leaveVia(leaveNote) }
                    androidx.activity.compose.BackHandler(
                        // A brand-new, still-blank note has nothing dirty (nothing was
                        // ever typed), so hasPendingEdit alone would miss it and let the
                        // system back gesture skip leaveRead()'s blank-heading check.
                        // Also enabled whenever closeActivityOnExit is set: the plain
                        // case (nothing pending) would otherwise fall through to
                        // NavController's default system-back handling, which pops
                        // straight to NOTEBOOKS instead of routing through leaveNote().
                        enabled = closeActivityOnExit || (mode == "read" &&
                            (hasPendingEdit || (isNew && editorViewModel.isCurrentHeadingBlank()))),
                    ) { leaveRead() }
                    if (confirmLeavePending) {
                        UnsavedNoteDialog(
                            onSave = {
                                confirmLeavePending = false
                                if (editorViewModel.isCurrentHeadingBlank()) {
                                    showEmptyHeadingAlertRead = true
                                } else {
                                    editorViewModel.save { pendingExit() }
                                }
                            },
                            onDiscard = {
                                confirmLeavePending = false
                                pendingExit()
                            },
                            onDismiss = { confirmLeavePending = false },
                        )
                    }
                    if (confirmDiscardBlankHeadingRead) {
                        DiscardBlankHeadingDialog(
                            onDiscard = {
                                confirmDiscardBlankHeadingRead = false
                                // Refused (the note changed in the file): show it in edit mode, where the snackbar says why.
                                editorViewModel.deleteSubtree(onRefused = { mode = "edit" }, onDeleted = { pendingExit() })
                            },
                            // Send the user into edit mode to actually fix the heading,
                            // rather than strand them on a read view with nothing to show.
                            onKeepEditing = { confirmDiscardBlankHeadingRead = false; mode = "edit" },
                        )
                    }
                    if (showEmptyHeadingAlertRead) {
                        EmptyHeadingAlertDialog(onDismiss = { showEmptyHeadingAlertRead = false })
                    }
                    if (mode == "edit" && ref.isIntro) {
                        // The intro has no heading to edit as a subtree: its editor is
                        // scoped to just that content, since the preface and the file's
                        // property drawer have editors of their own. Back returns to the
                        // intro read view.
                        EditIntroScreen(
                            fileName = ref.fileName,
                            onBack = { mode = "read" },
                            editModeFontSize = settings.editModeFontSize,
                            capitalizeHeadings = settings.capitalizeHeadings,
                            highlightCurrentLine = settings.highlightCurrentLine,
                            showLineNumbers = settings.showLineNumbers,
                            roamSuggestionsEnabled = linkedNotes.suggestions,
                        )
                    } else if (mode == "edit") {
                        EditNoteScreen(
                            noteRef = ref,
                            isNewNote = isNew,
                            initialCursorLine = editTargetLine,
                            editModeFontSize = settings.editModeFontSize,
                            newNoteCursor = settings.newNoteCursor,
                            capitalizeHeadings = settings.capitalizeHeadings,
                            highlightCurrentLine = settings.highlightCurrentLine,
                            showLineNumbers = settings.showLineNumbers,
                            roamSuggestionsEnabled = linkedNotes.suggestions,
                            onBack = leaveNote,
                            onSwitchToRead = { editTargetLine = null; mode = "read" },
                            viewModel = editorViewModel,
                        )
                    } else {
                        // The full buffer is only ever needed here, to splice the
                        // unsaved edit into the read-mode render — collected here
                        // rather than at route scope so typing in edit mode (where
                        // this branch isn't composed) can't trigger it.
                        val editorState by editorViewModel.state.collectAsStateWithLifecycle()
                        val pendingEdit = if (hasPendingEdit) {
                            PendingEdit(editorState.fileName, editorState.lineIndex, editorState.buffer)
                        } else {
                            null
                        }
                        ReadNoteScreen(
                            noteRef = ref,
                            clockInOnOpen = clockInOnOpen,
                            revealBodyLine = revealLine,
                            onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                            onBack = leaveRead,
                            pendingEdit = pendingEdit,
                            onPendingBufferChanged = editorViewModel::onBufferChangedExternally,
                            onPendingPersisted = editorViewModel::onBufferPersistedElsewhere,
                            onSavePending = {
                                if (editorViewModel.isCurrentHeadingBlank()) {
                                    showEmptyHeadingAlertRead = true
                                } else {
                                    editorViewModel.save()
                                }
                            },
                            onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                            onOpenOutline = { fileName -> navController.navigate(Routes.outline(fileName, autoOpen = true)) },
                            onEdit = { targetLine -> editTargetLine = targetLine; mode = "edit" },
                            // null (file breadcrumb) opens the full outline; a heading's
                            // line index narrows the outline to that heading's subtree.
                            onOpenBreadcrumb = { targetLine ->
                                navController.navigate(Routes.outline(ref.fileName, targetLine))
                            },
                            onOpenNotebooks = { leaveVia(openNotebooksHome) },
                            onOpenDrawer = { kind, drawerRef ->
                                navController.navigate(Routes.drawer(drawerRef.fileName, kind, drawerRef.encode()))
                            },
                            onOpenBlock = { fileName, line ->
                                navController.navigate(Routes.block(fileName, line))
                            },
                            showPropertyDrawers = settings.showPropertyDrawers,
                            readModeFontSize = settings.readModeFontSize,
                            favorites = remember(favorites, ref.fileName) { favoritesFor(favorites, ref.fileName) },
                            // The intro just got a blank heading (a metadata action
                            // needed one); re-open the file at that heading so it
                            // continues as an ordinary note, replacing this entry.
                            onPromotedToHeading = { line ->
                                navController.navigate(
                                    Routes.note(NoteRef(ref.fileName, line).encode(), mode = "read")
                                ) {
                                    popUpTo(entry.destination.route ?: Routes.NOTE) { inclusive = true }
                                }
                            },
                        )
                    }
                }
            }
            screen(
                Routes.REMINDER,
                deepLinks = DeepLinks.navDeepLinks(Routes.REMINDER),
            ) { entry ->
                ReminderResolveScreen(
                    fileName = entry.arguments?.getString("fileName").orEmpty(),
                    headingPath = entry.arguments?.getString("headingPath").orEmpty(),
                    level = entry.arguments?.getString("level")?.toIntOrNull() ?: 1,
                    onResolved = { ref ->
                        val clockIn = entry.arguments?.getString("clockIn") == "true"
                        navController.navigate(
                            Routes.note(ref.encode(), mode = "read", clockIn = clockIn)
                        ) { popUpTo(Routes.REMINDER) { inclusive = true } }
                    },
                    onFailed = {
                        navController.navigate(Routes.NOTEBOOKS) {
                            popUpTo(Routes.REMINDER) { inclusive = true }
                        }
                    },
                )
            }
            screen(
                Routes.CAPTURE,
                deepLinks = DeepLinks.navDeepLinks(Routes.CAPTURE),
            ) { entry ->
                CapturePickerSheet(
                    // A quick double back-press used to pop twice: once from the
                    // sheet's own onDismissRequest and once from the system back
                    // dispatcher. On the widget's shallow deep-link back stack
                    // that popped past the start destination and left the NavHost
                    // empty (a blank white screen). Ignore the second callback:
                    // the entry is no longer RESUMED once it has been popped.
                    onDismiss = {
                        if (entry.isResumed()) {
                            if (closeActivityOnExit) activity?.finish() else navController.popBackStack()
                        }
                    },
                    onPickTemplate = { template ->
                        navController.navigate(Routes.capture(template.id)) {
                            popUpTo(Routes.CAPTURE) { inclusive = true }
                        }
                    },
                    onManage = {
                        // Deliberately going deeper into the app rather than
                        // closing out of the capture flow -- this must not
                        // finish the Activity once Settings is reached.
                        closeActivityOnExit = false
                        navController.navigate(Routes.SETTINGS_CAPTURE_TEMPLATES) {
                            popUpTo(Routes.CAPTURE) { inclusive = true }
                        }
                    },
                )
            }
            screen(
                Routes.CAPTURE_TEMPLATE,
                // Launcher shortcuts (and any caller) can jump straight into a
                // specific template's editor: bloom://capture/builtin-journal etc.
                deepLinks = DeepLinks.navDeepLinks(Routes.CAPTURE_TEMPLATE),
            ) { entry ->
                // Any way of leaving this screen consumes the flag, so it never
                // survives to affect an unrelated, later capture.
                androidx.compose.runtime.DisposableEffect(Unit) {
                    onDispose { closeActivityOnExit = false }
                }
                val closeCapture: () -> Unit = {
                    if (closeActivityOnExit) activity?.finish() else navController.popBackStack()
                }
                CaptureEditorScreen(
                    templateId = entry.arguments?.getString("templateId").orEmpty(),
                    onClose = closeCapture,
                    onSaved = { saved ->
                        closeCapture()
                        saved.snackFilePath?.let { viewModel.showCaptureSavedSnack(it, saved.ignored) }
                    },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    roamSuggestionsEnabled = linkedNotes.suggestions,
                    onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                    onOpenDailiesSettings = {
                        // Into Settings instead of out of the capture flow, as onManage
                        // does: reaching Settings must not finish the Activity.
                        closeActivityOnExit = false
                        navController.navigate(dailiesLocationSettingsRoute()) {
                            popUpTo(Routes.CAPTURE_TEMPLATE) { inclusive = true }
                        }
                    },
                )
            }
            screen(Routes.TEMPLATE_EDIT) { entry ->
                TemplateEditScreen(
                    templateId = entry.arguments?.getString("templateId").orEmpty(),
                    newKind = entry.arguments?.getString("kind")
                        ?.let { k -> com.rrajath.grove.capture.TemplateKind.entries.firstOrNull { it.name == k } }
                        ?: com.rrajath.grove.capture.TemplateKind.PLAIN,
                    dailiesDirectory = settings.orgRoamDailiesDirectory?.let(linkedNotesScope::resolve),
                    linkedNotesFolder = linkedNotesScope.folder.orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.SYNC_LOG) {
                SyncLogScreen(onBack = { navController.popBackStack() })
            }
            screen(
                Routes.SEARCH,
                deepLinks = DeepLinks.navDeepLinks(Routes.SEARCH),
            ) { entry ->
                SearchScreen(
                    initialQuery = entry.arguments?.getString("q"),
                    initialNotebook = entry.arguments?.getString("notebook"),
                    onBack = { navController.popBackStack() },
                    onOpenNote = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    onOpenTextMatch = { ref, bodyLine ->
                        navController.navigate(Routes.note(ref.encode(), revealLine = bodyLine))
                    },
                    onOpenOutline = { fileName -> navController.navigate(Routes.outline(fileName, autoOpen = true)) },
                    onShowInNotebook = { ref -> navController.navigate(Routes.outline(ref.fileName, reveal = ref.lineIndex)) },
                    runningClock = liveClock?.clock,
                )
            }
            screen(
                Routes.AGENDA,
                deepLinks = DeepLinks.agendaNavDeepLinks(),
            ) {
                AgendaScreen(
                    onBack = { navController.popBackStack() },
                    onOpenNote = { ref -> navController.navigate(Routes.note(ref.encode())) },
                    onShowInNotebook = { ref -> navController.navigate(Routes.outline(ref.fileName, reveal = ref.lineIndex)) },
                )
            }
            screen(Routes.CONFLICT) { entry ->
                ConflictScreen(
                    notebookId = entry.arguments?.getString("notebookId").orEmpty(),
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.SETTINGS) {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAppearance = { navController.navigate(Routes.SETTINGS_APPEARANCE) },
                    onOpenNotebooks = { navController.navigate(Routes.SETTINGS_NOTEBOOKS) },
                    onOpenCaptureTemplates = { navController.navigate(Routes.SETTINGS_CAPTURE_TEMPLATES) },
                    onOpenSync = { navController.navigate(Routes.SETTINGS_SYNC) },
                    onOpenNotes = { navController.navigate(Routes.SETTINGS_NOTES) },
                    onOpenAgenda = { navController.navigate(Routes.SETTINGS_AGENDA) },
                    onOpenClocking = { navController.navigate(Routes.SETTINGS_CLOCKING) },
                    onOpenWidget = { navController.navigate(Routes.SETTINGS_WIDGET) },
                    onOpenReminders = { navController.navigate(Routes.SETTINGS_REMINDERS) },
                    onOpenLinkedNotes = { navController.navigate(Routes.SETTINGS_LINKED_NOTES) },
                    onOpenAttachments = { navController.navigate(Routes.SETTINGS_ATTACHMENTS) },
                    onOpenSharing = { navController.navigate(Routes.SETTINGS_SHARING) },
                    onOpenBackup = { navController.navigate(Routes.SETTINGS_BACKUP) },
                    onOpenBugReport = { navController.navigate(Routes.SETTINGS_BUG_REPORT) },
                    onOpenTips = { navController.navigate(Routes.SETTINGS_TIPS) },
                    onOpenWhatsNew = { navController.navigate(Routes.SETTINGS_WHATS_NEW) },
                    onOpenDeveloper = { navController.navigate(Routes.SETTINGS_DEVELOPER) },
                    whatsNewHasUnseen = whatsNewHasUnseen,
                    settings = settings,
                    inlineControls = remember(viewModel) { inlineControls(viewModel) },
                    onOpenSetting = { spec ->
                        val highlight = spec.id.takeIf { spec.kind != SettingKind.PAGE }
                        navController.navigate(Routes.settingsPage(spec.page.route, highlight))
                    },
                )
            }
            settingsScreen(Routes.SETTINGS_APPEARANCE) {
                SettingsAppearanceScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetThemeMode = viewModel::setThemeMode,
                    onSetLightTheme = viewModel::setLightTheme,
                    onSetDarkTheme = viewModel::setDarkTheme,
                    onSetSyncAppIconWithTheme = viewModel::setSyncAppIconWithTheme,
                    onSetAppFontSize = viewModel::setAppFontSize,
                    onSetUiDateLocale = viewModel::setUiDateLocale,
                )
            }
            settingsScreen(Routes.SETTINGS_NOTEBOOKS) {
                SettingsNotebooksScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetShowNotebookFileIcons = viewModel::setShowNotebookFileIcons,
                    onSetFlattenNotebookFolders = viewModel::setFlattenNotebookFolders,
                    onSetNotebookDisplayNameMode = viewModel::setNotebookDisplayNameMode,
                    onSetNotebookSortKey = viewModel::setNotebookSortKey,
                    onSetNotebookSortAscending = viewModel::setNotebookSortAscending,
                    onSetIgnoreList = viewModel::setIgnoreList,
                    linkedNotes = linkedNotes,
                    onSetNotebooksDockLeft = viewModel::setNotebooksDockLeft,
                    onSetNotebooksDockRight = viewModel::setNotebooksDockRight,
                )
            }
            settingsScreen(Routes.SETTINGS_CAPTURE_TEMPLATES, deepLink = true) {
                SettingsCaptureTemplatesScreen(
                    settings = settings,
                    linkedNotes = linkedNotes,
                    linkedNotesScope = linkedNotesScope,
                    onBack = { navController.popBackStack() },
                    onEditTemplate = { id -> navController.navigate(Routes.templateEdit(id)) },
                    onAddTemplate = { kind -> navController.navigate(Routes.newTemplate(kind)) },
                    onSetCaptureNotification = viewModel::setCaptureNotification,
                )
            }
            settingsScreen(Routes.SETTINGS_SYNC) {
                val app = LocalContext.current.applicationContext as GroveApplication
                val remoteVault = settings.vault?.takeIf { it.backend is VaultBackend.Remote }
                // Read again each time the page opens: the setup screen may have changed it.
                val account by produceState<com.rrajath.grove.sync.remote.RemoteAccount?>(null, remoteVault) {
                    value = remoteVault?.let {
                        withContext(app.dispatchers.io) { app.remoteAccounts.load(it.id) }
                    }
                }
                val serverSync = serverSyncViewModel(settings.vault)
                var showServerSync by rememberSaveable { mutableStateOf(false) }
                val leaveServer = leaveServerViewModel(settings.vault)
                SettingsSyncScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetSyncMode = viewModel::setSyncMode,
                    onSetPeriodicMinutes = viewModel::setPeriodicSyncMinutes,
                    onOpenSyncLog = { navController.navigate(Routes.SYNC_LOG) },
                    onSetVaultUri = viewModel::setVaultTreeUri,
                    onOpenWebDav = { navController.navigate(Routes.SETTINGS_WEBDAV) },
                    server = account?.label(),
                    serverName = account?.name?.ifBlank { null },
                    serverStatus = serverSync?.let { vm ->
                        vm.state.collectAsStateWithLifecycle().value?.let { serverStatusSummary(it) }
                    },
                    onOpenServerStatus = { showServerSync = true },
                    onSwitchToFolder = { leaveServer?.switchToFolder() },
                    onDisconnect = { leaveServer?.disconnect() },
                )
                leaveServer?.let { LeaveServerDialogs(it) }
                if (serverSync != null) {
                    ServerSyncSheets(
                        serverSync,
                        showDetails = showServerSync,
                        onDetailsClosed = { showServerSync = false },
                        onOpenLog = { navController.navigate(Routes.SYNC_LOG) },
                        onOpenConflict = { navController.navigate(Routes.conflict(it)) },
                        onServerSignIn = { loginMissing -> navController.navigate(serverSignInRoute(loginMissing)) },
                        onSwitchToFolder = { leaveServer?.switchToFolder() },
                    )
                }
            }
            if (BuildConfig.REMOTE_VAULTS) {
                screen(Routes.SETTINGS_WEBDAV) {
                    SettingsWebDavScreen(onBack = { navController.popBackStack() })
                }
                screen(Routes.SERVER_SKIPPED_FILES) {
                    SkippedFilesScreen(
                        viewModel(factory = ServerSyncViewModel.Factory),
                        onBack = { navController.popBackStack() },
                    )
                }
                dialog(Routes.SERVER_SIGN_IN, deepLinks = DeepLinks.navDeepLinks(Routes.SERVER_SIGN_IN)) {
                    val vm: ServerSyncViewModel = viewModel(factory = ServerSyncViewModel.Factory)
                    val result by vm.signInResult.collectAsStateWithLifecycle()
                    LaunchedEffect(result) { if (result == SignInResult.DONE) navController.popBackStack() }
                    ServerSignInDialog(
                        notSaved = result == SignInResult.NOT_SAVED,
                        onSignIn = vm::signIn,
                        onDismiss = { navController.popBackStack() },
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_NOTES) {
                SettingsNotesScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetTodoKeywords = viewModel::setTodoKeywords,
                    onSetDefaultPriority = viewModel::setDefaultPriority,
                    onSetNoteOpenMode = viewModel::setDefaultNoteOpenMode,
                    onSetReadModeFontSize = viewModel::setReadModeFontSize,
                    onSetEditModeFontSize = viewModel::setEditModeFontSize,
                    onSetShowPreface = viewModel::setShowPreface,
                    onSetShowPropertyDrawers = viewModel::setShowPropertyDrawers,
                    onSetAddId = viewModel::setAddIdToNewNotes,
                    onSetAddCreated = viewModel::setAddCreatedToNewNotes,
                    onSetNewNoteCursor = viewModel::setNewNoteCursor,
                    onSetAutoSaveNotes = viewModel::setAutoSaveNotes,
                    onSetCapitalizeHeadings = viewModel::setCapitalizeHeadings,
                    onSetHighlightCurrentLine = viewModel::setHighlightCurrentLine,
                    onSetShowLineNumbers = viewModel::setShowLineNumbers,
                    onSetAutoArchiveDoneItems = viewModel::setAutoArchiveDoneItems,
                    onOpenArchiveLocationPicker = viewModel::startArchiveLocationPick,
                    onSetOrgDateLocale = viewModel::setOrgDateLocale,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_archive_picker_title),
                        confirmLabel = stringResource(R.string.settings_archive_picker_confirm),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_AGENDA) {
                SettingsAgendaScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetAgendaSwipeLeftAction = viewModel::setAgendaSwipeLeftAction,
                    onSetAgendaSwipeRightAction = viewModel::setAgendaSwipeRightAction,
                    onSetAgendaDeadlineWarningDays = viewModel::setAgendaDeadlineWarningDays,
                    onSetWeekStart = viewModel::setWeekStart,
                    onSetAgendaCalendarWeekColumns = viewModel::setAgendaCalendarWeekColumns,
                    onSetAgendaCalendarShowDone = viewModel::setAgendaCalendarShowDone,
                )
            }
            settingsScreen(Routes.SETTINGS_CLOCKING) {
                SettingsClockingScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetClockInState = viewModel::setClockInState,
                    onSetClockOutState = viewModel::setClockOutState,
                    onSetClockOutWhenDone = viewModel::setClockOutWhenDone,
                    onSetDiscardZeroClocks = viewModel::setDiscardZeroClocks,
                    onSetClockNotification = viewModel::setClockNotification,
                    onSetClockCardPlacement = viewModel::setClockCardPlacement,
                )
            }
            settingsScreen(Routes.SETTINGS_WIDGET) {
                SettingsWidgetScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetAgendaWidgetTransparency = viewModel::setAgendaWidgetTransparency,
                    onSetAgendaWidgetDaysAhead = viewModel::setAgendaWidgetDaysAhead,
                    onSetAgendaWidgetShowFileName = viewModel::setAgendaWidgetShowFileName,
                    onSetAgendaWidgetShowTags = viewModel::setAgendaWidgetShowTags,
                    onSetAgendaWidgetShowPriority = viewModel::setAgendaWidgetShowPriority,
                    onSetAgendaWidgetFontSize = viewModel::setAgendaWidgetFontSize,
                    onOpenQuickAddTargetPicker = viewModel::startQuickAddTargetPick,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_quick_add_picker_title),
                        confirmLabel = stringResource(R.string.settings_quick_add_picker_confirm_heading),
                        topLevelConfirmLabel = stringResource(R.string.settings_quick_add_picker_confirm_file),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_REMINDERS) {
                SettingsRemindersScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetRemindersEnabled = viewModel::setRemindersEnabled,
                    onSetMorningBriefEnabled = viewModel::setMorningBriefEnabled,
                    onSetNotifyUntimedTasks = viewModel::setNotifyUntimedTasks,
                    onSetDefaultReminderTime = viewModel::setDefaultReminderTime,
                    onSetReminderLeadTime = viewModel::setReminderLeadTime,
                )
            }
            settingsScreen(Routes.SETTINGS_SHARING) {
                SettingsSharingScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onOpenShareTargetPicker = viewModel::startShareTargetPick,
                    onSetShareInsertPlacement = viewModel::setShareInsertPlacement,
                    onSetFetchSharedLinkTitles = viewModel::setFetchSharedLinkTitles,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_share_picker_title),
                        confirmLabel = stringResource(R.string.settings_share_picker_confirm_heading),
                        topLevelConfirmLabel = stringResource(R.string.settings_share_picker_confirm_file),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_LINKED_NOTES, deepLink = true) {
                SettingsLinkedNotesScreen(
                    settings = settings,
                    state = linkedNotesScope.state,
                    directories = viewModel.directories.collectAsStateWithLifecycle().value,
                    onBack = { navController.popBackStack() },
                    onSetFolder = viewModel::setOrgRoamFolder,
                    onChangeFolder = viewModel::changeOrgRoamFolder,
                    onSetShowBacklinks = viewModel::setLinkedNotesShowBacklinks,
                    onSetShowSuggestions = viewModel::setLinkedNotesShowSuggestions,
                    onSetOpenWholeFile = viewModel::setLinkedNotesOpenWholeFile,
                    onSetDailiesDirectory = viewModel::setOrgRoamDailiesDirectory,
                )
            }
            screen(Routes.ATTACHMENT_VIEWER) { entry ->
                AttachmentViewerScreen(
                    path = entry.arguments?.getString("path").orEmpty(),
                    title = entry.arguments?.getString("title").orEmpty(),
                    colors = groveColorsFor(settings.themeSelection.sanitized().dark),
                    onClose = { navController.popBackStack() },
                )
            }
            settingsScreen(Routes.SETTINGS_ATTACHMENTS) {
                SettingsAttachmentsScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetPhotoSize = viewModel::setAttachPhotoSize,
                    onSetImageWidth = viewModel::setAttachImageWidth,
                    onSetImageWidthPx = viewModel::setAttachImageWidthPx,
                    onSetAttachFolder = viewModel::setAttachFolder,
                    onSetAttachAutoTag = viewModel::setAttachAutoTag,
                )
                viewModel.attachFolderMove.collectAsStateWithLifecycle().value?.let { offer ->
                    AttachFolderMoveSheet(
                        from = offer.from,
                        to = offer.to,
                        found = offer.found,
                        moving = offer.moving,
                        onMove = viewModel::moveAttachFolder,
                        onKeep = viewModel::keepAttachFolder,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_BACKUP) {
                SettingsBackupScreen(
                    onBack = { navController.popBackStack() },
                    onExportSettings = viewModel::exportSettings,
                    onImportSettings = viewModel::importSettings,
                    pendingImport = viewModel.pendingImport.collectAsStateWithLifecycle().value,
                    onConfirmImport = { viewModel.confirmImport(it) },
                    onCancelImport = viewModel::cancelImport,
                    autoBackup = viewModel.autoBackup.collectAsStateWithLifecycle().value,
                    vaultTreeUri = settings.vaultTreeUri,
                    onSetAutoBackupEnabled = { viewModel.setAutoBackupEnabled(it) },
                    onAutoBackupFolderPicked = { viewModel.pickAutoBackupFolder(it) },
                    onRestoreAutoBackup = { viewModel.restoreAutoBackup() },
                    onAutoBackupGrantFailed = { viewModel.autoBackupGrantFailed() },
                    autoBackupConflict = viewModel.autoBackupConflict.collectAsStateWithLifecycle().value,
                    onRestoreExistingBackup = { viewModel.restoreExistingAutoBackup() },
                    onReplaceExistingBackup = { viewModel.replaceExistingAutoBackup() },
                    onCancelBackupConflict = { viewModel.cancelAutoBackupConflict() },
                )
                LaunchedEffect(Unit) { viewModel.refreshAutoBackupFile() }
            }
            screen(Routes.SETTINGS_BUG_REPORT) {
                SettingsBugReportScreen(onBack = { navController.popBackStack() })
            }
            screen(Routes.SETTINGS_TIPS) {
                SettingsTipsScreen(onBack = { navController.popBackStack() })
            }
            screen(Routes.SETTINGS_WHATS_NEW) {
                // Opening the screen counts as seeing what's new: stamp the build so the
                // launch-time WhatsNewDialog won't also fire for these same releases.
                LaunchedEffect(Unit) { viewModel.markWhatsNewSeen() }
                SettingsWhatsNewScreen(
                    versions = whatsNewHistory,
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.SETTINGS_DEVELOPER) {
                SettingsDeveloperScreen(
                    onBack = { navController.popBackStack() },
                    onResetNewBadges = viewModel::resetNewBadges,
                )
            }
        }
        // Overlays whatever the capture route's onSaved popped back onto, since
        // AppViewModel (not a route-scoped ViewModel) owns this state -- see
        // AppViewModel.captureSavedSnack.
        // Clock out / Cancel from the sidebar card or the Notebooks banner (AppViewModel.clockSnack).
        val clockSnack by viewModel.clockSnack.collectAsStateWithLifecycle()
        GroveUndoSnackbar(
            snack = clockSnack,
            onUndo = viewModel::undoClock,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
        // The one-time "Clock notifications are off" hint (ClockPermissionPrompt).
        val clockNotificationsOff by viewModel.clockNotificationsOff.collectAsStateWithLifecycle()
        val notificationsContext = androidx.compose.ui.platform.LocalContext.current
        GroveActionSnackbar(
            visible = clockNotificationsOff,
            message = stringResource(R.string.clock_snack_notifications_off),
            actionLabel = stringResource(R.string.clock_snack_notifications_settings),
            onAction = {
                viewModel.dismissClockNotificationsOff()
                com.rrajath.grove.ui.reminders.ReminderAccessIntents.openNotificationSettings(notificationsContext)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
        val captureSavedSnack by viewModel.captureSavedSnack.collectAsStateWithLifecycle()
        GroveActionSnackbar(
            visible = captureSavedSnack != null,
            message = captureSavedSnack?.let { captureSavedMessage(it).asString() }.orEmpty(),
            actionLabel = stringResource(R.string.nav_capture_visit_file),
            onAction = {
                val path = captureSavedSnack?.filePath ?: return@GroveActionSnackbar
                viewModel.dismissCaptureSavedSnack()
                navController.navigate(Routes.file(path, "read"))
            },
            // navigationBarsPadding, not a Scaffold's contentWindowInsets, since
            // this overlay sits above the whole NavHost rather than inside any
            // one screen's own inset-aware Scaffold (see GroveUndoSnackbar/
            // GroveToast, which rely on the latter).
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        )
    }
    }
    }

    LaunchedEffect(settings.onboardingDone) {
        if (settings.onboardingDone) {
            viewModel.checkWhatsNew()
            viewModel.ensureNewBadgeBaseline()
        }
    }
    val whatsNew by viewModel.whatsNew.collectAsStateWithLifecycle()
    if (whatsNew.isNotEmpty()) {
        com.rrajath.grove.ui.screens.WhatsNewDialog(versions = whatsNew, onDismiss = viewModel::dismissWhatsNew)
    }

    // One-time exact-alarm prompt: checked on every resume, and again once onboarding
    // finishes or What's New closes, so it queues behind those instead of stacking.
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.checkExactAlarmPrompt()
    }
    LaunchedEffect(settings.onboardingDone, whatsNew.isEmpty()) {
        if (whatsNew.isEmpty()) viewModel.checkExactAlarmPrompt()
    }
    val exactAlarmPrompt by viewModel.exactAlarmPrompt.collectAsStateWithLifecycle()
    if (exactAlarmPrompt && whatsNew.isEmpty()) {
        val context = androidx.compose.ui.platform.LocalContext.current
        ExactAlarmPromptDialog(
            onAllow = {
                viewModel.onExactAlarmPromptAllow()
                ReminderAccessIntents.openExactAlarmSettings(context)
            },
            onNotNow = viewModel::onExactAlarmPromptNotNow,
        )
    }

    // One-time notification access ask on the first clock-in, queued behind the above.
    com.rrajath.grove.ui.clock.ClockPermissionPrompt(
        settings = settings,
        enabled = settings.onboardingDone && whatsNew.isEmpty() && !exactAlarmPrompt,
        onNotificationsOff = viewModel::showClockNotificationsOff,
    )

    // One-time warning for a vault folder served by another app (Seafile, Nextcloud...),
    // once per folder; queued behind What's New and the exact-alarm prompt. Hidden while
    // the picker it opens is up, and back again if the user cancels it.
    var pickingVaultFolder by remember { mutableStateOf(false) }
    val providerPickerContext = androidx.compose.ui.platform.LocalContext.current
    val providerFolderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        pickingVaultFolder = false
        if (uri != null) {
            providerPickerContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.setVaultTreeUri(uri.toString())
        }
    }
    val warnUri = settings.vaultTreeUri
    if (warnUri != null && !pickingVaultFolder && whatsNew.isEmpty() && !exactAlarmPrompt &&
        com.rrajath.grove.vault.VaultProvider.shouldShowWarningDialog(settings)
    ) {
        com.rrajath.grove.ui.vault.ProviderWarningDialog(
            treeUri = warnUri,
            onChooseAnother = {
                pickingVaultFolder = true
                providerFolderPicker.launch(null)
            },
            onUseAnyway = { viewModel.ackProviderWarning(warnUri) },
        )
    }

    // One-time notice of node templates the first linked notes folder pick reset to its
    // root (TemplatesRepository.relativizeFolders); queued behind What's New and the exact-alarm prompt.
    val templateFolderResets by viewModel.templateFolderResets.collectAsStateWithLifecycle()
    if (templateFolderResets.isNotEmpty() && whatsNew.isEmpty() && !exactAlarmPrompt) {
        com.rrajath.grove.ui.capture.TemplateFolderResetDialog(
            resets = templateFolderResets,
            onOk = viewModel::dismissTemplateFolderResets,
        )
    }
}

/** The server status of the vault, one per screen; null in builds without remote vaults, unless [vault] is one. */
@Composable
private fun serverSyncViewModel(vault: VaultConfig?): ServerSyncViewModel? =
    if (BuildConfig.REMOTE_VAULTS || vault?.isSyncPaused == true) viewModel(factory = ServerSyncViewModel.Factory) else null

/** Null unless [vault] is on a server. In every build: nothing else takes a vault off a server this build can't sync. */
@Composable
private fun leaveServerViewModel(vault: VaultConfig?): LeaveServerViewModel? =
    if (vault?.backend is VaultBackend.Remote) viewModel(factory = LeaveServerViewModel.Factory) else null

/** Without the stored address a password isn't enough, so the whole setup form opens. */
private fun serverSignInRoute(loginMissing: Boolean): String =
    if (loginMissing) Routes.SETTINGS_WEBDAV else Routes.SERVER_SIGN_IN

/**
 * A settings page that Settings search can open on one setting: registers
 * [Routes.settingsPagePattern] and hands the page its `highlight` argument
 * (read by `SettingsPageScaffold`) through [LocalSettingsHighlight].
 */
internal fun NavGraphBuilder.settingsScreen(
    route: String,
    /** Also reachable as `bloom://<route>`, for a page opened from outside the NavHost (the share sheet). */
    deepLink: Boolean = false,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    val pattern = Routes.settingsPagePattern(route)
    screen(pattern, deepLinks = if (deepLink) DeepLinks.navDeepLinks(pattern) else emptyList()) { entry ->
        CompositionLocalProvider(LocalSettingsHighlight provides entry.arguments?.getString("highlight")) {
            content(entry)
        }
    }
}

/**
 * Where a node picked in the Linked Notes Lookup sheet opens (design D6): a file
 * node takes the notebook-tap route (so "Open small files as one note" and the
 * line limit apply in `OutlineScreen`); a heading opens as a Read-mode note or a
 * narrowed outline, as the ViewModel already decided. Null for a node not found.
 */
internal fun lookupTargetRoute(target: com.rrajath.grove.ui.vault.LookupTarget): String? = when (target) {
    is com.rrajath.grove.ui.vault.LookupTarget.File -> Routes.outline(target.fileName, autoOpen = true)
    is com.rrajath.grove.ui.vault.LookupTarget.Note -> Routes.note(target.ref.encode(), mode = "read")
    is com.rrajath.grove.ui.vault.LookupTarget.NarrowedOutline -> Routes.outline(target.fileName, narrowTo = target.lineIndex)
    com.rrajath.grove.ui.vault.LookupTarget.NotFound -> null
}
