# Decisions

Architecture decision records (ADRs): why Bloom is built the way it is. Each record is a file named NNNN-kebab-title.md (a four-digit number and a short title) in the Nygard format: Status, Context, Decision and Consequences. A superseded record stays in place, with its Status pointing to the record that replaced it.

- [Index](#index)
- [Adding a decision](#adding-a-decision)

## Index

| # | Decision | Status |
|---|---|---|
| 1 | [Files first, database never](0001-files-first-database-never.md) | Accepted |
| 2 | [A custom lossless org parser](0002-custom-lossless-parser.md) | Accepted |
| 3 | [SAF tree URI behind a FileStore interface](0003-saf-tree-uri-filestore.md) | Accepted; flat vault dropped |
| 4 | [Sync is a re-index; Syncthing moves the bytes](0004-sync-is-reindex.md) | Accepted; remote vaults added by 14 |
| 5 | [Conflict picker, no automatic merge](0005-conflict-picker-no-auto-merge.md) | Accepted; "keep both" changed |
| 6 | [Permanent delete, no trash rename](0006-permanent-delete.md) | Accepted |
| 7 | [Search matching in Kotlin, not in SQL](0007-search-matching-in-kotlin.md) | Accepted; FTS5 narrowing added |
| 8 | [Subtree editing with highlight-only styling](0008-subtree-editing-highlight-only.md) | Accepted |
| 9 | [Capture shows what will land in the file](0009-capture-wysiwyg.md) | Accepted; date-only rule changed |
| 10 | [A note is a top-level headline](0010-notes-are-top-level-headlines.md) | Accepted; intro added |
| 11 | [Manual dependency injection in GroveApplication](0011-manual-dependency-injection.md) | Accepted |
| 12 | [Pure-Kotlin core, Android at the edges](0012-pure-kotlin-core.md) | Accepted |
| 13 | [Design tokens as a parallel palette](0013-design-tokens-parallel-palette.md) | Accepted |
| 14 | [Remote vaults sync into a working copy](0014-remote-vault-working-copy.md) | Accepted; being built |

When a later change alters part of a decision without reversing it, the record's Status says so and its Consequences describe the change, with a link to the subsystem doc that holds the current behavior.

## Adding a decision

Copy the format of an existing record, take the next free number, and add a line to the index above. Record facts and lessons (things that are true about the code) in the matching subsystem doc's Pitfalls section instead; an ADR records a choice between alternatives.
