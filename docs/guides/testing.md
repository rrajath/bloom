---
covers:
  - app/src/test/java/com/rrajath/grove/testing/
  - app/src/testFixtures/
  - app/src/androidTest/
  - .maestro/
  - .github/workflows/build.yml
reviewed-at: 2f0230e9
---

# Testing

Which test to write for a change, where it lives, how to run it, and the guard tests that fail the build when a change skips a step.

- [Choosing a test](#choosing-a-test)
- [The layers](#the-layers)
  - [JVM unit tests](#jvm-unit-tests)
  - [Robolectric integration and screen tests](#robolectric-integration-and-screen-tests)
  - [Instrumented device tests](#instrumented-device-tests)
  - [Maestro end-to-end flows](#maestro-end-to-end-flows)
- [Shared test infrastructure](#shared-test-infrastructure)
- [Write safety](#write-safety)
- [Lifecycle and cold-start tests](#lifecycle-and-cold-start-tests)
- [Guard tests and regenerate flags](#guard-tests-and-regenerate-flags)
- [Slow tests](#slow-tests)
- [Component screenshots (Roborazzi)](#component-screenshots-roborazzi)
- [Mutation testing (PITest)](#mutation-testing-pitest)
- [What CI runs](#what-ci-runs)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Choosing a test

Pick tests by the risk a change carries, not by the lines it touches, and put each test at the cheapest layer that can see the failure.

| The change… | Write | Where |
|---|---|---|
| fixes a bug | a test that fails without the fix, at the cheapest layer that shows the symptom; add the triggering file to the fixtures when the bug came from data | wherever the symptom shows |
| writes a vault file | a `WritePaths` harness entry, a `WritePathRegistry` entry, and a race pairing with the nearest other writer; take `Vault.withWriteLock` and re-read under it | `testing/invariant/`, `testing/race/` |
| acts on an index row (`fileName`, `lineIndex`) | a test where the file changed underneath the row; resolve the row with `relocateHeadline` | next to the caller |
| holds live state (drafts, clocks, selection) | a process-death test (a fresh ViewModel over the same store) and a first-state cold-start test | `testing/lifecycle/` |
| touches more than one surface (screen, widget, notification, share sheet) | a redraw test for each surface on theme, locale and RTL changes | `testing/lifecycle/` |
| depends on release-only or device-only behavior (R8, reflection, serialization, ICU regex, SAF) | the release smoke gate or a device test; a JVM test can't see it | `.maestro/`, `app/src/androidTest/` |
| opens the Dates screen, or any shared picker, from a new place | a test that opens it through that host's UI, picks every kind of value it returns and asserts on the saved file; list the host in `PlanningDatesHosts` | `PlanningDatesHostsTest`, or next to the activity |
| changes a design-system component | a re-recorded Roborazzi plate | `ui/screenshot/` |
| changes the parser | golden cases, then a PITest run | `app/src/test/.../org/` |

A minor change that alters no behavior contract (what gets written, what the user sees first, what an action targets) needs no new test; the existing suite covers it. Every test calls the exact function the app calls, and must be shown to fail: revert the fix or remove the guard, watch it fail, then restore it. Make concurrency deterministic with gates or test dispatchers, never with sleeps.

## The layers

### JVM unit tests

`app/src/test` covers the pure core directly: parser round-trips over golden fixtures, mutations, timestamps, placeholder expansion, capture insertion (including date trees), the sync engine against fake stores and indexes, query parsing and matching, line editing, and vault behavior over `JvmFileStore`.

```bash
./gradlew testDebugUnitTest
./gradlew testDebugUnitTest --tests "com.rrajath.grove.SomeTest"
./gradlew test                     # every variant's unit tests
```

### Robolectric integration and screen tests

These run in the same `testDebugUnitTest` task, on every push.

- **ViewModel integration tests** (`*IntegrationTest`) drive load, edit, save, query, link resolution, refile and conflict resolution against a real in-memory `GroveDatabase` and an in-memory `FileStore`. Every ViewModel takes its collaborators as constructor parameters (its `Factory` builds the production wiring), so a test constructs it directly with fakes.
- **Screen tests** run Compose screens under Robolectric with `@GraphicsMode.NATIVE`, set up through `RobolectricScreenTestEnv`.
- **Share intake** is covered over fakes through `ShareIntake.Deps`, and `ShareReceiverActivityTest` drives the activity end to end over a directory vault.

`GroveDatabase.inMemory` uses `BundledSQLiteDriver`; the desktop SQLite natives are on the unit-test classpath, so FTS5 and the trigram tokenizer load under Robolectric too (`RoomUnderRobolectricTest` guards this). A JVM test passes its `TestDispatcher` as the query context, so DAO queries settle under `advanceUntilIdle()`.

### Instrumented device tests

`app/src/androidTest/` keeps only what needs a real Android runtime: desugared `java.time` locale data, real font metrics and viewport scrolling, real OS SDK and permission checks, and real IME and insets. Each test runs in its own process under AndroidX Test Orchestrator (`clearPackageData`). Run them on an emulator, never on a personal phone:

```bash
./gradlew connectedAndroidTest
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=com.rrajath.grove.ui
```

`FtsParityTest` (device FTS narrowing against the full scan) and `SearchLatencyBenchmark` live here too.

### Maestro end-to-end flows

`.maestro/flows/` holds user journeys; `.maestro/scripts/` holds the journeys Maestro can't express alone (writing files into the vault, reading notification state). Flows launch through the test hooks in `DebugTestVault` (`grove_test_direct_vault`, `grove_test_seed`), which seed a vault from the shared fixtures in `app/src/testFixtures/resources/fixtures/` without the folder picker. The hooks exist only in builds with `BuildConfig.TEST_HOOKS` (debug and the Performance variants); R8 strips them from `release`.

```bash
MAESTRO_SERIAL=emulator-5554 .maestro/scripts/run-targeted-journeys.sh   # share intake, external edit, reminder clock-in
scripts/release-smoke.sh                                                 # the smoke-tagged flows on a minified build
```

Flows tagged `smoke` form the release gate (see [Release](release.md)).

## Shared test infrastructure

`app/src/testFixtures` is shared by `test/` and `androidTest/`:

- `FakeFileStore`: an in-memory `FileStore` with a logical clock, for stale-file tests;
- `FakeSettingsRepository`: a `SettingsSource` backed by a `MutableStateFlow`;
- `OrgFixtures`: the canonical `.org` samples, read from `app/src/testFixtures/resources/fixtures/`;
- `TestVaultSeeder` (`TestVaultSeeder.index` parses fixtures into index rows through `RoomNoteIndex`) and `InMemoryGroveDatabase`.

In `app/src/test/java/com/rrajath/grove/testing/support/`: `MainDispatcherRule` (swaps `Dispatchers.Main` for one `StandardTestDispatcher` and hands the ViewModel matching `AppDispatchers`), `IsolatedPreferencesDataStore`, `GatedFileStore` (holds a write mid-flight for race tests) and `FakeSyncTrigger` (records the sync side effects a ViewModel requests).

Robolectric boots `GroveTestApplication` (set in `robolectric.properties`), the real app plus a WorkManager configuration. `LeakedCoroutineExceptionLogger` prints every uncaught coroutine exception to the test's stderr.

## Write safety

Silent damage to a user's `.org` file is the top risk, so vault writes have three layers of tests:

- **Invariant harness** (`testing/invariant/`). Every write path in `WritePaths` runs the transform the app uses through a real `Vault` over `LineEndingFileStore` and `JvmFileStore`. `WriteSafety.violation` then compares the bytes on disk with the file before the write: every line outside the path's allowed range must be byte-identical, including `\r`, a BOM, trailing whitespace and the final newline. The corpus (`WriteSafetyCorpus`) is every `.org` fixture plus the hostile files in `src/test/resources/write-safety/`, each in seven byte variants. When a data bug is found, add the file that triggered it to `app/src/test/resources/write-safety/`.
- **Registry guard** (`WritePathRegistryTest`). Scans the compiled classes for calls to the vault write API and compares the count per file with `WritePathRegistry`. A new writing file, or a changed count, fails until its entry names the harness entries and tests that cover it, or an exemption reason. The generated list is [Reference: vault write paths](../reference/write-paths.md).
- **Race and external-writer tests** (`testing/race/`). `ConcurrentWritersTest` races two real writers on one file in both orders, with `GatedFileStore` holding the first save inside its lock so the interleaving is the same every run. `ExternalWriterTest` changes the file on disk outside the app, as Syncthing would, then has each writer save, over both the in-memory store and `SafFileStore` on `FakeDocumentsProvider`.

The rules every writer follows are in [Write lock](../concepts/write-lock.md).

## Lifecycle and cold-start tests

`testing/lifecycle/` covers process-death restoration (editor buffer, capture drafts, running clocks, share sheet), the first state a screen shows on a cold start, and configuration changes that must redraw widgets and ongoing notifications (night mode, locale, RTL).

## Guard tests and regenerate flags

These fail the normal suite when a change skips a step. Where an intended change moves a baseline, an environment flag regenerates it; review the diff before committing.

| Guard | Fails when | Regenerate |
|---|---|---|
| `DocReferencesTest` | a doc or `CLAUDE.md` names a missing path or symbol, a package has no `CLAUDE.md` row, or `CLAUDE.md` `@`-imports a doc | fix the doc |
| `WritePathRegistryTest` | a file's vault write calls change without a `WritePathRegistry` update | edit the registry |
| `PlanningDatesHostsGuardTest` | a place that opens the Dates screen isn't listed in `PlanningDatesHosts` with a tap-to-file test for all three kinds of date | write the test, edit the list |
| `WidgetViewBudgetTest` | a widget inflates more views than `widget-view-budget.txt` allows | `UPDATE_WIDGET_VIEW_BUDGET=1` |
| `WidgetByteBudgetTest` | a widget's `RemoteViews` parcel passes `widget-byte-budget.txt` | `UPDATE_WIDGET_BYTE_BUDGET=1` |
| `NoHardcodedUiStringsTest` | a file's count of hardcoded UI literals changes | `UPDATE_I18N_BASELINE=1` |
| `NoHardcodedAppNameTest` | user-visible text names the app instead of using `R.string.app_name` | fix the text |

```bash
./gradlew testDebugUnitTest --tests "*DocReferencesTest"
./gradlew testDebugUnitTest --tests "*WritePathRegistryTest"
UPDATE_WIDGET_VIEW_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetViewBudgetTest" --rerun
UPDATE_WIDGET_BYTE_BUDGET=1 ./gradlew testDebugUnitTest --tests "*WidgetByteBudgetTest" --rerun
UPDATE_I18N_BASELINE=1 ./gradlew testDebugUnitTest --tests "*NoHardcodedUiStringsTest" --rerun
```

The reference generator is the one opt-in test that is never a gate: it is skipped unless its flag is set, and then rewrites `docs/reference/`.

```bash
UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun
```

## Slow tests

Tests too slow for every push (for example `SchemaBumpReindexTest`, a cold re-index of 2,000 files) run only with `-Pgrove.slowTests=true`, which `app/build.gradle.kts` passes to the test JVM as the `grove.slowTests` system property. `scripts/release.sh` always runs them.

```bash
./gradlew test -Pgrove.slowTests=true
```

Every unit test task also has a timeout, 30 minutes by default (the suite takes about 7 on CI), so a deadlocked test fails the build instead of hanging it. A slow-test run that needs longer can raise it with `-Pgrove.testTimeoutMinutes=N`.

## Component screenshots (Roborazzi)

`ComponentScreenshotTest` captures reusable design-system components, never whole screens, in Bloom Light, Bloom Dark and RTL, under Robolectric. Golden PNGs live in `app/src/test/snapshots/images/`. A plain `testDebugUnitTest` runs the methods without failing on pixel differences; only the verify task compares.

```bash
./gradlew :app:verifyRoborazziDebug    # fail on any difference from the goldens
./gradlew :app:compareRoborazziDebug   # write diff images without failing
./gradlew :app:recordRoborazziDebug    # rewrite the goldens after an intended change
```

Inspect the PNG diff before committing re-recorded goldens.

## Mutation testing (PITest)

On demand, not a CI gate. `:app:pitestOrg` runs PITest against the compiled debug classes and the pure-JVM `com.rrajath.grove.org.*` tests, and writes HTML and XML reports to `app/build/reports/pitest-org/`. Run it after parser changes, and treat surviving mutants in the changed code as missing tests.

```bash
./gradlew :app:pitestOrg
```

## What CI runs

`.github/workflows/build.yml`:

- **`build`** (every push and pull request, and release tags): `testDebugUnitTest`, which includes Robolectric, every guard test and `DocReferencesTest`; then `lintDebug` and the builds. On CI only (the `CI` environment variable), a failed unit test runs once more, unless more than 10 failed; the log still prints the first failure, so treat one that then passed as a flaky test to fix.
- **`ui-tests`** (nightly and on manual dispatch): the instrumented Compose tests on API 23 and 36 emulators, uploading logcat, tombstones and test results.
- **`e2e-maestro`** (manual dispatch only): the Maestro flows and targeted journeys on API 24 and 36 emulators.

## Pitfalls

- **`UncaughtExceptionsBeforeTest`** blames the next `runTest`, not the test that leaked. Search the test output and the XML results for `LEAKED COROUTINE EXCEPTION`.
- **`Dispatchers.Main is used concurrently with setting it`, or a random 60 s hang,** comes from a leftover coroutine racing `MainDispatcherRule`'s swap, not from the failing test. Look at `MainDispatcherRule.swapMain` first, which retries the swap.
- **Don't share the app's DataStore singleton in tests.** See [Settings](../subsystems/settings.md#pitfalls): inject `IsolatedPreferencesDataStore` and cancel ViewModel scopes in `@After`.
- **The `ui-tests` emulator is short.** A screen that fits a local emulator can overflow on CI, and `performClick()` doesn't scroll. Call `performScrollTo()` before asserting on or clicking a node on a scrollable screen. To reproduce locally: `adb shell wm size 320x640 && adb shell wm density 160` (undo with `wm size reset` and `wm density reset`).
- **Clickable rows merge their descendants' semantics.** A `testTag` inside `SwipeCommitRow` or `SwipeRevealRow` is reachable only with `useUnmergedTree = true`; to click the row, target its visible text.
- **Compose UI tests use real dispatchers.** Wait with `composeRule.waitUntil { … }`, not `advanceUntilIdle()`. Under Robolectric, a condition that reads a plain variable or ViewModel state instead of querying a node needs `waitUntilRealTime { … }`: `waitUntil` never runs the main looper, so a load finishing on a background thread stays queued until the timeout. Build the ViewModel once (a `by lazy` field), never inside the `setContent` lambda.
- **In a Robolectric screen test, never `runBlocking` until a ViewModel write lands.** `viewModelScope` resumes on the main thread after each DataStore step, so `runBlocking { flow.first { saved } }` on that thread waits forever, and `waitUntil` doesn't run the queued continuation either. Poll with a short sleep plus `composeRule.waitForIdle()` and a deadline, as `TemplateEditorKindRobolectricTest.dailiesTemplateSavesItsInsertAtAndEmptyLines` does.
- **Test Read-mode interactions inside a `SelectionContainer`.** A long-press target outside `DisableSelection` crashes only there (see [Editor](../subsystems/editor.md#pitfalls)).
- **On API levels below 28, a new window focuses its first text field** and opens the IME, which can hide the next Maestro target.
- **AOSP emulator images default to 3-button navigation,** whose bar can cover the bottom rows of a sheet. Check element bounds before blaming timing.
- **Maestro `text:` selectors are a full-match regex.** A link that shares a line with prose doesn't match its own label, so fixture links each sit on their own list line.
- **A new fixture file goes into `OrgFixtures.all` too,** or `TestInfraSmokeTest`'s seeded-names check fails. File-level `:PROPERTIES:` must be the file's first lines, above `#+TITLE:`.
- **`connectedDebugAndroidTest` uninstalls the debug app.** Reinstall it before running Maestro on the same emulator.
- **A red nightly may be testing an old commit.** Compare the run's head SHA with `origin/main` before debugging.

## Related

- [Write lock](../concepts/write-lock.md): the rules the write-safety tests enforce.
- [Performance](performance.md): Macrobenchmark, baseline profiles and trace sections.
- [Release](release.md): the release gates built on these tests.
- [On-device debugging](on-device-debugging.md): running and inspecting the app on an emulator.
