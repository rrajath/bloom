---
covers:
  - scripts/release.sh
  - scripts/release-smoke.sh
  - .github/workflows/build.yml
  - gradle.properties
reviewed-at: 2f0230e9
---

# Release

How a Bloom version is cut: what has to be true before a release, what `scripts/release.sh` checks and changes, what pushing the tag sets off, and why the changelog is never edited in CI.

- [Versioning](#versioning)
- [Before cutting a release](#before-cutting-a-release)
- [Cutting it: scripts/release.sh](#cutting-it-scriptsreleasesh)
  - [The smoke gate](#the-smoke-gate)
- [Pushing and what CI does](#pushing-and-what-ci-does)
- [Why the changelog is edited locally](#why-the-changelog-is-edited-locally)
- [After the release](#after-the-release)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Versioning

`gradle.properties` is the single source of the version: `versionName` is SemVer (major for a breaking change, minor for a new feature, patch for a fix or tweak), and `versionCode` is derived from it as `MAJOR * 10000 + MINOR * 100 + PATCH`, so minor and patch must each stay within 0 to 99. The file also stores that number as a literal `versionCode` (F-Droid's update checker reads it), and `app/build.gradle.kts` fails the build when the two disagree. Don't edit either by hand: the release script bumps both.

```bash
./gradlew -q printVersionName
./gradlew -q printVersionCode
```

## Before cutting a release

- **Changelog.** Every user-facing change since the last release has an entry under `## [Unreleased]` in `CHANGELOG.md` (the rules for entries are in `CLAUDE.md` Conventions). The script refuses to run when that section is empty.
- **Preview soak.** A feature that holds live state (running clocks, drafts, sync or conflict state) or touches more than one surface (screen, widget, notification, share sheet) ships behind a preview build first and runs on the maintainer's own device for at least 7 days before a public tag. Single-surface, stateless fixes and copy changes need no soak.
- **Baseline profile.** Regenerate it and commit the result; the script refuses a profile unchanged since the previous tag. See [Performance](performance.md#baseline-profile).
- **An emulator,** running or named by `SMOKE_AVD`, for the smoke gate.
- **A clean working copy.** Commit pending work or start a fresh change (`jj new`) first, so the release commit holds only the version bump and the changelog.

## Cutting it: scripts/release.sh

```bash
scripts/release.sh 1.20.0
scripts/release.sh 1.20.0 --skip-device-smoke   # no emulator available; skips only the smoke gate
```

The script exits without changing anything if any check fails. In order, it:

1. validates the version (MAJOR.MINOR.PATCH, newer than the current `versionCode`, no existing tag) and requires a non-empty `## [Unreleased]` section and a clean working copy;
2. runs the full unit suite with slow tests (`./gradlew test -Pgrove.slowTests=true`);
3. requires a baseline profile in `app/src/release/generated/baselineProfiles/` that changed since the previous tag;
4. runs the smoke gate (`scripts/release-smoke.sh`), unless `--skip-device-smoke` was given;
5. bumps `versionName` and `versionCode` in `gradle.properties`, and archives `## [Unreleased]` as `## [X.Y.Z] - <UTC date>` under a fresh, empty `[Unreleased]`;
6. commits both files as "Release vX.Y.Z", tags that commit `vX.Y.Z` and moves `main` to it (with jj when the repo is colocated, otherwise git).

Nothing is pushed. The script ends by printing the release notes and the push commands.

### The smoke gate

`scripts/release-smoke.sh` builds the Performance variant (`benchmarkRelease`, installed as `com.rrajath.grove.perf`), which is minified with the same `proguard-rules.pro` as `release` but keeps the test-vault launch hooks. It then runs every `.maestro/flows` file tagged `smoke` (capture, search and open, edit and save, follow links). This is what catches R8 and reflection problems that no JVM test can see.

It runs on emulators only and refuses a physical device, even when that is the only one connected. Pick one with `SMOKE_SERIAL=emulator-5554`; otherwise it uses the first running emulator, or boots `SMOKE_AVD` headless when none is running. Reports land in `build/release-smoke/`.

```bash
scripts/release-smoke.sh
SMOKE_SERIAL=emulator-5554 scripts/release-smoke.sh
```

## Pushing and what CI does

Review the tagged commit (`git show vX.Y.Z`), then push the branch and the tag. jj doesn't push tags, so the tag goes through git:

```bash
jj git push -b main
git push origin vX.Y.Z
```

A pushed `v*.*.*` tag runs the `build` job in `.github/workflows/build.yml` on its release path: unit tests and `lintDebug`, then the debug APK, the signed release APK and the release AAB, renamed to `bloom-vX.Y.Z-release.apk` and `bloom-vX.Y.Z-release.aab`. It reads that version's notes from `CHANGELOG.md` and publishes a GitHub Release with the APKs and the AAB attached.

## Why the changelog is edited locally

`CHANGELOG.md` is bundled into the APK for the What's New dialog. F-Droid rebuilds each release from its tag and compares the result with the published APK, so the tagged source must be exactly what CI built. If CI edited the changelog on the runner before building, the tag would not contain those edits and the reproducible-build check would fail. That is why `release.sh` archives the section locally and tags the commit that contains it.

F-Droid picks up new versions from the tags on its own: nothing is needed there per release beyond pushing the tag and letting CI publish the `bloom-v<version>-release.apk` asset.

## After the release

When asked for one, a release blog post goes in `docs-site/src/content/docs/blog/`, following the format rules in `CLAUDE.md` Conventions.

## Pitfalls

- **The follow-links smoke flow fails on Google Play emulator images for reasons outside the app.** Chrome's first-run dialog hides the address bar the flow asserts on, and Gmail answers `mailto:` links, so the expected "Couldn't open" toast never shows. Chrome can also show a "Chrome notifications make things easier" dialog over the page, and leftover open tabs keep Back inside Chrome instead of returning to Bloom. Dismiss Chrome's first run and that dialog once, close all Chrome tabs, and disable Gmail for the run (`adb shell pm disable-user --user 0 com.google.android.gm`, then `pm enable` after), or use an AOSP image. Check the failure's screen hierarchy under `build/release-smoke/` for a Chrome or Gmail package before suspecting a regression.
- **`--skip-device-smoke` skips the only R8 check before users get the build.** Use it only when no emulator can run, and run the smoke gate yourself before pushing the tag.

## Related

- [Testing](testing.md): the suites the release gates run.
- [Performance](performance.md): regenerating the baseline profile.
