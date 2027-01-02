---
covers:
  - app/src/main/java/com/rrajath/grove/org/
reviewed-at: 2f0230e9
---

# Org parser and mutations

The hand-written org-mode engine in `org/`: how a file becomes an `OrgDocument`, how every edit is made as a text splice, and the supporting pieces (timestamps, keywords, locale, IDs) the rest of the app builds on.

- [Lossless by design](#lossless-by-design)
- [The document model](#the-document-model)
  - [The preamble: properties, preface and intro](#the-preamble-properties-preface-and-intro)
- [Mutations](#mutations)
- [Statistics cookies and title identity](#statistics-cookies-and-title-identity)
- [Supporting pieces](#supporting-pieces)
- [Locale](#locale)
- [Org IDs](#org-ids)
- [Testing the parser](#testing-the-parser)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Lossless by design

No external org library is used. The parser exists to give the app a structured *view* over a file without ever owning the file's text: `OrgParser.parse(text)` returns an `OrgDocument` whose `serialize()` returns the original text unchanged. Edits never re-render a model back to text; they splice lines into the raw text and re-parse. This is what lets Bloom edit files that Emacs, Syncthing and other tools also write, without reformatting anything it didn't mean to touch.

## The document model

An `OrgDocument` holds:

- `text` and `lines`: the verbatim file content.
- `headlines`: a flat, document-ordered list of `OrgHeadline` values. Each records its `lineIndex`, `level` (star count), keyword, priority, title and tags, its planning timestamps, its properties drawer, and the line ranges of its own body. `activeTimestamps` holds every bare active `<date>` in its own body, including ones inline in prose; `dedicatedActiveTimestamps` is the subset on a dedicated body line, which the tabbed dates editor manages.

Tree structure (children, subtrees, parents, inherited tags) is computed from the flat list by comparing levels, not stored. That keeps the model trivially consistent with the text: there is no tree to fall out of step.

Clock lines are not parsed into `OrgHeadline`. `OrgClock` scans them once per document on first use (`OrgDocument.clocks`), so the re-parse after every mutation pays nothing for them (see the [Clocking](clocking.md)).

### The preamble: properties, preface and intro

Everything before a file's first heading has three separate, independently editable regions:

1. the file-level `:PROPERTIES:` drawer;
2. the **preface**: the leading `#+KEY:` lines (`#+title:`, `#+filetags:`);
3. the **intro**: the real content between them and the first heading, or the whole body of a heading-less note.

Don't call the intro a preface. The intro is addressed as a note at `INTRO_LINE_INDEX` (`-1`) everywhere a heading's line index would go (`NoteRef`, routes, the index), without adding a synthetic heading to `headlines`. `OrgDocument.hasIntro` and `OrgDocument.introBody` expose it.

## Mutations

All edits go through `OrgMutations` (move, cut, paste and delete subtrees; set keyword, priority, tags and planning; mark done with repeater advance; clock in and out; refile) or `CaptureInserter` (capture). Both work the same way: compute a line range from the parsed view, splice new lines into the raw text, and re-parse. Lines outside the splice are preserved byte for byte.

Mutations are pure functions from text (or a document) to text. They never read or write the vault; the caller does that under `Vault.withWriteLock` (see [Write lock](../concepts/write-lock.md)).

## Statistics cookies and title identity

`[/]`, `[x/y]` and `[%]` on a heading are statistics cookies (`StatisticsCookies`). `CookieRecount.recount(before, afterText)` compares what each cookie heading counts before and after an action and rewrites only the cookies whose counts changed, so an already stale one is left alone and line numbers stay valid. It counts direct children with a TODO keyword, else the top-level checkboxes in the heading's own body; `:COOKIE_DATA:` can force `checkbox` or `todo`, and a `recursive` heading is skipped. A file whose heading lines hold nothing cookie-shaped returns unparsed (`StatisticsCookies.mayBeInHeadings`, which reads only lines starting with `*` and may say yes for a cookie Org reads literally, never no for a title cookie); callers that already hold the parsed result pass it to the `OrgDocument` overload, which reparses only when a count changed. Every write made for a user action calls it before saving; sync and undo restore do not. `WritePathRegistry` records the count per writer. An open editor takes over rewritten lines with `withChanges` (`org/LineChanges.kt`).

A recount changes a title, so a title is never compared with `==` to find a heading: use `sameTitle`, or `StatisticsCookies.strip` / `stripPath` when building a key. Display and the index keep the cookie.

The list-item cookie on a checklist parent (`OrgMutations`, refreshed on a checkbox toggle) is separate. Both round percentages down, as Emacs does.

## Supporting pieces

- `OrgTimestamp`: parses and formats org timestamps, including repeaters, delay and warning cookies, and native `<a>--<b>` ranges (`rangeEnd`). `OrgTimestamp.parseAll` pulls every stamp out of a block of text; occurrence helpers (`occurrenceCovering`, `occursBetween`, `firstOccurrenceOnOrAfter`) drive the agenda, calendar and reminders.
- `OrgKeywords`: the configurable TODO and DONE keyword sets, in Emacs's `"TODO IN-PROGRESS | DONE CANCELLED"` syntax.
- `InlineTokenizer` and `BlockParser`: inline markup and block structure for rendering (see [Editor and Read mode](editor.md)).
- `LineEditing`: pure, cursor-aware helpers for list continuation, heading demotion and new-note caret placement, shared by both editors.
- `parseOrgTable` (`org/OrgTable.kt`): builds the `OrgTableModel` behind Read mode's table view.

## Locale

`orgLocale()` (`org/OrgLocale.kt`, the device locale) names days and months wherever Bloom writes them into files, matching Emacs, which uses the system locale: timestamp day abbreviations in their stand-alone form (so German writes `Mo`, like glibc's `%a`), datetree headings, and the `%month` and `%day` placeholders. The parser accepts a day name in any language.

Reader-facing dates go through `LocalDates.formatter`, which resolves a CLDR skeleton to the locale's word order. Plain JVM tests get the English fallback pattern, and the unit-test JVM is pinned to `en-US`. Times stay `HH:mm` except where a 12-hour clock was already shown, which follows the device's 24-hour setting.

## Org IDs

Every `:ID:` Bloom writes (capture placeholders, Generate org-id, new notes, share intake, quick add, Roam nodes, daily notes, attachment owners, favorites) comes from `GroveApplication.orgIdAllocator` (`org/OrgId.kt`). `OrgIdAllocator` draws a UUID and discards it when `IndexDao.orgIdTaken` finds it already used as any heading's `:ID:` or `:CUSTOM_ID:` or a file-level `:ID:` (case-insensitive), and remembers what it issued in this process, so IDs handed out before the index catches up can't collide. ViewModels take it as an injected `orgIds` function; the raw `newOrgId()` is only their default, for tests and previews.

## Testing the parser

- **Golden round trips.** `OrgParserTest` parses every file under `app/src/test/resources/golden/` and asserts that serializing it is byte-identical. Mutation goldens pair an input with an `.expected.org` output. Add a golden case for any parser change.
- **Mutation testing.** `./gradlew :app:pitestOrg` runs PITest over `com.rrajath.grove.org.*` (report in `app/build/reports/pitest-org/`). It runs on demand, not in CI; run it after a parser change and check that surviving mutants aren't new.

## Invariants

- **`serialize()` is the input text.** Parsing never changes a file.
- **Edits are splices.** Every line outside the edited range is kept byte for byte.
- **Structure is derived.** Parents, children and inherited tags are computed from levels on demand.
- **`org/` has no Android or I/O dependencies,** so the whole engine runs in plain JVM tests.

## Pitfalls

- **Android's ICU regex engine is stricter than the JVM's.** A bare `}` or `]` outside a character class throws `PatternSyntaxException` on a device while JVM tests pass. Escape them in every regex (see the comment in `PlaceholderExpander`), and cover new regexes with the release smoke gate or a device test.
- **Don't add a model-to-text writer.** Rendering a document back from its parsed fields would reformat whatever the parser doesn't model. Splice lines instead.
- **Line indexes go stale after any edit.** A heading's `lineIndex` is only valid for the document it came from; re-parse after a splice, and re-find headings from index rows with `relocateHeadline` (see [Indexing](indexing.md#acting-on-an-index-row-relocateheadline)).

## Related

- [Terminology](../concepts/terminology.md): org-mode and Bloom terms.
- [Tasks and events](../concepts/tasks-and-events.md): how keywords and timestamps decide what a heading is.
- [Editor and Read mode](editor.md): the renderer built on `BlockParser` and `InlineTokenizer`.
