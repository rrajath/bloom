#!/usr/bin/env bash
# Journey 16 (M6): Clock in from a reminder notification action.
#
# Seeds the debug vault, grants notification + exact-alarm permissions, pushes
# a TODO task scheduled for the next whole minute (device clock), triggers sync
# so ReminderReconciler arms a real AlarmManager alarm, backgrounds Bloom,
# waits for ReminderAlarmReceiver to post the notification, expands the shade,
# taps "Clock in", asserts an open CLOCK: entry was written to the .org file,
# and verifies the running clock card appears in Bloom's navigation drawer.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

TASK_TITLE="Maestro reminder task"
NOTE_FILE="reminder-clock.org"

echo "== Journey 16: reminder notification clock-in ($SERIAL, API $API) =="

run_maestro "$ROOT/subflows/launch-seeded.yaml"

if [ "$API" -ge 33 ]; then
  adb_emu shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null
fi
if [ "$API" -ge 31 ]; then
  adb_emu shell cmd appops set "$PKG" SCHEDULE_EXACT_ALARM allow >/dev/null
fi

# Schedule for the next whole minute in the device's own timezone (or +2 min
# if <30s remain in the current minute, so sync always finishes before trigger
# even on a slow CI emulator where trigger-sync can take 10-15s).
# Toybox `date -d @epoch` on API 24 formats in UTC regardless of device TZ, so
# format on the host using the device's `persist.sys.timezone`.
epoch="$(adb_emu shell date +%s | tr -d '\r')"
device_tz="$(adb_emu shell getprop persist.sys.timezone | tr -d '\r')"
[ -n "$device_tz" ] || device_tz="UTC"
sec=$((epoch % 60))
if [ "$sec" -ge 30 ]; then
  target=$((epoch + 120 - sec))
else
  target=$((epoch + 60 - sec))
fi
stamp="$(TZ="$device_tz" python3 -c "import datetime, sys; print(datetime.datetime.fromtimestamp(int(sys.argv[1])).strftime('%Y-%m-%d %a %H:%M'))" "$target")"
echo "Scheduling '$TASK_TITLE' for <$stamp> ($device_tz)"

dump_diagnostics() {
  echo "--- diagnostics ($SERIAL, API $API) ---" >&2
  echo "device date: $(adb_emu shell date 2>/dev/null | tr -d '\r') (epoch=$(adb_emu shell date +%s 2>/dev/null | tr -d '\r'), tz=$(adb_emu shell getprop persist.sys.timezone 2>/dev/null | tr -d '\r'))" >&2
  echo "vault note:" >&2
  adb_emu shell "ls -la '$VAULT/$NOTE_FILE' && cat '$VAULT/$NOTE_FILE'" >&2 2>&1 || true
  echo "dumpsys alarm ($PKG):" >&2
  adb_emu shell dumpsys alarm 2>/dev/null | grep -B 1 -A 5 "$PKG" >&2 || echo "(none)" >&2
  echo "dumpsys notification ($PKG):" >&2
  adb_emu shell dumpsys notification --noredact 2>/dev/null | grep -A 45 "pkg=$PKG" | head -n 120 >&2 || echo "(none)" >&2
  echo "recent logcat ($PKG / Reminder / AlarmManager / Notification):" >&2
  adb_emu shell logcat -d -t 200 2>/dev/null | grep -iE "$PKG|Reminder|AlarmManager|Notification|AndroidRuntime" | tail -n 60 >&2 || true
  echo "--- end diagnostics ---" >&2
}

alarm_armed() {
  adb_emu shell dumpsys alarm 2>/dev/null | grep -qF "ReminderAlarmReceiver"
}

tmpfile="$(mktemp)"
trap 'rm -f "$tmpfile"' EXIT
cat > "$tmpfile" <<EOF
#+TITLE: Reminder clock test

* TODO $TASK_TITLE
SCHEDULED: <$stamp>
EOF

adb_emu push "$tmpfile" "$VAULT/$NOTE_FILE" >/dev/null

# Sync so ReminderReconciler parses reminder-clock.org and arms AlarmManager.
# Verify the alarm actually landed in AlarmManager before backgrounding Bloom;
# retry the pull-to-refresh once if the first swipe raced startup or missed.
armed=0
for attempt in 1 2; do
  run_maestro "$ROOT/subflows/trigger-sync.yaml"
  for _ in $(seq 1 10); do
    if alarm_armed; then
      armed=1
      break 2
    fi
    sleep 1
  done
  echo "Warning: ReminderAlarmReceiver not yet in dumpsys alarm after sync attempt $attempt" >&2
done
if [ "$armed" -ne 1 ]; then
  dump_diagnostics
  die "ReminderAlarmReceiver was not armed in AlarmManager after sync"
fi
echo "PASS: ReminderAlarmReceiver armed in AlarmManager"

# Background Bloom so the alarm fires and Clock in runs headlessly.
adb_emu shell input keyevent KEYCODE_HOME

echo "Waiting for reminder notification to fire..."
fired=0
for _ in $(seq 1 60); do
  if adb_emu shell dumpsys notification --noredact 2>/dev/null \
    | grep -A 45 "pkg=$PKG" | grep -qF "$TASK_TITLE"; then
    fired=1
    break
  fi
  sleep 2
done
if [ "$fired" -ne 1 ]; then
  dump_diagnostics
  die "reminder notification for '$TASK_TITLE' did not appear within 120s"
fi
echo "PASS: reminder notification posted"

# Expand the shade and tap the "Clock in" notification action.
adb_emu shell cmd statusbar expand-notifications
sleep 1
run_maestro "$ROOT/subflows/reminder-tap-clock-in.yaml"
adb_emu shell cmd statusbar collapse || true

# Verify ReminderActionReceiver -> ClockService wrote an open CLOCK: line on disk.
clocked=0
for _ in $(seq 1 20); do
  if adb_emu shell "grep -qE 'CLOCK: \[' '$VAULT/$NOTE_FILE'" 2>/dev/null; then
    clocked=1
    break
  fi
  sleep 0.5
done
[ "$clocked" -eq 1 ] || die "open CLOCK: entry not written to $VAULT/$NOTE_FILE within 10s"
echo "PASS: open CLOCK: entry written to $NOTE_FILE on disk"

# Reopen Bloom without re-seeding and confirm the running clock appears in the drawer.
run_maestro "$ROOT/subflows/reminder-verify-clock.yaml"
echo "PASS: Journey 16 (reminder notification clock-in)"
