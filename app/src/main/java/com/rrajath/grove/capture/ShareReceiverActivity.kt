package com.rrajath.grove.capture

import com.rrajath.grove.debug.DebugTestVault
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.MainActivity
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.capture.CaptureViewModel
import com.rrajath.grove.ui.capture.ShareSheetActions
import com.rrajath.grove.ui.capture.ShareSheetContent
import com.rrajath.grove.ui.capture.ShareSheetDragHandle
import com.rrajath.grove.ui.capture.ShareSheetModel
import com.rrajath.grove.ui.capture.ShareSheetState
import com.rrajath.grove.ui.capture.ShareSheetViewModel
import com.rrajath.grove.ui.capture.savedEntryNoteRef
import com.rrajath.grove.ui.capture.shareTargetLabel
import com.rrajath.grove.ui.components.GroveModalBottomSheet
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.screens.settings.dailiesLocationSettingsRoute
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.theme.ContentFontScale
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.theme.resolveForSystem
import com.rrajath.grove.vault.TestVaultHook
import com.rrajath.grove.vault.VaultProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Share-sheet target for ACTION_SEND: a bottom sheet drawn over the sharing app
 * (mockup `internal/share-sheet/index.html`). It owns one share from arrival to
 * resolution ([ShareSheetViewModel]): leaving the sheet saves to the Settings ›
 * Sharing default, "Don't Save" writes nothing, a template that needs no input
 * saves in one tap, and one that does opens the Capture Editor right here.
 *
 * Its own task (manifest: empty `taskAffinity`, `singleInstance`, excluded from
 * recents, translucent theme) is what returns the user to the sharing app when
 * it finishes, as [com.rrajath.grove.ui.reminders.RescheduleActivity] does.
 * Every write runs on [GroveApplication.appScope], so finishing can't cancel one.
 * The launch share is read from the intent, which the system keeps across
 * process death; only a share that replaces it is kept in saved state (see
 * [ShareSheetViewModel]).
 */
class ShareReceiverActivity : ComponentActivity() {

    private val viewModel: ShareSheetViewModel by viewModels {
        ShareSheetViewModel.factory { SharedPayload.fromSendIntent(intent) ?: SharedPayload() }
    }

