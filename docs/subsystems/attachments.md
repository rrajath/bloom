---
covers:
  - app/src/main/java/com/rrajath/grove/attach/
  - app/src/main/java/com/rrajath/grove/ui/attach/
reviewed-at: 2f0230e9
---

# Attachments

org-attach in Bloom (experimental, shipped in all builds): where an entry's attachment folder is, how files get in, how folders follow their notes, what happens when a `:DIR:` is edited, and how attachments are drawn.

- [Storage extensions](#storage-extensions)
- [Which folder an entry uses](#which-folder-an-entry-uses)
  - [The configured folder](#the-configured-folder)
  - [Resolving in editors and capture](#resolving-in-editors-and-capture)
- [Getting files in](#getting-files-in)
  - [Photo transcoding](#photo-transcoding)
- [Folders follow their notes](#folders-follow-their-notes)
  - [Inherited :DIR: on refile](#inherited-dir-on-refile)
  - [Central folders](#central-folders)
- [Editing :DIR: moves files](#editing-dir-moves-files)
- [The attach sheet](#the-attach-sheet)
- [Rendering and hand-off](#rendering-and-hand-off)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Storage extensions

Attachments extend the file store (see [Storage](storage.md)) in two ways:

- **Traversal skips attach shards.** Org-attach shard folders directly inside an attachment folder (`isAttachShard`: 2-character uuid shards, 6-digit timestamp shards, `__`) are skipped, so sync polls, the index and the notebook tree never walk attachment content, and the per-sync SAF query count doesn't grow with it. `.org` files directly in the folder or in non-shard subfolders still show. `AttachSkipRoots` hides both the configured folder's and `data/`'s shards (a per-note folder matches as a trailing path anywhere, a vault-root one only at its exact path).
- **Raw members.** A second set of `FileStore` members (`openInput`, `createBinary`, `openOutput`, `statRaw`, `renameRaw`, `deleteRaw`, `dirExists`, `listDirRaw`, `listSubdirs`, `deleteDir`, `moveDir`, `contentUri`) address files by explicit path and ignore every skip and ignore rule. `SafFileStore` resolves them with one direct document query on the local-storage provider, otherwise a cached id validated by one query, falling back to a walk from the nearest known parent; their ids live in separate caches that `list` never wipes. `attach/AttachmentFiles.kt` wraps the raw members (unique names, copy, merge, size, prune) for the attachment code.

In a remote vault, attachments sync like notes: a pass downloads every one of them, shard folders included, and a folder that moves with its heading is moved on the server, not uploaded again (see [Sync](sync.md#what-syncs)). They can't be opened or shown there yet: `contentUri` is null for the working copy, because `JvmFileStore` has none and `AttachmentFileProvider` serves only the camera's cache folder.

The JVM suite drives `SafFileStore` against `FakeDocumentsProvider`, a java.io-backed documents provider registered with Robolectric.

## Which folder an entry uses

Resolution follows `org-attach-dir`, with `:DIR:` and `:ATTACH_DIR:` always inherited and `:ID:` never (`resolveOwnerAtLine` in `attach/AttachOwner.kt`): the heading's `:DIR:`, then its ancestors' (nearest first), then the file drawer's, then the same for `:ATTACH_DIR:`, else the heading's own `:ID:`. The owner stays the cursor's heading (links land in its body), carrying the winning value as `dirProperty` and its supplier as `dirFrom`, which the attach sheet shows as "Folder from * Trip" or "Folder from file settings".

### The configured folder

`AttachDirResolver` maps an owner to a vault-relative folder: a `:DIR:` relative to the org file's folder, or an `:ID:` under the configured attachment folder (`AttachConfig.idDir`, set in Settings › Attachments, default `data/`), with a read fallback to `data/` next to the note so files from before a folder change keep opening. The folder is relative to the org file's folder unless it starts with `/` (`AttachConfig.isVaultRoot`, like Emacs's absolute `org-attach-id-dir`): then `/attach/` is one folder at the vault root for every note, while the `data/` fallback stays per note.

One app-level `AttachConfigSource` feeds every resolver, lookup, lifecycle and the status cache, and a change to the folder triggers one reindex.

### Resolving in editors and capture

A single-heading editor's buffer holds only its subtree, so owners are resolved against the whole file: `attach/BufferInFile.kt` splices the buffer into the on-disk text the way a save does. Quick capture places its entry where Save will put it (`CaptureViewModel.attachFileContext`), so capture headings inherit the target's `:DIR:`, and body-only text attaches to the target heading.

## Getting files in

`AttachmentCopyManager` is the app-scoped runner for attach copies: a copy outlives the editor that started it. When the editor for the org file is still open it applies the links to its live buffer; otherwise a fallback writes them into the file on disk. One copy runs at a time. `AttachmentImporter` streams each picked file to `<name>.part` and renames it into place on success, so Emacs and Syncthing never see a half-written file; any failure or cancellation removes everything that import wrote, finished items included, and prunes folders it created. `attach/AttachmentNames.kt` makes an incoming name safe for a folder and a link (drops brackets, slashes and control characters). Camera captures go through `AttachmentFileProvider`, its own `FileProvider` subclass so the manifest entry can't clash with a library's.

### Photo transcoding

Camera and Photos attachments go through `ImageTranscoder` (a `PhotoProcessor` handed to `AttachmentImporter`) before they reach the vault; Files-picker items are always copied byte for byte. Only JPEG and HEIC/HEIF sources are touched (PNG, GIF and WebP keep transparency and animation).

The transcoder copies the source into the cache (decoding reads it twice and `ExifInterface.saveAttributes` needs a seekable file), decodes with the largest power-of-2 `inSampleSize` that keeps the long edge at or above the Settings › Attachments "Photo size" target, scales to the exact target (never up), bakes in the EXIF orientation, encodes JPEG at `ImageTranscoder.JPEG_QUALITY`, and copies an explicit list of EXIF tags (GPS included; orientation, thumbnail and pixel dimensions left out). HEIC is always converted to `.jpg`, even at Original size. When the image can't be decoded (HEIC before API 28, a corrupt file), the original bytes are copied instead. The same settings page holds the default Read-mode image width; all its values are in settings import and export.

## Folders follow their notes

`AttachmentLifecycle` keeps attachment folders with their notes:

- **Notebook move or delete** first takes an inventory (every `:ID:` owner whose folder exists, with sizes); when it isn't empty, the move or delete sheet asks whether the attachments go too.
- **Folder rename and delete** carry or remove every attach shard under the folder.
- **Heading delete** from the Outline offers the same choice and deletes the folders only after the Undo window (Undo cancels it).
- **Refile, auto-archive and their Undo** report each rewritten file's before and after text through `AttachmentFollow`; an `:ID:` that moved into a file in another directory has its folder moved alongside it.
- **Shared folders.** A folder counts as shared when another file in the same directory holds the same `:ID:` (`IndexDao.filesHoldingOrgIds`): moves copy it and deletes keep it.

`GroveApplication.attachmentLifecycle` hands out one lifecycle per vault store synchronously (`attach/AttachmentLifecycleSource.kt`). It used to come from a lazily started `stateIn`, whose first read was its initial null, so the first operation after launch skipped the sheets.

### Inherited :DIR: on refile

Notebook, folder, delete and refile operations never move or delete the folders of `:DIR:` owners. Instead, a refiled or archived heading whose attachments live in an inherited `:DIR:` keeps it (`DirPin`, in `attach/AttachDirPin.kt`). Before the move, `DirPin.of` takes the heading's inherited `:DIR:` when it has none of its own (its own `:ID:` doesn't matter, since `:DIR:` beats it) and its subtree has `[[attachment:]]` links resolving through it. On insert, `DirPin.apply` writes it onto the moved root, rewritten relative to the destination file's folder (`../Notes/photos`), unless the destination already resolves to the same folder.

Every refile path applies it: `AutoArchive.refileSubtree` and `AutoArchive.refileEach` (archive, auto-archive, refile to a resolved target) and the Outline's single and bulk refile in `DocumentViewModel` (same-file through the `prepare` hook of `OrgMutations.refileWithinFile` and `OrgMutations.refileEachWithinFile`). No files move and no `:ID:` is added; Undo restores the file texts, which takes the `:DIR:` back.

### Central folders

Under a vault-root folder an `:ID:` folder is central (`AttachDirEntry.central`, `AttachmentLifecycle.isCentral`): its path doesn't depend on the note's folder, so notebook moves, refiles and folder moves skip it, the move sheet only offers per-note folders (`AttachmentInventory.movable`), the folder walk never enters it, and a delete keeps it while any file in the vault holds its `:ID:`.

Switching the setting from a per-note folder to a vault-root one makes `AppViewModel.setAttachFolder` scan for the old per-note folders (`AttachmentLifecycle.perNoteRoots`, run with the old config) and offer `AttachFolderMoveSheet`. Move calls `AttachmentLifecycle.mergeRootsInto`, which moves each shard in one step when the target is free and otherwise file by file, dropping identical duplicates and leaving a different same-named file where it was so its link survives.

## Editing :DIR: moves files

Editing an owner's `:DIR:` moves its files (`attach/AttachDirChanges.kt`).

1. **Baseline.** Every editor keeps a baseline of the file's attach owners (`EditorViewModel` takes it at load; capture starts empty). An attach that gives an owner a new `:ID:` adds it through `AttachController`'s `onOwnerAttached`.
2. **Detect on explicit save.** An explicit save (Save, leaving, switching days in Dailies; never the idle auto-save, so a half-typed `:DIR:` can't move anything) re-reads the file, and `AttachDirChangeDetector` matches each baseline owner by `:ID:`, then title path. Both sides are read with `:DIR:` inheritance, so an edit to a heading's or the file's `:DIR:` also reports every descendant without its own `:DIR:` whose folder changed.
   - A `:DIR:` added, removed or changed whose old folder holds files becomes a `Move` to the new folder.
   - An owner left with neither `:ID:` nor `:DIR:` becomes `Broken`, and its files stay put.
   - `:ID:`-only changes aren't reported.
   - Owners leaving the same folder for the same target share one `Move` (an ancestor leads; the rest are carried along, and their links follow a clash rename too).
   - A descendant that inherited a removed `:DIR:` and has no `:ID:` gets a `Move` to a new ID's folder; after the move the editor or capture writes the `:ID:`.
3. **What moves.** An owner's folder moves whole when it's the owner's alone. When another owner still resolves to it (in this file or, from the index, any other), when it holds the org file itself (`:DIR: .`), or when the new folder is inside it, only the files the owner's `[[attachment:]]` links name are moved (copied when shared).
4. **Notice and apply.** `AttachDirNoticeDialog` lists the changes with a single OK. OK, or dismissing it, runs `GroveApplication.attachDirMoves`, which does the work in the app scope (so leaving can't cut it short) while the dialog waits. `AttachmentLifecycle.applyDirChanges` keeps an identical file already in the target and renames a different one (`a-1.jpg`), reporting the rename.
5. **Links follow.** The editor (`EditorViewModel.applyMoveText`) or capture (`CaptureViewModel.renameLinksAfterMove`) rewrites the link owners' links on disk and patches the open buffer, so no link is left broken. Then the save's follow-up runs, such as leaving the editor.

Discard in the editors (`EditorViewModel.discardChanges`) restores the buffer from the load or the last explicit save when an idle auto-save wrote since, so a discarded `:DIR:` edit never stays on disk; a new note that was never explicitly saved is deleted instead. The Intro editor reads the file owner from disk (the Intro buffer has no property drawer) and writes a missing file `:ID:` through `EditorViewModel.addFileId`, which moves the editor to the new revision so the next save isn't flagged stale.

## The attach sheet

The Edit-mode attach sheet lists attachments for one of three scopes (`AttachScope`): This heading (the owner's own folder), This file (the file-level folder and every heading in the open buffer with an `:ID:` or `:DIR:`), or Vault. `AttachmentScopeScanner` resolves each owner's folder, lists every folder once and sorts newest first. Vault owners come from `IndexDao.attachOwners` (headings and file-level drawers with an `:ID:` or a `:DIR:`, so other files' owners resolve with the same `:DIR:`-before-`:ID:` precedence), with the open file's owners taken from the buffer instead. This file and Vault scans check folders through `ListedDirs`, so a scan costs one listing per shard.

`AttachController` (`ui/editor/AttachController.kt`) runs scans on IO, at most one per scope, caches each scope's rows for the open sheet and pages them. Opening, closing and deleting cancel in-flight scans and drop their results, so a scan that started before a delete can't bring the file back. A file owned by another heading or file is linked in place with a `[[file:…]]` path relative to the edited org file, never copied; names containing `[`, `]` or `::` are refused.

## Rendering and hand-off

- **Images.** Rendering uses Coil 3 (`coil-compose`, `coil-gif`), Telephoto (the full-screen zoomable viewer) and `androidx.exifinterface`, all Apache-2.0 with no native code or Play Services, so the F-Droid build is unaffected. `GroveApplication` implements `SingletonImageLoader.Factory` with `AttachmentImageLoader`: no network fetcher, no disk cache (images are local files, and Coil only disk-caches network results), a memory cache capped at a fraction of the heap, and the platform animated-image decoder on API 28+ (Coil's GIF decoder below). In Read mode, `attach/ParagraphImages.kt` splits a paragraph around its image links so an image alone on its line renders as an image.
- **Open with and Share.** `AttachmentIntents` builds the "Open with" (`ACTION_VIEW`) and Share (`ACTION_SEND` with `ClipData`) choosers with a read grant on the SAF URI, takes the MIME type from the extension (files are created as `application/octet-stream`), and checks for a viewer first through the manifest's `<queries>` entry.
- **Chips in previews and Search.** Outline body previews and Search text-match rows draw local attachment links as small display-only chips (`ui/attach/AttachmentPreviewChips.kt`). Outline previews keep the raw text and swap each link's syntax for a chip; Search renders each body line to plain text first so a term can match inside a chip label (see [Search](search.md#matching-snippets-and-results)). Both check that the file exists: `PreviewChipChecker` (one app-wide instance) resolves each visible chip against the heading its preview sits under, sharing `AttachmentStatusCache` with Read mode. A chip draws as last known and flips to broken when its background check answers. Checks run on IO with a small app-wide limit in flight (`PreviewChipChecker.DEFAULT_PARALLELISM`) and are cancelled with their row, so long outlines and fast flings don't queue storage queries.
- **Tapped links.** `AttachmentLookup` finds the file a tapped link points at in Read mode: a tap carries only the link target, so the owner is recovered from every line holding that target.

## Invariants

- **`:DIR:` beats `:ID:`,** and `:DIR:` is inherited while `:ID:` is not, everywhere a folder is resolved.
- **No link is left broken by a folder move:** links are rewritten after every move, and a clash renames rather than overwrites.
- **A half-written file is never visible** in the vault; an aborted import leaves no trace.
- **Idle auto-save never moves attachment folders.** Only an explicit save does.
- **Shared folders are copied, never moved or deleted,** while another file still holds the `:ID:`.

## Pitfalls

- **Bump Coil together with Kotlin.** Coil is pinned in `gradle/libs.versions.toml` because newer releases are compiled with a newer Kotlin than the app uses.
- **Don't walk attachment content in a store listing.** New traversal code must honor `isAttachShard` and `AttachSkipRoots`, or every sync pass pays for every photo.
- **The raw store members ignore skip rules on purpose.** Use them only for attachment paths, never to list notes.
- **Resolve owners against the whole file,** not a subtree buffer (`BufferInFile`), or inherited `:DIR:` values are missed.
- **Don't hand out a lifecycle through a lazily started flow;** its first read is null.

## Related

- [Storage](storage.md): the file store the raw members extend.
- [Editor and Read mode](editor.md): where attachments are inserted and drawn.
- [Settings](settings.md): Settings › Attachments and its export.
