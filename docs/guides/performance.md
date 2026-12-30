---
covers:
  - macrobenchmark/
  - app/src/main/java/com/rrajath/grove/PerfTrace.kt
  - app/src/release/generated/baselineProfiles/
  - scripts/perf-benchmark.sh
  - scripts/gen-roam-perf-vault.py
  - scripts/widget-tap-latency.sh
reviewed-at: 2f0230e9
---

# Performance

How to measure Bloom's speed and keep the baseline profile current: the Performance build, the Macrobenchmark suite, the trace sections the app marks, scale-test vaults, and the by-hand measurements that don't fit Macrobenchmark.

- [The Performance build](#the-performance-build)
- [Macrobenchmarks](#macrobenchmarks)
  - [Running them](#running-them)
  - [Test vaults](#test-vaults)
  - [Trace sections](#trace-sections)
- [Baseline profile](#baseline-profile)
- [Search latency](#search-latency)
- [Widget tap latency](#widget-tap-latency)
- [Before and after](#before-and-after)
- [Pitfalls](#pitfalls)
- [Related](#related)

## The Performance build

The `androidx.baselineprofile` plugin derives two build types from `release`: `benchmarkRelease` (minified, what the benchmarks measure) and `nonMinifiedRelease` (what profile generation collects from). Both install as `com.rrajath.grove.perf` (label "Bloom Perf"), beside the production and debug installs rather than over them, and both keep the test-vault launch hooks (`BuildConfig.TEST_HOOKS`), so a benchmark can start on a populated vault without the folder picker.

## Macrobenchmarks

The `:macrobenchmark` module (test-only; it ships nothing) holds `StartupBenchmark`, `ScrollBenchmark`, `CalendarBenchmark`, `ClockScrollBenchmark`, `ShareSheetStartupBenchmark`, the Roam benchmarks in `macrobenchmark/src/main/java/com/rrajath/grove/macrobenchmark/roam/`, and `BaselineProfileGenerator`. Key metrics are `timeToInitialDisplayMs` and `timeToFullDisplayMs` for startup (`NotebooksScreen` calls `ReportDrawnWhen` once its content has loaded), frame timing for scrolls, and the app's own trace sections for work that suspends.

### Running them

`scripts/perf-benchmark.sh` is the usual entry point. It runs the suite against the Performance build on the connected device and stores the results under `internal/benchmarks/` (gitignored), one folder per run. Given a commit, it exports that commit into a temporary directory and builds it there, so the working copy is never touched.

```bash
scripts/perf-benchmark.sh                              # the working copy, as is
scripts/perf-benchmark.sh --class StartupBenchmark main
scripts/perf-benchmark.sh --label before               # tag the results folder
scripts/perf-benchmark.sh --roam-scale 2k              # the Roam benchmarks on a 2k-file vault
scripts/perf-benchmark.sh --help
```

Set `ANDROID_SERIAL` when more than one device is connected. The Gradle task works directly too:

```bash
./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest
./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.macrobenchmark.StartupBenchmark
```

### Test vaults

`BenchmarkVault` launches the app with intent extras that `DebugTestVault` honors in test-hook builds: seed the bundled fixtures (`grove_test_seed`), generate a synthetic vault of a given size (`grove_test_vault_size`), add scheduled and clocked tasks (`grove_test_clock`), spread dated headings over a year (`grove_test_calendar_headings`), or open an already-pushed folder as is (`grove_test_vault_dir`) with the Roam settings on (`grove_test_roam`). No manual vault setup is needed.

The Roam benchmarks need a real org-roam-shaped vault. `scripts/gen-roam-perf-vault.py` generates one (500, 2k, 5k or 10k files, or any count) into `internal/perf-vaults/`, with a manifest of probe notes and the exact counts the benchmarks expect; `perf-benchmark.sh --roam-scale` generates it and pushes it for you. The benchmarks open notes through `bloom://outline/{file}`, a deep link registered only in test-hook builds, and are skipped when no vault was given.

```bash
scripts/gen-roam-perf-vault.py --scale 2k
scripts/gen-roam-perf-vault.py --count 7500
scripts/gen-roam-perf-vault.py --scale 10k --ignore-rules   # BloomPerf-10000-ignore: notes 3 folders deep + a 15-rule .orgzlyignore
```

### Trace sections

`PerfTrace` names the sections the app marks, so a benchmark can time the app's own work with `TraceSectionMetric` instead of guessing from frames. Work that suspends and changes threads uses `PerfTrace.asyncSection` (for example `PerfTrace.LINKED_NOTES_BACKLINKS`, `PerfTrace.SEARCH_QUERY`, and the sync pass with its list, read, parse and commit steps); main-thread work, and other work that stays on one thread, uses `PerfTrace.section`. The `RemoteSync:` sections split a WebDAV pass into listing, planning, steps, transfers, working-copy scans, hashing and state-file writes; count the slices as well as timing them, since one `RemoteSync:listFolder` is one request. The sections also show up in any Perfetto trace of the app, which makes them the first place to look when profiling by hand.

## Baseline profile

The profile is a checked-in source file in `app/src/release/generated/baselineProfiles/`, so F-Droid's rebuild matches. `BaselineProfileGenerator` collects it from six journeys: `startup`, `journeys` (Outline, Search, Agenda and Calendar), `clockJourneys`, `captureJourneys`, `remoteVaultSetup` (Sync settings and the WebDAV form, but no sync with a server) and `roamJourneys` (Linked Notes Lookup from the dock, a node with its Backlinks bar, and the Dailies date pager; `grove_test_roam` puts Lookup and Dailies in the dock). Regenerate it before every release (`scripts/release.sh` refuses a profile unchanged since the previous tag), on an emulator, and commit the result.

```bash
./gradlew :app:generateBaselineProfile
./gradlew :app:generateBaselineProfile \
  -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.macrobenchmark.BaselineProfileGenerator#journeys
```

A full run takes about half an hour; the second form iterates on one journey. To see the profile's effect, compare `StartupBenchmark.coldBaselineProfile` with `StartupBenchmark.coldNone`.

## Search latency

Typing in the search field is debounced and the query runs off the main thread, so frame timing mostly measures recomposition. `SearchLatencyBenchmark` (an instrumented test in `app/src/androidTest`) instead seeds a 4,000-note vault and times one search both ways, scanning every row in Kotlin and letting FTS5 narrow the candidates, while asserting that both return identical results. Read `rowsRead` with the timings: it is how many rows the narrowed path loaded, which decides the memory a search holds.

```bash
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.rrajath.grove.search.SearchLatencyBenchmark
adb logcat -d -s SearchLatency
```

## Widget tap latency

Widget work is measured by hand, never in CI: `scripts/widget-tap-latency.sh` records the screen, taps a widget, and reports the milliseconds from the launcher's press ripple to the first redraw of the watched region, per run and as a median. It runs on emulators only and needs `ffmpeg` and `python3`. Measure a release build signed with the debug key and installed with `adb install -r` over `com.rrajath.grove`, which keeps the placed widgets; `--help` shows how to build one.

```bash
scripts/widget-tap-latency.sh --preset month-agenda --mode warm --runs 5
scripts/widget-tap-latency.sh --preset month-agenda --mode idle --runs 3    # 65 s per run, Glance session expired
scripts/widget-tap-latency.sh --help
```

## Before and after

1. Run the relevant benchmark on the base commit (`--label before`).
2. Apply one change.
3. Run the same benchmark on the same device and vault (`--label after`), and compare.

Emulator numbers are directional only. Take the figures that decide a change from a physical test device, and treat any run made with the emulator or unlocked-clock checks suppressed (`androidx.benchmark.suppressErrors`) as directional too.

## Pitfalls

- **A `testTag` on a plain `Column` or `Box` is invisible to UiAutomator.** Layout-only nodes are pruned from the accessibility tree, so a benchmark's `By.res(tag)` never finds them even with `testTagsAsResourceId`, while Compose UI tests still do. Put benchmark-facing tags on a lazy list, a scrollable, a clickable or a text node.
- **A shared flow of large values can buffer dozens of copies.** See [Agenda](../subsystems/agenda.md#pitfalls) for `shareIn` after `flowOn`; heap problems show up during a large sync, not on a small test vault.
- **Widget taps have no profile journey on purpose.** Cold widget taps measured the same with everything compiled ahead of time as with nothing compiled, so widget latency is about view count and data work (see [Home-screen widgets](../subsystems/widgets.md)), not compilation.
- **The share sheet's transparent activity can't be confirmed by `startActivityAndWait`.** The share benchmark and journey launch it with `am start` and pass `grove_test_direct_vault`, which `ShareReceiverActivity` honors in test-hook builds.

## Related

- [Testing](testing.md): the correctness suites.
- [Release](release.md): where the baseline profile check runs.
- [On-device debugging](on-device-debugging.md): driving an emulator by hand.
