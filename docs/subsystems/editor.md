---
covers:
  - app/src/main/java/com/rrajath/grove/ui/editor/
  - app/src/main/java/com/rrajath/grove/ui/screens/ReadNoteScreen.kt
  - app/src/main/java/com/rrajath/grove/ui/screens/ReadFileScreen.kt
  - app/src/main/java/com/rrajath/grove/ui/components/OrgInlineText.kt
  - app/src/main/java/com/rrajath/grove/ui/components/OrgTableView.kt
  - app/src/main/java/com/rrajath/grove/org/OrgTable.kt
reviewed-at: 2f0230e9
---

# Editor and Read mode

How a note is shown and edited: the Edit mode text field with org syntax highlighting, the editors scoped to a subtree, a region or a whole file, saving and auto-save, and the Read mode renderer that draws the org structure as Compose UI, including the unsaved buffer.

- [Edit mode](#edit-mode)
  - [What an editor edits](#what-an-editor-edits)
  - [Region editors](#region-editors)
  - [The whole-file view](#the-whole-file-view)
  - [Suggestion strips](#suggestion-strips)
- [Saving](#saving)
  - [Auto-save](#auto-save)
  - [A note that changed on the server](#a-note-that-changed-on-the-server)
- [Read mode](#read-mode)
  - [Drawers, blocks and keyword runs](#drawers-blocks-and-keyword-runs)
  - [The intro](#the-intro)
  - [Org tables](#org-tables)
- [The pending buffer](#the-pending-buffer)
  - [Leaving a note](#leaving-a-note)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Edit mode

Edit mode is a `BasicTextField` styled by `OrgSyntaxHighlight`, an `OutputTransformation` that tokenizes org lines and applies a `SpanStyle` per syntax token. It only adds spans and never changes the text, so every offset in the buffer maps one-to-one onto the presented text and cursor math needs no translation. Highlighting is memoized per line content, so a keystroke re-tokenizes only the edited line rather than the whole buffer.

### What an editor edits

`EditNoteScreen` edits one note's subtree, not the whole file. Saving splices the subtree back with `OrgMutations.replaceSubtree`, guarded by a revision check: when the file changed on disk since load, a stale-file banner offers Overwrite or Reload (in a remote vault, [Compare or Reload](#a-note-that-changed-on-the-server)). A note created from the FAB opens with a blank body line and the caret placed per Settings › Notes › New note cursor (`GroveSettings.newNoteCursor`): on the body line, or just past the heading's stars (`LineEditing.newNoteCaret`, which inserts the space if the stars lack one).

### Region editors

`EditRegionScreen` is the same editor scoped to one region of a file instead of a subtree (`EditorViewModel.loadRegion`, `EditorUiState.region`): a smaller sibling with no heading, so no Read/Edit toggle or metadata sheet. Every region is a line range spliced back with `OrgMutations.replaceLines`, recomputed from the fresh file on save:

- `INTRO` through `OrgMutations.introRange`, and `PREFACE` through `prefaceRange`;
- the three drawer regions (`FILE_PROPERTIES`, `HEADING_PROPERTIES`, `HEADING_LOGBOOK`) through `fileDrawerRange` and `headingDrawerRange`;
- `BLOCK` (a `#+BEGIN_x … #+END_x` body block, markers and folded affiliated lines included, or a standalone `#+KEYWORD:` run) through `blockRange`.

The ranges are disjoint and exclude trailing blank lines, so editing one region never disturbs another or the blank line between them. A region editor opens by double-tapping the matching collapsible section in Read mode (`doubleTapToEdit`, the same gesture that opens any other note text in Edit mode). `EditPrefaceScreen` and `EditIntroScreen` are thin wrappers for their regions.

### The whole-file view

`WHOLE_FILE` is the degenerate region: `loadRegion` hands the editor the entire file text, and the save writes the buffer back verbatim, with no range to re-resolve. It backs the whole-file view (`Routes.FILE`): `ReadFileScreen` renders the file drawer, preface, intro and every heading in one `LazyColumn` through the same `ReadHeadingRow` note Read mode uses, and its Read/Edit toggle switches to `EditRegionScreen` with `WHOLE_FILE`.

Because that editor is still a single `BasicTextField`, the view is gated on the file's line count: above `WHOLE_FILE_LINE_LIMIT` (`ui/vault/WholeFileLimit.kt`, with a debug-only in-memory override on Settings › Developer) the Outline's "View file" item is disabled. The Linked Notes setting `linkedNotesOpenWholeFile` adds auto-open: `Routes.outline(…, autoOpen = true)` is used wherever the notebook itself is opened (Notebooks list, `[[file:]]` links, search file matches, an opened `.org` intent), and `OutlineScreen` then replaces the outline entry with the file view once the document fits under the limit and the file is a node (`LinkedNotesScope.nodeKey`; see [Linked Notes](linked-notes.md#feature-gates)). Breadcrumbs and the file view's own file-name tap navigate without auto-open, so they always reach the outline.

### Suggestion strips

Every editor with a suggestion strip (note editor, whole-file editor, Dailies, capture) hosts it in one `SuggestionSlot` (`ui/editor/SuggestionSlot.kt`): a fixed-height container reserved whenever the IME is visible, whether or not any provider has chips, so the text never jumps. The slot itself is not a Roam feature; only some providers are:

- **Roam providers** (the link strip fed by `loadAutoLinkIndex()`, and the Roam-node strip) are gated at the ViewModel on `LinkedNotesFeatures.suggestions` and on the edited file being inside the linked notes folder (`autoLinkIndex` reads null otherwise), and screens take a matching `roamSuggestionsEnabled` parameter. The index holds only nodes (see [Linked Notes](linked-notes.md#feature-gates)). Link chips render only while the IME is visible. Both stay quiet while the cursor is in the preface (`isInPreface`, `ui/editor/AutoLinkSuggest.kt`).
- **Property keys** (`ui/editor/PropertyKeySuggest.kt`) aren't settings-gated: inside a `:PROPERTIES:` drawer, a line typed as `:prefix` gets chips from `HeadingOutlineCache.propertyKeyCounts()` (vault-wide drawer-key counts from the index) plus built-in org keys and the open buffer's keys. It wins over the block-template chip while it applies.

## Saving

Every save that splices text back re-reads the file and resolves its range again, so a save never writes over lines it didn't load. `OrgMutations` does the splicing (see [Org parser and mutations](parser.md)), and the vault write lock serializes it against other writers (see [Write lock](../concepts/write-lock.md)).

### Auto-save

Every editor saves a few seconds after typing stops. Settings › Notes › Auto-save notes (`GroveSettings.autoSaveNotes`, default on) switches that idle timer off in `EditNoteScreen` and `EditRegionScreen` alike, leaving the top-bar save icon and the "Save changes?" leave dialog (`UnsavedNoteDialog`) as the paths to disk.

Whatever the toggle, `EditorViewModel` also saves a dirty buffer when the app goes to the background. It observes the process lifecycle, not one screen, because the note and file routes and Dailies hoist it so Read mode can render an unsaved buffer. A process killed in the background would otherwise lose the buffer, and Discard still reverts what that write put on disk.

The capture editor's own idle write is different: it persists a recoverable draft, not a note (see [Capture](capture.md#writing-and-drafts)). Capture also writes its draft when the activity stops (not its back-stack entry, which closing capture stops too), and neither write runs once the draft is discarded. Switching Read and Edit never writes; see [the pending buffer](#the-pending-buffer).

### A note that changed on the server

Only for a remote vault; a local vault finds out at the next save, as above. `EditorViewModel` collects `GroveApplication.changedBySync`, and also checks once after loading, because a pull can land while the note opens. The revision is read before the text for the same reason: a write in between then counts as a change instead of being overwritten by the next save.

- **Nothing unsaved:** the editor takes the new text and shows "Updated from server". `NoteAnchor.find` locates the note by its old lines, then its ID, then its title near the old line. If it can't tell, the editor closes with an error rather than show a neighbour.
- **Unsaved edits:** they stay, and `ChangedOnServerBanner` offers Compare and Reload. No save goes through until the user chose; there is no Overwrite.

Compare (`StaleCompareScreen`) shows two versions of the whole file: the server's, and the server's with this note replaced by the edits. Keeping either one or both is written under the write lock, and only if the file is still the one shown. Otherwise the comparison is refreshed and nothing is written.

## Read mode

Read mode doesn't use a `WebView`. A custom renderer maps the org structure to `AnnotatedString`s and ordinary composables (`Text`, `Column` and so on): `ui/screens/ReadNoteScreen.kt` splits a note body into blocks with `BlockParser`, and `ui/components/OrgInlineText.kt` styles inline markup tokenized by `InlineTokenizer`.

- **Lazy rendering.** The note subtree renders in a `LazyColumn` (one item per visible child heading), so long notes compose lazily, with document traversals memoized per document and body lines resolved per row.
- **Default folding.** A note whose subtree exceeds `LARGE_SUBTREE_THRESHOLD` headings opens with its inner headings folded (`defaultReadCollapse`), so only the note body and a one-level section list mount; smaller notes open fully expanded. Each foldable heading carries a disclosure caret, and `visibleReadRows` filters out anything under a folded ancestor.
- **Selection per section.** Text selection is scoped to one `SelectionContainer` per rendered heading, the trade-off for letting the subtree virtualize instead of living in one eager `Column`.

### Drawers, blocks and keyword runs

File-level `#+` keywords (the preface), `:PROPERTIES:` drawers and `:LOGBOOK:` drawers render as faded, collapsible monospace sections (`CollapsibleKvSection`, `CollapsibleLogSection`), gated by the "Show preface" and "Show property drawers" settings. `#+BEGIN_x … #+END_x` body blocks render the same way (`CollapsibleBlockSection`), headed by the block kind (with a source block's language), but open expanded and are always shown. A run of standalone `#+KEYWORD:` lines with no block below it (`#+CAPTION:`, `#+NAME:`, `#+ATTR_*` and so on) also renders as a block section, opening collapsed like the drawers; a run directly above a `#+BEGIN` folds into that block instead.

None of these rewrite the file on their own; double-tapping one opens its region editor.

### The intro

The intro (content before the first heading, or the whole body of a file with no headings, as in an org-roam note) is surfaced separately. The Outline shows a tap-only `IntroRow` above the headings, which opens an intro-only Read view (`IntroContent`), whose Read/Edit toggle opens the intro editor. The intro counts as a note and is full-text indexed.

Its metadata sheet opens with no heading. A state, priority, tag, date or note chip first calls `DocumentViewModel.withIntroHeading`, which splices a blank `* ` heading above the content (`OrgMutations.wrapIntroInHeading`) in one atomic edit, then applies the change and reopens the note at that heading. Favorite is the exception: `DocumentViewModel.toggleIntroFavorite` pins the intro keyed at `INTRO_LINE_INDEX`, so favoriting a heading-less note never forces a heading onto the file.

### Org tables

In Read mode an org table renders as a grid: `OrgTableView` draws the model that `parseOrgTable` builds from the table's lines.

- The header row (every row above the first `|---|` rule) is bold and pinned.
- The whole grid shares one horizontal scroll, so the header tracks its columns when a wide table pans sideways.
- The body has a capped height and scrolls vertically beneath the pinned header.
- Cells render inline markup and links like body text, with code and verbatim at the cell's size. Column alignment isn't implemented: every column is start-aligned.

Edit mode still shows the raw `| a | b |` text.

## The pending buffer

The Read/Edit toggle (`ReadEditToggle`) writes nothing on any screen, so Read mode has to render whatever the editor holds. The note route hoists the `EditorViewModel` (the toggle never leaves that back-stack entry, so a dirty buffer survives it) and hands Read mode a `PendingEdit`. `DocumentViewModel.setPendingEdit` stores it, and `load` splices it over that subtree before parsing, so the rendered note is the unsaved text. The whole-file route does the same with a whole-file `PendingEdit`.

Read mode's own edits run through one choke point, `DocumentViewModel.saveDoc`:

- When the edit left the subtree in place (a checkbox tap, a metadata-sheet edit), its new subtree text goes back into the editor's buffer through `EditorViewModel.onBufferChangedExternally`, and the file is untouched.
- When it restructured the file (refile, delete, move, auto-archive), the computed text, which already carries the unsaved edits, is written as is, and `EditorViewModel.onBufferPersistedElsewhere` clears the editor's dirty flag so a later save can't clobber the result.

Read mode's top bar carries the editor's save icon while a pending buffer exists. Re-entering Edit mode skips the reload from disk (`resumedDirty`), so the buffer isn't thrown away.

### Leaving a note

Leaving for real (Back or the arrow, not the toggle) follows the editor's own decision tree against the hoisted `EditorViewModel`:

- a just-created note whose heading is still blank offers `DiscardBlankHeadingDialog` (Discard deletes the stub; Keep editing returns to Edit mode);
- any other pending buffer raises `UnsavedNoteDialog`, whose Save is gated on a non-blank heading (`EmptyHeadingAlertDialog`) like the editor's own save icon;
- nothing dirty just leaves.

## Invariants

- **Highlighting never changes the text,** so buffer offsets and screen offsets are the same.
- **Every save resolves its range again from the fresh file** and checks the revision; regions never overlap.
- **Switching Read and Edit never writes.** Read mode renders the unsaved buffer instead.
- **A dirty buffer reaches disk when the app is backgrounded,** whatever the auto-save setting.

## Pitfalls

- **Don't make the editor's size depend on its own scroll.** `BasicTextField` snaps back to the cursor on every resize; `ui/editor/ScrollAwareTopInset.kt` slides and clips instead of shrinking.
- **Don't save on the Read/Edit toggle.** Read mode must render the pending buffer; saving there loses the user's ability to discard.
- **Give `Text` an explicit `fontFamily`.** M3 roles that aren't set fall back to Roboto. A text field needs both a `textStyle` and a `fontFamily` on its placeholder and label `Text`: without them the typed text renders in Roboto and the placeholder in `bodyLarge`, which is the serif Read-mode face (`ui/theme/Type.kt`).
- **Add a table column's padding to its text width in px, not dp.** `width` and `padding` round to whole pixels separately, so a dp sum can leave the text 1px short (at 420dpi) and wrap its last character.
- **Inside a `horizontalScroll`, `fillMaxWidth` and dividers collapse to zero width,** because the parent's width is unbounded. `OrgTableView` gives its scrolling grid an explicit width (the sum of its column widths) for that reason.
- **Read-mode long-press targets and dialogs need `DisableSelection`** inside the per-section `SelectionContainer`, or the selection sort can crash.
- **The whole-file editor is one text field.** Keep the line-count gate when changing it.

## Related

- [Org parser and mutations](parser.md): `BlockParser`, `InlineTokenizer` and the splicing mutations.
- [App shell](app-shell.md): the Outline's `DocumentViewModel` and its serialized edits.
- [Navigation](navigation.md): the note, file and outline routes.
- [Attachments](attachments.md): attaching files from the editor and `:DIR:` moves on save.
