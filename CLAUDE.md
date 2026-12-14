# CLAUDE.md

Guidance for Claude Code when working in this repository (Bloom, a native Android org-mode app).

## Commands

```bash
# Build
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew bundleRelease                             # release AAB

# Version (single source of truth: gradle.properties `versionName`)
./gradlew -q printVersionName
./gradlew -q printVersionCode

# Unit tests
./gradlew test
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests "com.rrajath.grove.SomeTest"
./gradlew test -Pgrove.slowTests=true                 # includes opt-in slow tests (e.g. 2k cold re-index; release.sh runs this)

# Component screenshot tests (Roborazzi over Robolectric; goldens in app/src/test/snapshots/images/)
./gradlew :app:verifyRoborazziDebug
./gradlew :app:compareRoborazziDebug
./gradlew :app:recordRoborazziDebug

# Mutation testing on org/ (PITest, on-demand; report in app/build/reports/pitest-org/)
./gradlew :app:pitestOrg

# Write-path registry guard (fails when a file gains/loses a vault write call without a WritePathRegistry update)
./gradlew testDebugUnitTest --tests "*WritePathRegistryTest"

# Widget view budget (fails when a home-screen widget inflates more views than app/src/test/resources/widget-view-budget.txt allows)
./gradlew testDebugUnitTest --tests "*WidgetViewBudgetTest"
UPDATE_WIDGET_VIEW_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetViewBudgetTest" --rerun   # regenerate after an intended change

# Widget byte budget (fails when a widget's RemoteViews parcel passes app/src/test/resources/widget-byte-budget.txt, or a calendar widget's busiest month passes 512 KB)
./gradlew testDebugUnitTest --tests "*WidgetByteBudgetTest"
UPDATE_WIDGET_BYTE_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetByteBudgetTest" --rerun   # regenerate after an intended change

# Instrumented tests (needs connected device/emulator; Espresso + Compose UI test). Robolectric integration tests run under `./gradlew test`, not here.
./gradlew connectedAndroidTest

# Maestro E2E & release gates (emulator only; physical devices are refused)
scripts/release-smoke.sh                                      # SMOKE_SERIAL=emulator-NNNN or SMOKE_AVD=<avd> optional
MAESTRO_SERIAL=emulator-5554 .maestro/scripts/run-targeted-journeys.sh  # M6 share-sheet, external-edit, reminder clock-in
scripts/release.sh <version> [--skip-device-smoke]            # unit+slow tests, baseline profile check, smoke gate, version bump + tag

# Performance: Macrobenchmark + Baseline Profile (needs a device/emulator)
./gradlew :app:generateBaselineProfile                        # writes app/src/release/generated/baselineProfiles/
./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest

# Widget tap latency (by hand, never CI): ripple-to-redraw ms per tap + median, from screenrecord frames.
# Emulator only (physical devices are refused); needs ffmpeg + python3. Reference AVD: Pixel_9_Widgets.
# Measure a debug-key-signed release installed with `adb install -r` over com.rrajath.grove (keeps the placed widgets); see --help.
scripts/widget-tap-latency.sh --preset month-agenda --mode warm --runs 5   # or --mode idle (65 s per run), or --tap X,Y --region L,T,R,B

# Roam scale-test vaults (500/2k/5k/10k org-roam files + manifest of probe notes) in internal/perf-vaults/
scripts/gen-roam-perf-vault.py [--scale 2k | --count N] [--push]
scripts/perf-benchmark.sh --roam-scale 2k   # Roam macrobenchmarks (Backlinks, search, suggestions) on that vault, pushed for you

# Lint
./gradlew lint
./gradlew lintDebug

# Tech docs guard (runs in CI): fails when docs/ or CLAUDE.md name a missing path or symbol,
# a top-level package has no "Where things live" row, or CLAUDE.md @-imports a doc
./gradlew testDebugUnitTest --tests "*DocReferencesTest"
# Regenerate docs/reference/ (routes, settings, vault write paths); opt-in, never a CI gate
UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun
# Bring docs in line with code changed since each doc's reviewed-at commit (Claude Code command, not shell):
#   /update-tech-docs [docs/path.md ...]
```

Docs site (`docs-site/`) is a separate Astro/Starlight project with its own `package.json` and its own CLAUDE.md; run `npm run dev` / `build` / `deploy` from inside `docs-site/`, not from the root.

## Project Overview

Bloom is a native Android org-mode note-taking app for Emacs org-mode users. `.org` files on disk are the sole source of truth, never a database. Todo keywords, tags, priorities, schedule/deadline + repeaters, refiling, capture templates, agenda, and full-text search are all built on a hand-written org parser (no external org-mode library is used).

The app was renamed from Grove to Bloom in 1.11.0. Code identifiers (`com.rrajath.grove`, `Grove*` classes, the `grove://` deep-link alias, persisted names like `grove-index.db`) intentionally keep the old name; user-visible text must come from `R.string.app_name` (`NoHardcodedAppNameTest` enforces this). The "Grove Light" / "Grove Dark" theme names are theme names and stay.

