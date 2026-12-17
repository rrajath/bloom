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
- [The missing-folder check](#the-missing-folder-check)
- [Seams for another system](#seams-for-another-system)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## The scope

`LinkedNotesScope` (`linkednotes/LinkedNotesScope.kt`) is an immutable value built from Settings > Linked Notes (the system and its folder) and the attachment folder. `LinkedNotesScopeSource` (on `GroveApplication.linkedNotesScopeSource`) rebuilds it whenever those settings change or a sync pass changes which folders the vault holds, and exposes it as a `StateFlow<LinkedNotesScope>`. It starts as `LinkedNotesScope.Off`, so nothing runs before settings load.

Linked-notes features ask the scope rather than checking for an `:ID:` on their own:

- `isActive`: the gate for every feature, combined with the feature's own toggle.
- `inScope(path)`: whether a vault-relative file path is inside the folder and not excluded.
- `nodeKey(...)`: a file's or heading's key when it is a node, else null.
- `resolve(relative)`: a folder-relative path (Dailies location, node template folder) as a vault-relative one.

Membership is a pure function of a file's current path. Nothing is stored per file, so moving a file across the folder boundary, in Bloom or on another device, changes its membership on the next sync with no re-index of its own.

## States

`LinkedNotesState` has four values. Only `Active` turns features on.

| State | When |
|---|---|
| `Off` | The system is Off (the default). |
| `NoFolder` | The system is Org-roam but no folder has been picked (`orgRoamFolder == null`). There is no default folder. |
| `FolderMissing(folder)` | The picked folder isn't in the vault any more (see [The missing-folder check](#the-missing-folder-check)). The stored setting is kept. |
| `Active(folder)` | Features run on `folder`. `""` is the whole vault. |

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

`LinkedNotesFeatures.of(scope, settings)` (`linkednotes/LinkedNotesFeatures.kt`) answers whether each feature runs at all: every flag is off unless the scope is `Active`, then each follows its Settings > Linked Notes toggle. `GroveApp` (drawer Dailies entry, Backlinks bar, suggestions, whole-file opening) and the share sheet read it, so Off, no folder and a missing folder hide the same things. `GroveSettings.linkedNotesEnabled` only says a folder is picked; it is for the settings page, not a feature gate.

Whether a running feature applies to a given file is the scope's job:

- Whole-file opening: `OutlineScreen` redirects only when `nodeKey(fileName, doc)` is set, so a small file with an `:ID:` outside the folder opens in the outline.
- Backlinks: the bar (`OutlineScreen`, `ReadFileScreen`, the whole-file `EditRegionScreen`, `DailyNoteScreen`) shows and loads only when the file's `nodeKey` is set. `LinkedReferencesLoader` keeps its vault-wide FTS candidate query, then `scopeLinkedReferences` splits the result: links from in-scope files stay in `linkedByFile`, links from files outside the folder (`outsideFolder`) go to `outsideLinked` (counted in `linkedCount`, listed under "Outside <folder>" after the folder's groups), and mentions outside the folder are dropped. Excluded paths are dropped from both halves, and `ROAM_EXCLUDE` rows (`BacklinkRow.roamExclude`) are never sources. "Whole vault" never has an outside group.
- `id:` links are not scoped: `DocumentViewModel.openOrgLink` resolves them across the whole vault, with Linked Notes on or off.
- Link suggestions and create node from selection: the index (`buildAutoLinkIndex`) keeps only rows with a node key, and `EditorViewModel` / `CaptureViewModel` expose it, and the node templates, only while the edited file (`inScope`) or the capture's target folder (`folderInScope`) is inside the folder.
- Templates: `TemplateKind.system` names the system a kind belongs to; a kind shows (Capture Templates sections, capture picker, share sheet) only while `TemplateKind.isShown(LinkedNotesFeatures.system)`.

## The missing-folder check

A folder is missing only when it isn't on disk: renamed or deleted outside Bloom. An empty folder, such as one the user made in a file manager for their first roam notes, is present.

The check runs after every sync pass (`SyncTrigger.lastResult`) and whenever the index gains or loses its last file under the folder. It asks the index first (`IndexDao.anyNotebookUnderFlow`): when any file sits under the folder, the folder is there and no storage call is made. Only when the index has nothing under it does it ask the vault (`FileStore.dirExists`), which is one lookup. A lookup that fails reads as present, since a false "missing" is worse than a late one.

Before the first pass the scope reads `Active` for the picked folder without checking; features find no files in the meantime, which is harmless. The whole vault (`""`) is never missing.

The scope source never writes settings: a folder renamed outside Bloom stays stored until the user picks another one, and the scope reads `Active` again if the folder comes back.

## Seams for another system

Org-roam is the only system. A later one (Denote) plugs in at three seams, without an engine interface today:

- `nodeKey` returns a string, the only identity the features need. Denote's key would be the file-name stamp instead of the `:ID:`.
- `resolve` maps folder-relative paths, so Dailies and node templates don't join paths themselves.
- `DailyNoteLookup.resolve(date)` is already the day seam (see [Dailies](dailies.md)).

Settings store the folder and Dailies location per system (`orgRoamFolder`, `orgRoamDailiesDirectory`), so a second system gets its own values and switching loses nothing. `LinkedNotesScope.of(system, pickedFolder, ...)` is where a new system's state would be decided.

## Invariants

- The scope is the one place that decides membership and node identity. Folder-relative paths (`FilePerTargetPath`, node creation) are still being moved onto it; new code must use the scope.
- Membership depends only on the current path and the index row, never on stored per-file flags.
- The scope source never changes settings.
- Index rows always carry `roamExclude`; a stub row (not parsed yet) reads false until its parse fills it in.

## Pitfalls

- **A prefix match without the separator.** A bare `startsWith` on the folder name takes files in org-roam2 for folder org-roam. Always compare against the folder name plus a slash, as `inScope` does.
- **Trusting the index alone for "missing".** The index lists only `.org` files, so an empty folder has no rows. Always fall back to `dirExists` before reporting a folder missing.
- **Equal sync results.** The per-pass recheck keys off `lastResult` emitting once per pass. A `StateFlow` drops a value equal to the last one, so tests need a ticking clock for `completedAt`.
- **The index version.** Adding `roamExclude` bumped the index to v26; the first launch after an update re-indexes the vault (see [Indexing](indexing.md)).

## Related

- [Dailies](dailies.md): the Dailies location is relative to the folder.
- [Capture](capture.md): node and Dailies templates.
- [Indexing](indexing.md): where `roamExclude` is filled in.
- [Attachments](attachments.md): the attachment directory the scope excludes.
- [Sync](sync.md): conflict copies and the pass the missing-folder check waits for.
