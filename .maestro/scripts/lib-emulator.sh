#!/usr/bin/env bash
# Shared emulator selection & helpers for M6 targeted Maestro journey scripts.
# Sourced by .maestro/scripts/14-*.sh, 15-*.sh, 16-*.sh.
#
# Targets emulators only (`emulator-*`). Never touches a connected physical
# device even if it is the only one attached. Set MAESTRO_SERIAL=emulator-NNNN
# to pin a specific emulator when multiple are running.

die() { echo "error: $*" >&2; exit 1; }

# MAESTRO_PKG=com.rrajath.grove.perf runs a journey against the minified
# Performance build that scripts/release-smoke.sh installs (it keeps the test hooks).
PKG="${MAESTRO_PKG:-com.rrajath.grove.debug}"
VAULT="/storage/emulated/0/Android/data/$PKG/files/testvault"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
[ -x "$ADB" ] || ADB="$(command -v adb || true)"
[ -n "$ADB" ] || die "adb not found; set ANDROID_HOME"
command -v maestro >/dev/null || die "maestro not found; install it from https://maestro.mobile.dev"

running_emulators() {
  "$ADB" devices | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1 }'
}

if [ -n "${MAESTRO_SERIAL:-}" ]; then
  [[ "$MAESTRO_SERIAL" == emulator-* ]] || die "MAESTRO_SERIAL='$MAESTRO_SERIAL' is not an emulator; refusing to touch a physical device"
  running_emulators | grep -qxF "$MAESTRO_SERIAL" || die "emulator $MAESTRO_SERIAL is not connected"
  SERIAL="$MAESTRO_SERIAL"
else
  SERIAL="$(running_emulators | head -n1)"
  [ -n "$SERIAL" ] || die "no running emulator found (physical devices are ignored)"
fi

API="$("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
[ "$API" -ge 24 ] 2>/dev/null || die "$SERIAL runs API '$API'; Maestro requires API 24+"

adb_emu() {
  "$ADB" -s "$SERIAL" "$@"
}

# Run a Maestro flow against the selected emulator. If MAESTRO_OUT_DIR is set
# (e.g. in CI), capture debug output under a per-flow subdirectory.
run_maestro() {
  local flow="$1"
  local name
  name="$(basename "$flow" .yaml)"
  local extra=()
  if [ -n "${MAESTRO_OUT_DIR:-}" ]; then
    mkdir -p "$MAESTRO_OUT_DIR/$name"
    extra+=(--debug-output "$MAESTRO_OUT_DIR/$name" --flatten-debug-output)
  fi
  maestro --device "$SERIAL" test -e APP_ID="$PKG" "${extra[@]}" "$flow"
}