**Reference docs** (check before assuming; these are the source of truth, not this file):
- `internal-docs/prd-android-orgmode-app.md`: full PRD (gitignored, local only)
- `internal-docs/DESIGN_SYSTEM.md`: design tokens, typography, component specs. Read before touching any UI element; don't invent colors/spacing it doesn't cover; ask instead.
- `docs/architecture.md`: architecture writeup (tracked, kept current)
- `gradle/libs.versions.toml` / `app/build.gradle.kts`: exact stack versions; don't trust a hardcoded version number in this file, check there instead

## Architecture

### Layers
**Data**: `.org` files in the vault directory are the sole source of truth. Room (`data/GroveDatabase.kt`) is a rebuildable index only (notes table, FTS-backed search cache, sync log, reminders); never treat it as authoritative.

**Sync** (`sync/`, `vault/`): `WorkManager` for periodic/boot sync, a 10 s poll and foreground `Service` when Continuous mode is active. There is no `FileObserver`: outside changes are found only by listing the vault in a sync pass. All I/O on `Dispatchers.IO`. State machine: Idle → Checking → Pulling → Merging → Pushing → Done/Conflict/Error. **Only the Local Directory backend (SAF, pairs with Syncthing) is implemented.** WebDAV/Dropbox are unbuilt v2 ideas mentioned only in a doc comment; don't assume they work.

**UI**: Jetpack Compose only, no XML layouts. `ModalNavigationDrawer`/`ModalBottomSheet` (M3) for drawer/capture picker. ViewModels + `StateFlow`. Dark mode follows system with manual override. `NavHost` lives in `ui/GroveApp.kt`; the route table is `ui/nav/Routes.kt`; treat that file as the source of truth for routes, not any list here (it grows with almost every feature).

### Where things live (`app/src/main/java/com/rrajath/grove/`)

| Path | What's there |
|---|---|
| `org/` | Hand-written org-mode parser: tokenizer, blocks, tables, timestamps, mutations (`OrgParser.kt`, `OrgTable.kt`) |
| `sync/` | Sync engine/state machine, scheduling and Syncthing conflict-copy detection (`SyncEngine.kt`, `SyncManager.kt`, `SyncConflicts.kt`) |
| `vault/` | Filesystem abstraction over the vault: `FileStore` interface, `JvmFileStore`, `SafFileStore` (SAF); `Vault` (write lock, undo) |
| `capture/` | Share-sheet intake, capture templates (`ShareReceiverActivity.kt`, `TemplatesRepository.kt`) |
| `reminders/` | Alarms, notifications, digest scheduling, boot rescheduling |
| `search/` | Full-text/query search over the note index |
| `attach/` | org-attach: attachment directories, copy/import, insertion, image loading (`AttachmentCopyManager.kt`, `AttachDirResolver.kt`) |
| `clock/` | Clocking: the running-clock service, notification, receivers (`ClockService.kt`, `ClockNotification.kt`) |
| `dailies/` | Daily notes: lookup and creation (`DailiesRepository.kt`, `DailyNoteLookup.kt`) |
| `debug/` | Debug-build test vault and attachment seeding (`DebugTestVault.kt`) |
| `data/` | Room database: all entities/DAOs (`GroveDatabase.kt`) |
| `settings/` | Preferences persistence/serialization |
| `widget/` | Home-screen Glance widgets (`LedgerWidget.kt`, `CaptureWidget.kt`) |
| `icon/`, `whatsnew/` | App icon/notification appearance; changelog parsing for the What's New dialog |
| `ui/nav/` | Route table + nav transitions: **source of truth for routes** |
| `ui/screens/` | Top-level screens (largest UI dir) |
| `ui/screens/settings/` | Individual settings sub-screens (~10) |
| `ui/editor/` | Org text editor (syntax highlight, toolbar) |
| `ui/components/` | Shared composables |
| `ui/capture/`, `ui/search/`, `ui/vault/`, `ui/agenda/`, `ui/reminders/`, `ui/newbadge/`, `ui/theme/` | Feature-scoped screens/viewmodels |

When a feature isn't in this table, grep inside the closest matching package before searching the whole tree.

## Editor Implementation Notes
- Edit mode: `BasicTextField` + `OrgSyntaxHighlight` (an `OutputTransformation`) tokenizes org lines and applies `SpanStyle` per syntax token.
- Read mode: a custom `AnnotatedString`/composable renderer maps the org AST to `Text`/`Column` etc.; no `WebView`.
- Org tables in Read mode: `OrgTableView` (`ui/components/OrgTableView.kt`) + `parseOrgTable` (`org/OrgTable.kt`): pinned bold header row, shared horizontal scroll, height-capped scrolling body. Edit mode still shows raw `| a | b |` text. Cell-level inline markup and column alignment are unimplemented.

