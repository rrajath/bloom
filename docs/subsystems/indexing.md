---
covers:
  - app/src/main/java/com/rrajath/grove/data/
  - app/src/main/java/com/rrajath/grove/sync/IndexBatcher.kt
reviewed-at: 2f0230e9
---

# Indexing

The Room database Bloom keeps beside the vault: what it holds, how it is written, how full-text search is mirrored into it, and how code that acts on an index row finds the right heading in a file that may have changed since.

- [A rebuildable index](#a-rebuildable-index)
- [What gets indexed](#what-gets-indexed)
- [Write paths](#write-paths)
  - [Batched sync writes](#batched-sync-writes)
  - [After a file is indexed](#after-a-file-is-indexed)
- [The FTS mirror](#the-fts-mirror)
- [Read-side caches and projections](#read-side-caches-and-projections)
- [Acting on an index row: relocateHeadline](#acting-on-an-index-row-relocateheadline)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## A rebuildable index

`GroveDatabase` (`data/GroveDatabase.kt`, file `grove-index.db`) is a cache over the `.org` files, never a source of truth. Everything search, agenda, widgets and pickers read from it can be derived again by re-reading the vault, so:

- schema changes use `fallbackToDestructiveMigration(dropAllTables = true)` with `exportSchema = false`: a version bump drops every table and the next sync rebuilds it;
- recovering from a bad index is "wipe and resync" (`SyncManager.clearAndResync`, also used when the todo-keyword configuration changes);
- nothing user-authored lives only here. The other tables hold expendable or reconstructable state: `sync_log` is a trimmed diagnostic list, and the `reminders` rows are reconciled from each file as it is indexed (see the [reminders section](../architecture.md#reminders-reminders)).

Favorites (`data/FavoritesRepository.kt`) sit in this package but aren't in Room. They are user state, kept in their own DataStore.

## What gets indexed

`RoomNoteIndex` implements the sync engine's `NoteIndex` over Room. For each file it parses the text once with `OrgParser` and writes:

- one `NotebookEntity`: the revision (`"mtime:size"`), the top-level heading count, the conflict marker, the cached `#+TITLE:` (so the notebook list never re-parses for a title), any file-level `:ID:` (for whole-file links), and `isIndexed` (false for a stub written before parsing);
- one `NoteEntity` per heading, keyed by `(fileName, lineIndex)`: title, keyword and its done flag (resolved against the configured keywords at index time, so readers never re-derive it), priority, own and inherited tags, planning timestamps, bare active timestamps, the start of an open `CLOCK:` line, `:ID:` and `:CUSTOM_ID:`, and the body text;
- an intro row for a file's heading-less content, at `INTRO_LINE_INDEX`, so that content round-trips through search results and `NoteRef` like any heading.

## Write paths

Every write replaces a file's rows as a unit: the `IndexDao` `@Transaction` methods delete the file's `notes` rows and FTS mirror rows and insert the new ones together, so a reader never sees half a file.

### Batched sync writes

A full sync pass parses files outside the database (`RoomNoteIndex.prepareNotebook`) and commits them in batches (`RoomNoteIndex.commitNotebooks`): one transaction per `INDEX_BATCH_SIZE` files or `INDEX_BATCH_WINDOW_MS`, whichever comes first (`sync/IndexBatcher.kt`). Removals are batched the same way. Each transaction invalidates the `notes` table once, and every agenda, calendar and widget query re-runs per invalidation, so batching turns a large sync from one re-run per file into a few dozen.

A file is marked indexed only by its batch's write, so a batch lost to process death is re-parsed by the next pass. Single-file reindexes (the editor, capture, widgets, the clock) still write immediately through `RoomNoteIndex.indexNotebook`. See [Sync](sync.md) for which path runs when.

### After a file is indexed

`RoomNoteIndex` calls its `onIndexed` callback per file, in order, after the transaction commits. The app's callback does two things:

- reconciles that file's reminders against its fresh parse;
- emits the file name on `GroveApplication.fileIndexed`.

**Reload on index.** A screen holding a parsed document (`DocumentViewModel`, behind the Outline and Read mode) re-reads its file when the name shows up on `fileIndexed`. A write from the widget, a reminder action, the clock notification or a sync therefore can't be undone by the screen's next edit of a stale in-memory document. A screen's own writes reload as a no-op, because `Vault.save` primes the parse cache with the document the screen already holds.

## The FTS mirror

Search's text semantics are case-insensitive substring matching (`meet` matches `committee`), which needs FTS5's `trigram` tokenizer. Room's annotations only cover FTS3 and FTS4, and Android's platform SQLite ships without FTS5, so:

- the database runs on `BundledSQLiteDriver` (`androidx.sqlite:sqlite-bundled`), whose SQLite has FTS5;
- `NotesFts` creates the `notes_fts` virtual table by hand from a `RoomDatabase.Callback`, on create and on every open (a destructive migration would otherwise leave it missing), and the DAO reads it through `@RawQuery`;
- its writes sit in the same `@Transaction` methods as the `notes` writes, so the mirror can't drift from the rows it indexes;
- because `notes_fts.fileName` is `UNINDEXED`, a per-file delete would scan the whole table, so the Room-owned `notes_fts_map` (`FtsMapEntity`) records the rowid SQLite gave each mirror row and deletes target rowids instead.

The mirror is optional by design. If creating it fails, `IndexDao.ftsAvailable` stays false and search falls back to its full scan, which gives the same results, only slower. The FTS lookup only narrows candidates; the Kotlin matcher decides every result (see the [search section](../architecture.md#search-search)).

## Read-side caches and projections

- **`HeadingOutlineCache`** (`GroveDatabase.headingOutlines`) holds one consistent snapshot of the `notebooks` rows and every heading's outline row. The link picker, the refile and location pickers and the Roam auto-link suggester build their vault-wide indexes from it, each memoized on the snapshot. A Room `InvalidationTracker` observer on `notes` and `notebooks` drops the snapshot on any index write, so a picker reopened with no index change runs no query and no rebuild.
- **Narrow projections.** Readers that don't need bodies use body-less row types: `NoteFacetRow` for the search filter catalog, `PlannedNoteRow` (only headings with a SCHEDULED or DEADLINE) for the Agenda and widgets, and `IndexDao.plannedTimestamps` for the planning-dates calendar. `IndexDao.notesChanged` is a row-free change signal for readers that re-run their own query.
- **`GroveApplication.widgetNotes`** shares one planned-notes query and one mapping per index change across every widget session.

## Acting on an index row: relocateHeadline

An index row names a heading by `(fileName, lineIndex)`, and the index trails the file by up to one sync pass (longer for a widget that hasn't redrawn). By the time the user taps a row, Syncthing or another screen may have moved that heading to a different line.

So every write that starts from an index row (Agenda, Search, the agenda widget's check-off, the share sheet's "Open in Editor") re-reads the file under `Vault.withWriteLock` and resolves the heading with `OrgDocument.relocateHeadline(lineIndex, title)`:

1. the heading at the row's line, if its title still matches;
2. otherwise the single heading in the file with that title;
3. otherwise nothing: the heading is gone, renamed or ambiguous.

On nothing, the caller writes nothing, tells the user where it can (Agenda, Search), and reindexes the file so the row corrects itself. Never write to `lineIndex` directly from a row.

Navigation refs are a separate case: a `NoteRef` (favorites, links, deep links) can carry a `:CUSTOM_ID:` or `:ID:`, and `OrgDocument.headlineFor` tries that first and the line only as a fallback.

## Invariants

- **The vault wins.** Any disagreement between the index and a file is resolved by re-reading the file.
- **A file's rows change as a unit,** together with its FTS mirror rows, in one transaction.
- **Search results don't depend on FTS.** With or without the mirror, the matcher produces the same results.
- **Index rows are hints, not addresses.** Writes re-find their heading in a fresh read under the write lock.

## Pitfalls

- **Don't add user state to `GroveDatabase`.** Destructive migrations drop it on the next schema bump. Put it in DataStore (settings, favorites) or in the files.
- **Don't add an FTS write outside the `IndexDao` transactions,** or the mirror can drift from `notes`.
- **Writing per file during a sync re-runs every observer per file.** Go through `RoomNoteIndex.commitNotebooks` for multi-file work.
- **Don't trust `lineIndex` from a row when writing.** Use `relocateHeadline`, and test it with a file that changed underneath the row (`testing/race/` has examples).

## Related

- [Sync](sync.md): when the index is written.
- [Write lock](../concepts/write-lock.md): the lock row-based writes take before relocating.
- [Search syntax](../concepts/search-syntax.md): the queries the FTS mirror narrows.
