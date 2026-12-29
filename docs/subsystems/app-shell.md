---
covers:
  - app/src/main/java/com/rrajath/grove/ui/vault/
  - app/src/main/java/com/rrajath/grove/ui/util/
  - app/src/main/java/com/rrajath/grove/ui/newbadge/
  - app/src/main/java/com/rrajath/grove/ui/theme/
  - app/src/main/java/com/rrajath/grove/icon/
reviewed-at: 2f0230e9
---

# App shell

What every screen shares: the composition root and how state reaches the UI, the Notebooks and Outline view models, theming and the launcher icon, user-visible strings, and the NEW feature dots.

- [Composition root and state](#composition-root-and-state)
  - [Compose stability](#compose-stability)
- [Notebooks and Outline](#notebooks-and-outline)
  - [Document edits are serialized](#document-edits-are-serialized)
  - [Linked References loading](#linked-references-loading)
- [Theme](#theme)
  - [Theme mode](#theme-mode)
  - [Redrawing other surfaces](#redrawing-other-surfaces)
  - [Launcher icon sync](#launcher-icon-sync)
- [Strings and translations](#strings-and-translations)
- [NEW feature dots](#new-feature-dots)
- [UI utilities](#ui-utilities)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Composition root and state

`GroveApplication` is the composition root: manual dependency injection, with app-scoped singletons wired together by flows. Changing the vault folder swaps the `FileStore`, which re-attaches the sync engine; changing the todo keywords clears and rebuilds the index.

ViewModels expose `StateFlow`s assembled with `combine` from the vault, the Room index, the sync manager and settings. Screens collect with `collectAsStateWithLifecycle()`, so collection (and the upstream combine work) pauses while the app is in the background. Fast-ticking inputs, such as per-file sync progress, are combined downstream of the expensive list mapping and sorting, which sits behind `distinctUntilChanged`.

### Compose stability

The list-bearing UI state classes (`SearchUiState`, `AgendaUiState`, `EditorUiState` and their nested holders) use `kotlinx.collections.immutable` `ImmutableList` fields rather than plain `List`, and small value holders are `@Immutable`, so a screen re-collecting an unchanged state can skip recomposition. Domain value types the compiler can't verify (`OrgKeywords`, `OrgTimestamp`, `ArchiveTarget`, `java.time` types) are declared stable in `app/compose_stability.conf`.

## Notebooks and Outline

`ui/vault/` holds the view models behind the Notebooks list and a notebook's Outline, plus their pure helpers:

- `NotebooksViewModel` and `ui/vault/NotebookTree.kt`: the Notebooks screen's folder tree, built as a pure model from the flat list of vault-relative paths. A folder holding more `.org` files than `FOLDER_DRILL_THRESHOLD` opens a drill-down view instead of expanding in place (a debug-only in-memory override lives in `ui/vault/FolderDrillThreshold.kt`), with a breadcrumb (`ui/vault/BreadcrumbLabel.kt`). `NotebooksViewModel.syncState` is apart from the screen's `state` because it changes once per synced file: only the sync icon and the progress bar collect it.
- The Notebooks dock (`NotebooksDock` in `ui/screens/NotebooksScreen.kt`): Capture is fixed in the middle; the two side slots are `DockAction`s from Settings › Notebooks, passed in already resolved by `resolveDock` (`settings/DockAction.kt`) against `LinkedNotesFeatures`, so an unavailable saved choice shows its slot default without the setting changing. `NotebooksScreen` handles New notebook (it needs `drillDir`) and Linked Notes Lookup (the sheet is the screen's) itself and forwards Search, Agenda and Dailies to `GroveApp`.
- `LinkedNotesLookupViewModel` and `ui/vault/LinkedNotesLookup.kt`: the Linked Notes Lookup sheet (see [Linked Notes](linked-notes.md#lookup-sheet)).
- `DocumentViewModel`: one open notebook's Outline and Read mode, including the pending buffer (see [Editor and Read mode](editor.md#the-pending-buffer)) and every structural edit.
- `ui/vault/BulkMetadata.kt`: what the metadata sheet shows for several headings at once (shared values only).
- `ui/vault/RefileSearch.kt`: the refile picker's vault-wide file and heading index, built from the Room index alone and shared with the link picker through `HeadingOutlineCache`.
- `ui/vault/ProviderWarning.kt`: names the app serving a SAF folder for the warning on cloud-app folders (see [Storage providers](storage.md#storage-providers)).
- `ConflictViewModel` and `SyncLogViewModel` in `ui/vault/SyncViewModels.kt`: the conflict picker and sync log screens (see [Sync](sync.md)). `ui/vault/ConflictDiff.kt` compares the two texts, off Main; the editor's Compare uses it too, and opens before the diff is ready.

### Document edits are serialized

Every `DocumentViewModel` edit (outline moves and bulk commands, metadata-sheet edits, checkbox taps, refile, undo) runs through `mutate`, which takes one `Mutex` and reads the live document inside it. A second tap that lands while the first edit is still computing builds on that edit's result instead of the same stale base.

Lines a command captured at tap time (the selection, a heading, a checklist line) are carried forward through every edit published in between: each step's own line remap when it has one (`applyToEach`, `editEach`), else a `LineDiff` of the two versions. `load` takes the same lock, so when a sync replaced the file meanwhile, a queued edit is dropped with a toast rather than saved over the synced text. Bulk section-local edits (`OrgMutations.editEach`: state, priority, tags, dates, note, ID) run each heading's edit on a small document holding just its section and splice the results, so the whole batch costs one full parse.

### Linked References loading

`DocumentViewModel` and `EditorViewModel` share one `LinkedReferencesLoader`, which cancels the previous load on each call and builds breadcrumbs only for files with hits (`IndexDao.headingOutlinesFor`). Screens key the load on the target's file, line, node key and title, not the parsed document, so edits don't rescan; whole-file views skip files that aren't linked-notes nodes (`LinkedNotesScope.nodeKey`), where the bar is hidden. The loader limits its result to the scope it is given (`scopeLinkedReferences`, see `docs/subsystems/linked-notes.md`).

## Theme

The design-token palette lives in `GroveColors` (light and dark), exposed as `MaterialTheme.grove` alongside the Material color scheme, including the org syntax tokens and the heading-star color cycle. The design system itself is documented outside this repo's tracked docs. The "Grove Light" and "Grove Dark" theme names predate the Bloom rename and keep their names.

### Theme mode

`GroveSettings.themeSelection` stores a `ThemeMode` (Light, Dark or System) plus one light and one dark `ThemePreference`; a retired single-theme key is read only to migrate older installs, which keep their look. Nothing stores "the current theme": every consumer resolves the selection against the phone's night bit.

- Compose calls `resolveForSystem()` (`isSystemInDarkTheme()`), which recomposes in place on a `uiMode` change.
- App-scope flows (notification tint, launcher shortcuts) combine settings with `GroveApplication.systemNightMode`, a `StateFlow` updated from `onConfigurationChanged`.
- Below API 29 there is no system dark theme: the System option is hidden and a stored System resolves as Light (`ui/theme/ThemeResolution.kt`).

### Redrawing other surfaces

`MainActivity` handles night mode, locale and layout direction changes itself, so only the app's own screens follow them live. `onConfigurationChanged` compares a `SurfaceConfig` (night bit, locales, RTL) with what the widgets and the clock and quick-capture notifications were last drawn with, and redraws all of them when it changes.

The Agenda widget resolves the theme itself from `systemNightMode` rather than using Glance day/night `ColorProvider`s: on API 31+ those become RemoteViews night colors chosen by the launcher, which on device kept showing night colors after the phone switched to light. A switch while the process is dead is picked up by the widget's periodic update (see [Home-screen widgets](widgets.md)).

### Launcher icon sync

"Sync App Icon with Theme" (Settings › Appearance) swaps the launcher icon by enabling exactly one `activity-alias` in `AndroidManifest.xml` (`.IconDefault` or one `.Icon<Theme>` per `ThemePreference`) and disabling the rest (`AppIconManager`). Switching the enabled alias closes the app's task, so `GroveApp` defers `AppIconManager.applyIcon` to an `ON_STOP` observer: the swap happens out of sight when the app goes to the background (hence the "restart the app" toast on enable). In System mode the icon therefore trails the phone until the user leaves the app. The alias `ComponentName`s are built from the fixed manifest package (`com.rrajath.grove`), not `context.packageName`, since the debug build's application id suffix would otherwise produce class names that don't exist. The drawer header logo (`BrandMark`) follows the same toggle.

Notifications don't follow the toggle, and can't be made to. `NotificationAppearance.markColor` feeds `setColor`, which older shades tint the small icon with, and `retintActive` repaints notifications already in the shade when the theme changes (a notification's color is fixed at post time). But Android 16+ renders the app's icon in the shade, resolved from the manifest's `<application android:icon>`; the enabled alias, `setColor` and an overridden app-info extra were all ignored when measured. There is no app-side lever short of shipping a different manifest icon.

## Strings and translations

User-visible text lives in `res/values/strings*.xml`, one file per feature area, so it can be translated on Hosted Weblate. Some UI text is still hardcoded in Kotlin and is being moved over area by area.

- `res/resources.properties` and `androidResources.generateLocaleConfig` generate `android:localeConfig` from the `values-xx` folders, so Android 13+ lists Bloom under App languages. There is no in-app language picker.
- `ui/util/UiText.kt`: text a ViewModel hands to the UI (`Res`, `Plural` or `Raw`), resolved with `asString()` in a composable or `resolve(context)` elsewhere. `ui/util/UiUppercase.kt` uppercases section labels with the UI language's rules, so translators never write capitals.
- `NoHardcodedUiStringsTest`: a ratchet over prose-like Kotlin literals per file, checked against `app/src/test/resources/hardcoded-strings-baseline.txt`. Literals that must never be translated (org syntax written to disk, sync log lines, the bug-report body, debug tooling) carry an `// i18n: <why>` comment, or sit between `// i18n-begin:` and `// i18n-end`.
- `TranslationResourcesTest`: every `values-xx` file parses, has only keys English has, keeps English's placeholders and adds no URLs; English strings with two or more placeholders must number them.
- Lint: `MissingTranslation` is informational (partial languages are expected); format-string, plural and extra-key issues are errors.
- Debug builds enable the `en-XA` and `ar-XB` pseudolocales for spotting hardcoded text and RTL problems.

The app was renamed from Grove to Bloom; user-visible text takes the name from `R.string.app_name` (`NoHardcodedAppNameTest` enforces this), while code identifiers keep the old name.

## NEW feature dots

`ui/newbadge/` is a small config-driven framework for pointing returning users at a newly shipped feature.

- **Registry.** Each feature is one `NewFeature(id, since, anchors, destination)` in `NEW_FEATURES` (`ui/newbadge/NewFeatures.kt`): `since` is the `versionCode` it shipped in, `anchors` are keys for every navigational element that should carry a dot, and `destination` is the one whose viewing retires it.
- **Active set.** `NewBadgeState.from` derives it from settings: a feature is active when a baseline is recorded, `since` is newer than the baseline, and the id isn't in `seenNewFeatures`. The baseline (`GroveSettings.newBadgeBaseline`) is seeded once, from the last changelog build seen or else the current build, so a fresh install shows nothing while an update dots anything newer.
- **Drawing.** State reaches the UI through `LocalNewBadges`. A call site renders `NewDot(anchorKey)` (an accent dot beside a label) or wraps an icon glyph in `NewDotBadge(anchorKey)` (the same dot, corner-mounted); a feature inside a menu also lists the menu glyph's anchor so that glyph is dotted too.
- **Retiring.** The destination adds `MarkNewFeatureSeen(anchorKey)`, which records the feature as seen when that screen leaves composition (so a dot on the destination itself stays for the whole visit), clearing the whole trail at once.

The baseline and seen set are device-specific and excluded from settings export. Debug builds expose Settings › Developer › Reset New badges.

## UI utilities

`ui/util/` holds small shared helpers: `UiText` and uppercasing (above), plural formatting, RTL-aware arrow glyphs (`ui/util/DirectionGlyphs.kt`), org tag text, the mark-done snackbar text, and savers (`ui/util/Savers.kt`) for state that must survive navigation and process death (such as the set of collapsed headings).

## Invariants

- **Nothing stores the current theme.** Every consumer resolves the selection against the night bit.
- **Every `DocumentViewModel` edit is serialized** and builds on the live document, never a stale one.
- **User-visible text comes from string resources,** and the app name only from `R.string.app_name`.

## Pitfalls

- **Switch launcher aliases only at `ON_STOP`,** and build the `ComponentName` from the manifest package, not the application id.
- **Don't use Glance day/night color providers** for widget theming; resolve the theme in the app.
- **Hardcoded literals move the `NoHardcodedUiStringsTest` baseline.** Extract the string, or mark literal text with an `// i18n:` comment.
- **A new shipped feature needs a `NEW_FEATURES` entry,** with every anchor on the path to it.

## Related

- [Editor and Read mode](editor.md): the pending buffer `DocumentViewModel` renders.
- [Settings](settings.md): where theme, icon and Linked Notes settings are stored and exported.
- [Navigation](navigation.md): the routes and the activity's configuration handling.
- [Home-screen widgets](widgets.md): how widgets redraw on theme and locale changes.
