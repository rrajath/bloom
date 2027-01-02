# Architecture

Bloom is a single-module Android app (`:app`) organized into layered packages, plus a test-only `:macrobenchmark` module that ships nothing. The layers are held together by three invariants; almost every design choice in the codebase traces back to one of them:

1. **Files are the source of truth.** The `.org` files in the user's chosen folder are the only durable state. Anything Bloom stores elsewhere (the Room index, parse caches) must be derivable from the files by re-reading them. For a remote vault (WebDAV, experimental) that truth is the server's files, and the folder Bloom opens is a working copy of them ([ADR 0014](decisions/0014-remote-vault-working-copy.md)).
2. **Parsing is lossless.** An `OrgDocument` is a *view over* the raw text, not a replacement for it. Serializing a parsed document returns the original text unchanged. Edits are text splices, never re-renders of a model.
3. **External tools may touch the files at any time.** Syncthing, Emacs over SSH, a file manager, another client of a WebDAV server: Bloom detects changes by revision and never assumes it is the only writer.

## Layer map

```
┌──────────────────────────────────────────────────────────────┐
│ ui/            Compose screens · ViewModels · theme          │
│                (StateFlow in, user intents out)              │
├──────────────┬──────────────┬──────────────┬─────────────────┤
│ capture/     │ search/      │ sync/        │ settings/       │
│ templates,   │ query parse, │ engine,      │ DataStore       │
│ placeholders,│ match, rank, │ triggers,    │ preferences     │
│ insertion    │ snippets     │ conflicts    │                 │
├──────────────┴──────────────┼──────────────┴─────────────────┤
│ org/                        │ data/                          │
│ parser · mutations ·        │ Room index: a rebuildable      │
│ timestamps · line editing   │ cache over the vault           │
├─────────────────────────────┴────────────────────────────────┤
│ vault/    Vault facade → FileStore (SafFileStore | JvmFileStore)
└──────────────────────────────────────────────────────────────┘
```

Dependencies point downward only. `org/`, `capture/`, `search/`, and the `SyncEngine` are pure Kotlin with no Android imports, which is what makes the ~150-test JVM unit suite possible.

## Packages

Every top-level package under `app/src/main/java/com/rrajath/grove/`, in one line each. Packages with a detailed section below link to it.