## Conventions
- After making code changes the user asked for, commit them (via `jj`, per the global VCS convention) before ending the turn; don't leave uncommitted changes sitting around unless the user says otherwise.
- Settings pages and the Import/Export Settings workflow must be updated together: any add/change/delete in Settings needs a matching change to import/export.
- After every commit, add a short (1-2 sentence) entry to `CHANGELOG.md` under `[Unreleased]` under the right subheading: Added/Changed/Fixed - only if that change is user-facing (so, don't include changes about tests being updated, or code being refactored). The changelog description MUST NOT exceed 20 words. `scripts/release.sh <version>` archives that section, bumps `versionName`, and tags the release commit; CI never edits CHANGELOG.md (it's bundled into the APK, so F-Droid's reproducible build needs the tagged commit to match).
- **Testing a change** (the general rules live in the global instructions; these are Grove's specifics):
  - Writes a vault file: take `Vault.withWriteLock`, re-read the file under it, add a `WritePaths` harness entry, register the file in `WritePathRegistry` (`WritePathRegistryTest` fails otherwise), and pair it with the nearest other writer in `testing/race/`.
  - Acts on an index row (`fileName`, `lineIndex`): resolve it with `relocateHeadline` and test a file that changed underneath it.
  - Holds live state: add a process-death test (a fresh ViewModel over the same store) and a first-state cold-start test in `testing/lifecycle/`.
  - Reflection, serialization, ICU regex or SAF: the release smoke gate or a device test, not only a JVM test.
  - Changes a design-system component: re-record its Roborazzi plate. Changes the parser: add golden cases and run `:app:pitestOrg`.
- **Preview soak rule:** features that hold live state or touch more than one surface (screen, widget, notification, share sheet) must ship behind a preview build/tag and run on the maintainer's own device for at least 7 days before cutting a public release tag.
- When a user-facing feature is added, changed, or removed, update its page under `docs-site/src/content/docs/features/` and refresh any affected screenshots as part of the same work, not as a follow-up.
- Make sure any UI changes you make with respect to positioning of the components, or even text, is compatible with RTL layouts as well. Don't hardcode new components to be LTR layout. If you're unsure, pause and ask the user.
- Release blog posts (`docs-site/src/content/docs/blog/bloom-X-Y-Z.mdx`, starlight-blog). When asked to create one, follow these rules; `bloom-1-11-0.mdx` is the reference post:
  - Write it as a real blog post, not a changelog restatement. Build the story from the commit messages behind each CHANGELOG entry (`git log --no-merges vPREV..vX.Y.Z`): what changed, why, and what it means for the user. Skip internal-only details (tests, CI, refactors) unless they change what users see.
  - Open with a short intro paragraph that frames the release.
  - Group the Added and Changed items by app area: one `##` section per area (e.g. Outline, Agenda widget, Capture templates), with a `###` subsection per individual change. Keep each subsection to at most 7 sentences.
  - Performance changes (from any CHANGELOG section) go into a single `## Performance improvements` bulleted section, not under their area.
  - Everything under Fixed goes into a single `## Fixes` section. Omit it when the release has no Fixed items.
  - End with a `## Full changelog` section linking to the GitHub release (`https://github.com/rrajath/bloom/releases/tag/vX.Y.Z`).
  - Frontmatter: `title: 'Bloom X.Y.Z: <headline>'`, a noon-UTC `date` (e.g. `2026-10-19T12:00:00Z`; a bare date renders as the previous day), `authors: rrajath`, `tags: [release]`, and a one-sentence `excerpt`.
  - Don't write an AI disclaimer into the post: `docs-site/src/components/starlight-overrides/MarkdownContent.astro` adds one to the top of every post automatically.
  - Verify any claim the commits don't spell out against the code before writing it. No em dashes. Build `docs-site` to check it renders.
- New user-visible text goes into `res/values/strings_<area>.xml` (numbered placeholders, a context comment when ambiguous), never a Kotlin literal; ViewModels pass `UiText`. `NoHardcodedUiStringsTest` fails if a file's hardcoded-literal count changes; after extracting strings, regenerate its baseline with `UPDATE_I18N_BASELINE=1 ./gradlew testDebugUnitTest --tests "*NoHardcodedUiStringsTest" --rerun`. Text that must stay English or literal (org syntax, logs) gets an `// i18n: <why>` comment.
- No ktlint/detekt/Spotless is configured; match surrounding style by hand.

## Key Design Decisions
| Decision | Resolution |
|---|---|
| Org parser | Custom hand-written parser (`org/`); no external org-mode library is used |
| Sync v1 | Local Directory backend only; conflict picker UI (keep local / keep remote / keep both), no auto-merge |
| Template "under heading" target | Offer both exact heading name and `CUSTOM_ID`; `CUSTOM_ID` is recommended |
