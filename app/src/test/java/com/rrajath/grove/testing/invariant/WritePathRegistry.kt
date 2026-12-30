package com.rrajath.grove.testing.invariant

/**
 * One production file that writes the vault, and what covers its writes.
 *
 * @property file path under `com/rrajath/grove/`, as [WritePathRegistryTest] reports it.
 * @property calls number of vault write calls in the file; the guard fails when it changes.
 * @property harness names of [WritePaths] entries that run this file's writes over the corpus.
 * @property tests simple names of test classes (lock, race, lifecycle) that cover the writes.
 * @property exempt why no harness path or test is needed, when that is the honest answer.
 * @property recounts number of statistics cookie recounts in the file; the guard fails when it changes.
 * @property noRecount why the file's writes need no recount, when it has none.
 */
data class WriteSite(
    val file: String,
    val calls: Int,
    val harness: List<String> = emptyList(),
    val tests: List<String> = emptyList(),
    val exempt: String? = null,
    val recounts: Int = 0,
    val noRecount: String? = null,
)

/** Checked by [WritePathRegistryTest]. Keep sorted by [WriteSite.file]. */
object WritePathRegistry {
    val entries: List<WriteSite> = listOf(
        WriteSite(
            "attach/AttachmentCopyManager.kt", calls = 1, noRecount = "adds links, an ID and a tag; nothing counted changes",
            harness = listOf("attach: links and ID into a heading", "attach: links and ID into the file"),
            tests = listOf("AttachmentCopyManagerTest"),
        ),
        WriteSite(
            "attach/AttachmentFiles.kt", calls = 5, noRecount = "attachment directories only",
            tests = listOf("AttachmentFilesTest"),
            exempt = "deleteDir/moveDir on attachment directories only; they hold no .org files",
        ),
        WriteSite(
            "attach/AttachmentLifecycle.kt", calls = 4, noRecount = "attachment directories only",
            tests = listOf("AttachmentLifecycleTest"),
            exempt = "deleteDir/moveDir on attachment directories only; they hold no .org files",
        ),
        WriteSite(
            "capture/CaptureWriter.kt", calls = 2, recounts = 1,
            harness = listOf(
                "capture: under a heading, first child", "capture: under a heading, last child",
                "capture: into a heading's body", "capture: top of the file", "capture: bottom of the file",
                "capture: datetree", "share: one-tap template",
            ),
            tests = listOf(
                "CaptureViewModelIntegrationTest", "ShareIntakeSaveToTemplateTest", "ConcurrentWritersTest",
                "ExternalWriterTest", "CaptureProcessDeathTest",
            ),
        ),
        WriteSite(
            "capture/NodeSuggest.kt", calls = 3, recounts = 2,
            harness = listOf("roam: append to an existing node"),
            tests = listOf("NodeSuggestTest"),
        ),
        WriteSite(
            "capture/ShareIntake.kt", calls = 2, recounts = 1,
            harness = listOf("share: into a heading", "share: top of the file"),
            tests = listOf("ShareIntakeConsumeShareTest"),
        ),
        WriteSite(
            "clock/ClockService.kt", calls = 1, recounts = 1,
            harness = listOf("clock: in", "clock: in then out", "clock: in then cancel restores the file"),
            tests = listOf("ClockServiceIntegrationTest", "ConcurrentWritersTest", "ClockProcessDeathTest"),
        ),
        WriteSite(
            "reminders/ReminderComplete.kt", calls = 1, recounts = 1,
            harness = listOf("state: mark done", "repeater: advance planning"),
            tests = listOf("ConcurrentWritersTest", "ExternalWriterTest"),
        ),
        WriteSite(
            "sync/SyncManager.kt", calls = 5, noRecount = "sync never recounts",
            tests = listOf("SyncManagerRoundTripTest", "SyncConflictsTest", "RemoteConflictFlowTest"),
        ),
        WriteSite(
            "sync/remote/Reconciler.kt", calls = 3, noRecount = "sync never recounts",
            harness = listOf("sync: pull a file from the server", "sync: keep the server's text beside a changed note"),
            tests = listOf("ReconcilerTest", "RaisedConflictTest", "DeleteVersusEditTest", "PullVersusEditorTest"),
        ),
        WriteSite(
            "sync/remote/VaultMover.kt", calls = 1, noRecount = "copies files as they are",
            harness = listOf("export: copy the vault into another folder"),
            tests = listOf("VaultMoverTest", "FolderCopyTest"),
        ),
        WriteSite(
            "ui/AppViewModel.kt", calls = 2, noRecount = "undo restores bytes; new notebooks are empty",
            tests = listOf("AppViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/agenda/AgendaViewModel.kt", calls = 7, recounts = 1,
            harness = listOf("state: next keyword", "state: mark done", "repeater: advance planning"),
            tests = listOf("AgendaViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/capture/CaptureViewModel.kt", calls = 12, recounts = 5,
            harness = listOf(
                "capture: under a heading, first child", "capture: under a heading, last child",
                "capture: into a heading's body", "capture: top of the file", "capture: bottom of the file",
                "capture: datetree", "capture: draft removed from a heading",
                "capture: draft removed from the top of the file", "capture: draft removed from the bottom of the file",
                "capture: draft removed from a datetree",
            ),
            tests = listOf("CaptureViewModelIntegrationTest", "ConcurrentWritersTest", "ExternalWriterTest", "CaptureProcessDeathTest"),
        ),
        WriteSite(
            "ui/editor/EditorViewModel.kt", calls = 8, recounts = 3,
            harness = listOf(
                "editor: save an unchanged subtree", "editor: save an edited subtree",
                "editor: save unchanged heading drawers", "editor: save unchanged file regions",
                "editor: save the whole file unchanged",
            ),
            tests = listOf(
                "EditorViewModelIntegrationTest", "EditorChangedOnServerTest", "ConcurrentWritersTest", "PullVersusEditorTest",
                "ExternalWriterTest", "EditorProcessDeathTest",
            ),
        ),
        WriteSite(
            "ui/reminders/RescheduleActivity.kt", calls = 1, noRecount = "planning dates are not counted",
            harness = listOf("planning: set scheduled, deadline and an event"),
            tests = listOf("ActivityWritersTest"),
        ),
        WriteSite(
            "ui/search/SearchViewModel.kt", calls = 4, noRecount = "state changes recount in AutoArchive; dates are not counted",
            harness = listOf("state: next keyword", "state: mark done"),
            tests = listOf("SearchViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/vault/VaultViewModels.kt", calls = 13, recounts = 11,
            harness = listOf(
                "subtree: delete", "subtree: move up", "subtree: move down", "subtree: promote", "subtree: demote",
                "refile: within the file", "refile: to another file", "note: new child", "note: sibling above",
                "note: sibling below", "note: new top-level", "notebook: rename", "notebook: move into a folder",
            ),
            tests = listOf(
                "NotebooksViewModelIntegrationTest", "DocumentViewModelIntegrationTest",
                "ConcurrentWritersTest", "ExternalWriterTest",
            ),
        ),
        WriteSite(
            "vault/AutoArchive.kt", calls = 2, recounts = 7,
            harness = listOf("state: done with auto-archive to another file"),
            tests = listOf("AutoArchiveTest"),
        ),
        WriteSite(
            "vault/UndoRestore.kt", calls = 1, noRecount = "undo restores bytes",
            tests = listOf("UndoRestoreTest"),
        ),
        WriteSite(
            "widget/LedgerMarkDone.kt", calls = 4, noRecount = "marking done recounts in AutoArchive; dates are not counted",
            harness = listOf("state: mark done"),
            tests = listOf("ConcurrentWritersTest", "ExternalWriterTest"),
        ),
        WriteSite(
            "widget/WidgetQuickAddActivity.kt", calls = 2, recounts = 1,
            harness = listOf("quick add: under a heading (widget)"),
            tests = listOf("ComposeQuickAddTest", "ActivityWritersTest"),
        ),
    )
}
