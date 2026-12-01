#!/usr/bin/env bash
# Release smoke gate: runs the Maestro `smoke` flows against a minified build on
# an emulator, so an R8/ProGuard problem fails before a release is tagged.
#
#   scripts/release-smoke.sh
#
# Build: the "Performance" variant (`benchmarkRelease`, com.rrajath.grove.perf).
# It is minified with the same proguard-rules.pro as release and keeps the
# test-vault launch hooks (`grove_test_direct_vault`, `grove_test_seed`), so the
# flows can seed a vault without the SAF picker. Plain `release` ships no hooks.
#
# Device: emulators only. A physical device is never used, even when it is the
# only one connected. Pick one with SMOKE_SERIAL=emulator-5554; with none set,
# the first running emulator is used. If no emulator is running and SMOKE_AVD
# names an AVD (see `emulator -list-avds`), it is booted headless first.
#
# Flows: every .maestro/flows file tagged `smoke` (capture, search-open,
# edit-save, follow-links). Reports land in build/release-smoke/.
#
# Exit status is non-zero if the build, install, or any flow fails.
set -euo pipefail

die() { echo "error: $*" >&2; exit 1; }

PKG=com.rrajath.grove.perf
OUT=build/release-smoke

cd "$(git rev-parse --show-toplevel)"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
[ -x "$ADB" ] || ADB="$(command -v adb || true)"
[ -n "$ADB" ] || die "adb not found; set ANDROID_HOME"
command -v maestro >/dev/null || die "maestro not found; install it from https://maestro.mobile.dev"

if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi

running_emulators() {
  "$ADB" devices | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1 }'
}

boot_avd() {
  local avd="$1" emulator="$SDK/emulator/emulator"
  [ -x "$emulator" ] || die "emulator binary not found at $emulator"
  echo "Booting AVD '$avd' (headless)..."
  "$emulator" -avd "$avd" -no-window -no-audio -no-boot-anim -no-snapshot-save >"$OUT/emulator.log" 2>&1 &
  local waited=0
  until [ -n "$(running_emulators)" ]; do
    sleep 2; waited=$((waited + 2))
    [ "$waited" -lt 180 ] || die "AVD '$avd' did not appear in adb within 180s (see $OUT/emulator.log)"
  done
  local serial; serial="$(running_emulators | head -n1)"
  until [ "$("$ADB" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do
    sleep 2; waited=$((waited + 2))
    [ "$waited" -lt 300 ] || die "AVD '$avd' did not finish booting within 300s"
  done
}

mkdir -p "$OUT"

if [ -n "${SMOKE_SERIAL:-}" ]; then
  [[ "$SMOKE_SERIAL" == emulator-* ]] || die "SMOKE_SERIAL='$SMOKE_SERIAL' is not an emulator; the smoke gate never runs on a physical device"
  running_emulators | grep -qxF "$SMOKE_SERIAL" || die "emulator $SMOKE_SERIAL is not connected"
  SERIAL="$SMOKE_SERIAL"
else
  if [ -z "$(running_emulators)" ]; then
    [ -n "${SMOKE_AVD:-}" ] || die "no emulator running; start one, or set SMOKE_AVD=<name> (emulator -list-avds) to boot one"
    boot_avd "$SMOKE_AVD"
  fi
  SERIAL="$(running_emulators | head -n1)"
fi

# `adb devices` can list a frozen emulator as "device" while every `adb shell`
# hangs forever; fail fast instead of stalling the release.
adb_responds() {
  "$ADB" -s "$1" shell echo ok >"$OUT/ping" 2>/dev/null &
  local pid=$! waited=0
  while kill -0 "$pid" 2>/dev/null; do
    sleep 1; waited=$((waited + 1))
    if [ "$waited" -ge 15 ]; then kill "$pid" 2>/dev/null; wait "$pid" 2>/dev/null; return 1; fi
  done
  wait "$pid" && grep -q ok "$OUT/ping"
}
adb_responds "$SERIAL" || die "$SERIAL is listed by adb but its shell does not respond within 15s; restart the emulator (cold boot)"

API="$("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
# Maestro's on-device driver needs API 24+.
[ "$API" -ge 24 ] 2>/dev/null || die "$SERIAL runs API '$API'; Maestro needs API 24 or newer"
echo "Smoke gate device: $SERIAL (API $API)"

START=$(date +%s)

echo "Building the minified smoke APK (./gradlew :app:assembleBenchmarkRelease)..."
./gradlew -q :app:assembleBenchmarkRelease || die "benchmarkRelease build failed"
APK="$(ls app/build/outputs/apk/benchmarkRelease/*.apk 2>/dev/null | head -n1)"
[ -n "$APK" ] || die "no APK under app/build/outputs/apk/benchmarkRelease/"

echo "Installing $APK on $SERIAL..."
if ! "$ADB" -s "$SERIAL" install -r "$APK" >/dev/null; then
  # A leftover perf install signed with another debug key; it holds no real data.
  "$ADB" -s "$SERIAL" uninstall "$PKG" >/dev/null || true
  "$ADB" -s "$SERIAL" install "$APK" >/dev/null || die "install failed on $SERIAL"
fi

echo "Running Maestro smoke flows..."
STATUS=0
maestro --device "$SERIAL" test \
  --include-tags smoke \
  -e APP_ID="$PKG" \
  --format junit --output "$OUT/report.xml" \
  --test-output-dir "$OUT/artifacts" \
  .maestro/flows || STATUS=$?

ELAPSED=$(( $(date +%s) - START ))
if [ "$STATUS" -ne 0 ]; then
  echo "error: smoke flows failed on the minified build (${ELAPSED}s). Report: $OUT/report.xml, screenshots: $OUT/artifacts" >&2
  exit "$STATUS"
fi
echo "Smoke gate passed in ${ELAPSED}s."
