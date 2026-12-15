---
covers:
  - app/src/main/java/com/rrajath/grove/debug/
  - .maestro/scripts/
reviewed-at: 2f0230e9
---

# On-device debugging

How to run, drive and inspect Bloom on an emulator or test device: which build is which, starting on a seeded test vault, launching without side effects, and diagnosing bugs that only a device or a release build shows.

- [Builds and their vaults](#builds-and-their-vaults)
- [Starting on a test vault](#starting-on-a-test-vault)
- [Launching and driving the app](#launching-and-driving-the-app)
- [Inspecting state](#inspecting-state)
- [Release-only and device-only bugs](#release-only-and-device-only-bugs)
- [Clean screenshots](#clean-screenshots)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Builds and their vaults

Three installs can sit side by side, each under its own application ID:

| Build | Application ID | Test hooks |
|---|---|---|
| `release` | `com.rrajath.grove` | no |
| `debug` | `com.rrajath.grove.debug` | yes |
| Performance (`benchmarkRelease`, `nonMinifiedRelease`) | `com.rrajath.grove.perf` | yes |

A folder grant is per package, so each build has its own vault folder. After exercising the debug build, check the debug build's vault, not the production one: a write that "didn't happen" usually landed in the other folder. Also remember auto-archive: a task marked done can leave its file and reappear in the archive file.

Prefer an emulator. Before any `adb install` or `adb uninstall`, check the exact package name: uninstalling `com.rrajath.grove` on a device that holds a real vault removes the production app and its settings.

## Starting on a test vault

Builds with `BuildConfig.TEST_HOOKS` read launch extras in `DebugTestVault`, the same ones Maestro and the benchmarks use. `grove_test_direct_vault` points the vault at an app-owned folder (`testvault` under the app's external files directory) and skips onboarding; `grove_test_seed` fills it with the shared fixtures from `app/src/testFixtures/resources/fixtures/`.

```bash
./gradlew :app:installDebug
PKG=com.rrajath.grove.debug
adb shell am start -n "$(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $PKG | tail -1)" \
  --ez grove_test_direct_vault true --ez grove_test_seed true
```

Files in that vault can be read and written with `adb shell` under `/sdcard/Android/data/com.rrajath.grove.debug/files/testvault/`, which is how `.maestro/scripts/` simulates outside changes. For example, `.maestro/scripts/sync-conflict-notifications.sh` drops Syncthing-style conflict copies into it between sync passes.

## Launching and driving the app

- **Launch with `am start`, resolving the launcher activity.** The launcher entry is an activity alias that changes with the theme when icon sync is on (`.IconDefault` and its siblings), so resolve it as above instead of hardcoding it.
- **Don't launch with `adb shell monkey … 1`.** The trailing `1` is one random input event after launch, which can silently dismiss a one-time dialog.
- **Scroll with short swipes.** Over selectable Read-mode text, an `input swipe` longer than about 150 ms registers as a long-press drag and starts a text selection instead of a fling: use `adb shell input swipe 450 1500 450 500 100`, and tap an empty margin to clear a stuck selection before measuring.
- **Reproduce the CI viewport** with `adb shell wm size 320x640 && adb shell wm density 160`, and undo it with `adb shell wm size reset && adb shell wm density reset`.

## Inspecting state

- **Notifications:** `adb shell dumpsys notification --noredact` lists every posted notification with its `when` timestamp. Text alone can't tell an update in place from a re-post, but `when` changes only when the app posts again.
- **Folder grants:** `adb shell dumpsys activity permissions` lists each package's persisted folder grants, which shows which vault a build is using.
- **Trace sections:** a Perfetto trace of the app shows the `PerfTrace` sections (sync steps, search, Backlinks, widget draws); see [Performance](performance.md#trace-sections).

## Release-only and device-only bugs

- **A feature that works in debug but is inert in release** usually means R8 removed something only reached by reflection, typically the no-argument constructor of a Glance `ActionCallback` or a WorkManager worker. A debug build can't show it, and there is no log, because the callback body never starts. Pull the release APK (`adb shell pm path com.rrajath.grove`, then `adb pull`), unzip its `classes*.dex`, and run the build-tools `dexdump -d` over it: a class with virtual methods but an empty "Direct methods" block lost its constructor. Fix it with a keep rule for the constructor in `app/proguard-rules.pro` (see [Home-screen widgets](../subsystems/widgets.md#pitfalls)).
- **A regex that passes every JVM test can crash on a device,** because Android's ICU engine rejects a bare `}` or `]` (see [Parser](../subsystems/parser.md#pitfalls)).
- **The release smoke gate** runs the main flows on a minified build on an emulator, which catches most of these before a tag (see [Release](release.md#the-smoke-gate)).

## Clean screenshots

For store and docs screenshots, SystemUI demo mode fixes the status bar:

```bash
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1000
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4
# when done:
adb shell am broadcast -a com.android.systemui.demo -e command exit
adb shell settings put global sysui_demo_allowed 0
```

Demo mode's notifications command doesn't hide notification icons on recent Android versions; clear the notifications instead.

## Pitfalls

- **After a themed icon is enabled on a device, Android Studio's default launch target fails,** because it resolves to `.IconDefault`, which the icon switch disabled. Launch the enabled alias instead, or switch the icon back to the default.
- **`adb` may not be on the shell's `PATH`.** It lives in the SDK's platform-tools folder.
- **`connectedDebugAndroidTest` uninstalls the debug app;** reinstall it before driving the app by hand.

## Related

- [Testing](testing.md): the automated suites, including the Maestro flows.
- [Performance](performance.md): measuring on a device.
- [Release](release.md): the emulator smoke gate.
