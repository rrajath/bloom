# Bloom technical docs

How Bloom works inside: the architecture, the concepts the code is built on, each subsystem's invariants and pitfalls, the decisions behind them, and how-to guides for contributors. User-facing docs live in `docs-site/` instead.

- [Layout](#layout)
- [Index](#index)
  - [Overview](#overview)
  - [Concepts](#concepts)
  - [Subsystems](#subsystems)
  - [Decisions](#decisions)
  - [Guides](#guides)
  - [Reference (generated)](#reference-generated)
- [Keeping docs current](#keeping-docs-current)
  - [Front matter: covers and reviewed-at](#front-matter-covers-and-reviewed-at)
  - [The /update-tech-docs command](#the-update-tech-docs-command)
  - [What CI checks](#what-ci-checks)
- [Writing rules](#writing-rules)
- [Overview-only packages](#overview-only-packages)

## Layout

| Folder | What goes there |
|---|---|
| [`docs/architecture.md`](architecture.md) | One-page overview: layers, invariants, data flow, and a paragraph per package |
| [`docs/concepts/`](concepts/) | Ideas that cut across packages (the write lock, tasks vs events, terminology, search syntax) |
| [`docs/subsystems/`](subsystems/README.md) | One doc per subsystem: how it works, its invariants, and its pitfalls |
| [`docs/decisions/`](decisions/README.md) | Architecture decision records (ADRs): why things are the way they are |
| [`docs/guides/`](guides/README.md) | How-to guides: testing, releasing, performance, on-device debugging |
| [`docs/reference/`](reference/) | Generated tables (routes, settings, vault write paths). Never edit by hand |

## Index

### Overview

- [Architecture](architecture.md): layers, invariants, threading, and where each package fits.

### Concepts

- [Terminology](concepts/terminology.md): glossary of org-mode and Bloom-specific terms.
- [Tasks and events](concepts/tasks-and-events.md): which headings are tasks, which are events, and how each surface completes them.
- [Write lock](concepts/write-lock.md): how concurrent edits to `.org` files are kept from overwriting each other.
- [Search syntax](concepts/search-syntax.md): the Orgzly-compatible search query language.

### Subsystems

See [subsystems/README.md](subsystems/README.md).

### Decisions

See [decisions/README.md](decisions/README.md).

### Guides

See [guides/README.md](guides/README.md).

### Reference (generated)

- [Routes](reference/routes.md): every navigation route in `ui/nav/Routes.kt`.
- [Settings](reference/settings.md): every searchable setting, grouped by page.
- [Vault write paths](reference/write-paths.md): every file that writes to the vault, from `WritePathRegistry`.

## Keeping docs current

Docs are kept current at two points, never per commit:

1. **When a change is planned.** A planned change that alters behavior a doc describes includes a task to update that doc, the same way changelog and docs-site tasks are planned.
2. **On a periodic or ad hoc sync run** of `/update-tech-docs`, described below.

Between those points a doc can be behind the code. If you find a doc that is wrong, fix it in the same change.

### Front matter: covers and reviewed-at

Every subsystem doc starts with YAML front matter. Concept and guide docs may have it too; ADRs normally don't, because they record a decision at a point in time.

```yaml
---
covers:
  - app/src/main/java/com/rrajath/grove/sync/
reviewed-at: 3df798ac
---
```

- `covers:` lists the repo paths (directories end in `/`) that the doc describes.
- `reviewed-at:` is the commit on `main` (as pushed to `origin`) that the doc was last checked against. Never use a local, unpushed commit: jj rewrites those, so the hash can disappear.

### The /update-tech-docs command

A Claude Code command that lives in the maintainer's local, gitignored .claude folder. For each doc (or only the docs you name), it:

1. finds the `main` commits since `reviewed-at:` that touch the doc's `covers:` paths, and skips the doc if there are none;
2. reviews only that diff and edits the doc where it no longer matches the code;
3. advances `reviewed-at:`, whether or not the doc changed;
4. regenerates `docs/reference/` and runs `DocReferencesTest`;
5. reports what changed, what it couldn't verify, and which packages no doc covers, and then stops. It never commits.

Without the command, do the same by hand: read `jj diff --from <reviewed-at> --to main@origin <covers paths>`, update the doc, and set `reviewed-at:` to `main@origin`.

### What CI checks

`DocReferencesTest` runs in the normal unit test suite and fails when:

- a backticked path or code symbol in `docs/` or `CLAUDE.md` no longer exists (add `<!-- docs-ref: ignore -->` to a line that names removed code on purpose);
- a top-level package has no row in the `CLAUDE.md` "Where things live" table, or a row names a missing package;
- `CLAUDE.md` `@`-imports a doc.

It doesn't check that a doc is current, or that `docs/reference/` matches the code. Regenerate the reference files with:

```bash
UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun
```

## Writing rules

- State invariants and the reasons for them. Avoid counts, line numbers, and exhaustive lists, which go stale.
- Name code as backticked paths (`sync/SyncEngine.kt`) or symbols (`Vault.withWriteLock`), so `DocReferencesTest` can check them. Paths may be short, relative to `app/src/main/java/com/rrajath/grove/`.
- Keep a table of contents at the top of each doc.
- No em dashes.

## Overview-only packages

These packages are small enough that the [architecture overview](architecture.md#packages) describes them in a paragraph, and they get no subsystem doc. `/update-tech-docs` doesn't report them as uncovered.

- `icon/`
- `whatsnew/`
- `debug/`
- `ui/theme/`