- `org/`: the hand-written org-mode parser, mutations and timestamps. See [Org parser and mutations](subsystems/parser.md).
- `vault/`: the `Vault` facade, the write lock and undo over a `FileStore`. See [Storage](subsystems/storage.md).
- `sync/`: the sync engine, its triggers and conflict-copy detection. See [Sync](subsystems/sync.md).
- `data/`: the Room index, a rebuildable cache over the vault, plus favorites. See [Indexing](subsystems/indexing.md).
- `capture/`: capture templates, placeholders, insertion and share intake. See [Capture](subsystems/capture.md).
- `search/`: query parsing, matching, ranking and snippets. See [Search](subsystems/search.md).
- `widget/`: the home-screen Glance widgets. See [Home-screen widgets](subsystems/widgets.md).
- `clock/`: the running clock's service, notification and receivers. See [Clocking](subsystems/clocking.md).
- `reminders/`: alarms, notifications and the digest. See [Reminders](subsystems/reminders.md).
- `settings/`: DataStore preferences, import/export and the settings backup. See [Settings](subsystems/settings.md).
- `attach/`: org-attach: resolving a heading's attachment directory, copying and importing files, inserting links, and loading images. See [Attachments](subsystems/attachments.md).
- `dailies/`: daily notes: date-to-file resolution and the one-file open path. See [Dailies](subsystems/dailies.md).
- `linkednotes/`: the Linked Notes scope: which files and headings are nodes, and folder-relative paths. See [Linked Notes](subsystems/linked-notes.md).
- `ui/`: every screen, ViewModel and shared composable. See [UI](#ui-ui), [Editor and Read mode](subsystems/editor.md) and [App shell](subsystems/app-shell.md).
- `icon/`, `whatsnew/`, `debug/` and `ui/theme/`: small packages summarized below; `icon/` and `ui/theme/` are covered in [App shell](subsystems/app-shell.md).

**Launcher icon and notification appearance (`icon/`).** `AppIconManager` switches the launcher icon to match the theme by enabling one `activity-alias`, and `NotificationAppearance` ties the notification accent color to the same setting. See [Launcher icon sync](subsystems/app-shell.md#launcher-icon-sync) for why the switch waits for the app to go to the background, and why Android 16+ notifications can't follow it.

**What's New (`whatsnew/`).** `ChangelogParser` parses the repo's `CHANGELOG.md`, which the build bundles into the APK as an asset, so the What's New dialog and the Settings history page can't drift from the release notes. It is pure Kotlin, tested against the real file. `AppViewModel` compares each release's version code with the last one the user saw (`lastSeenChangelogBuild`) to decide what to show after an update.

**Test hooks (`debug/`).** `DebugTestVault` and `DebugTestAttachments` let Maestro flows and the macrobenchmarks start from a seeded vault, with no folder picker and no onboarding, driven by extras on `MainActivity`'s launch intent. Every entry point is a no-op unless `BuildConfig.TEST_HOOKS` is set, which is off in `release`, where R8 strips the code.

**Theme (`ui/theme/`).** `GroveColors` holds every design token for each theme, exposed to composables as `MaterialTheme.grove` next to the Material color scheme. `GroveTheme` applies the resolved theme, and `ThemeResolution.kt` resolves the stored selection against the phone's night mode (see [Theme mode](subsystems/app-shell.md#theme-mode)). The fonts are the IBM Plex families in `Type.kt`; every `Text` sets its font family explicitly, because a Material text role left unset falls back to Roboto. `ContentFontScale` scales note text by the user's text-size settings by overriding the density's font scale, so hardcoded `sp` sizes scale too.

## The org engine (`org/`)

`OrgParser.parse(text)` returns an `OrgDocument`: the verbatim text plus a flat, document-ordered list of `OrgHeadline`s, from which tree structure is computed rather than stored. `serialize()` returns the original text, and every edit (`OrgMutations`, `CaptureInserter`) splices lines into the raw text and re-parses, so lines outside the edit are kept byte for byte. `org/` has no Android dependencies. See [Org parser and mutations](subsystems/parser.md).

## The vault (`vault/`)

`FileStore` is a small suspend interface over a tree of vault-relative paths; `SafFileStore` implements it over a persisted SAF tree URI (with cached document ids, a direct single lookup on the device's own storage and truncating `"wt"` writes), `JvmFileStore` over `java.io` for tests, and `LineEndingFileStore` round-trips CRLF files. `Vault` is the facade the app uses: notebook listing, a revision-keyed parse cache, notebook and folder operations (delete is permanent), and the one vault-wide write lock every read-modify-write takes. A notebook's identity is its vault-relative path; a revision is `"mtime:size"`. See [Storage](subsystems/storage.md).

### Attachments (`attach/`)

org-attach support (experimental). Folders resolve like `org-attach-dir` (`:DIR:` inherited and ahead of `:ID:`), attachment content is skipped by every store walk, imports never leave a half-written file, folders follow their notes on move, refile and delete, and editing a `:DIR:` moves the files and rewrites their links. See [Attachments](subsystems/attachments.md).

## Sync (`sync/` + `data/`)

A vault is a local folder or, experimentally, a WebDAV server (`sync/remote/`). For a local folder, "sync" means **re-indexing**: Syncthing moves the bytes, and Bloom lists the vault, diffs each file's `"mtime:size"` revision against the index, and re-reads what changed. `SyncEngine` is the pure state machine; `SyncManager` wires its triggers (app foreground and background, a 10 s poll of a local folder in Continuous mode, a periodic `WorkManager` job), serializes passes, and resolves conflict copies under the vault write lock. There is no `FileObserver`. For a remote vault, `RemoteSync` also runs passes against the server, outside `SyncManager`'s mutex: `Reconciler` decides per file whether to download, upload, delete or raise a conflict in the on-device working copy, and `SyncManager` then indexes what changed ([ADR 0014](decisions/0014-remote-vault-working-copy.md)). See [Sync](subsystems/sync.md) for the pass, the triggers and conflict handling.

The index is Room (`data/`), a cache rebuilt from the files whenever it is lost or its schema changes. Each file's rows and their FTS5 mirror change together in one transaction, and code that writes from an index row re-finds its heading in a fresh read with `relocateHeadline`. See [Indexing](subsystems/indexing.md).

## Capture (`capture/`)

A `CaptureTemplate` names a target file and location (top or bottom, under a heading found by id or path, or a date tree) and the template text. `PlaceholderExpander` expands it, `CaptureInserter` splices the entry into the file, and `CaptureWriter.upsert` writes it under the vault write lock, replacing an autosaved draft only where its exact lines still are. The share sheet (`ShareReceiverActivity`) survives process death and never drops a share. See [Capture](subsystems/capture.md).

## Search (`search/`)

`QueryParser` turns the Orgzly-compatible syntax (see [search syntax](concepts/search-syntax.md)) into a `SearchQuery`. `FtsQuery` and `NoteCandidateQuery` narrow candidates in SQLite to a guaranteed superset, and `QueryMatcher` decides every match in Kotlin, so results equal a full scan. File-name matches, scopes and the `ad.N` agenda view are layered on top. See [Search](subsystems/search.md).

## Agenda (`ui/agenda/`)

`AgendaBuckets` is the pure day model: a planned heading sits on exactly one day (SCHEDULED, else DEADLINE), only a missed DEADLINE is overdue, a past SCHEDULED date carries over to today, and bare active timestamps are the exception that repeat across days. The Calendar tab deliberately uses its own pure engine (`ui/agenda/calendar/`), which shows what is written on each date and is shared with the calendar widgets. See [Agenda and calendar](subsystems/agenda.md).

## Home-screen widgets (`widget/`)

Glance widgets (Capture, Agenda, Clock and four calendar layouts) render outside the app's process. They collect their data flows inside the Glance composition so any index write redraws a live widget, write to the vault through the app's own locked write paths, keep per-widget state in Glance state, and stay under Glance's 500 view-id cap and the binder size limit by construction (guarded by `WidgetViewBudgetTest` and `WidgetByteBudgetTest`). Release builds need the `ActionCallback` keep rule in `app/proguard-rules.pro`. See [Home-screen widgets](subsystems/widgets.md).

## Clocking (`clock/` + `org/OrgClock.kt`)

Org's clocking, byte-compatible with Org 9.8. The running clock is whichever `CLOCK: [start]` line is open in the files, never a separate record. `OrgClock` reads clocks and totals, `OrgMutations` writes them, and `ClockService` is the single entry point for clock actions: one running clock per vault, switch and resolve prompts, and every write under the vault lock. See [Clocking](subsystems/clocking.md).

Write rules that apply to clocking and every other writer:

- **Write lock.** `ClockService` takes `Vault.withWriteLock` itself, so clock edits from the document screen skip the screen's own lock (`lockVault = false`): the lock isn't reentrant. See [Storage](subsystems/storage.md#the-write-lock).
- **Index rows can lag the file.** Agenda, Search and the agenda widget write from index rows, so they re-find the heading with `relocateHeadline` under the write lock and write nothing when it is gone. See [Indexing](subsystems/indexing.md#acting-on-an-index-row-relocateheadline).
- **Guarded undo.** Clock undo restores a file only while it still holds the clock action's text (`Vault.restoreUnchanged`). See [Storage](subsystems/storage.md#guarded-undo).
- **Capture drafts.** An autosaved draft is replaced by removing its exact lines first, and left alone if another writer moved them. See [Capture](subsystems/capture.md#writing-and-drafts).

## Reminders (`reminders/`)

A notification fires when a heading's SCHEDULED, DEADLINE or bare active timestamp arrives; whether it reads as a task or an event depends only on the heading's TODO keyword. The decisions (`ReminderPlanning`, `ReminderDiff`, `ReminderDigest`) are pure Kotlin; reconciliation hangs off per-file indexing, never cancels reminders after a failed pass, and notification actions write the file under the vault write lock. Date-only stamps feed a daily digest instead of pinging one by one. See [Reminders](subsystems/reminders.md).

## Settings (`settings/`)

Settings live in one Preferences DataStore behind `SettingsRepository`, read as the typed `GroveSettings`. Every user-facing setting travels through one JSON export format (`SettingsSerialization`), shared by manual Import/Export and the change-driven automatic backup; device-local state never does. Each settings row has a `SettingSpec`, the single source of its label for its page and for Settings search. See [Settings](subsystems/settings.md).

## UI (`ui/`)

Jetpack Compose throughout; no XML layouts and no WebViews in the UI (`capture/PageTitleFetcher.kt` loads a hidden one only to read a shared link's page title).

- **Navigation**: one `NavHost` over the route table in `ui/nav/Routes.kt`, `bloom://` deep links (with `grove://` as a permanent alias) that are consumed exactly once, `NoteRef` addressing of any heading in any file, `screen()` routes that ignore taps while animating, org-link following, and an activity that is never recreated by a configuration change. See [Navigation](subsystems/navigation.md).
- **Editor and Read mode**: editors scoped to a subtree, a region or a whole file, splicing back on save with a revision check; auto-save, including on backgrounding; a lazy Read mode renderer that shows the editor's unsaved buffer, so switching Read and Edit never writes. See [Editor and Read mode](subsystems/editor.md).
- **App shell**: `GroveApplication` as the composition root, `StateFlow` state collected with lifecycle, the Notebooks and Outline view models (with serialized document edits), theming and launcher icon sync, and the NEW feature dots. See [App shell](subsystems/app-shell.md).
- **Dailies**: one `Vault.open` per day and in-memory day switching. See [Dailies](subsystems/dailies.md).
- **Settings search**: every settings row has one `SettingSpec`, and search reveals and highlights the tagged row. See [Settings search](subsystems/settings.md#settings-search).

## Strings and translations

User-visible text lives in per-area `res/values/strings*.xml` files for translation on Hosted Weblate; ViewModels hand the UI `UiText`, and `NoHardcodedUiStringsTest` and `TranslationResourcesTest` guard the move away from Kotlin literals. See [Strings and translations](subsystems/app-shell.md#strings-and-translations).

## Threading

All file and database I/O is on `Dispatchers.IO` (the `FileStore` implementations switch internally); parsing and matching are cheap enough for default dispatchers; the UI thread only ever touches state flows. Sync runs are serialized behind a mutex and coalesced through `SyncCoalescer` so concurrent triggers can neither interleave nor pile up into repeated full passes.

## Testing

Tests are chosen by risk and placed at the cheapest layer that can see the failure: JVM unit tests for the pure core, Robolectric integration and screen tests on every push, device-only instrumented tests nightly, and Maestro flows for end-to-end journeys and the release smoke gate. Vault writes are covered by a byte-level invariant harness, a registry guard over every write call, and deterministic race tests. See [Testing](guides/testing.md); macrobenchmarks and baseline profiles are in [Performance](guides/performance.md), and the release gates in [Release](guides/release.md).
