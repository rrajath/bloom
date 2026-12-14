# 1. Files first, database never

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

Bloom is for people who already keep their notes in org-mode files and already have a way to move those files between devices. An app-private database as the store of record would turn the app into a silo with an export feature, and it would need a two-way reconciliation between the database and the files every time either side changed.

## Decision

The `.org` files in the user's vault are the only durable state. The Room database (`data/GroveDatabase.kt`) is a rebuildable index of them, with destructive migrations: a schema change drops the tables and the next sync rebuilds them from the files.

## Consequences

- There is no database-to-file reconciliation and no migration risk. The schema can change freely, and a force reload is a complete repair tool.
- Every screen re-derives its state from text. The parse cache and the index keep that cheap.
- Code must never treat an index row as authoritative. Anything that acts on a row re-reads the file (see [Indexing](../subsystems/indexing.md)).
