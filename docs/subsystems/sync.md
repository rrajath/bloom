---
covers:
  - app/src/main/java/com/rrajath/grove/sync/
reviewed-at: 2f0230e9
---

# Sync

How Bloom notices that the vault changed and keeps its index current, and how it handles Syncthing conflict copies.

- [What sync means here](#what-sync-means-here)
- [The state machine](#the-state-machine)
- [One sync pass](#one-sync-pass)
- [Triggers](#triggers)
  - [Trigger coalescing](#trigger-coalescing)
  - [Continuous-poll change detection](#continuous-poll-change-detection)
  - [Single-file reindex and full rebuild](#single-file-reindex-and-full-rebuild)
- [Conflicts](#conflicts)
  - [Schemes](#schemes)
  - [Detection](#detection)
  - [Resolution](#resolution)
  - [Notification](#notification)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## What sync means here

Only the Local Directory backend exists: a folder picked through the Storage Access Framework, usually kept in step with other devices by Syncthing. The `.org` files are already the truth and Syncthing moves the bytes, so for Bloom "sync" means **re-indexing**: noticing which files changed on disk and bringing the Room index up to date (see [Indexing](indexing.md)). Nothing is uploaded. Remote backends (WebDAV, Dropbox) are unbuilt ideas; nothing in the code implements them.

## The state machine

`SyncEngine` is the pure core. It talks only to the `FileStore` and `NoteIndex` interfaces, so the whole pass runs in JVM unit tests against `JvmFileStore` and a fake index. Its `SyncState` moves through:

```
Idle → Checking → Pulling(file, index, total)* → Done(SyncResult) | Error(message) | Problem(SyncProblem)
```

`Problem` names why a remote provider can't be synced with (`SyncProblem`: offline, unreachable, sign-in rejected, storage full, rate limited). Nothing emits it yet, and a local-folder vault never will. The Notebooks status icon shows it as a sync issue.

There are no Merging, Pushing or Conflict states. Conflicts are reported inside `Done`'s `SyncResult` (`conflicts` and `orphanedConflicts`), not as a state of their own. `SyncManager` mirrors the engine's state as its own `state` flow for the UI, and keeps the last `SyncResult` in `lastResult`.

## One sync pass

Before the engine runs, `SyncManager.runSyncPass` calls its `beforeSyncPass` hook, which the app wires to `GroveApplication.reloadIgnoreRules`. It re-reads `.orgzlyignore`; when the text changed, it caches the new text and the pass ends without indexing. The cache change rebuilds `GroveApplication.fileStore`, and attaching the new store runs a pass under the new rules (see [Storage](storage.md#what-a-walk-skips)). An unchanged file costs one small read and writes nothing.

`SyncEngine.sync`:

1. Lists the whole vault once (`FileStore.list`). The store already skips dot-directories, Syncthing's own folders and attachment shards (see [Storage](storage.md#what-a-walk-skips)).
2. Splits the listing into notebooks (`.org` files that aren't conflict copies) and conflict copies (`SyncConflicts`, through `ConflictSchemes.detect`). Conflict copies of non-`.org` files are dropped here, because the UI only understands notebooks.
3. Diffs each notebook's revision (`"mtime:size"`) against `NoteIndex.knownNotebooks`. A file is re-read when it is new, its revision moved, or its row is only a stub (`KnownNotebook.isIndexed` is false, e.g. after a pass interrupted mid-parse). Files in the index but no longer on disk are removed.
4. Writes a stub row for every newly seen file in one batch, so the notebook list shows the whole vault at once and fills in titles and counts as parsing lands.
5. Reads and parses changed files with bounded concurrency, and hands the parsed files to a committer that writes them in batches (`sync/IndexBatcher.kt`). Removals are batched the same way.
6. Updates conflict markers on notebooks whose content didn't change, since a conflict copy can appear or vanish next to an untouched file.

Any exception ends the pass in `Error` with the failure's message; the next trigger simply runs a new pass. Because the index is rebuildable, a pass that dies halfway loses nothing: unindexed files are found again next time.

## Triggers

`SyncManager` is the Android-side owner of the engine. The user's `SyncMode` (Settings › Sync) decides which triggers fire:

| Trigger | When | Modes |
|---|---|---|
| Folder attached | `SyncManager.attach` with a store | all |
| App foreground and background | `GroveApplication` lifecycle callbacks call `onAppForeground` and `onAppBackground` | all except manual |
| Continuous poll | every 10 s while the app is in the foreground | continuous |
| Periodic job | `SyncWorker`, a unique periodic `WorkManager` job (floored at 15 minutes, battery not low) | periodic |
| Manual | the sync button | all |
| Follow-up | after a conflict resolution or a force reload | all |

There is no `FileObserver` and no foreground sync service. Outside changes are found only by listing the vault in a pass, so in manual mode an external edit stays invisible until the user syncs or an in-app write reindexes that file.

`SyncWorker.doWork` calls `SyncManager.syncNow`, which runs the pass to completion before returning. Enqueueing a debounced pass instead would let `WorkManager` consider the job done and the process be killed before the pass started.

### Trigger coalescing

Every `requestSync` goes through `SyncCoalescer`: one `Channel(CONFLATED)` with a single consumer and a short debounce. A burst of triggers (a save next to a poll tick, foreground plus poll start in one frame) collapses into one full pass instead of several back to back. Each pass still takes `SyncManager`'s mutex, so a full pass, a single-file reindex and a full rebuild never interleave.

### Continuous-poll change detection

The 10 s poll lists the vault and hashes the listing (`directoryFingerprint`, FNV-1a over each file's name, mtime and size). It calls `requestSync` only when the fingerprint moves, so a quiet vault costs one SAF listing per tick and no index work. The first tick only seeds the fingerprint, because coming to the foreground already synced.

### Single-file reindex and full rebuild

- `requestReindex` is the in-app save path: the caller already knows the one file it wrote and its text, so `SyncEngine.reindexOne` stats only that file and indexes it, instead of listing the vault. It resolves the caller's name through `FileStore.canonicalName` first, so "inbox.org" on a case-insensitive store is indexed under the real "Inbox.org", never as a second notebook.
- `clearAndResync` wipes the index and runs a full pass under the mutex. It is used when the todo-keyword configuration changes, since keywords affect how every file parses.
- `GroveApplication.reindexNow` is a third, mutex-free path used by widgets, reminders and the clock, which can run before a store is attached to `SyncManager`. It indexes one file the same way `reindexOne` does.

Every `SyncManager` path ends in `onSyncCompleted`, which the app uses for catch-up work (overdue reminders, widget refresh). The argument is the pass's `SyncResult`, or null after a single-file reindex or a failed pass.

## Conflicts

### Schemes

A conflict is always a copy file next to its note, and a `ConflictScheme` (`sync/ConflictScheme.kt`) is one tool's way of naming that copy. It parses a vault-relative name into a `ConflictCopy`: the base file, a sortable time stamp, and the `ConflictSource` that made it, whose `label` names the tool. `ConflictSchemes` runs a list of schemes over a listing.

`SyncConflicts` is the list a local-folder vault runs: `SyncthingScheme` only, so a copy named by any other tool is an ordinary notebook there. `ConflictViewModel` passes the source to the conflict screen's state; the screen doesn't show it yet.

### Detection

When two devices change the same file, Syncthing keeps one version in place and writes the other as `name.sync-conflict-YYYYMMDD-HHMMSS-DEVICEID.org` in the same folder. `SyncthingScheme` recognizes that name, maps it back to its base notebook (the directory prefix is kept, so nested notebooks work), and keeps the newest copy when there are several.

- A copy whose notebook exists is a regular **conflict**: the notebook's index row carries the copy's name as its conflict marker.
- A copy whose notebook is gone (deleted here while another device changed it) is an **orphaned conflict**: there is no row to mark, so it goes into `SyncResult.orphanedConflicts` and the UI lists it on its own.

`Vault` hides conflict copies from the notebook list, so a copy is only ever reached through the conflict UI.

### Resolution

Regular conflicts (`SyncManager.resolveConflict`) offer three choices (`ConflictResolution`):

- **Keep current**: delete the copy.
- **Keep conflict copy**: overwrite the notebook with the copy, then delete the copy.
- **Keep both**: `ConflictResolver.keepBoth` line-diffs the two texts and, at each place they diverge, keeps the current lines followed by the copy's lines, in place. Lines they share are kept once. There is no automatic merge beyond that.

Orphaned conflicts (`SyncManager.resolveOrphanedConflict`, `OrphanResolution`) offer **restore** (recreate the notebook from the copy) or **discard** (delete the copy). Restore is refused when the notebook exists again: `FileStore.create` won't overwrite an existing file, and the pair is then a regular conflict.

Both run under `Vault.withWriteLock` (the app passes the lock in, since `SyncManager` only holds the `FileStore`) and re-check the disk or the index under it rather than trusting the last pass's result. Both return false and write nothing when the copy has already gone, and callers must check that: otherwise a no-op would look like "Keep both" did nothing. Each resolution ends with a new sync pass.

### Notification

After each full pass `SyncManager` posts one notification for the set of conflicted notebooks (regular and orphaned). It is edge-triggered: posted when the set goes from empty to non-empty, not re-posted while it stays non-empty (even if the user dismissed it), and cancelled when it empties. `SyncConflictAlertState` keeps that "already alerted" flag in its own `SharedPreferences` file, so it survives the process dying between periodic passes and never appears in settings import or export.

## Invariants

- **The index is never the source of truth.** A pass only reads the vault and rewrites the index from it. Losing the index, or a pass, costs a rebuild and nothing else.
- **One sync path at a time.** Full passes, single-file reindexes and rebuilds all hold `SyncManager`'s mutex. The one exception, `GroveApplication.reindexNow`, writes one file's rows in a single transaction.
- **Conflict resolution writes the vault, so it takes the vault write lock** and re-reads under it, like every other vault writer (see [Write lock](../concepts/write-lock.md)).
- **Change detection is by revision, not by watching.** A revision is `"mtime:size"` from the listing: cheap to compute and enough to notice an external edit.

## Pitfalls

- **Don't add a `FileObserver`.** SAF trees can't be observed reliably across providers, and the design already assumes changes are found by listing. Make the listing cheaper instead (the poll fingerprint, the `SafFileStore` caches).
- **Don't run a full `requestSync` after an in-app save.** It pays for a whole vault listing to rediscover the one file the caller already has. Use `requestReindex`, or `reindexNow` off the main app path.
- **A `WorkManager` job must finish its work before `doWork` returns.** Use `syncNow`, not `requestSync`, from a worker.
- **Escape `}` and `]` in a scheme's pattern.** Android's ICU regex engine rejects them unescaped and the JVM doesn't, so only a device run catches it.
- **Conflict copies are vault-relative paths.** A copy in a `projects` folder belongs to that folder's `acme.org`, not to a root-level one; keep the directory prefix when matching.

## Related

- [Indexing](indexing.md): what a pass writes into Room.
- [Write lock](../concepts/write-lock.md): the lock conflict resolution takes.
- [Architecture overview](../architecture.md#sync-sync--data): where sync sits among the layers.
