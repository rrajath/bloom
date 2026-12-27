# The vault write lock

How Bloom keeps concurrent edits to `.org` files from overwriting each other: what the lock does, what it cannot do, and the rules every write path follows. The short version lives in [architecture.md](../architecture.md) (Write lock, Guarded undo, Capture drafts); this page explains the reasoning with examples.

## Table of contents

- [The problem: read-modify-write](#the-problem-read-modify-write)
- [The lock](#the-lock)
  - [Example: capture autosave and a reminder action](#example-capture-autosave-and-a-reminder-action)
  - [Why the read must happen inside the lock](#why-the-read-must-happen-inside-the-lock)
  - [Who takes the lock](#who-takes-the-lock)
- [What the lock does not cover](#what-the-lock-does-not-cover)
  - [Gaps between writes: capture drafts](#gaps-between-writes-capture-drafts)
  - [Writers outside Bloom: guarded undo](#writers-outside-bloom-guarded-undo)
  - [Structural operations and late saves](#structural-operations-and-late-saves)
- [Rules for write paths](#rules-for-write-paths)
  - [Lock contract](#lock-contract)
  - [The lock is not reentrant](#the-lock-is-not-reentrant)
  - [Lock ordering](#lock-ordering)
  - [Keep the critical section short](#keep-the-critical-section-short)
- [Testing](#testing)
- [Adding a new write path](#adding-a-new-write-path)
- [Code references](#code-references)

## The problem: read-modify-write

`.org` files are the source of truth, and every edit rewrites a whole file:

1. Read the file into memory.
2. Change the text in memory (flip a keyword, splice in a capture, add a log line).
3. Save the whole text back.

With one writer this is safe. With two writers on the same file, the later save is built from a copy read before the earlier save landed, so the earlier change is silently lost. This is the classic "lost update". Nothing fails and nothing is logged: the file is simply missing an edit the user saw succeed.

Bloom has many independent writers that can run at the same moment: the Capture screen's 5-second autosave, the editor's buffer save, Outline and Read actions, the Agenda, Search, reminder notification actions, the Ledger and quick-add widgets, the clock service, the share sheet, background attachment imports, and sync conflict resolution. Several of them target the same file (`inbox.org` most often).

## The lock

`Vault.withWriteLock` is a single, vault-wide `Mutex`. A writer takes it, re-reads the file it edits, patches the fresh text, saves, and releases. While one writer holds it, every other writer waits.

```kotlin
vault.withWriteLock {
    val text = vault.open(fileName)?.text ?: return@withWriteLock   // re-read inside the lock
    val patched = transform(text)
    vault.save(fileName, patched)
}
```

The lock is vault-wide rather than per-file because several actions write more than one file (auto-archive writes the source file and the archive file; refile writes two notebooks), and one lock keeps those multi-file writes atomic with respect to each other without any ordering between per-file locks.

### Example: capture autosave and a reminder action

The user is typing a note in Capture, which autosaves its draft into `inbox.org` every 5 seconds. A reminder fires for `* TODO Call dentist`, also in `inbox.org`, and the user taps **Done** on the notification.

Without the lock on both sides:

| Time | Capture autosave | Reminder "Done" |
|---|---|---|
| 0 ms | reads `inbox.org` (dentist is `TODO`) | |
| 2 ms | | reads `inbox.org`, sets `DONE`, saves |
| 5 ms | saves its 0 ms copy plus the updated draft | |

The dentist task is back to `TODO`. The notification is gone, so the user believes it is done.

With both writers taking the lock:

| Time | Capture autosave | Reminder "Done" |
|---|---|---|
| 0 ms | takes the lock, reads, writes the draft, releases | waits for the lock |
| 5 ms | | takes the lock, reads (draft included), sets `DONE`, saves, releases |

Both changes survive. The cost is a wait of a few milliseconds.

A lock only works when every writer uses it. Before the M1 audit (`internal/testing-overhaul/write-paths.md`) the reminder action took the lock but Capture did not, so the scenario above was reachable.

### Why the read must happen inside the lock

Taking the lock only around the save is not enough:

```kotlin
val text = vault.open(fileName)?.text          // read outside the lock: may already be stale
vault.withWriteLock { vault.save(fileName, transform(text)) }  // still overwrites the other writer
```

The lock orders the saves, but the second save is still built from the old copy. The read, the transform, and the save must all be inside one `withWriteLock` block.

The same applies to state a screen captured earlier, such as a revision number or a line index computed when the screen loaded: re-derive it from the text read under the lock, or verify it against that text.

### Who takes the lock

Every path that writes a vault `.org` file:

- Capture: autosave, Save, discard, Roam capture, and the attachment side writes (`ui/capture/CaptureViewModel.kt`)
- Share sheet intake (`capture/ShareIntake.kt`) and Roam node creation (`capture/NodeSuggest.kt`)
- Editor: buffer save, keyword change, move, delete subtree, attachment IDs (`ui/editor/EditorViewModel.kt`)
- Outline and Read actions, through `DocumentViewModel.mutate` (`ui/vault/VaultViewModels.kt`)
- Notebook and folder create, rename, move and delete (`ui/vault/VaultViewModels.kt`, `ui/AppViewModel.kt`)
- Agenda and Search actions, including auto-archive
- Clock in, out, cancel and undo (`clock/ClockService.kt`, `ui/AppViewModel.kt`)
- Reminder Done and Reschedule, Ledger widget actions, widget quick add
- Background attachment linking (`attach/AttachmentCopyManager.kt` `applyAttachDoneToFile`)
- Sync conflict resolution (`sync/SyncManager.kt`, which receives the lock as `withVaultWriteLock` because it writes through `FileStore` directly)
- Leaving a server or changing its address, from the last check for pending changes until the vault setting is stored or the working copy is cleared. Writers that waited then find the store closed and fail (`RemoteVaultStore.close`). Exporting takes no lock (`sync/remote/VaultMover.kt`)
- Sync with a server, once per file it installs or deletes, after rechecking the file's content; never while the network is in use (`sync/remote/Reconciler.kt`)

## What the lock does not cover

The lock makes each single write atomic with respect to other writes in the same process. Three classes of problem fall outside that, and each has its own guard.

### Gaps between writes: capture drafts

Capture replaces its autosaved draft on every autosave: it removes the previous draft's lines, then inserts the new draft. Each autosave is locked, but the 5 seconds between two autosaves is not, and other writers can change the file in that gap.

Example: the draft occupies lines 40 to 42 of `inbox.org`.

1. At 0 s, autosave writes the draft at lines 40 to 42.
2. At 2 s, the user marks a task above it done from the widget. Bloom adds a state-change log line to that task, so the draft moves to lines 41 to 43.
3. At 5 s, autosave removes "lines 40 to 42". Line 40 is now the last line of the entry above the draft.

A line of the user's content is deleted and one draft line is left behind. No lock can prevent this, because the stale information is the line number remembered from step 1.

The guard: `CaptureInserter.Insertion.entryLines` records the exact lines the draft wrote, and `removeInsertion` removes them only where they still match. It checks the recorded position first, then looks for the single other place the lines appear. If the draft cannot be found unambiguously, it leaves the file untouched. The worst case becomes a duplicate draft the user can delete, never lost text.

The general rule: anything remembered from an earlier write (a line number, a span, a revision) must be verified against the text read under the lock before it is used to change the file.

The editor follows the same rule for Delete. It records the file lines it owns (`EditorUiState.ownedLines`) at load and after every save. If the file changed since (a sync added a heading above the note), Delete removes those lines wherever they still match (`findLines` in `org/LineMatch.kt`, shared with capture) instead of whatever heading now sits on the old line number. If the note's own lines changed too, Delete refuses with "This note changed in the file, so it wasn't deleted".

### Writers outside Bloom: guarded undo

The lock lives in Bloom's process. Syncthing writing a pulled file, or any other app writing the vault folder, does not know about it.

Undo is where this matters most. An undo snapshot holds each file's text from before the action. Restoring it blindly overwrites everything that happened since.

Example:

1. In Search, the user marks `* TODO Pay rent` done. Auto-archive moves it to `archive.org`, and an Undo snackbar appears.
2. Within those seconds, Syncthing pulls a heading the user just added in Emacs on a laptop into `inbox.org`.
3. The user taps Undo.

A blind restore writes the step 1 copy of `inbox.org` back, deleting the laptop's heading, and Syncthing then propagates the deletion to the laptop.

The guard: every undo snapshot is a list of `UndoFile(fileName, before, after)`, where `after` is the file's text right after the action wrote it. Undo runs under the lock and calls `Vault.restoreUnchanged`, which restores only if every file still reads exactly its `after` text. If any file differs, it writes nothing (all or nothing across files) and the user sees "The file changed, so that couldn't be undone".

This is the same idea the clock undo already used with `Vault.revision(fileName)`: an undo is only safe when the world is still the one the action left.

### Structural operations and late saves

Creating, renaming, moving and deleting notebooks take the lock, so they never interleave with a save halfway through. The lock does not stop a save aimed at the old path that runs after the rename or delete, and `Vault.save` creates a missing file. So every path decides on its own what a vanished file means:

- **Edit paths refuse.** The Editor, Outline and Read, the Agenda, Search, reminder actions and the widgets re-read the file under the lock and stop when it is gone. The Editor flags the file as stale and asks; Outline and Read drop the edit with "This notebook was deleted or moved elsewhere". Without this, an edit made on a screen opened before a sync deleted or renamed the notebook would bring the old file back with everything the screen still showed.
- **Create paths create.** Capture, widget quick add and the share sheet create their configured target file when it is missing. A capture template that still points at `inbox.org` after the user renamed it makes a new `inbox.org`; that is the template's setting, not a late save.

Example: the user has `projects.org` open in Outline on the phone and renames it to `work.org` on the laptop. Syncthing applies the rename. The user then marks a task done on the phone. The edit is dropped with the message, and the vault keeps only `work.org`.

## Rules for write paths

### Lock contract

- Read the file inside `withWriteLock`, patch the text you read, save, and release.
- Never patch text, line numbers, or spans read before taking the lock without verifying them against the fresh text.
- Multi-file actions do all their reads and writes inside one lock block.
- `Vault.save` takes no lock of its own. Calling it outside `withWriteLock` is a bug unless the file is not shared with any other writer.

### The lock is not reentrant

`withWriteLock` is a Kotlin `Mutex`, which does not allow the holder to take it again. Code that already holds the lock and calls a function that also takes it waits on itself forever:

```kotlin
vault.withWriteLock {
    vault.save(a, ...)
    applyState(vault, ...)   // if applyState also calls withWriteLock: deadlock
}
```

Split such functions into a locked entry point and an unlocked body that assumes the caller holds the lock, as `SearchViewModel.applyState` does with `applyStateLocked`. Name the unlocked variant so the requirement is visible.

### Lock ordering

Some screens have their own mutex to serialize their own saves (`EditorViewModel.saveMutex`, `CaptureViewModel.writeMutex`). Always take the screen mutex first and the vault lock second, never the reverse.

If one path took screen-then-vault and another took vault-then-screen, each could end up holding one lock while waiting for the other, and both would hang. One fixed order makes that impossible.

The clock service emits its write notifications with `tryEmit`, and the editor collects them outside the lock, so no callback runs inside the vault lock and asks for a screen mutex.

### Keep the critical section short

Every writer in the app waits while the lock is held. Inside the block, do file reads, text transforms, and saves only. No network, no UI waits, no dialogs, no long computations that could run before taking the lock.

## Testing

`assertWaitsForVaultLock` (`app/src/test/java/com/rrajath/grove/testing/support/VaultLockAssertions.kt`) proves a write path takes the lock:

1. The test takes the vault lock itself and holds it.
2. It triggers the action (Save, Done, Rename, ...).
3. It asserts the file is unchanged: the action must be waiting.
4. It releases the lock and asserts the action then wrote.

If someone later removes the lock from that path, the action writes while the test holds the lock and step 3 fails with "wrote while another writer held the vault lock".

Undo guards have refusal tests: perform the action, change the file behind it, tap Undo, and assert nothing was written and the "file changed" message was shown. `UndoRestoreTest` covers `restoreUnchanged` directly, including the all-or-nothing case.

Draft removal is covered in `CaptureInserterTest` and `CaptureViewModelIntegrationTest`, including a draft shifted by another writer between autosaves.

## Adding a new write path

1. Wrap the read, transform, and save in `vault.withWriteLock`.
2. If the function can be called from code that already holds the lock, split it into a locked wrapper and an unlocked body.
3. If it has a screen-local mutex, take that first.
4. If it offers undo, build the snapshot with `UndoFile` (or `Vault.undoFilesNow` under the lock right after the writes) and restore with `Vault.restoreUnchanged`.
5. If it remembers positions between writes, verify them against the text before using them.
6. Add an `assertWaitsForVaultLock` test, and confirm it fails with the lock removed.

## Code references

| What | Where |
|---|---|
| The lock | `app/src/main/java/com/rrajath/grove/vault/Vault.kt` (`withWriteLock`) |
| Guarded undo | `app/src/main/java/com/rrajath/grove/vault/UndoRestore.kt` (`UndoFile`, `restoreUnchanged`, `undoFilesNow`) |
| Draft verification | `app/src/main/java/com/rrajath/grove/capture/CaptureInserter.kt` (`Insertion.entryLines`, `removeInsertion`) |
| Finding remembered lines | `app/src/main/java/com/rrajath/grove/org/LineMatch.kt` (`findLines`), used by capture drafts and editor Delete |
| Lock injected into sync | `app/src/main/java/com/rrajath/grove/sync/SyncManager.kt` (`withVaultWriteLock`) |
| Lock test helper | `app/src/test/java/com/rrajath/grove/testing/support/VaultLockAssertions.kt` |
| Write path audit | `internal/testing-overhaul/write-paths.md` (local only) |
