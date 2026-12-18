---
covers:
  - app/src/main/java/com/rrajath/grove/capture/
  - app/src/main/java/com/rrajath/grove/ui/capture/
reviewed-at: 2f0230e9
---

# Capture

How a capture template turns into an entry in a file: templates and their targets, placeholder expansion, insertion, autosaved drafts, and the share-sheet intake.

- [Entry points](#entry-points)
- [Templates](#templates)
  - [Targets](#targets)
  - [Stored format and migrations](#stored-format-and-migrations)
- [The capture pipeline](#the-capture-pipeline)
  - [Org IDs in templates](#org-ids-in-templates)
  - [Roam nodes](#roam-nodes)
  - [Dailies templates](#dailies-templates)
- [Writing and drafts](#writing-and-drafts)
- [Share intake](#share-intake)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Entry points

Capture is reachable from the notebook-list button, the Capture widget, the share sheet, an optional ongoing notification, per-template launcher shortcuts (`ShortcutSyncer` publishes one dynamic shortcut per configured template), the Agenda widget's quick add (see [Home-screen widgets](widgets.md#quick-add)), and the `bloom://capture` deep link. All of them end in the same insertion code.

## Templates

A `CaptureTemplate` is a name, an icon, a kind, and either a target file, target location and template text (kind `PLAIN`, an org capture) or a file name pattern and new-file template (`ROAM_NODE` and `DAILY`, together `CaptureTemplate.isFilePerTarget`). Templates are stored as one JSON list in DataStore (`TemplatesRepository`), with built-in defaults until the user first saves, and they travel with settings import and export (see [Settings](settings.md#import-and-export)). `TemplateValidator` (`capture/TemplateValidation.kt`) checks a template's target file name or file name pattern and its placeholders in the editor.

Settings > Capture Templates shows the list in one section per kind (org capture, Roam nodes, Dailies); a section is the stored list filtered by kind, in stored order. `TemplatesRepository.move` swaps a template with the nearest template of the same kind, so reordering one section never moves another's templates. `TemplatesRepository.ensureSeeded` adds a "Roam node" and a "Journal" Dailies template, once per install, to a saved list that has no template of that kind: it runs in one DataStore transaction before the first read and records a `seeded_<kind>` flag, so a seed the user deleted stays deleted. A never-saved list needs no append, since `DefaultTemplates.all` already holds both. The capture picker (`forPicker`) and the share sheet (`ShareTemplateRules.sheetTemplates`) list templates in the same section order with a stable sort (`inSectionOrder`), leaving out kinds whose `TemplateKind.gate` is closed: Roam nodes until the linked notes folder is picked, Dailies until the Dailies location is set too. The Capture Templates page shows the same sections (`shownTemplateKinds`), so the three never disagree (see [Linked Notes](linked-notes.md#feature-gates)), and a new template's kind comes from the section's "+ Add" (`Routes.newTemplate(kind)`, `CaptureTemplate.blank`); the editor has no control to change it.

### Targets

The target file is a vault-relative path (`FilenameValidation` accepts `/`-separated segments), so a template can capture into a notebook in a subfolder. A missing target file, and its parent folders, is created on first capture. The target location is one of:

- **Top or bottom of the file.**
- **Under a heading**, found by `id` (matching `:ID:`, then `:CUSTOM_ID:`), then by outline `path` (titles, outermost first), then by a legacy exact title. The template editor's heading picker (a `RefileSheet` scoped to the one target file) writes `id` when the heading has one, plus `path`. An id is the recommended target, because it survives renames and moves.
- **A date tree** (`Datetree`): a Day, ISO Week or Month tree, at the top level or inside a heading found the same way. All its fields have defaults, so a plain date tree still encodes as `{"type":"datetree_datetime"}`.

`orgCaptureTarget()` renders the matching Emacs `:target` form for the editor, so a template can be copied into an Emacs configuration.

### Spacing

`emptyLinesBefore` / `emptyLinesAfter` (default 0) match Emacs's `:empty-lines-before` / `:empty-lines-after`: `CaptureInserter.insert` replaces the run of blank (whitespace-only) lines on that side of the entry with exactly N, adds none above an entry at the start of the file, and leaves a side set to 0 alone (Emacs would collapse it, but that would change every existing template). Date-tree headings a capture creates get no spacing. The `Insertion` records `padBefore`, `padAfter` and the `replacedLines`, so `removeInsertion` takes the padding out with the draft and puts the file's own blank lines back; a pad line the user typed into stays.

### Stored format and migrations

`TemplateSerializer.decode` migrates retired formats before decoding, so old templates keep producing identical captures. For example, a template saved with the old "Datetree (date)" location becomes a `Datetree` with `%T` and `%U` rewritten to `%t` and `%u`. Add a migration there, with a test, whenever a template field changes meaning.

## The capture pipeline

1. `PlaceholderExpander.prompts()` finds `%^{prompt}` placeholders, and the UI collects the answers first.
2. `PlaceholderExpander.expand()` substitutes placeholders (`%t %T %u %U %date %time %day %year %month %clipboard %shared_text %shared_url` and more) and records where `%cursor` or `%?` puts the caret.
3. `CaptureInserter.withHeadingStars()` prefixes the entry with the heading stars it will get on insert (deeper inside a date tree, one star at the top or bottom of the file, none when the depth depends on the target heading), so the editor is what-you-see-is-what-you-get.
4. On save, `CaptureInserter.insert()` splices the entry into the target file: at the top or bottom; under the target heading (as a child heading or, for a body-only template whose first line isn't a heading, into that heading's own body); or into a `year → month → day` date tree whose nodes are created on demand in chronological order. Date-tree nodes are matched and ordered by their numeric part only (`2026-10`), like `org-datetree`, so nodes named in another language are reused. The entry's first line is re-leveled to the insertion depth; body lines are kept verbatim.

`%clipboard` is read only when the template uses it, because every clipboard read shows Android's paste toast. Month and day names follow the device locale (see [Locale](parser.md#locale)).

### Org IDs in templates

Each `%id` (alias `%(id)`) takes the next ID in order: `CaptureContext.id` first (a Roam node and a daily note reuse it as the file `:ID:`), then `CaptureContext.extraIds`. Callers allocate `PlaceholderExpander.idCount(template)` IDs up front, so expanding one context twice gives the same text. The capture editor shows provisional IDs on its first frame and confirms them with the vault-wide allocator afterwards; a provisional ID that turns out to be taken is swapped everywhere it appears (`capture/ProvisionalIds.kt`, see [Org IDs](parser.md#org-ids)).

### Roam nodes

A Roam template creates a new file per capture instead of inserting into one. Its stored folder is relative to the linked notes folder: `withLinkedNotesFolders` resolves it to a vault path through `LinkedNotesScope.resolve` before the editor and the picker see the template, and `RoamNodeCreator` resolves it the same way, so nothing joins the two paths by hand. Template folders saved before a folder was picked are vault paths; the first time a folder is set, `TemplatesRepository.relativizeFolders` (run by `GroveApplication` whenever the folder setting emits) strips the folder prefix from each node template folder inside it and resets one outside it to the folder root. When the `folders_relative_to` marker names a different folder than the setting (a confirmed later change), it resets every node template folder to the new root, with no notice. The rewritten list, a `folders_relative_to` marker and the pending notice (`TemplateFolderResetDialog`, shown once by `GroveApp`) go in one DataStore transaction, so a crash can't make the rewrite run twice or be lost. Settings backups carry the marker next to the templates (`captureTemplatesFoldersRelativeTo`), so a restored list isn't rewritten a second time. Neither the linked notes folder nor a template folder has to exist: the first node file written into them creates both, since `FileStore` creates missing parents (see [Linked Notes](linked-notes.md)). `FilenamePattern` computes the file name from the draft's live title (`FilePerTargetPath.resolve`), and `RoamFileId` gives every node file a file-level `:PROPERTIES:` drawer with a generated `:ID:` (an `:ID:` in the template's own text is ignored; other drawer properties are kept). `RoamNodeCreator` (`capture/NodeSuggest.kt`) turns selected text into a link to a Roam node, an existing title match or a new file from the template, and `CaptureTemplate.hasUserDefinedTitle` decides whether a selected text can be spliced into the template's `#+title:` line.

When the resolved file already exists (a second capture into the same node or day), the editor shows and saves only the part after the template's head (`RoamHead.split`: the file drawer and `#+KEY:` lines). `CaptureViewModel.saveRoam` checks again under the write lock, so a file that appeared after the editor looked (a sync) also gets only the entry appended, never a second head.

### Dailies templates

A `DAILY` template captures into a day file. It uses the Roam path, with two differences:

- **Folder:** always the current Settings > Linked Notes > Dailies location, never a folder saved with the template. While that location isn't set, the capture editor shows a prompt to pick one instead of the editor, and `CaptureViewModel` refuses the write. `CaptureViewModel` maps every Dailies template's `roamDirectory` to that setting, resolved inside the linked notes folder (`withLinkedNotesFolders`), before the editor sees it.
- **File name:** from the date alone, so a draft needs no title. `FilenamePattern.dailyErrorFor` requires `%Y`, `%m` and `%d` inside `%<...>` blocks and rejects `%(slug)`, `%H`, `%M` and `%S`, so there is one file per day that the Dailies screen can parse back into a date.

A new day file gets the whole expanded template plus the file `:ID:`; an existing one gets only the entry, placed by `CaptureInserter.insertVerbatim` at the template's `location` (`TopOfFile` = before the first heading, as for org templates; anything else = bottom) with its `emptyLinesBefore` / `emptyLinesAfter`. The entry is never re-leveled. At the top, its leading blank lines (the template's gap under the header) move below it; bottom with 0 / 0 is byte-for-byte the old `appendVerbatim`. Only `CaptureViewModel.upsertRoamEntry` with a Dailies template takes this path; Roam nodes still append at the bottom with no spacing, and the editor offers Dailies only Top / Bottom of file plus Blank lines. The first Dailies template also defines the Dailies screen's pattern and header (see [Dailies](dailies.md#a-date-maps-to-a-file)). The share sheet treats a Dailies template like a Roam node: listed when its new-file template uses a share placeholder, and always opened in the Capture Editor.

## Writing and drafts

`CaptureWriter.upsert` is the write path for a plain (non-Roam) entry: under the vault write lock it re-reads the target file, removes the previous draft if there is one, inserts, and saves. The Capture editor's save and autosave and the share sheet's one-tap save both use it, so a capture lands the same way whoever starts it. `CaptureViewModel.writeMutex` is always taken before the vault lock.

The editor autosaves while the user types. An autosaved draft is replaced on the next autosave or on Save by first removing its lines: `CaptureInserter.Insertion.entryLines` records what was spliced in, and `CaptureInserter.removeInsertion` strips those lines only where they still match (at the recorded line, otherwise at their single other occurrence). If neither matches, it leaves the file alone, since another writer may have moved the draft between autosaves. Capture stops autosaving once its explicit Save has gone through (`CaptureViewModel.committed`), since a dialog can keep the screen open afterwards.

## Share intake

`ShareReceiverActivity` receives the share sheet: a translucent, single-instance activity with an empty `taskAffinity`, excluded from recents (the same one-shot pattern as `ui/reminders/RescheduleActivity`), that draws a bottom sheet over the sharing app. The first URL becomes `%shared_url` and the rest `%shared_text`; `SharedPayload.shape` classifies the share (a link, a highlighted passage on a page, or plain text) once, so the default-destination writer and the sheet's preview can't disagree. `PageTitleFetcher` optionally fetches a shared page's title for the heading (a setting). Some apps send no URL at all (Firefox's text-selection Share sends only the selection, with the subject "Share via"); `%shared_url` is then empty, and when a listed template uses it (`ShareTemplateRules.usesSharedUrl`) the sheet's quote card says no link was shared. Bloom doesn't special-case any app's subject text.

`ShareSheetViewModel` owns one share from arrival to resolution:

- **Survives process death.** Its state (`Open`, `SavedTemplate`, `InEditor`, `Closed`) lives in its `SavedStateHandle`. The launch share is not copied into saved state: it is parsed again from the launch intent, which the system keeps, and the handle is built without the intent's extras as defaults. Only a share that replaces it (`onNewIntent`) is saved, once (`SharedPayload.toBundle` stores the body as an offset into the text). Saved state reaches the system in one binder transaction on stop, and three copies of a very large share overflowed it and crashed the app.
- **Never loses a share.** Leaving an open sheet (scrim, swipe, Back, stop, a new share, the no-templates card) runs `ShareIntake.consumeShare` to the Settings › Sharing default destination; only "Don't save" resolves without writing.
- **One tap when possible.** The dock lists share-capable templates (`ShareTemplateRules`: the template uses `%shared_url` or `%shared_text`). A template that needs no input (no `%^{}`, `%?` or `%cursor`, not a Roam node or Dailies template) saves in one tap through `ShareIntake.saveToTemplate`, which shares `CaptureWriter.upsert` with the editor. "Open in Editor" re-finds the saved entry (`locateSavedEntry` in `ui/capture/ShareSheetViewModel.kt`: by `:ID:`, else `relocateHeadline`) and deep-links to Edit mode.
- **Editor in place.** A template that needs input opens `CaptureEditorScreen` inside the activity in share mode. Its dirty baseline is empty there, so an untouched prefilled draft is kept on Back, idle autosave and stop, and pending writes are flushed before a new share replaces it.

All share writes run on `GroveApplication.appScope`, so finishing the activity can't cancel one.

## Invariants

- **Every capture surface inserts through `CaptureInserter`** and writes under the vault write lock, so formatting and conflict behavior are the same everywhere.
- **Inserted entries change only their own lines,** plus the blank lines next to them when the template sets spacing. The rest of the target file is kept byte for byte.
- **A draft is removed only where its exact lines still are.**
- **A share is never silently dropped:** leaving the sheet saves to the default destination unless the user chose not to save.

## Pitfalls

- **Don't put the launch share in saved state.** Large shares overflow the binder transaction on stop.
- **Don't read the clipboard unless the template uses `%clipboard`.**
- **A template field that changes meaning needs a `TemplateSerializer` migration,** or old templates change what they capture.
- **Branch on `isFilePerTarget`, not `kind == ROAM_NODE`,** unless the code really is Roam-node-only (title-named suggestions): a direct check makes a Dailies capture behave like an org one.
- **Share writes must outlive the activity.** Launch them on `appScope`, not the ViewModel's scope.

## Related

- [Write lock](../concepts/write-lock.md): the lock every capture write takes.
- [Org parser and mutations](parser.md): splice-based insertion, locale and IDs.
- [Home-screen widgets](widgets.md#quick-add): the widget's quick add, which uses the same inserter.