    /** Tells an open Capture Editor to write its draft now (a new share is replacing it). */
    private val editorFlush = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Test-hook builds only: a cold share from a benchmark names the direct-directory vault
        // the way MainActivity's launch does, since that vault lives only in memory.
        DebugTestVault.applyFromLaunchIntent(this, intent)
        if (savedInstanceState == null && SharedPayload.fromSendIntent(intent) == null) {
            finish()
            return
        }
        enableEdgeToEdge()
        val app = application as GroveApplication
        setContent {
            val settings by app.settingsRepository.settings.collectAsStateWithLifecycle(null)
            // Nothing is drawn until the theme resolves; this window sits over the
            // sharing app, so an unthemed flash would be very visible.
            settings?.let { s ->
                GroveTheme(theme = s.themeSelection.resolveForSystem()) {
                    ContentFontScale(s.appFontSize) {
                        ShareFlow(app, s)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val payload = SharedPayload.fromSendIntent(intent) ?: return
        setIntent(intent)
        // An open editor keeps its draft: write it before the new share takes over.
        if (viewModel.ui.value.state is ShareSheetState.InEditor) editorFlush.tryEmit(Unit)
        viewModel.onNewShare(payload)
    }

    override fun onStop() {
        super.onStop()
        // Home, app switch, screen off: an open sheet is left, so the share goes to
        // the default destination. Claimed states ignore this (see leave()).
        if (!isChangingConfigurations) {
            viewModel.leave()
            // The UI stops collecting state once stopped, so it can't finish for us.
            if (viewModel.ui.value.state == ShareSheetState.Closed) finish()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
    @Composable
    private fun ShareFlow(app: GroveApplication, settings: GroveSettings) {
        val ui by viewModel.ui.collectAsStateWithLifecycle()
        val linkedNotesScope by app.linkedNotesScopeSource.scope.collectAsStateWithLifecycle()
        val linkedNotes = remember(linkedNotesScope, settings) {
            com.rrajath.grove.linkednotes.LinkedNotesFeatures.of(linkedNotesScope, settings)
        }
        val templatesFlow = remember {
            combine(
                app.templatesRepository.templates,
                app.settingsRepository.settings,
                app.linkedNotesScopeSource.scope,
            ) { all, s, scope ->
                ShareTemplateRules.sheetTemplates(all, com.rrajath.grove.linkednotes.LinkedNotesFeatures.of(scope, s))
            }
        }
        val templates by templatesFlow.collectAsStateWithLifecycle(null)

        // No vault: no sheet. Leaving runs the default save, which reports that a
        // sync folder is needed and writes nothing.
        val testVaultRoot by TestVaultHook.root.collectAsStateWithLifecycle()
        val noVault = !VaultProvider.isVaultConfigured(settings, testVaultRoot)
        LaunchedEffect(noVault) { if (noVault) viewModel.leave() }

        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        LaunchedEffect(ui.state) {
            if (ui.state == ShareSheetState.Closed) {
                // The share is already resolved: slide the sheet away, then return to the sharing app.
                sheetState.hide()
                finish()
            }
        }
        if (noVault) return

        when (val state = ui.state) {
            is ShareSheetState.InEditor -> key(viewModel.generation) {
                // Expose testTags as resource-ids (as MainActivity does) so Maestro can drive the editor here.
                Box(Modifier.fillMaxSize().background(MaterialTheme.grove.bg).semantics { testTagsAsResourceId = true }) {
                    CaptureEditorScreen(
                        templateId = state.templateId,
                        onClose = ::finish,
                        onSaved = { finish() },
                        editModeFontSize = settings.editModeFontSize,
                        capitalizeHeadings = settings.capitalizeHeadings,
                        highlightCurrentLine = settings.highlightCurrentLine,
                        roamSuggestionsEnabled = linkedNotes.suggestions,
                        share = ui.payload,
                        flushRequests = editorFlush,
                        // Same exit as the prompt's OK (onClose), into Settings instead.
                        onOpenDailiesSettings = {
                            startActivity(openInAppIntent(DeepLinks.settingsPage(dailiesLocationSettingsRoute())))
                            finish()
                        },
                        // One per share, so a replaced share's draft bookkeeping never reaches the next one.
                        viewModel = viewModel(key = "share-capture-${viewModel.generation}", factory = CaptureViewModel.Factory),
                    )
                }
            }
            ShareSheetState.Open, is ShareSheetState.SavedTemplate, ShareSheetState.Closed -> {
                val list = templates ?: return
                GroveModalBottomSheet(
                    onDismissRequest = viewModel::leave,
                    sheetState = sheetState,
                    // The theme's scrim token, mid-way through the mockup's 44-65% range.
                    scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                    dragHandle = { ShareSheetDragHandle() },
                ) {
                    ShareSheetContent(
                        model = ShareSheetModel(
                            payload = ui.payload,
                            state = state,
                            defaultTarget = shareTargetLabel(
                                settings.shareTargetFile.ifBlank { GroveSettings.DEFAULT_SHARE_TARGET },
                                settings.shareTargetHeadingPath,
                            ),
                            templates = list,
                        ),
                        actions = ShareSheetActions(
                            onDontSave = {
                                viewModel.discard()
                                Toast.makeText(app, R.string.share_discarded, Toast.LENGTH_SHORT).show()
                            },
                            onLeave = viewModel::leave,
                            onTemplate = viewModel::onTemplateTapped,
                            onNoTemplates = {
                                viewModel.leave()
                                startActivity(openInAppIntent(DeepLinks.captureTemplatesSettings()))
                            },
                            onOpenInEditor = ::openSavedEntry,
                            onDone = viewModel::leave,
                        ),
                    )
                }
            }
        }
    }

    /** "Open in Editor": the entry a one-tap save wrote, found again in the file as it is now. */
    private fun openSavedEntry() {
        val saved = (viewModel.ui.value.state as? ShareSheetState.SavedTemplate)?.saved ?: return
        val app = application as GroveApplication
        lifecycleScope.launch {
            val vault = app.vault.filterNotNull().first()
            val doc = runCatching { vault.open(saved.fileName) }.getOrNull()
            val ref = savedEntryNoteRef(doc, saved)
            startActivity(openInAppIntent(DeepLinks.note(Routes.encode(ref.encode()), mode = "edit", isNew = false)))
            // Only now: closing finishes the activity, which would cancel this lookup.
            viewModel.leave()
        }
    }

    private fun openInAppIntent(uri: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(uri), this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
