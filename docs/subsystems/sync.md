---
covers:
  - app/src/main/java/com/rrajath/grove/sync/
reviewed-at: 2f0230e9
---

# Sync

How Bloom notices that the vault changed and keeps its index current, and how it handles conflict copies.

- [What sync means here](#what-sync-means-here)
- [The state machine](#the-state-machine)
- [One sync pass](#one-sync-pass)
- [Triggers](#triggers)
  - [Trigger coalescing](#trigger-coalescing)
  - [Continuous-poll change detection](#continuous-poll-change-detection)
  - [Single-file reindex and full rebuild](#single-file-reindex-and-full-rebuild)
- [Remote vaults](#remote-vaults)
  - [How a file is decided](#how-a-file-is-decided)
  - [Uploading after a save](#uploading-after-a-save)
  - [What syncs](#what-syncs)
  - [Names](#names)
  - [Renames](#renames)
  - [Writing to the server](#writing-to-the-server)
  - [Writing to the working copy](#writing-to-the-working-copy)
  - [Sync state](#sync-state)
  - [Status and problems](#status-and-problems)
  - [Trying again](#trying-again)
  - [The WebDAV client](#the-webdav-client)
- [Conflicts](#conflicts)
  - [Schemes](#schemes)
  - [Detection](#detection)
  - [Resolution](#resolution)
  - [Notification](#notification)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## What sync means here

For a local folder, picked through the Storage Access Framework and usually kept in step with other devices by Syncthing, "sync" means **re-indexing**: the `.org` files are already the truth and Syncthing moves the bytes, so Bloom only notices which files changed on disk and brings the Room index up to date (see [Indexing](indexing.md)). Nothing is uploaded.

A [remote vault](#remote-vaults) adds a second kind of pass, which syncs its working copy with a server. The working copy is then indexed like any local folder. Remote vaults exist only in builds with `BuildConfig.REMOTE_VAULTS`.

## The state machine

`SyncEngine` is the pure core. It talks only to the `FileStore` and `NoteIndex` interfaces, so the whole pass runs in JVM unit tests against `JvmFileStore` and a fake index. Its `SyncState` moves through:

```
Idle → Checking → Pulling(file, index, total)* → Done(SyncResult) | Error(message) | Problem(SyncProblem)
```

`Problem` names why a remote provider can't be synced with (`SyncProblem`: offline, unreachable, sign-in rejected, storage full, rate limited; see [Status and problems](#status-and-problems)). A local-folder vault never emits it.

There are no Merging, Pushing or Conflict states. Conflicts are reported inside `Done`'s `SyncResult` (`conflicts`, `orphanedConflicts` and `fileConflicts`), not as a state of their own. `SyncManager` shows the engine's state as its own `state` flow for the UI, merged with a remote vault's (transfers first, then indexing, then a server pass that looks for changes or failed), and keeps the last `SyncResult` in `lastResult`.

## One sync pass

Before the engine runs, `SyncManager.runSyncPass` calls its `beforeSyncPass` hook, which the app wires to `GroveApplication.reloadIgnoreRules`. It re-reads `.orgzlyignore`; when the text changed, it caches the new text and the pass ends without indexing. The cache change rebuilds `GroveApplication.fileStore`, and attaching the new store runs a pass under the new rules (see [Storage](storage.md#what-a-walk-skips)). An unchanged file costs one small read and writes nothing.

`SyncEngine.sync`:

1. Lists the whole vault once (`FileStore.list`). The store already skips dot-directories, Syncthing's own folders and attachment shards (see [Storage](storage.md#what-a-walk-skips)).
2. Splits the listing into notebooks (`.org` files that aren't conflict copies) and conflict copies (`conflictSchemesOf(store)`, through `ConflictSchemes.detect`). In a local folder, conflict copies of non-`.org` files are dropped here. In a remote vault the copies Bloom made of any other file go into `SyncResult.fileConflicts`. The server pass already lists the whole working copy, so it hands its copies to the engine (`ReconcileResult.ownCopies`, `SyncEngine.knowOwnCopies`), and the pass only checks that each still exists. Only the first pass of an engine, or one after a server pass that couldn't list the working copy, walks it with `listAllRaw`.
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
| Continuous poll | every 10 s while the app is in the foreground, local folders only | continuous |
| Periodic job | `SyncWorker`, a unique periodic `WorkManager` job (floored at 15 minutes, battery not low) | periodic |
| Manual | pull to refresh in Notebooks | all |
| Follow-up | after a conflict resolution or a force reload | all |

For a remote vault, these also start a pass with the server:

| Trigger | When | Modes |
|---|---|---|
| Server attached | `SyncManager.attachRemote`, at app start | all except manual |
| Server connected | `RemoteSyncs.connect`, from the setup screen | all |
| App foreground and background, pull to refresh | `requestServerSync` | as above |
| Periodic job | `syncNow`, which runs the server pass, then the index pass | periodic |
| Retry job | `RemoteRetryWorker`, see [Trying again](#trying-again) | all except manual |
| In-app change | `RemoteVaultStore` calls `onLocalChange` after every write to the working copy; a burst goes up together, within 5 seconds. Uploads only, see [Uploading after a save](#uploading-after-a-save) | all except manual |

The continuous poll doesn't run for a remote vault, and nothing polls the server. There is no network callback either: whether the server is reachable is known only from the last request, and the retry job is what notices a network coming back.

There is no `FileObserver` and no foreground sync service. Outside changes are found only by listing the vault in a pass, so in manual mode an external edit stays invisible until the user syncs or an in-app write reindexes that file.

`SyncWorker.doWork` calls `SyncManager.syncNow`, which runs the pass to completion before returning. Enqueueing a debounced pass instead would let `WorkManager` consider the job done and the process be killed before the pass started.

### Trigger coalescing

Every `requestSync` goes through `SyncCoalescer`: one `Channel(CONFLATED)` with a single consumer and a short debounce. A burst of triggers (a save next to a poll tick, foreground plus poll start in one frame) collapses into one full pass instead of several back to back. Each pass still takes `SyncManager`'s mutex, so a full pass, a single-file reindex and a full rebuild never interleave.

### Continuous-poll change detection

The 10 s poll lists the vault and hashes the listing (`directoryFingerprint`, FNV-1a over each file's name, mtime and size). It calls `requestSync` only when the fingerprint moves, so a quiet vault costs one SAF listing per tick and no index work. The first tick only seeds the fingerprint, because coming to the foreground already synced.

A remote vault isn't polled: only the app and its sync write the working copy, and both index what they change. The poll follows the attached store, so it stops or starts when the vault changes while the app is open.

### Single-file reindex and full rebuild

- `requestReindex` is the in-app save path: the caller already knows the one file it wrote and its text, so `SyncEngine.reindexOne` stats only that file and indexes it, instead of listing the vault. It resolves the caller's name through `FileStore.canonicalName` first, so "inbox.org" on a case-insensitive store is indexed under the real "Inbox.org", never as a second notebook.
- `clearAndResync` wipes the index and runs a full pass under the mutex. It is used when the todo-keyword configuration changes, since keywords affect how every file parses.
- `GroveApplication.reindexNow` is a third, mutex-free path used by widgets, reminders and the clock, which can run before a store is attached to `SyncManager`. It indexes one file the same way `reindexOne` does.

Every `SyncManager` path ends in `onSyncCompleted`, which the app uses for catch-up work (overdue reminders, widget refresh). The argument is the pass's `SyncResult`, or null after a single-file reindex or a failed pass.

## Remote vaults

`RemoteSyncs` keeps one `RemoteSync` for the configured vault while it is a remote one with a stored login, and none for a local folder. A `RemoteSync` runs the passes of one vault, one at a time, and owns what belongs to that vault: its `SyncState`, the name of its retry job and the tag of its problem notification.

- **The network never runs under `SyncManager`'s mutex.** A pass runs in `RemoteSync`'s own scope, so a slow server delays no save and no reindex. When it ends, `SyncManager.onServerPassDone` logs it and, if it changed files here, indexes them under the mutex. A long pass also asks for an index pass every few seconds (`onPartlyDone`), so notes already downloaded can be opened before a first sync ends.
- **Changing the server goes through `RemoteSyncs.connect`.** It waits for a running pass to stop before the old sync state is cleared. A pass that outlived the change would write its baselines back, and against the new server every missing file would count as deleted.
- **Connecting a server from a local folder makes another vault** (`VaultMover.connect`). It has its own ID and an empty working copy, so its first sync only downloads, and nothing an earlier vault left on the device can count as its files. The folder isn't touched. `SyncManager.startOver` then clears the index and reminders before the new files are indexed, since both vaults can have files of the same name.
- **Switching to a local folder makes another vault too** (`VaultMover.switchToFolder`). The folder opens as it is and nothing is written into it. The vault setting changes under the old vault's write lock, after checking again for changes that aren't on the server. The working copy, sync state and login are deleted only after the app has the folder open.
- **A new address or username keeps the vault's ID but replaces its files** (`RemoteAccounts.connect`), in this order: delete the sync state, clear the working copy, store the login. The process can die between any two steps. Clearing files while the old baselines exist would read as deletes on the old server, and storing the login before the files are gone would upload them to the new one. A new password changes neither. Nor does a new name for the server (`RemoteSyncs.rename`), which is saved without a connection test and without stopping sync.
- **Nothing pending is dropped unasked.** `VaultMover.unsyncedChanges` is what the user is told about, with each file's age and size. Leaving, disconnecting and a new address return false, having changed nothing, when a change isn't covered by it. `PendingChangesPrompt` then asks again.
- **An export only adds files** (`FolderCopy`). A file whose name is taken in the folder, also in another letter case, gets a new name, and every copy is read back.
- **A given-up working copy takes no more changes.** `RemoteVaultStore.close` is called under the write lock. After that the store looks empty and refuses writes, so a save that waited for the lock fails instead of landing in the cleared copy. `GroveApplication` then opens a new store over the same vault.
- **Leaving goes through `RemoteSyncs.leave`, a new address through `RemoteSyncs.change`.** Both stop the running pass first. Never call them while holding the vault's write lock: the pass may be waiting for that lock.
- **A vault this build can't sync is paused, not broken** (`VaultConfig.isSyncPaused`): `RemoteSyncs.pausedVault` names it, no `RemoteSync` is made, and its files open and save as before. `ServerSyncViewModel` reads what is pending from disk (`storedStatus`), again after each change (`SyncManager.localChanges`), and Notebooks says that sync is off and offers the switch to a local folder, in every build.
- **Switching to a folder and disconnecting need no login and no running sync.** `storedPendingChanges` reads what is pending from disk, so both work after a restore and in a build with remote vaults off.
- **An open editor follows.** `Reconciler` reports each file it writes or deletes here through `onChangedHere`, after releasing the write lock. The app publishes them as `GroveApplication.changedBySync` (see [Editor](editor.md#a-note-that-changed-on-the-server)).
- **What sync writes doesn't trigger an upload.** The reconciler writes below `RemoteVaultStore`, the store the rest of the app uses.

`Reconciler` (`sync/remote/Reconciler.kt`) brings one remote vault's working copy and its server folder in step. There is one instance per vault ID. A provider supplies only a `RemoteBackend`: list a folder, stat, get, put, delete, move. It reports revisions and moves bytes; every rule lives in the reconciler, so there are no capability flags. `WebDavBackend` implements it, and so does a fake in the tests.

### How a file is decided

`decide` compares each side with the file's baseline, the content hash and server revision both sides last agreed on:

| | Server unchanged | Server changed | Not on the server |
|---|---|---|---|
| **Here unchanged** | nothing | download | delete here |
| **Here changed** | upload | compare | upload |
| **Not here** | delete on the server | download | forget the baseline |

With no baseline (a first sync, or lost state) a file on one side is copied and a file on both is compared. Comparing downloads the server's text: equal content just records a baseline, different content is a conflict: neither side is touched, and the server's version is stored beside the file as a conflict copy (see [Raising a conflict](#raising-a-conflict)). A delete never wins against an edit. A new server revision with the baseline's content is not a change.

A `RemoteFileException` or `LocalFileException` skips one file. Any other `IOException`, including a failed listing, ends the pass, and what was finished stays recorded.

A change is found by the server's revision or the file's content, never by comparing times. Where a server has no ETags its revision contains a time, but revisions are only compared for equality.

### When files disappear from the server

A file missing from the server's listing is deleted here only after three checks:

- **The listing is believable.** A listing that fails, or holds no files at all while the device has files that were synced before, ends the pass before anything is changed (`SuspectListingException` for the empty one). An emptied subfolder is an ordinary delete. A vault whose last file was deleted on the server therefore stays in error until the server has a file again.
- **The server confirms it.** `deleteHere` stats the file first. Finding it at the baseline's revision means the listing was incomplete, which ends the pass. Finding it at another revision leaves it for the next pass.
- **It isn't a mass delete.** Deletes of at least 10 files and at least 25% of the synced files here are held (`isMassDelete`; debug builds can change `massDeleteLimits` in Settings › Developer): they are reported in `ReconcileResult.heldDeletes`, and everything else in the pass still applies.

A file that is gone here too is asked for in the same way before its baseline is forgotten (`Pass.isGone`), and so is a conflicted note before it counts as gone on the server. Otherwise a listing that left the file out would bring a deleted note back, or raise a settled conflict again.

Held files are marked in their baselines (`Baseline.deleteHeld`), so they stay held across restarts and when the vault grows past the 25% line. While any are held, later deletes join them. `Reconciler.reconcile` takes the user's `HeldDeletesAnswer`: delete here, or restore to the server. It covers only the paths the user was shown. Restoring drops the baselines first, so a restore that is cut off continues as an upload and never as a delete. Notebooks shows a banner while files are held, and its sheet (`HeldDeletesSheet`) answers through `RemoteSync.answer` with exactly the paths it was drawn with. The answer runs in a pass of its own and isn't stored: if that pass can't reach the server, the question comes back.

### Uploading after a save

A whole pass lists every folder on the server, one request each and up to four at a time (`listServer`). A save doesn't pay for that: `RemoteSync.requestUpload` ends in `Reconciler.uploadChanges`, which asks the server only about the files it sends. It doesn't look for changes made on the server, and doesn't move the last sync time. App open and close, pull to refresh, the periodic job and the retry job run whole passes. `RemoteSync` remembers that a whole pass was asked for when requests of both kinds share one.

`RemoteWriter` still checks each file's revision before and after the write. `uploadChanges` turns into a whole pass, in the same go, as soon as something can't be decided without a listing:

- No whole pass got through yet, the last one failed, or the working copy is gone.
- A file was deleted here, which may be half of a rename.
- A file isn't at its baseline's revision on the server, or a new file is already there.
- A name collides, or a new file's name has more than one Unicode form.
- A new file is in a folder that no synced file is in, so the server's spelling of the folder isn't known.
- There are new files, and one synced file that is asked for as a sample is gone. The folder may be emptied or the wrong one. A new file in it would make the next listing look believable, and every other note would count as deleted.

A file with an open conflict is skipped, as in a whole pass.

### What syncs

Every file outside dot-folders syncs in both directions: notes, attachments, files the ignore rules hide, and `.orgzlyignore` itself. The one exception is a file whose name starts with `._` (macOS AppleDouble metadata): the server listing and `WorkingCopy.list` both leave it out, so it is never downloaded, uploaded or deleted. Those an earlier build synced stay where they are, and `BaselineStore` forgets their baselines. `WorkingCopy.list` walks the disk directly, below the skip and ignore rules of `FileStore`. The rules then decide what is listed and indexed, as in a local folder, so removing one needs no download. When a pass brings a new `.orgzlyignore`, the index pass after it applies the rules (see [One sync pass](#one-sync-pass)).

### Names

A file is known by its path in Unicode form NFC (`nameKey` in `FileNames.kt`), because a Mac client may send "é" as two characters. Baselines are stored under that key. Requests use the server's spelling, disk access uses the device's, and a new file goes into the folder that is already there, however it is spelled (`FolderNames`).

- **Two files with one key are left alone** (`NameCollision`), since nothing tells which of them the other side's file is. They are kept in `name-collisions.json`, so Notebooks still shows the banner after a restart, and `SkippedFilesScreen` lists them. They don't make the retry job run.
- **Names that differ only in case are two files.** The working copy's filesystem is case-sensitive.
- In a remote vault the name dialogs on Notebooks give remote sync as the reason for a refused character (`FilenameValidation`, `onServer`), and folder names are checked too.

### Renames

A rename here isn't recorded. `pairRenames` finds it: a baseline whose file is gone here and unchanged on the server, and a new file with the baseline's hash. That pair is sent as one `MOVE`, so a refile doesn't upload its attachments again. A folder rename is one move per file.

- **No guessing.** When several files share the hash, the new ones are uploaded and the old ones deleted.
- **A refused move** falls back to the same: upload the new name, then delete the old one if it is still the version last seen. If it was edited there, it comes back here under its old name.
- **Deletes on the server run last**, so a renamed file is there under its new name first. The exception is a change of case: a server that ignores case has one file for both names, and deleting the old name afterwards would delete the note. There the delete comes first.
- A rename on the server arrives as a delete and a new file, and is downloaded.

### Writing to the server

`RemoteWriter` is the only code that changes the server. Every upload, delete and move stats the file, sends the expected revision, and stats again. If the revision found afterwards isn't provably ours, the content is read back. When it is someone else's, the old baseline stays and the file is reported in `changedDuringWrite`, so the next pass sees both sides changed. On a server that ignores the expected revision, an edit that lands between the first stat and our write is replaced without a trace; nothing in the protocol shows it.

### Writing to the working copy

Downloads stream to a temp file in the working copy's `.bloom-sync` folder, hashed on the way, and are renamed into place. One that ends early, or whose length isn't the size the server gave, changes nothing and is tried again by the next pass. Up to four plain downloads run ahead of the file being handled (`Reconciler.Pass.Downloads`), as long as they add up to no more than 32 MB; a larger file comes alone. Everything else, including installing what arrived, still happens one file after the other and in order, so a failed download counts only when its turn comes. A failure that ends the pass cancels the others and discards their temp files. Uploads stream too, so no file has to fit in memory. `WorkingCopy.install` and `WorkingCopy.delete` run under `Vault.withWriteLock`, after checking that the file still has the hash the pass was planned with. If it doesn't, it is left for the next pass as a change made here.

### Sync state

`filesDir/vaults/<id>/state/` holds `baselines.json` and `local-hashes.json` (hashes by `mtime:size`, so an unchanged file isn't reread). A download's hash is remembered as it is installed, without rereading the file. To make that safe, `WorkingCopy.install` dates the file back by 2 s, so an edit in the same clock tick still gets another time. Both files are replaced atomically and written whole. During a pass the baselines are saved every 50 files, or every tenth of them once there are more than 500; a killed first sync compares the unsaved ones again. `last-sync` holds when a pass last got through, for display only. Pending changes are derived from the baselines (`Reconciler.pendingChanges`), never queued. `name-collisions.json` lists the files left alone because of their [names](#names). A missing or unreadable baseline file means a first sync, which overwrites nothing. If the working copy itself is missing, the baselines are dropped too, because every file would otherwise read as deleted here.

### Status and problems

`RemoteSync.status` is what the UI shows between passes: the pending files, the last successful sync, held deletes, colliding names, and why the last pass failed. All but the failure is read from disk, so it is the same after a restart. It is null until that read is done, and no screen may show "synced" before then. It is read at start, after a local change (also in manual mode) and after each pass. A failure stays in it while the next pass runs, so banners don't flicker.

`ServerSyncViewModel` turns it into `ServerSyncState` for `ui/screens/ServerSync.kt`: the Notebooks icon with its count, the banners, the detail sheet and Settings › Sync. It also carries every conflicted file (`conflictedFiles`: the index markers plus what only the last `SyncResult` names). The detail sheet lists them, each leading to the conflict screen, instead of saying everything is synced.

A backend names what went wrong by throwing a `RemoteProblemException`. For WebDAV:

| What happened | `SyncProblem` |
|---|---|
| 401 after sending the password | `SIGN_IN_REJECTED` |
| 507 | `STORAGE_FULL` |
| 429 | `RATE_LIMITED` |
| No connection, 408, 502 to 504, a captive portal's page or any other answer that isn't WebDAV | `UNREACHABLE` |
| `UNREACHABLE` while the device has no network | `OFFLINE` |

Anything else that ends a pass, such as a suspect listing, stays a plain `Error`.

A rejected sign-in offers "Re-enter password" (`RemoteSyncs.signIn`), which keeps the sync state. When the stored login can't be read at all (`RemoteSyncs.loginMissing`, after a device transfer), the address is gone too and the setup screen opens instead.

`SyncProblemNotifier` posts a notification for the two problems only the user can end, a rejected sign-in and a full server. Like the conflict notification it is edge-triggered, with its flag in the same preferences file.

### Trying again

After each pass `RemoteFollowUp` decides about one unique `WorkManager` job per vault (`RemoteSync.retryWorkName`): it needs a network, waits 30 seconds, and backs off exponentially. The job is enqueued when the pass ended in a named problem or left changes pending, and cancelled otherwise.

- A rejected sign-in is never retried, because repeating a wrong password can lock the account. Conflicts don't count as pending here; they wait for the user.
- Enqueueing uses `KEEP`, so another trigger that fails too doesn't reset how far the job has backed off.
- A job can start the process, before the vault and its server are attached. `SyncManager.awaitRemote` waits for both.
- In manual mode nothing is enqueued, and a job left from before runs no pass.

### The WebDAV client

`WebDavBackend` (`sync/remote/webdav/`) is the first real `RemoteBackend`. The setup screen also uses it for "Test connection" (`testConnection`).

Who may receive what:

- **Plain HTTP goes to private addresses only.** `PrivateOnlyDns` checks every address a name resolves to, on every new connection, and `requirePrivateIfLiteral` checks typed IP addresses, which OkHttp never passes to a `Dns`. The platform allows cleartext app-wide (`network_security_config.xml`), so this client is the only guard.
- **The password answers a challenge.** It is sent only after a 401, then with later requests on that same connection. The first request of each pass never carries it.
- **Redirects stay on the same scheme, host and port.** Anything else ends as "not a WebDAV folder", so no other server can be handed the login or the notes.
- **Errors never name the server or the user**, because messages reach the sync log and bug reports.

What an answer must look like:

- A listing counts only as a complete 207 multistatus for the folder asked for, with every entry readable. A captive portal's page, a cut-off body, or one entry the server couldn't read fails the listing, because a missing entry would look like a deleted file.
- Revisions are ETags, always quoted (SeafDAV leaves the quotes off in listings but not in headers). Without an ETag, time and size stand in, and are never sent as `If-Match`.
- `If-Match` and `If-None-Match` are a second line of defense. rclone ignores both, so the reconciler's own check before each write is what protects the server's files.
- A 502 to a `MOVE` means "the target is on another server", not that the server is down. Seafile's own nginx causes it on any port but the default one, because it drops the port from the host name. The move then counts as refused, and the file is uploaded under its new name instead.
- The ETag in an upload's answer can be wrong: Seafile's names the empty file it created first. `RemoteWriter` notices that it differs from the next `stat` and reads the content back.
- The status for a missing parent folder differs per server (403, 404 or 409), so all three create the parents and retry once. rclone sends its 409 without reading the upload and hangs up, so for a large file only a broken connection is seen: then `sendIntoFolder` asks for the folder, and creates it and sends the file again only if it is missing.

The answers of real servers are recorded in `app/src/test/resources/webdav/` by `scripts/record-webdav-fixtures.py`; rerun it against a server to add one or refresh it.

## Conflicts

### Schemes

A conflict is always a copy file next to its base file, and a `ConflictScheme` (`sync/ConflictScheme.kt`) is one tool's way of naming that copy. It parses a vault-relative name into a `ConflictCopy`: the base file, a sortable time stamp, and the `ConflictSource` that made it, whose `label` names the tool. `ConflictSchemes` runs a list of schemes over a listing.

`conflictSchemesOf(store)` picks the list for a vault:

- A local folder runs `SyncConflicts`: `SyncthingScheme` only, so a copy named by any other tool is an ordinary notebook there.
- A remote vault runs `RemoteConflicts`, every scheme:

| Source | Name of a copy of `acme.org` |
|---|---|
| Syncthing | `acme.sync-conflict-20261220-101500-ABCDEFG.org` |
| Nextcloud | `acme (conflicted copy 2026-12-20 101500).org`, optionally with a user name, or the older `acme_conflict-20261220-101500.org` |
| Seafile | `acme (SFConflict alex@example.com 2026-12-20-10-15-00).org`, or without the user |
| Bloom (`ServerSyncScheme`) | `acme.bloom-conflict-20261220-101500.org`, only in the working copy |

`Vault` gets the same list as a predicate, since `vault/` can't import `sync/`. The conflict screen words itself by the copy's `ConflictSource`, and only Syncthing's copies mention Syncthing. `ConflictSource.SERVER_SYNC` has no label: its copy is shown as "Server version", without a date, because the name only says when a pass noticed.

### Detection

When two devices change the same file, Syncthing (or another client, in a remote vault) keeps one version in place and writes the other next to it under a name of its own. The scheme maps that name back to its base notebook (the directory prefix is kept, so nested notebooks work), and the newest copy is used when there are several.

- A copy whose notebook exists is a regular **conflict**: the notebook's index row carries the copy's name as its conflict marker.
- A copy whose notebook is gone (deleted here while another device changed it) is an **orphaned conflict**: there is no row to mark, so it goes into `SyncResult.orphanedConflicts` and the UI lists it on its own.
- In a remote vault, a file that is no listed notebook (an attachment, an archive, an ignored note, another client's copy) can have a copy that Bloom made. It is a **file conflict**, whether or not the file still exists here, and goes into `SyncResult.fileConflicts`. The index has no row for it, so `SyncManager` looks for the copy in the file's folder. Another client's copy of such a file is an ordinary file.

`ServerSyncScheme` runs first in `RemoteConflicts`: Bloom's copy of a client's copy without an extension would otherwise look like the client's.

`Vault` hides conflict copies from the notebook list, so a copy is only ever reached through the conflict UI.

### Raising a conflict

When a file changed both here and on a server, `Reconciler.raiseConflict` leaves the file alone and writes the server's version beside it as a Bloom copy, under the vault write lock. The copy is dated as on the server (1970 when the server gave no date). The file's baseline becomes the server's version. From there it is a conflict like any other, found by the index pass and kept across restarts because it is a file.

- **A Bloom copy never leaves the device.** `Reconciler` skips names of `ServerSyncScheme` on both sides.
- **While the copy exists, nothing about its file syncs**, deletes included. The file stays in `ReconcileResult.conflicts` and in the pending changes.
- **Resolving deletes the copy**, and the next pass compares with the new baseline. The server's text kept is no change, so nothing is sent. Anything else is uploaded over exactly the version that was shown; if the server moved on meanwhile, that is a new conflict.
- A file that also disappears from the server during the conflict loses its baseline, so what the user picks goes up as a new file.

This holds for every file, not only notes. The one exception is a name the copy couldn't be recognized by again (one with a line break): both versions stay as they are, and the sync log names the file.

A copy is not an attachment: `FileStore.isOwnCopy` keeps it out of `AttachmentFiles.list`, and out of a copied attachment folder.

### Resolution

Regular conflicts (`SyncManager.resolveConflict`) offer three choices (`ConflictResolution`):

- **Keep current**: delete the copy.
- **Keep conflict copy**: overwrite the notebook with the copy, then delete the copy.
- **Keep both**: `ConflictResolver.keepBoth` line-diffs the two texts and, at each place they diverge, keeps the current lines followed by the copy's lines, in place. Lines they share are kept once. There is no automatic merge beyond that.

Only org text (`isOrgText`: `.org` and `.org_archive`) is compared and merged by line. For any other file, `SyncManager.fileConflict` gives the size and date of each version, the conflict screen shows those instead of a diff, and "Keep both" renames the copy to a second file, `photo (server version).jpg`. The file on the device keeps its name, so links still open it.

Orphaned conflicts (`SyncManager.resolveOrphanedConflict`, `OrphanResolution`) offer **restore** (recreate the notebook from the copy) or **discard** (delete the copy). Restore is refused when the notebook exists again: `FileStore.create` won't overwrite an existing file, and the pair is then a regular conflict.

Both run under `Vault.withWriteLock` (the app passes the lock in, since `SyncManager` only holds the `FileStore`) and re-check the disk or the index under it rather than trusting the last pass's result. Both return false and write nothing when the copy has already gone, and callers must check that: otherwise a no-op would look like "Keep both" did nothing. Each resolution ends with a new sync pass.

In a remote vault "Keep conflict copy" copies bytes, not text. Reading and writing as text can change line endings, and the server's own version would then go up as an edit.

A server may refuse to delete another client's copy. The conflict is resolved all the same: the baseline is marked (`DeleteRefusal`), the copy no longer counts as pending, and a dialog names it once so the user can delete it there. Each pass still tries the delete, and a copy someone edits on the server comes back as a conflict.

### Notification

After each full pass `SyncManager` posts one notification for the set of conflicted files (regular, orphaned and file conflicts, from every source). It is edge-triggered: posted when the set goes from empty to non-empty, not re-posted while it stays non-empty (even if the user dismissed it), and cancelled when it empties. `SyncConflictAlertState` keeps that "already alerted" flag in its own `SharedPreferences` file, so it survives the process dying between periodic passes and never appears in settings import or export.

## Invariants

- **The index is never the source of truth.** A pass only reads the vault and rewrites the index from it. Losing the index, or a pass, costs a rebuild and nothing else.
- **One index path at a time.** Full passes, single-file reindexes and rebuilds all hold `SyncManager`'s mutex. The one exception, `GroveApplication.reindexNow`, writes one file's rows in a single transaction.
- **Conflict resolution writes the vault, so it takes the vault write lock** and re-reads under it, like every other vault writer (see [Write lock](../concepts/write-lock.md)).
- **A conflict Bloom raised is invisible to the server** until it is resolved: no copy goes up and the file is held back.
- **Change detection is by revision, not by watching.** A revision is `"mtime:size"` from the listing: cheap to compute and enough to notice an external edit.

## Pitfalls

- **Don't add a `FileObserver`.** SAF trees can't be observed reliably across providers, and the design already assumes changes are found by listing. Make the listing cheaper instead (the poll fingerprint, the `SafFileStore` caches).
- **Don't run a full `requestSync` after an in-app save.** It pays for a whole vault listing to rediscover the one file the caller already has. Use `requestReindex`, or `reindexNow` off the main app path.
- **Don't call a server while holding `SyncManager`'s mutex or the vault write lock.** Saves wait for both.
- **A `WorkManager` job must finish its work before `doWork` returns.** Use `syncNow`, not `requestSync`, from a worker.
- **Escape `}` and `]` in a scheme's pattern.** Android's ICU regex engine rejects them unescaped and the JVM doesn't, so only a device run catches it.
- **Conflict copies are vault-relative paths.** A copy in a `projects` folder belongs to that folder's `acme.org`, not to a root-level one; keep the directory prefix when matching.

## Related

- [Indexing](indexing.md): what a pass writes into Room.
- [Write lock](../concepts/write-lock.md): the lock conflict resolution takes.
- [Architecture overview](../architecture.md#sync-sync--data): where sync sits among the layers.
