---
covers:
  - app/src/main/java/com/rrajath/grove/vault/
reviewed-at: 2f0230e9
---

# Storage

How Bloom reads and writes the vault: the `FileStore` abstraction and its SAF implementation, the `Vault` facade over it, how notebooks and folders are identified, and what keeps concurrent writers from losing each other's edits.

- [Layers](#layers)
- [The vault setting](#the-vault-setting)
- [FileStore](#filestore)
  - [What a walk skips](#what-a-walk-skips)
  - [SafFileStore](#saffilestore)
  - [JvmFileStore](#jvmfilestore)
  - [Line endings](#line-endings)
- [Storage providers](#storage-providers)
- [The Vault facade](#the-vault-facade)
  - [Identity and revisions](#identity-and-revisions)
  - [Pinned items and the flat list](#pinned-items-and-the-flat-list)
  - [Archiving](#archiving)
- [Write safety](#write-safety)
  - [The write lock](#the-write-lock)
  - [Guarded undo](#guarded-undo)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Layers

```
Vault                 parse cache, notebook and folder operations, write lock
  └ LineEndingFileStore   CRLF in, CRLF out; everything else is "\n"
      └ SafFileStore      production: a persisted SAF tree URI
        JvmFileStore      tests and Maestro/benchmark test vaults: plain java.io
```

`GroveApplication.fileStore` builds the store from the configured vault (`openVaultStore`), the ignore rules (the cached `.orgzlyignore` text followed by the Settings ignore list, `OrgzlyIgnoreFile.rulesFor`) and the attachment-folder configuration, and builds a new one whenever any of them changes: a new store starts with fresh listing caches, and attaching it to `SyncManager` runs the sync that reindexes under the new rules. `GroveApplication.vault` wraps the current store in a `Vault`.

## The vault setting

`GroveSettings.vaults` lists the configured vaults, at most one today; `GroveSettings.vault` is that one. A `VaultConfig` (`vault/VaultConfig.kt`) holds:

- an `id`: a UUID made once. Picking another folder for a local vault keeps it, because it says which vault this is, not where it is;
- a `name`: the folder's own name;
- a `VaultBackend`: `Local` with a SAF tree URI, or `Remote` with a provider kind.

`openVaultStore` turns it into a `FileStore`: `SafFileStore` for `Local`, and `JvmFileStore` over the working copy at `filesDir/vaults/<id>/tree/` for `Remote`. The WebDAV setup screen (`SettingsWebDavScreen`, builds with `BuildConfig.REMOTE_VAULTS`) creates it with `SettingsRepository.setVault`. The app wraps a working copy in `RemoteVaultStore`, which reports every change so that it gets uploaded (see [Sync](sync.md#remote-vaults)); a new writing method on `FileStore` needs an override there. A kind this build doesn't know, or any remote vault in a build with remote vaults off, is kept as stored and reads as `VaultConfig.isSyncPaused`: its working copy opens and can be edited, and nothing may talk to its server.

Ask `VaultProvider.isVaultConfigured` whether there is a vault to write to. `GroveSettings.vaultTreeUri` is null for a remote vault, so use it only for things that are about a SAF folder (the provider warning, permission grants, picker start folders).

`filesDir/vaults/<id>/` holds everything about a remote vault: the working copy (`vaultWorkingCopy`), what sync remembers (`vaultSyncState`) and the account file (the server address, login and the user's optional name for the server, encrypted with a per-vault Android Keystore key by `RemoteAccounts`). The whole folder is excluded from backup and device transfer in both `backup_rules.xml` and `data_extraction_rules.xml`; keep the two in step. Both also leave out the search index (`grove-index.db` and its sidecar files), which holds note text and is rebuilt from the notes. The stored `VaultConfig` is part of settings, which are backed up, so it never holds the address or username.

## FileStore

`FileStore` is a small `suspend` interface over a tree of files: `list`, `listDir`, `read`, `write`, `create`, `rename`, `delete`, `exists`, `stat`, `canonicalName` and `pruneEmptyDirs`. Every path is vault-relative with `/` separators (`projects/clients/acme.org`); a root-level file's path is just its name.

- `list` walks the whole tree; `listDir` answers for one folder without a walk. Per-folder features (Dailies) use `listDir`.
- `list` and `listDir` never return macOS AppleDouble files (`._*`, `isAppleDouble`), which keep the `.org` extension but hold no note text. Other dot-files are listed.
- `listAllRaw` lists every file outside dot-folders, whatever the ignore and attachment rules hide, and throws when a folder can't be read. Use it when files are copied and the originals may be deleted.
- `create` makes missing intermediate folders and refuses to overwrite an existing file.
- `pruneEmptyDirs(dir)` removes `dir` and any ancestors left empty (collapsing empty subfolders first, never touching the vault root). `Vault` calls it after a delete or a folder move empties a directory.
- `canonicalName` returns a path's real spelling on a case-insensitive provider.
- `isIgnored(path, isDir)` says whether the ignore rules hide a path from `list` (and so from the index). It is the one answer every caller uses: `list` omits a file exactly when `isIgnored` is true (`FileStoreIgnoredInvariantTest`).

A second set of "raw" members (`openInput`, `createBinary`, `openOutput`, `statRaw`, `renameRaw`, `deleteRaw`, `dirExists`, `listDirRaw`, `listSubdirs`, `deleteDir`, `moveDir`, `contentUri`) address files by explicit path and ignore every skip rule. They exist for attachments (see the [Attachments](attachments.md#rendering-and-hand-off)), which live in folders the walk deliberately never enters.

### What a walk skips

Traversal skips, in every implementation (`isSkippedVaultDir`):

- dot-directories (`.stversions`, `.stfolder`, `.git` and any other name starting with `.`), so Syncthing's version history never shows up as notebooks;
- org-attach shard folders inside an attachment folder, so syncs, the index and the notebook tree never walk attachment content;
- files and folders matching the ignore rules (`IgnorePatterns`): the vault's `.orgzlyignore` followed by the Settings ignore list. Matching follows gitignore exactly, as Orgzly Revived does: the last matching line wins, `!` re-includes, a leading or middle `/` anchors to the vault root, a trailing `/` matches folders only, and `**` crosses folders. Nothing inside an ignored folder can be re-included, so the walk never enters one. Because of that, the walks (`list`, `listDir`) check each entry with `isIgnoredUnderAdmittedParent`, one pass over the rules for the entry itself; name-addressed calls use `isIgnored`, which also checks every parent folder. `scripts/gen-ignore-fixtures.sh` records `git check-ignore` answers into `ignore-fixtures.tsv`, and `IgnorePatternsGitParityTest` holds the matcher to every row.

`.orgzlyignore` is read with the raw `openInput`, so a `*` line can't hide the rule file. `OrgzlyIgnoreReloader` re-reads it before every sync pass (see [Sync](sync.md#one-sync-pass)) and caches the normalized text (BOM dropped, LF line ends) in device-local settings; the store is built from that cache, so a cold start applies the last-read rules before any sync runs. A read error, or a missing file while the vault root lists nothing (how SAF reports an unreachable provider), keeps the cached rules. Only the exact name is read, never a `.orgzlyignore.sync-conflict-*` copy. On the first launch after rules became live, `IgnoreListLiveMigration` removes from the Settings list the lines an older one-time import had copied from the file.

Ignore rules shape listing and indexing only. Name-addressed calls (`stat`, `read`, `write`, `create`, `exists`, `rename`, `delete`) reach an ignored file or folder like any other, so captures, shares, daily notes and auto-archive into ignored paths save normally. After an in-app save, `GroveApplication.reindexNow` and `SyncEngine.reindexOne` skip ignored files, so they stay out of the index between syncs. System folders (the first two bullets) stay unreachable by name, as before.

In a remote vault the rules don't affect syncing either: ignored files go to and come from the server like any other, and only dot-folders stay out (see [What syncs](sync.md#what-syncs)).

### SafFileStore

`SafFileStore` is the production store over a persisted Storage Access Framework tree URI.

- **Walks** go breadth-first, one child-documents query per folder. Path-to-document-id caches for files and folders (`DocIdMap`, which also indexes case-folded paths on case-insensitive providers) keep repeat lookups cheap.
- **Single lookups before the first walk** are one direct document query on the device's own storage provider, whose document ids are path-shaped (`<volume>:<path>`). Other providers fall back to a full walk, so on those `stat` and `exists` are not cheap until the vault has been listed.
- **`listDir`** resolves a folder segment by segment from the nearest cached ancestor, runs one children query, and warms the file-id cache so the follow-up `stat` or `read` doesn't walk either.
- **Ignored paths** are never in the listing caches, so a lookup of one goes through the raw lookups instead (one query when its id is known, else one listing of its parent), and its id goes in a separate `ignoredDocIds` map that listing never reads. Every lookup re-checks that id, so a file deleted elsewhere reads as missing. `create` reuses an existing ignored folder instead of letting the provider make `name (1)`. Matching is exact-case, like git.
- **Writes** use mode `"wt"` (write and truncate). Plain `"w"` does not truncate on every provider, which would leave the tail of a longer old file behind.
- **Renames** split a same-folder rename from a cross-folder move (`DocumentsContract.moveDocument`, with a copy-then-delete fallback for providers that refuse it).
- Provider quirks (name mangling on create, providers that throw from rename or delete) are absorbed here, not in callers.

The JVM suite drives `SafFileStore` against `FakeDocumentsProvider`, a java.io-backed documents provider registered with Robolectric.

### JvmFileStore

`JvmFileStore` is plain `java.io` (`walkTopDown`, `mkdirs` on create and rename) with the same skip rules. Its `stat` looks at the file itself rather than the listing, so an ignored file stats as it does on `SafFileStore`. Unit tests use it, and so do the debug-only test vaults that Maestro flows and macrobenchmarks start from.

### Line endings

`LineEndingFileStore` normalizes line endings at the vault boundary. `read` turns `\r\n` into `\n` (the parser, editors and mutations all assume `\n`) and remembers which files were CRLF; `write` converts back for those files, so editing a Windows-saved note doesn't rewrite every line of it. Every other file is written with `\n`. A file counts as CRLF when its first line ends in `\r\n`; the flag follows `rename` and is dropped on `delete`.

## Storage providers

Only the device's own storage (`VaultProvider.LOCAL_STORAGE_AUTHORITY`, where a Syncthing folder lives) is fully supported. A vault served by another app's documents provider (Seafile, Nextcloud and other cloud apps) gets a one-time warning dialog and a dismissible Notebooks banner (`VaultProvider`), because such providers can list, read and write in ways that lose edits: stale or empty listings while they load, writes that land late, or operations they don't implement. Both acknowledgements are stored per vault URI and are device-local.

## The Vault facade

`Vault` is what the rest of the app uses:

- it lists notebooks recursively, keeping only `.org` files and leaving out Syncthing conflict copies (see [Sync](sync.md#conflicts));
- it opens files as parsed `OrgDocument`s through a parse cache keyed by `(name, mtime, size)`, which concurrent opens of the same revision share;
- it creates notebooks in any folder (making missing folders), renames them, moves them between folders keeping the file name (`moveNotebook`), renames or deletes whole folders by moving or deleting every descendant `.org` file and pruning the emptied folder (`renameFolder`, `deleteFolder`), and saves.

`Vault.save` primes the parse cache with the document the caller already holds, so a screen reloading its own write doesn't re-parse.

**Delete is permanent.** SAF exposes no OS trash, so `deleteNotebook` and `deleteFolder` remove files outright and prune the emptied folders. Recovery relies on the sync tool's own history (Syncthing file versioning).

### Identity and revisions

- A notebook's **identity** is its vault-relative path. It is the key everywhere: the index (`fileName`), notebook colors, favorites, the pin list, and every route and deep link (`Routes.encode` percent-encodes `/`). A root-level file's path equals its bare name, so keys from before nested folders stay valid.
- A **folder's** identity is its vault-relative directory path. Folder colors are keyed by it, and `SettingsRepository.renameFolderStyle` and `SettingsRepository.deleteFolderStyle` re-key or drop those entries (and every descendant file's) alongside the file moves.
- A file's **revision** is `"mtime:size"`: cheap to read from a listing and enough to notice an external edit.

### Pinned items and the flat list

Pinned notebooks and folders share one ordered list, `GroveSettings.pinnedItems`: `;`-joined tokens of a type tag (`f` for a file, `d` for a folder) and a path. List order is the Notebooks screen's pinned-strip order, so a folder pinned after a file stays below it. A pinned folder is lifted out of the tree with its whole subtree and shown only in the strip, where it can expand in place. The older per-type keys are folded into the list on first read and dropped on the next write; settings import reads them from an older export too.

The "flatten notebook folders" setting swaps the tree for one flat, path-grouped list (`NotebookTree.kt`). It is a view toggle only: folder identity, moves and the pin list don't change.

### Archiving

`AutoArchive` (`vault/AutoArchive.kt`) is the one "mark done, maybe archive" mutation every surface uses (Outline, Agenda, Search, the metadata sheet), so auto-archive behaves the same everywhere: any done-type keyword triggers it, and the destination resolves the way org resolves `:ARCHIVE:` (heading property, ancestor property, the file's `#+ARCHIVE:`, then the Settings default). The state change and the refile are computed as one mutation before anything is saved, so one undo snapshot reverts both.

## Write safety

### The write lock

`Vault.withWriteLock` is one vault-wide lock for every read-modify-write of vault files. A writer takes it, re-reads the file inside it, edits and saves, so two writers can't both build on the same text and drop each other's change. It is vault-wide rather than per file because some writes span files (archiving) and only learn the second file partway through. It is not reentrant. Screen-local mutexes (`EditorViewModel.saveMutex`, `CaptureViewModel.writeMutex`) are always taken before the vault lock, never after. Every writer is listed in [Reference: vault write paths](../reference/write-paths.md), and `WritePathRegistryTest` fails when code gains or loses a vault write without a registry update. See [Write lock](../concepts/write-lock.md) for the rules and examples.

### Guarded undo

Undo snapshots carry each file's text before and after the action (`vault/UndoRestore.kt`, `UndoFile`). Undo runs under the write lock and restores only when every file still reads as the after-text (`Vault.restoreUnchanged`); otherwise it writes nothing and says the file changed. That stops an undo from wiping an edit another writer made in between.

## Invariants

- **The files are the only durable state.** Everything `Vault` caches (parse cache, id caches) is keyed by revision or rebuilt from a listing.
- **Paths are vault-relative with `/` separators** at every layer above the store.
- **Every read-modify-write takes `Vault.withWriteLock` and re-reads under it.**
- **Writes truncate** (`"wt"`), and line endings round-trip per file.

## Pitfalls

- **Don't walk the vault for one folder.** Use `listDir`; a full `list` is one query per folder in the whole vault.
- **Don't assume `stat` or `exists` is cheap on a non-local provider** before the first walk: it falls back to walking.
- **Don't open a file for writing with plain `"w"`.** Some providers don't truncate.
- **Don't take the vault lock inside a block that already holds it.** It isn't reentrant, which is why clock edits from the document screen skip the screen's own lock (`lockVault = false`) and let `ClockService` take it.
- **An empty listing from another app's provider can mean "still loading".** A provider such as Seafile can answer a child-documents query with an empty cursor flagged `DocumentsContract.EXTRA_LOADING` and fill it in later; read as final, it looks as if every file vanished. `SafBackupWriter` retries while the flag is set (`SafBackupWriter.LOADING_RETRIES`); a new listing path that may run over such a provider needs the same check.
- **Use the raw `FileStore` members for attachment files.** The normal members skip attachment shards by design.

## Related

- [Write lock](../concepts/write-lock.md): the rules every vault writer follows.
- [Reference: vault write paths](../reference/write-paths.md): every file that writes to the vault.
- [Sync](sync.md): how changes made outside Bloom are found.
- [Indexing](indexing.md): the cache built over the files.
