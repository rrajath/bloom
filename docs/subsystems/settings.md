---
covers:
  - app/src/main/java/com/rrajath/grove/settings/
  - app/src/main/java/com/rrajath/grove/ui/screens/settings/
reviewed-at: 2f0230e9
---

# Settings

How settings are stored, read, exported, imported and backed up, and what a new settings row needs so it shows up in Settings search.

- [Persistence](#persistence)
  - [Reading settings](#reading-settings)
- [Import and export](#import-and-export)
  - [The format](#the-format)
  - [The contract](#the-contract)
- [Automatic backup](#automatic-backup)
- [Settings search](#settings-search)
  - [What a new settings row needs](#what-a-new-settings-row-needs)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Persistence

Settings live in one Preferences DataStore (`settings`), owned by `SettingsRepository`. `GroveSettings` (in `settings/SettingsRepository.kt`; the enums it uses are in `settings/Preferences.kt`) is the typed snapshot the rest of the app reads; `SettingsRepository` maps it to and from preference keys, falling back to a default for any key that is missing or holds an unknown enum value. Setters are `suspend` functions on the repository, called from `AppViewModel` (or a screen's ViewModel).

The vault is one of these settings: a JSON list under the `vaults` key, read as `GroveSettings.vaults` (see [Storage](storage.md#the-vault-setting)). `VaultConfigMigration` runs inside DataStore before the first read and turns the older single `vault_tree_uri` key into a vault with an ID. That older key is still written for a local vault, so rolling back to a build from before the list keeps the folder; if such a build then picks another folder, the migration takes it over and keeps the ID.

The Notebooks dock's side buttons are two enum settings (`notebooksDockLeft` / `notebooksDockRight`, `settings/DockAction.kt`), stored and exported by `DockAction.storageKey`; an unknown key falls back to that slot's default. Availability is never written back: `resolveDock` substitutes a default at display time, so a choice survives its feature being off for a while.

Capture templates, saved searches and favorites have their own stores (favorites in `data/FavoritesRepository.kt`), but they travel with settings in import, export and backup.

### Reading settings

ViewModels depend on `SettingsSource`, the read-only slice of the repository, so tests can pass a fake backed by a `MutableStateFlow`. It offers two reads:

- **`SettingsSource.settings`**: a hot flow shared by every collector (`replay = 1`, no seed). It emits nothing until the first DataStore read, which `AppViewModel` uses to gate its first load. Use it to observe.
- **`SettingsSource.current`**: a fresh read straight from DataStore. Use it whenever code acts on a value it, or the user, has just written (see [Pitfalls](#pitfalls)).

## Import and export

### The format

Manual Export and Import and the automatic backup share one format, `SettingsSerialization`: a pretty-printed JSON document (`SettingsExport`) with the settings plus optional sections for capture templates, favorites and saved searches (`BackupSection`). It carries a `version`, and the decoder ignores unknown keys, so a newer export still imports into an older build.

Import layers the file over the current settings (`SettingsSerialization.parse` with a `base`): a key missing from the file keeps today's default, and an unknown or out-of-range value falls back or is clamped. Retired keys are still read, so old exports keep their meaning (an export from before a setting was split, renamed or unified maps onto the new fields). The one deliberate exception is the pre-release Roam Features keys (`roamFeaturesEnabled` and its toggles, and the vault-relative Dailies location): they are not mapped, so such an export imports with Linked Notes Off and its folder and Dailies location not set (see [Linked Notes](linked-notes.md)). Manual Import and Restore both go through `AppViewModel`'s `importFromText`.

### The contract

- **Every user-facing setting is exported and imported.** Adding, changing or removing a setting means changing `SettingsExport` (its field, `SettingsExport.fromSettings` and `SettingsExport.applyTo`) in the same change, with a round-trip case in `SettingsSerializationTest`. Nothing enforces this automatically; it is a project convention in `CLAUDE.md`.
- **The Linked Notes Lookup sheet's Recent list and collapsed sections are not settings.** They live in their own DataStore (`linkednotes/LinkedNotesLookupStore.kt`), which `SettingsSerialization` never sees (see [Linked Notes](linked-notes.md#lookup-sheet)).
- **Device-local state never travels.** The vault list (local or remote), onboarding state, the automatic backup's own folder and status, the cached `.orgzlyignore` text and its migration flags, and per-device permission and provider flags are neither exported nor overwritten on import, so restoring on a new phone doesn't point it at a folder it can't open. `SettingsSerializationTest` pins each of these, and `OrgzlyIgnoreSettingsTest` pins the `.orgzlyignore` cache. A remote vault's address and login aren't in the settings at all (see [Storage](storage.md)).
- **Old exports stay importable.** When a field changes shape, keep reading the old key and add a test for an export from before the change.
- **A removed setting is just ignored on import.** The decoder skips unknown keys, so dropping a field (as the Dailies file name pattern and header were, when the first Dailies capture template took them over) needs no mapping, only a test that an export still carrying it imports.
- **Per-widget choices aren't settings.** A widget's saved view lives in its own Glance state (see [Home-screen widgets](widgets.md#per-widget-views)).

## Automatic backup

`settings/backup/` keeps `<app name>-settings.json` (`bloom-settings.json`) current in a folder the user picks.

- **Change-driven, not scheduled.** `AutoBackupManager` combines the source flows (settings, templates, favorites, saved searches), serializes off the main thread, drops identical text, debounces, and writes only when the SHA-256 differs from the last persisted hash. Idle cost is zero, status-field writes don't loop (they don't change the JSON), and a cold start rewrites nothing unless the state changed. A `Mutex` serializes the debounced write with `flush`, which runs when the app goes to the background, when backup is turned on, and when a folder is picked. While backup is off, the manager watches only settings.
- **Safe writes over SAF.** `SafBackupWriter` writes with mode `"wt"`. If a provider rejects that, it deletes, recreates and writes `"w"` on the fresh file, never bare `"w"` on an existing one, because some providers don't truncate. A provider that can't delete fails into the error status.
- **Permission grants.** `BackupFolderPermissions.releaseIfUnused` is the only caller of `releasePersistableUriPermission`: re-picking the folder releases the old grant unless it is the vault folder, since both share one grant keyed by URI.
- **No silent overwrite of an existing backup.** Picking a folder (or turning backup on with a remembered one) first compares any backup already there with what this device would write. If they differ, nothing is written until the user chooses Restore (import first; backups start only once the import is applied), Replace (a forced write) or Cancel, so a new device can't overwrite the backup it came to restore.
- **Status follows its folder.** Status writes carry the folder they were for and apply only while it is still the backup folder, so a slow write that finishes after a folder switch can't mark the new folder as backed up.
- **Repair.** At start, and when Settings › Backup finds the file missing, `AutoBackupManager.repairIfMissing` rewrites a deleted file that the hash check would otherwise skip. Finding the file also accepts a copy the provider renamed on create (`bloom-settings (1).json`), taking the most recently modified.

Restore (`AppViewModel.restoreAutoBackup`) reads the file and goes through the same import path as a manual Import.

## Settings search

Every settings row has one `SettingSpec` in `ui/screens/settings/SettingSpecs.kt`: an id, its owning `SettingsPageId`, label and description string resources, a kind, an `inline` flag and an optional `revealFallback`. The spec is the single source of the row's label, for its page and for search alike. [Reference: settings](../reference/settings.md) lists every spec by page.

- **Matching.** The Settings hub matches a query case-insensitively against each spec's label, description and page title (`ui/screens/settings/SettingsSearch.kt`). The query lives in the hub's saved state, so it survives opening a result and coming back. A row on the hub itself belongs to `SettingsPageId.ABOUT`: tapping its result clears the query and reveals the row on the hub.
- **Reveal.** A result navigates to `Routes.settingsPage` with the spec's id as `highlight`. Every anchored settings route takes that optional argument and provides it as `LocalSettingsHighlight`; `SettingsPageScaffold` scrolls the tagged row into view and plays the shared `playRevealHighlight` wash once per back-stack entry. A row hidden behind another setting reveals its `revealFallback` instead. The same route serves in-app links to a row, such as the Dailies not-set prompts' link (`dailiesLocationSettingsRoute`); a page reached from outside the NavHost registers its destination with `deepLink = true` and is opened through `DeepLinks.settingsPage`.
- **Inline results.** Plain toggles and segmented controls render their real control in the results, bound in `INLINE_BINDINGS` (`ui/screens/settings/SettingsSearchBindings.kt`) to the same `AppViewModel` setter the page uses. Anything with page-local side effects (permission prompts, fields that commit on dispose, pickers, the launcher-icon switch) is navigate-only.

### What a new settings row needs

1. A `SettingSpec` with label and description strings in `res/values/strings_*.xml`.
2. The row tagged on its page with `Modifier.settingAnchor(spec)`, or built with the `ToggleRow` and `SettingsRow` overloads that take a spec.
3. If the spec is `inline`, a binding in `INLINE_BINDINGS`.
4. Export and import support (see [The contract](#the-contract)).

`SettingSpecCoverageRobolectricTest` renders every page and fails when a spec has no tagged row, and `SettingSpecsTest` checks that inline specs and bindings match.

## Invariants

- **One store, one typed snapshot.** Code reads `GroveSettings`, never raw preference keys.
- **Settings and import/export change together,** and device-local state stays out of both.
- **The backup never overwrites a different backup without asking.**
- **Every settings row has exactly one `SettingSpec`,** and it is the row's only label source.

## Pitfalls

- **The shared `settings` flow can replay a stale value right after an edit.** Code that writes a setting and then acts on it (or reacts to a user's edit) must read `SettingsSource.current`, not `settings.first()`, or it acts on the previous value.
- **Don't share the app's DataStore singleton in tests.** A `preferencesDataStore` delegate is process-wide, and a leaked coroutine from one test can wedge it for the next, which showed up only on CI. Tests inject an `IsolatedPreferencesDataStore`. `TestGroveApplication` does the same for the app's own `settingsRepository` and cancels `appScope` after each test.
- **A settings row added without a spec, anchor or export field** passes review easily and fails later: the coverage test catches a missing anchor, but nothing catches a missing export field.

## Related

- [Reference: settings](../reference/settings.md): every settings row, generated from `SettingSpecs.kt`.
- [Home-screen widgets](widgets.md): settings the widgets read, and per-widget state that isn't a setting.
