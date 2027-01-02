# Subsystems

One doc per subsystem: how it works, the invariants it keeps, and its pitfalls. Each doc starts with `covers:` and `reviewed-at:` front matter (see [Keeping docs current](../README.md#keeping-docs-current)).

- [Index](#index)

## Index

- [Sync](sync.md): the re-indexing pass, its triggers, remote (WebDAV) vault sync, and conflict detection and resolution.
- [Indexing](indexing.md): the rebuildable Room index, its FTS5 mirror, batched writes, and `relocateHeadline` for writes that start from an index row.
- [Home-screen widgets](widgets.md): Glance data flow, widget writes, per-widget state, the view and byte budgets, and release-only pitfalls.
- [Settings](settings.md): persistence, the import/export contract, the automatic backup, and what a new settings row needs for Settings search.
- [Org parser and mutations](parser.md): the lossless document model, splice-based mutations, timestamps, locale and org IDs.
- [Reminders](reminders.md): alarms and notifications from timestamps, reconciliation, the daily digest, and headless notification actions.
- [Storage](storage.md): `FileStore` and SAF, the `Vault` facade, notebook identity, storage providers, the write lock and guarded undo.
- [Navigation](navigation.md): routes, `NoteRef`, deep links consumed once, transition tap gating, org-link following, and configuration changes.
- [Capture](capture.md): templates and targets, the capture pipeline, drafts, and share intake.
- [Search](search.md): parsing, superset narrowing in SQLite, matching in Kotlin, scopes, file-name matches and the agenda view.
- [Agenda and calendar](agenda.md): the one-day-per-heading model, Emacs agenda rules, Agenda writes, and the Calendar tab's own engine.
- [Clocking](clocking.md): Org-compatible clock reads and writes, `ClockService`, live surfaces, notification and widget.
- [Attachments](attachments.md): org-attach folder resolution, imports, folders following notes, `:DIR:` edits, and rendering.
- [Dailies](dailies.md): date-to-file resolution, the listing-free open path, in-memory day switching, and new-day seeding.
- [Linked Notes](linked-notes.md): the folder scope, the node rule and its exclusions, `ROAM_EXCLUDE` in the index, and the missing-folder check.
- [Editor and Read mode](editor.md): subtree, region and whole-file editors, saving and auto-save, the Read mode renderer, the pending buffer, and org tables.
- [App shell](app-shell.md): composition root and state, Notebooks and Outline view models, theme and icon, the Roam gate, strings, and NEW dots.

More docs land here one at a time.
