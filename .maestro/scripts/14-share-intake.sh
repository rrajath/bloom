#!/usr/bin/env bash
# Journey 14 (M6): Share-sheet intake into capture.
#
# Seeds the debug vault, sends Bloom to the background, fires a real Android
# ACTION_SEND intent at ShareReceiverActivity, asserts the shared text lands in
# inbox.org on disk, and reopens Bloom to verify it appears in inbox.org's
# Outline.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

SHARED_TEXT="Shared from Maestro M6"

echo "== Journey 14: share-sheet intake ($SERIAL, API $API) =="

run_maestro "$ROOT/subflows/launch-seeded.yaml"

# Background Bloom so we exercise the real headless ShareReceiverActivity path
# (Theme.NoDisplay, no MainActivity foregrounded).
adb_emu shell input keyevent KEYCODE_HOME
sleep 1

adb_emu shell "am start \
  -a android.intent.action.SEND \
  -t text/plain \
  -n '$PKG/com.rrajath.grove.capture.ShareReceiverActivity' \
  --es android.intent.extra.TEXT '$SHARED_TEXT'" >/dev/null

# Wait for ShareIntake.consumeShare to write inbox.org on disk.
found=0
for _ in $(seq 1 30); do
  if adb_emu shell "grep -qF '$SHARED_TEXT' '$VAULT/inbox.org'" 2>/dev/null; then
    found=1
    break
  fi
  sleep 0.5
done
[ "$found" -eq 1 ] || die "shared text did not land in $VAULT/inbox.org within 15s"
echo "PASS: shared text written to inbox.org on disk"

# Reopen Bloom without re-seeding and confirm the shared heading is visible in Outline.
run_maestro "$ROOT/subflows/share-verify-inbox.yaml"
echo "PASS: Journey 14 (share-sheet intake)"
