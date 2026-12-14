# 7. Search matching in Kotlin, not in SQL

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. Amended later: an FTS5 mirror now narrows the candidates (see Consequences).

## Context

At the scale Bloom targets (hundreds to low thousands of notes), matching a query against indexed rows in memory is fast. It is also fully unit-testable, and it avoids tying the query semantics to a full-text table, its tokenizer and its migrations. The query syntax is Orgzly's, so users moving from Orgzly keep their habits and their saved searches.

## Decision

Queries parse into predicate trees (`QueryParser`) and are matched in Kotlin (`QueryMatcher`) against index rows, whose capped bodies are cached in the `notes` table. The candidate-generation step is kept separate, so that full-text search could replace it later without changing the query API.

## Consequences

- Matching semantics live in one place and are tested without a database.
- Later change: that seam was used. An FTS5 `trigram` mirror of the notes (`NotesFts`) and a SQL facet filter (`NoteCandidateQuery`) now propose a superset of the results, and `QueryMatcher` still decides every match. Without the mirror, search falls back to a full scan with the same results (see [Search](../subsystems/search.md#narrowing-sqlite-proposes-kotlin-decides)).
