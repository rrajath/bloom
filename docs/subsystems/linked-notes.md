---
covers:
  - app/src/main/java/com/rrajath/grove/linkednotes/
reviewed-at: 295471e5
---

# Linked Notes

Linked Notes is the org-roam style layer over the vault: backlinks, link suggestions while typing, create node from selection, opening small notes whole, and Dailies. This page covers the one piece all of those features share: the scope that decides which files and headings take part.

- [The scope](#the-scope)
- [States](#states)
- [The node rule](#the-node-rule)
- [Exclusions](#exclusions)
- [Feature gates](#feature-gates)
- [The folder-exists check](#the-folder-exists-check)
- [Lookup sheet](#lookup-sheet)
- [Seams for another system](#seams-for-another-system)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## The scope

`LinkedNotesScope` (`linkednotes/LinkedNotesScope.kt`) is an immutable value built from Settings > Linked Notes (the picked folder) and the attachment folder. `LinkedNotesScopeSource` (on `GroveApplication.linkedNotesScopeSource`) rebuilds it whenever those settings change or a sync pass changes which folders the vault holds, and exposes it as a `StateFlow<LinkedNotesScope>`. It starts as `LinkedNotesScope.Off`, so nothing runs before settings load.

Linked-notes features ask the scope rather than checking for an `:ID:` on their own:

- `isActive`: the gate for every feature, combined with the feature's own toggle.
- `inScope(path)`: whether a vault-relative file path is inside the folder and not excluded.
- `nodeKey(...)`: a file's or heading's key when it is a node, else null.
- `resolve(relative)`: a folder-relative path (Dailies location, node template folder) as a vault-relative one.

Membership is a pure function of a file's current path. Nothing is stored per file, so moving a file across the folder boundary, in Bloom or on another device, changes its membership on the next sync with no re-index of its own.

## States

`LinkedNotesState` has two values. Only `Active` turns features on. There is no system choice and no off switch: picking the folder is the gate, and once picked it can be changed but not cleared.

| State | When |
|---|---|
| `NoFolder` | No folder has been picked (`orgRoamFolder == null`, the default). There is no default folder. `LinkedNotesScope.Off`, what consumers see before settings load, is this state. |
| `Active(folder, exists)` | Features run on `folder`. `""` is the whole vault. `exists` is false while the folder isn't on disk (see [The folder-exists check](#the-folder-exists-check)); features stay on and find no files. |

The folder is a vault-relative path, normalized on the way in, so a stored `/notes/roam/` reads as `notes/roam`.

## The node rule

A file or heading is a node only when all of these hold:

1. its file is inside the folder: the path starts with the folder name plus a slash, compared on whole segments, so folder org-roam never takes files in org-roam2;
2. it has a non-blank `:ID:` (org-roam's key is the ID itself);
3. its path isn't excluded (below);
4. it isn't marked `ROAM_EXCLUDE`.

A file or heading with an `:ID:` outside the folder is not a node. That is the point of the scope: `org-id` and org-attach add IDs to ordinary notes, and those must not show up in backlinks or suggestions.

`id:` links still resolve anywhere in the vault, whatever the scope says; the scope only limits which notes take part in linked-notes features.

## Exclusions

Some paths are never in scope, whichever folder is picked:

- Syncthing conflict copies: `.sync-conflict-` in the file name.
- Anything in Syncthing's .stversions history folder.
- Anything under an attachment directory: a `data/` folder next to any note (org-attach's default), plus the configured attachment folder from Settings > Attachments (next to any note, or only at the vault root for a `/folder/` setting). This reuses `AttachSkipRoots`, the same rule vault traversal uses to skip attachment shards.

`ROAM_EXCLUDE` is a property, so it needs the file's contents. The index stores it at sync time in a `roamExclude` column on both `notebooks` (the file-level drawer) and `notes` (each heading). A file-level exclude is folded into every heading row of that file, so a heading answers from its own row. A value counts when it is non-blank and not `nil`, matching how org reads property values (`linkednotes/RoamExclude.kt`). The `nodeKey(NotebookEntity)` and `nodeKey(NoteEntity)` overloads read the column.

## Feature gates

`LinkedNotesFeatures.of(scope, settings)` (`linkednotes/LinkedNotesFeatures.kt`) answers whether each feature runs at all: every flag is off unless the scope is `Active`, then each follows its Settings > Linked Notes setting. `nodes` (Roam node templates) is on with the folder alone. `dailies` (the drawer entry, the warm-up and Dailies templates) also needs the Dailies location (`orgRoamDailiesDirectory != null`), so picking a folder alone never shows Dailies. `GroveApp` (drawer Dailies entry, Backlinks bar, suggestions, whole-file opening) and the share sheet read it, so every surface hides the same things while no folder is picked; a folder not on disk yet hides nothing. `GroveSettings.linkedNotesEnabled` only says a folder is picked; it is for the settings page, not a feature gate.

Search's Linked Notes scope chip is gated on `LinkedNotesScope.isActive` directly, not on a `LinkedNotesFeatures` flag: `SearchViewModel` reads the scope flow and drops the scope while inactive (see [Search](search.md#search-scopes)).

Whether a running feature applies to a given file is the scope's job:

- Whole-file opening: `OutlineScreen` redirects only when `nodeKey(fileName, doc)` is set, so a small file with an `:ID:` outside the folder opens in the outline.
- Backlinks: the bar (`OutlineScreen`, `ReadFileScreen`, the whole-file `EditRegionScreen`, `DailyNoteScreen`) shows and loads only when the file's `nodeKey` is set. `LinkedReferencesLoader` keeps its vault-wide FTS candidate query but filters the candidates before parsing them (mentions by `inScope`, links by `inOrOutside`), so rows that can never show cost no parse; then `scopeLinkedReferences` splits the result: links from in-scope files stay in `linkedByFile`, links from files outside the folder (`outsideFolder`) go to `outsideLinked` (counted in `linkedCount`, listed under "Outside <folder>" after the folder's groups), and mentions outside the folder are dropped. Excluded paths are dropped from both halves, and `ROAM_EXCLUDE` rows (`BacklinkRow.roamExclude`) are never sources. "Whole vault" never has an outside group.
- `id:` links are not scoped: `DocumentViewModel.openOrgLink` resolves them across the whole vault, with Linked Notes on or off.
- Link suggestions and create node from selection: the index (`buildAutoLinkIndex`) keeps only rows with a node key, and `EditorViewModel` / `CaptureViewModel` expose it, and the node templates, only while the edited file (`inScope`) or the capture's target folder (`folderInScope`) is inside the folder.
- Templates: each `TemplateKind` names its `TemplateGate` (none, linked notes folder, Dailies location); a kind shows (Capture Templates sections via `shownTemplateKinds`, capture picker, share sheet) only while `TemplateKind.isShown(LinkedNotesFeatures)`. Hidden templates are kept.

## The folder-exists check

Picking a folder, listed or typed through "Use “…”", only stores its name; nothing is created on disk. The folder appears when the first file is written into it, since `FileStore.create` makes missing parents (`JvmFileStore` through `mkdirs`, `SafFileStore` through `resolveDir(createMissing = true)`, which is also the Seafile workaround). So a folder that isn't on disk is normal and keeps the scope `Active`; `Active.exists` only drives the neutral "doesn't exist yet, created with your first note" hint under the folder field on the Linked Notes page. A folder renamed or deleted outside Bloom shows the same hint. An empty folder exists.

The check runs after every sync pass (`SyncTrigger.lastResult`) and whenever the index gains or loses its last file under the folder. It asks the index first (`IndexDao.anyNotebookUnderFlow`): when any file sits under the folder, the folder is there and no storage call is made. Only when the index has nothing under it does it ask the vault (`FileStore.dirExists`), which is one lookup. A lookup that fails reads as present, so the hint shows only for a folder known to be absent.

Before the first pass the folder reads as existing without a check. The whole vault (`""`) always exists.

The scope source never writes settings: a folder renamed outside Bloom stays stored until the user picks another one, and `exists` turns true again when the folder comes back or its first note is written.

## Lookup sheet

The Linked Notes Lookup sheet (`ui/components/LinkedNotesLookupSheet.kt`, opened from a Notebooks dock slot) lists nodes by title and opens the one picked. It reads only what link suggestions already build: `HeadingOutlineCache.Snapshot.autoLinkIndex(scope)`, so it lists exactly the nodes the scope allows and never reads the vault until a tap.

- **Sections** (`ui/vault/LinkedNotesLookup.kt`): `buildLookupSections` sorts the index once per (snapshot, folder, Dailies location) with a PRIMARY-strength locale collator (`lookupCollator`), ties broken by path, and splits off nodes under the Dailies location unless it equals the folder. `sectionNodes` then adds Recent (looked up by id, so renamed nodes show their new title and deleted ones drop out) and filters by lowercase substring; a query shows every matching section open.
- **Memory** (`linkednotes/LinkedNotesLookupStore.kt`): Recent ids (at most 10) and collapsed sections live in their own DataStore file, `linked_notes_lookup`, outside `GroveSettings`, so settings export can't include them and import can't change them. Each write is one `updateData`, so two quick picks both land.
- **Opening** (`LinkedNotesLookupViewModel.open`): the node is found by its `:ID:` at tap time. A file node takes the notebook-tap route (`Routes.outline(file, autoOpen = true)`, so whole-file opening applies). A heading is found with `findById` in the file as it is now, then through `IndexDao.noteLocationByOrgId` if it moved, and opens as a Read-mode note when `openWholeFile` is on or as the narrowed outline when off. A node not found is removed from Recent and the sheet stays open with a toast. `GroveApp.lookupTargetRoute` maps the result to a route.

## Seams for another system

Org-roam is the only system. A later one (Denote) plugs in at three seams, without an engine interface today:

- `nodeKey` returns a string, the only identity the features need. Denote's key would be the file-name stamp instead of the `:ID:`.
- `resolve` maps folder-relative paths, so Dailies and node templates don't join paths themselves.
- `DailyNoteLookup.resolve(date)` is already the day seam (see [Dailies](dailies.md)).

The Dailies location (`orgRoamDailiesDirectory`) is null until picked: the first folder pick leaves it null, and a confirmed change of folder (`SettingsRepository.changeOrgRoamFolder`) stores the new folder and clears it in one settings edit. While it is null, the Dailies drawer entry and Dailies templates are hidden (`LinkedNotesFeatures.dailies`). If the Dailies screen or a Dailies capture is already open when it becomes null, `DailiesConfig.directory` is null, the Dailies screen shows a pick-a-location prompt (`DailiesViewModel.locationNotSet`), and a Dailies capture asks for a location instead of opening the editor; `CaptureViewModel` also refuses the write (`DailiesLocationNotSet`). Both prompts render "Settings › Linked Notes" as a link (`PromptLinkText`) to `dailiesLocationSettingsRoute()`, which opens the page revealing the Dailies location row as a settings-search hit does. From the share sheet's capture, the same route opens in the app through `DeepLinks.settingsPage` (the Linked Notes destination is registered with `deepLink = true`). `""` is a set location, the folder root. In the DataStore and in exports, not set is an absent key, never `""`.

Settings store the folder and Dailies location under org-roam names (`orgRoamFolder`, `orgRoamDailiesDirectory`). There is no system setting: a second system would add one, with a picker defaulting to org-roam, and `LinkedNotesScope.of(pickedFolder, ...)` is where its state would be decided.

## Invariants

- The scope is the one place that decides membership and node identity. Folder-relative paths (`FilePerTargetPath`, node creation) are still being moved onto it; new code must use the scope.
- Membership depends only on the current path and the index row, never on stored per-file flags.
- The scope source never changes settings.
- Index rows always carry `roamExclude`; a stub row (not parsed yet) reads false until its parse fills it in.

## Pitfalls

- **A prefix match without the separator.** A bare `startsWith` on the folder name takes files in org-roam2 for folder org-roam. Always compare against the folder name plus a slash, as `inScope` does.
- **Trusting the index alone for `exists`.** The index lists only `.org` files, so an empty folder has no rows. Always fall back to `dirExists` before reporting a folder as not on disk.
- **Equal sync results.** The per-pass recheck keys off `lastResult` emitting once per pass. A `StateFlow` drops a value equal to the last one, so tests need a ticking clock for `completedAt`.
- **The index version.** Adding `roamExclude` bumped the index to v26; the first launch after an update re-indexes the vault (see [Indexing](indexing.md)).

## Related

- [Dailies](dailies.md): the Dailies location is relative to the folder.
- [Capture](capture.md): node and Dailies templates.
- [Indexing](indexing.md): where `roamExclude` is filled in.
- [Attachments](attachments.md): the attachment directory the scope excludes.
- [Sync](sync.md): conflict copies and the pass the folder-exists check waits for.
