#!/usr/bin/env bash
# Journey 17: Agenda Calendar tab, Month view, Day Detail sheet, toggle done.
#
# The calendar places a heading only on the date written on it, so the vault
# needs a heading dated *today* on the emulator. Bundled fixtures have fixed
# dates, so this script clears the app, writes calendar.org with today's date
# into the direct test vault, and launches without the fixture seed (which
# would wipe the pushed file). After the UI flow ticks the checkbox, the file
# on disk must show the heading as DONE.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

echo "== Journey 17: calendar day sheet toggle ($SERIAL, API $API) =="

# The emulator's own date, so a host in another timezone can't pick the wrong day.
today="$(adb_emu shell date +%Y-%m-%d | tr -d '\r')"
weekday="$(adb_emu shell date +%a | tr -d '\r')"

adb_emu shell pm clear "$PKG" >/dev/null
adb_emu shell "mkdir -p '$VAULT'"

tmpfile="$(mktemp)"
trap 'rm -f "$tmpfile"' EXIT
cat > "$tmpfile" <<EOF
#+TITLE: Calendar journey

* TODO Calendar journey task
SCHEDULED: <$today $weekday>
EOF
adb_emu push "$tmpfile" "$VAULT/calendar.org" >/dev/null
echo "PASS: pushed calendar.org scheduled for $today"

maestro --device "$SERIAL" test -e APP_ID="$PKG" -e TODAY="$today" \
  ${MAESTRO_OUT_DIR:+--debug-output "$MAESTRO_OUT_DIR/17-calendar" --flatten-debug-output} \
  "$ROOT/subflows/calendar-month-day-sheet-toggle.yaml"

# The toggle goes through the vault write path; the stored bytes are the truth.
for _ in 1 2 3 4 5 6 7 8 9 10; do
  if adb_emu shell cat "$VAULT/calendar.org" | tr -d '\r' | grep -q '^\* DONE Calendar journey task'; then
    echo "PASS: calendar.org shows the heading as DONE"
    echo "PASS: Journey 17 (calendar day sheet toggle)"
    exit 0
  fi
  sleep 1
done
echo "FAIL: calendar.org does not show the heading as DONE:" >&2
adb_emu shell cat "$VAULT/calendar.org" >&2
exit 1
