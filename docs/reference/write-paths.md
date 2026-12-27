<!-- GENERATED. Do not edit. Regenerate with /update-tech-docs, or: UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun -->

# Vault write paths

Every production file that writes the vault (`WritePathRegistry.entries`), sorted by file.

| File | Write calls | Harness entries | Tests | Exempt because |
|---|---|---|---|---|
| `attach/AttachmentCopyManager.kt` | 1 | attach: links and ID into a heading; attach: links and ID into the file | AttachmentCopyManagerTest |  |
| `attach/AttachmentFiles.kt` | 5 |  | AttachmentFilesTest | deleteDir/moveDir on attachment directories only; they hold no .org files |
| `attach/AttachmentLifecycle.kt` | 4 |  | AttachmentLifecycleTest | deleteDir/moveDir on attachment directories only; they hold no .org files |
| `capture/CaptureWriter.kt` | 2 | capture: under a heading, first child; capture: under a heading, last child; capture: into a heading's body; capture: top of the file; capture: bottom of the file; capture: datetree; share: one-tap template | CaptureViewModelIntegrationTest, ShareIntakeSaveToTemplateTest, ConcurrentWritersTest, ExternalWriterTest, CaptureProcessDeathTest |  |
| `capture/NodeSuggest.kt` | 3 | roam: append to an existing node | NodeSuggestTest |  |
| `capture/ShareIntake.kt` | 2 | share: into a heading; share: top of the file | ShareIntakeConsumeShareTest |  |
| `clock/ClockService.kt` | 1 | clock: in; clock: in then out; clock: in then cancel restores the file | ClockServiceIntegrationTest, ConcurrentWritersTest, ClockProcessDeathTest |  |
| `reminders/ReminderComplete.kt` | 1 | state: mark done; repeater: advance planning | ConcurrentWritersTest, ExternalWriterTest |  |
| `sync/SyncManager.kt` | 5 |  | SyncManagerRoundTripTest, SyncConflictsTest, RemoteConflictFlowTest |  |
| `sync/remote/Reconciler.kt` | 3 | sync: pull a file from the server; sync: keep the server's text beside a changed note | ReconcilerTest, RaisedConflictTest, DeleteVersusEditTest, PullVersusEditorTest |  |
| `sync/remote/VaultMover.kt` | 1 | export: copy the vault into another folder | VaultMoverTest, FolderCopyTest |  |
| `ui/AppViewModel.kt` | 2 |  | AppViewModelIntegrationTest |  |
| `ui/agenda/AgendaViewModel.kt` | 7 | state: next keyword; state: mark done; repeater: advance planning | AgendaViewModelIntegrationTest |  |
| `ui/capture/CaptureViewModel.kt` | 12 | capture: under a heading, first child; capture: under a heading, last child; capture: into a heading's body; capture: top of the file; capture: bottom of the file; capture: datetree; capture: draft removed from a heading; capture: draft removed from the top of the file; capture: draft removed from the bottom of the file; capture: draft removed from a datetree | CaptureViewModelIntegrationTest, ConcurrentWritersTest, ExternalWriterTest, CaptureProcessDeathTest |  |
| `ui/editor/EditorViewModel.kt` | 8 | editor: save an unchanged subtree; editor: save an edited subtree; editor: save unchanged heading drawers; editor: save unchanged file regions; editor: save the whole file unchanged | EditorViewModelIntegrationTest, EditorChangedOnServerTest, ConcurrentWritersTest, PullVersusEditorTest, ExternalWriterTest, EditorProcessDeathTest |  |
| `ui/reminders/RescheduleActivity.kt` | 1 | planning: set scheduled, deadline and an event | ActivityWritersTest |  |
| `ui/search/SearchViewModel.kt` | 4 | state: next keyword; state: mark done | SearchViewModelIntegrationTest |  |
| `ui/vault/VaultViewModels.kt` | 13 | subtree: delete; subtree: move up; subtree: move down; subtree: promote; subtree: demote; refile: within the file; refile: to another file; note: new child; note: sibling above; note: sibling below; note: new top-level; notebook: rename; notebook: move into a folder | NotebooksViewModelIntegrationTest, DocumentViewModelIntegrationTest, ConcurrentWritersTest, ExternalWriterTest |  |
| `vault/AutoArchive.kt` | 2 | state: done with auto-archive to another file | AutoArchiveTest |  |
| `vault/UndoRestore.kt` | 1 |  | UndoRestoreTest |  |
| `widget/LedgerMarkDone.kt` | 4 | state: mark done | ConcurrentWritersTest, ExternalWriterTest |  |
| `widget/WidgetQuickAddActivity.kt` | 2 | quick add: under a heading (widget) | ComposeQuickAddTest, ActivityWritersTest |  |
