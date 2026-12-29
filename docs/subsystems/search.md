---
covers:
  - app/src/main/java/com/rrajath/grove/search/
  - app/src/main/java/com/rrajath/grove/ui/search/
reviewed-at: 2f0230e9
---

# Search

How a query becomes results: parsing the Orgzly-compatible syntax, narrowing candidates in SQLite without changing what matches, matching and ranking in Kotlin, and the scopes, file-name matches and agenda view layered on top.

- [Overview](#overview)
- [Parsing](#parsing)
  - [Date and option semantics](#date-and-option-semantics)
  - [Saved searches](#saved-searches)
- [Narrowing: SQLite proposes, Kotlin decides](#narrowing-sqlite-proposes-kotlin-decides)
- [Matching, snippets and results](#matching-snippets-and-results)
  - [File-name matches](#file-name-matches)
  - [Search scopes](#search-scopes)
  - [The agenda view](#the-agenda-view)
  - [Result rows](#result-rows)
  - [Returning from a result](#returning-from-a-result)
- [Memory and first results](#memory-and-first-results)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Overview

```
query text ──QueryParser──▶ SearchQuery (Expr tree + flat groups)
                                 │
          FtsQuery + NoteCandidateQuery  (superset of the real results)
                                 │
                 candidate NoteEntity rows from the index
                                 │
        QueryMatcher (decides) ─▶ Snippets, FilenameMatcher, ordering ─▶ SearchUiState
```

The query language is documented in [Search syntax](../concepts/search-syntax.md). The index and its FTS5 mirror are described in [Indexing](indexing.md#the-fts-mirror).

## Parsing

`QueryParser` is a small recursive-descent parser that turns the query into a `SearchQuery`. Brackets nest, so it first builds an `Expr` tree (`And`, `Or`, `Leaf`) and pushes `.( … )` negation down to the terms (De Morgan). It then flattens the tree to disjunctive normal form: `groups`, an OR-list of AND-groups of `Condition`s, plus sort and agenda directives.

`QueryMatcher` decides matches from the tree. Everything downstream that needs per-group structure (FTS and SQL narrowing, snippet selection, file-name matching) reads the flat `groups`. Flattening multiplies out each AND of ORs, so past `QueryParser.MAX_GROUPS` the flat form is left empty: the tree still decides every match, narrowing falls back to the full scan, and results show as headings without text snippets.

### Date and option semantics

Date tokens follow Orgzly: a token without an operator takes its prefix's default (`le` for `s.`, `d.` and `cr.`; `eq` for `c.` and `e.`), and offsets always count from today. Settings that change a query's meaning (keyword order for `o.st`, the default priority for `p.`) reach `QueryMatcher` as `MatchOptions`, so the matcher stays pure.

### Saved searches

Saved searches (`SearchRepository`, its own DataStore) carry a syntax version. Ones written before the Orgzly date defaults are rewritten on read by `QueryMigration`, so they keep their meaning; the first write persists the migrated form. Saved searches travel with settings import and export, and the Quick Start cards (`QuickStarts`) can be overridden by reserved saved-search rows.

## Narrowing: SQLite proposes, Kotlin decides

`FtsQuery` turns a parsed query's text terms into an FTS5 `MATCH` expression, and `NoteCandidateQuery` turns its facets (`i.`, `p.`, `t.`, `b.` and the Filters panel's chips) into a SQL `WHERE`. Both are built to return a **superset** of the real results, never a subset, so `QueryMatcher` and the filter matcher produce byte-identical output to scanning the whole vault.

Anything that can't be guaranteed a superset is not pushed down:

- terms shorter than a trigram;
- negated terms;
- date-window arithmetic over org timestamp strings;
- non-ASCII operands (SQLite's `NOCASE` and `LIKE` fold only ASCII, while Kotlin's `ignoreCase` folds all of Unicode).

If any AND-group of a query has no usable text term, narrowing is abandoned for that query and the full scan runs: a facet-only group can match rows containing none of the query's text, so narrowing there would drop valid results. `FtsParityTest` (an instrumented test) pins this equivalence for every query shape. When the FTS mirror isn't available at all, every query takes the full scan.

## Matching, snippets and results

`QueryMatcher` evaluates the query against candidate `NoteEntity` rows, and `Snippets` produces highlighted excerpts from the bodies. `LineProbe` skips rendering body lines that can't contain a term: rendering only drops emphasis markers and reformats phone numbers, so a term whose letter and digit runs aren't all in the raw line can't be in the rendered one (lines with bracket links are always rendered, since links can join words).

Attachment links in body lines render as chips (see the [Attachments](attachments.md#rendering-and-hand-off)): Search renders each line to plain text first so a term can match inside a chip's label, and `Snippets.windowRanges` widens a context window so it never cuts a chip in half.

### File-name matches

`FilenameMatcher` is an additive pass, not part of the matcher: it matches a query's plain-text terms against each notebook's vault-relative path and `#+title:` (each term may hit either), with no effect on `QueryMatcher` or the parity guarantee. Its candidates come from the `notebooks` table (`IndexDao.notebookNamesFlow`, held by the ViewModel; the first search waits for it, and it joins the note facets in one index signal debounced by `INDEX_RERUN_DEBOUNCE_MS`, so one sync write re-runs an open search once), not from note rows, so a file with no notes at all still matches: a fresh org-roam node is only a property drawer and `#+` keywords, which index as a `notebooks` row and zero `notes` rows. A file that matches floats above every content-only group (exact base name or title, then prefix, then substring, then most recently modified) and gets a synthetic row that opens its outline, even when nothing inside it matched. When the title matched, the row shows the highlighted title under the file name. The Agenda widget's saved-search view reads the same candidates (`IndexDao.notebookNames`) so its order agrees with the screen's.

### Search scopes

Scopes (`ui/search/SearchScope.kt`) narrow where text terms match. `SearchViewModel` keeps the selected set in memory (reset each visit, not saved with searches):

- **Headings** sets `MatchOptions.titleOnly`, so the matcher tests the heading title only (no body, no tags), and the candidate query qualifies every FTS term with the `title` column so the lookup stays on the index. Intro rows and body snippets are dropped.
- **Filenames** skips the candidate query and runs only `FilenameMatcher` (file names and `#+title:`).
- **Linked Notes** matches org-roam node titles only. The heading pass runs titles-only and keeps a heading only when `LinkedNotesScope.nodeKey(fileName, orgId, roamExclude)` is non-null (an `:ID:`, in the linked notes folder, not `ROAM_EXCLUDE`d). The name pass gets only node files, as `FilenameMatcher.Candidate(matchPath = false)`, so they match on `#+title:` and never on the path. `NoteMeta.roamExclude` and `NotebookName.orgId`/`roamExclude` carry the index columns this reads.
- Several scopes are the union (a result shows if any selected scope keeps it); **none** is the unscoped search.

A query with no text terms runs unscoped, since there is nothing to narrow.

The Linked Notes scope follows the `StateFlow<LinkedNotesScope>` the ViewModel takes (`LinkedNotesScopeSource.scope`). `SearchUiState.linkedNotesAvailable` is its `isActive`, and `SearchScopeRow` shows the chip only then. While inactive the scope is removed from the selection and from the effective scopes, and `toggleScope` ignores it, so a hidden chip never narrows results. The scope flow is part of the search trigger, so a folder change re-runs an open search. The meta row names every selected scope in chip order, joined by `search_scope_separator` (`scopeSummary`).

### The agenda view

An `ad.N` query swaps the by-notebook layout for day sections: `SearchAgenda` (`ui/search/`, pure and JVM-tested) places each match on its days, reusing the Agenda's placement rule and day labels (see [Agenda and calendar](agenda.md#one-day-per-heading)), and `SearchUiState.days` carries the result (null for every other query). It doesn't apply the Agenda's repeat previews or delays. The Agenda widget's saved-search views reuse this pipeline (see [Home-screen widgets](widgets.md#per-widget-views)).

### Result rows

Result rows share the Agenda's swipe-to-commit row. On an open task the start side is Done and State (a long swipe marks it done through `SearchViewModel.markDone`, the same `AutoArchive` path as the state picker); the end side is Schedule and Reveal. Reveal opens the heading's outline with `reveal` set: the Outline unfolds the heading's ancestors, scrolls to it and fades a highlight off it once per back-stack entry. Writes from a result row re-find their heading with `relocateHeadline` under the write lock (see [Indexing](indexing.md#acting-on-an-index-row-relocateheadline)).

### Returning from a result

`SearchScreen` leaves the composition while an opened note is on top, and comes back with the same `SearchViewModel`. Three things keep the list where it was:

- The query the list was last scrolled to the top for is saveable, so only a real query edit restarts the results at the top.
- The collapsed notebooks are saveable too, since the list position is a row index and a re-expanded group would shift the rows below it.
- `SearchViewModel.enter` applies the route's query and notebook once per back-stack entry, so a return doesn't undo later edits or refocus the field. It is kept in the ViewModel, not in saved state: process death drops the query, so the arguments must apply again.

## Memory and first results

`SearchViewModel` doesn't hold the vault in memory. It keeps only a `NoteFacetRow` projection (no titles, no bodies) for the filter catalog, the blank-state quick counts and the file-name pass, and loads full rows per search, scoped to the candidates.

Building rows and snippets is most of a broad search's cost, so a large result publishes its first page of files as soon as that page is built (`SearchViewModel.FIRST_PAGE_FILES`), with the counts marked pending, then the rest and the exact counts. The order is fixed before any row is built, so the first page is exactly the top of the final list.

## Invariants

- **Narrowing never changes results.** FTS and SQL only ever return a superset; `QueryMatcher` decides every match. `FtsParityTest` enforces it.
- **The matcher is pure.** Settings reach it as `MatchOptions`, never by reading preferences.
- **Saved searches keep their meaning across syntax changes,** through `QueryMigration`.
- **File-name matching is additive** and never affects content matching.

## Pitfalls

- **Pushing a new condition down to SQL needs a superset proof.** If you can't show the SQL returns every row the Kotlin matcher would accept (case folding, Unicode, date math), leave it in Kotlin, and extend `FtsParityTest`.
- **A query shape that explodes in DNF silently loses snippets** past `QueryParser.MAX_GROUPS`. That is by design; don't raise the cap without measuring.
- **Changing a token's default meaning needs a syntax version bump** and a `QueryMigration` step, or saved searches change what they find.

## Related

- [Search syntax](../concepts/search-syntax.md): the query language.
- [Indexing](indexing.md): the index and FTS5 mirror search reads.
- [Home-screen widgets](widgets.md#per-widget-views): saved-search views on the Agenda widget.
