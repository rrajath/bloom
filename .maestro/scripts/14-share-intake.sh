#!/usr/bin/env bash
# Journey 14 (M6): share sheet over the sharing app.
#
# Seeds the debug vault plus two share templates (DebugTestVault.ShareTemplates),
# opens a page in the browser, then fires real ACTION_SEND intents at
# ShareReceiverActivity and drives the sheet that appears over the browser:
#   1. swipe down        -> saved to the default destination (inbox.org)
#   2. Don't Save        -> written nowhere in the vault
#   3. one-tap template  -> saved to the template's file, confirmation, Done
#   4. editor template   -> Capture Editor in the share task; Save writes the
#                           template's file and returns to the browser
# Every write is asserted on the file's bytes on disk. Finally Bloom is
# reopened to confirm the default-destination share shows in inbox.org's Outline.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

BROWSER_URL="https://example.com/"
TEMPLATE_FILE="reading-list.org" # DebugTestVault.ShareTemplates.TARGET_FILE

SWIPE_TEXT="Shared from Maestro M6"
DISCARD_TEXT="Discarded share from Maestro M6"
ONE_TAP_TEXT="One-tap share from Maestro M6"
EDITOR_TEXT="Editor share from Maestro M6"

echo "== Journey 14: share sheet ($SERIAL, API $API) =="

# Fire ACTION_SEND at the share activity, as a browser's share sheet would.
share() {
  adb_emu shell "am start \
    -a android.intent.action.SEND \
    -t text/plain \
    -n '$PKG/com.rrajath.grove.capture.ShareReceiverActivity' \
    --es android.intent.extra.TEXT '$1'" >/dev/null
}

# Wait up to 15s for a fixed string to appear in a vault file on disk.
wait_in_file() {
  local text="$1" file="$2"
  for _ in $(seq 1 30); do
    if adb_emu shell "grep -qF '$text' '$VAULT/$file'" 2>/dev/null; then
      return 0
    fi
    sleep 0.5
  done
  die "'$text' did not land in $VAULT/$file within 15s"
}

# The package owning the focused window (the app the user is looking at).
focused_package() {
  # Read the whole dump before parsing: awk exiting early would SIGPIPE adb,
  # which pipefail + set -e turn into a silent script exit.
  local dump
  dump="$(adb_emu shell dumpsys window | tr -d '\r')" || true
  printf '%s\n' "$dump" \
    | awk '/mCurrentFocus=Window\{/ { sub(/.*\{[^ ]+ [^ ]+ /, ""); sub(/\/.*/, ""); print; exit }' || true
}

open_browser() {
  adb_emu shell "am start -a android.intent.action.VIEW -d '$BROWSER_URL'" >/dev/null
  BROWSER_PKG=""
  for _ in $(seq 1 20); do
    BROWSER_PKG="$(focused_package)"
    if [ -n "$BROWSER_PKG" ] && [ "$BROWSER_PKG" != "$PKG" ]; then
      break
    fi
    sleep 0.5
  done
  [ -n "$BROWSER_PKG" ] && [ "$BROWSER_PKG" != "$PKG" ] || die "no browser came to the front for $BROWSER_URL"
  echo "browser: $BROWSER_PKG"
}

run_maestro "$ROOT/subflows/launch-seeded-share.yaml"
open_browser

# 1. Swipe the sheet down: the share goes to the default destination.
share "$SWIPE_TEXT"
run_maestro "$ROOT/subflows/share-swipe-down.yaml"
wait_in_file "$SWIPE_TEXT" inbox.org
echo "PASS: swipe down saved to inbox.org"

# 2. Don't Save: nothing is written anywhere in the vault.
share "$DISCARD_TEXT"
run_maestro "$ROOT/subflows/share-dont-save.yaml"
sleep 2 # give any (wrong) background write time to land before checking
if adb_emu shell "grep -rqF '$DISCARD_TEXT' '$VAULT'" 2>/dev/null; then
  die "Don't Save wrote '$DISCARD_TEXT' to the vault"
fi
echo "PASS: Don't Save wrote nothing"

# 3. One-tap template: saved to the template's file, not the default.
share "$ONE_TAP_TEXT"
run_maestro "$ROOT/subflows/share-one-tap.yaml"
wait_in_file "$ONE_TAP_TEXT" "$TEMPLATE_FILE"
if adb_emu shell "grep -qF '$ONE_TAP_TEXT' '$VAULT/inbox.org'" 2>/dev/null; then
  die "one-tap template share also landed in inbox.org"
fi
echo "PASS: one-tap template saved to $TEMPLATE_FILE"

# 4. Editor template: Save writes the template's file and returns to the browser.
share "$EDITOR_TEXT"
run_maestro "$ROOT/subflows/share-editor-save.yaml"
wait_in_file "$EDITOR_TEXT" "$TEMPLATE_FILE"
wait_in_file "Typed in the editor" "$TEMPLATE_FILE"
back=""
for _ in $(seq 1 20); do
  back="$(focused_package)"
  [ "$back" = "$BROWSER_PKG" ] && break
  sleep 0.5
done
[ "$back" = "$BROWSER_PKG" ] || die "after Save the focus is on '$back', not the browser ($BROWSER_PKG)"
echo "PASS: editor template saved to $TEMPLATE_FILE and returned to the browser"

# Reopen Bloom without re-seeding and confirm the swiped share shows in Outline.
run_maestro "$ROOT/subflows/share-verify-inbox.yaml"
echo "PASS: Journey 14 (share sheet)"
