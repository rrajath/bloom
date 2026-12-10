#!/usr/bin/env bash
# Widget tap latency: how long a home-screen widget takes to show the result of
# a tap, measured from what the screen shows.
#
#   scripts/widget-tap-latency.sh [options]
#   scripts/widget-tap-latency.sh --preset month-agenda --mode warm --runs 5
#   scripts/widget-tap-latency.sh --preset month-agenda --mode idle --runs 3
#   scripts/widget-tap-latency.sh --tap 540,450 --tap 790,450 --region 98,880,982,1737
#
# Purpose: before/after numbers for widget work (the widget-view-budget change).
# Each run records the screen with `screenrecord`, taps a day with `input tap`,
# then diffs consecutive video frames with ffmpeg and Python. It reports, per
# run, the milliseconds from the first frame where the launcher's press ripple
# shows at the tap point to the first frame where the watched region (the
# widget's day list) changes, then the median. It needs no timing logs in the
# app. Run it by hand; it never runs in CI.
#
# The ripple is the tap's only on-screen mark: screen recordings leave out
# Android's "Show taps" spot. A run fails, rather than printing 0 ms, when the
# ripple and the redraw land in the same frame. That happens on Week strip,
# whose filled day pills show almost no ripple, so it has no preset.
#
# Modes:
#   warm  One untimed priming tap, then a timed tap every --gap seconds (default
#         10), so Glance's session stays live between taps.
#   idle  Each timed tap waits 65 s first (Glance's session has expired, Bloom
#         is still running). Three runs take about 3.5 minutes.
#
# The preset finds the widget on the launcher by its label (it swipes through
# the home pages from the first one), taps two day cells that have entries in
# turn, and watches the area below the day grid:
#   month-agenda  "Month and day agenda"
# It reads English content descriptions, so the emulator must use an English
# locale. Without a preset, give --tap (once or more; runs cycle
# through them) and --region LEFT,TOP,RIGHT,BOTTOM in screen pixels, with the
# widget already on screen.
#
# Device: emulators only. A physical device is never used, even when it is the
# only one connected. Pick one with --serial emulator-5554 (or
# LATENCY_SERIAL); with none set, the first running emulator is used. The
# reference emulator is the Pixel_9_Widgets AVD, which has every widget placed.
#
# Requirements: adb, ffmpeg (with ffprobe) and python3 on the host. ffmpeg is a
# developer-only requirement: `brew install ffmpeg`, or your package manager.
#
# Build under test: the placed widgets belong to `com.rrajath.grove`, so
# measure a release build signed with the debug key, installed over the one
# already there (a build signed with another key can't replace it without
# uninstalling, which removes the widgets):
#   ./gradlew assembleRelease
#   "$ANDROID_HOME"/build-tools/<version>/apksigner sign \
#     --ks ~/.android/debug.keystore --ks-pass pass:android \
#     --ks-key-alias androiddebugkey \
#     --out build/app-release-debugkey.apk \
#     app/build/outputs/apk/release/app-release-unsigned.apk
#   adb -s emulator-5554 install -r build/app-release-debugkey.apk
# Then open Bloom once so the widgets redraw from the new build.
#
# Options:
#   --serial S        emulator serial (default: LATENCY_SERIAL or first emulator)
#   --preset NAME     month-agenda
#   --tap X,Y         a tap point (repeatable); used instead of a preset
#   --region L,T,R,B  the region whose change marks "visible" (with --tap)
#   --mode M          warm | idle (default warm)
#   --runs N          timed runs (default 5)
#   --gap S           seconds between warm taps (default 10)
#   --keep            keep the recordings in build/widget-tap-latency/
#   -h, --help        print this header
#
# Exit status is non-zero if setup fails or any run finds no ripple, no change
# in the region, or both in one frame.
set -euo pipefail

die() { echo "error: $*" >&2; exit 1; }
usage() { sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; }

SERIAL="${LATENCY_SERIAL:-}"
PRESET=""
TAPS=()
REGION=""
MODE=warm
RUNS=5
GAP=10
KEEP=0
IDLE_WAIT=65

while [ $# -gt 0 ]; do
  case "$1" in
    --serial) SERIAL="${2:?}"; shift 2 ;;
    --preset) PRESET="${2:?}"; shift 2 ;;
    --tap) TAPS+=("${2:?}"); shift 2 ;;
    --region) REGION="${2:?}"; shift 2 ;;
    --mode) MODE="${2:?}"; shift 2 ;;
    --runs) RUNS="${2:?}"; shift 2 ;;
    --gap) GAP="${2:?}"; shift 2 ;;
    --keep) KEEP=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "unknown option '$1' (see --help)" ;;
  esac
done

case "$MODE" in warm|idle) ;; *) die "--mode must be warm or idle" ;; esac
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || die "--runs must be a positive number"
[[ "$GAP" =~ ^[0-9]+$ ]] || die "--gap must be a whole number of seconds"
if [ -n "$PRESET" ]; then
  [ ${#TAPS[@]} -eq 0 ] && [ -z "$REGION" ] || die "give either --preset or --tap/--region, not both"
  case "$PRESET" in
    month-agenda) LABEL="Month and day agenda" ;;
    *) die "unknown preset '$PRESET' (month-agenda)" ;;
  esac
else
  [ ${#TAPS[@]} -gt 0 ] && [ -n "$REGION" ] || die "give --preset, or --tap and --region (see --help)"
  for t in "${TAPS[@]}"; do [[ "$t" =~ ^[0-9]+,[0-9]+$ ]] || die "--tap '$t' is not X,Y"; done
  [[ "$REGION" =~ ^[0-9]+,[0-9]+,[0-9]+,[0-9]+$ ]] || die "--region '$REGION' is not L,T,R,B"
fi

command -v ffmpeg >/dev/null || die "ffmpeg not found; install it (brew install ffmpeg)"
command -v ffprobe >/dev/null || die "ffprobe not found; it ships with ffmpeg"
command -v python3 >/dev/null || die "python3 not found"

cd "$(git rev-parse --show-toplevel)"
OUT=build/widget-tap-latency
mkdir -p "$OUT"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
[ -x "$ADB" ] || ADB="$(command -v adb || true)"
[ -n "$ADB" ] || die "adb not found; set ANDROID_HOME"

running_emulators() {
  "$ADB" devices | awk 'NR > 1 && $2 == "device" && $1 ~ /^emulator-/ { print $1 }'
}

if [ -n "$SERIAL" ]; then
  [[ "$SERIAL" == emulator-* ]] || die "'$SERIAL' is not an emulator; this script never runs on a physical device"
  running_emulators | grep -qxF "$SERIAL" || die "emulator $SERIAL is not connected"
else
  SERIAL="$(running_emulators | head -n1)"
  [ -n "$SERIAL" ] || die "no emulator running; start one (the reference is the Pixel_9_Widgets AVD)"
fi
adb_() { "$ADB" -s "$SERIAL" "$@"; }
AVD="$(adb_ emu avd name 2>/dev/null | head -n1 | tr -d '\r')"
echo "device: $SERIAL (${AVD:-unknown AVD})"

# Finds the preset's widget and prints three lines: tap A, tap B, region.
locate_preset() {
  local xml="$OUT/ui.xml" page size w h
  adb_ shell input keyevent KEYCODE_HOME
  sleep 1
  adb_ shell input keyevent KEYCODE_HOME
  sleep 1.5
  size="$(adb_ shell wm size | awk -F': ' '/size/ { print $2 }' | tail -n1 | tr -d '\r')"
  w="${size%x*}"; h="${size#*x}"
  for page in 0 1 2 3 4 5; do
    adb_ shell uiautomator dump /sdcard/widget-tap-latency.xml >/dev/null
    adb_ pull /sdcard/widget-tap-latency.xml "$xml" >/dev/null 2>&1
    if python3 - "$xml" "$LABEL" <<'PY'
import re, sys
xml, label = open(sys.argv[1], encoding="utf-8").read(), sys.argv[2]
nodes = re.findall(r"<node [^>]*?/?>|</node>", xml)
attr = lambda n, k: (re.search(r' %s="([^"]*)"' % k, n) or [None, ""])[1]
box = lambda b: tuple(int(v) for v in re.findall(r"-?\d+", b))
# Walk the tree to collect the nodes inside the widget's host view.
depth, host_depth, host, inside = 0, None, None, []
for n in nodes:
    if n == "</node>":
        depth -= 1
        if host_depth is not None and depth < host_depth:
            break
        continue
    if host_depth is None and attr(n, "content-desc") == label and "AppWidgetHostView" in attr(n, "class"):
        host_depth, host = depth + 1, box(attr(n, "bounds"))
    elif host_depth is not None:
        inside.append(n)
    if not n.endswith("/>"):
        depth += 1
if host is None:
    sys.exit(1)
day = re.compile(r"(January|February|March|April|May|June|July|August|September|October|November|December) \d{1,2}, \d{4}")
cells = [(attr(n, "content-desc"), box(attr(n, "bounds"))) for n in inside if day.search(attr(n, "content-desc"))]
if not cells:
    sys.exit("no day cells found in the widget (is the emulator in English?)")
busy = [c for c in cells if "item" in c[0] and "selected" not in c[0]]
if len(busy) < 2:
    sys.exit("fewer than two unselected days with entries; add entries to the vault")
a, b = busy[len(busy) // 2 - 1], busy[len(busy) // 2]
centre = lambda r: "%d,%d" % ((r[0] + r[2]) // 2, (r[1] + r[3]) // 2)
grid_bottom = max(r[3] for _, r in cells)
print(centre(a[1]))
print(centre(b[1]))
print("%d,%d,%d,%d" % (host[0] + 8, grid_bottom + 12, host[2] - 8, host[3] - 8))
PY
    then
      return 0
    fi
    adb_ shell input swipe $((w * 5 / 6)) $((h / 2)) $((w / 7)) $((h / 2)) 120
    sleep 1.5
  done
  return 1
}

if [ -n "$PRESET" ]; then
  found="$(locate_preset)" || die "widget '$LABEL' not found on the first six home pages"
  TAPS=()
  while IFS= read -r line; do TAPS+=("$line"); done <<<"$found"
  [ ${#TAPS[@]} -eq 3 ] || die "could not read the widget's layout"
  REGION="${TAPS[2]}"
  TAPS=("${TAPS[0]}" "${TAPS[1]}")
fi
echo "taps: ${TAPS[*]}  region: $REGION  mode: $MODE  runs: $RUNS"

# Prints the ripple-to-visible milliseconds for one recording, or fails.
analyse() {
  python3 - "$1" "$2" "$3" <<'PY'
import subprocess, sys
video, tap, region = sys.argv[1], sys.argv[2], sys.argv[3]
tx, ty = map(int, tap.split(","))
l, t, r, b = map(int, region.split(","))
R = 30  # half-size of the box watched for the press ripple

def frames(x0, y0, x1, y1, shrink=1):
    """Returns the grey pixels of every frame of the video, cropped and shrunk."""
    w, h = (x1 - x0) // shrink * shrink, (y1 - y0) // shrink * shrink
    cmd = ["ffmpeg", "-v", "error", "-i", video, "-fps_mode", "passthrough",
           "-vf", "crop=%d:%d:%d:%d,scale=%d:%d:flags=area,format=gray"
           % (w, h, x0, y0, w // shrink, h // shrink),
           "-f", "rawvideo", "-"]
    data = subprocess.run(cmd, capture_output=True, check=True).stdout
    size = (w // shrink) * (h // shrink)
    return [data[i:i + size] for i in range(0, len(data) - size + 1, size)]

times = [float(v) for v in subprocess.run(
    ["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
     "frame=pts_time", "-of", "csv=p=0", video],
    capture_output=True, text=True, check=True).stdout.split()]

def first_change(fs, start=1):
    """Index of the first frame from `start` on that differs from the frame before it."""
    for i in range(max(start, 1), len(fs)):
        a, c = fs[i - 1], fs[i]
        changed = sum(1 for p, q in zip(a, c) if abs(p - q) > 24)
        if changed > max(20, len(c) // 200):
            return i
    return None

ripple_frames = frames(tx - R, ty - R, tx + R, ty + R)
region_frames = frames(l, t, r, b, shrink=4)
n = min(len(times), len(ripple_frames), len(region_frames))
ripple = first_change(ripple_frames[:n])
if ripple is None:
    sys.exit("no press ripple found at %s" % tap)
shown = first_change(region_frames[:n], ripple)
if shown is None:
    sys.exit("the region never changed after the tap")
if shown == ripple:
    sys.exit("the ripple and the redraw are in the same frame; the tap time is unknown")
print(round((times[shown] - times[ripple]) * 1000))
PY
}

# Records the screen around one tap and prints its latency.
record_and_tap() {
  local i="$1" tap="$2" remote="/sdcard/widget-tap-latency-$1.mp4" local_="$OUT/run-$1.mp4" rec
  adb_ shell rm -f "$remote"
  adb_ shell screenrecord --time-limit 4 --bit-rate 20000000 "$remote" &
  rec=$!
  sleep 1.2
  adb_ shell input tap "${tap%,*}" "${tap#*,}"
  wait "$rec" || true
  sleep 0.5
  adb_ pull "$remote" "$local_" >/dev/null 2>&1
  adb_ shell rm -f "$remote"
  analyse "$local_" "$tap" "$REGION"
}

results=()
if [ "$MODE" = warm ]; then
  echo "priming tap at ${TAPS[0]}"
  adb_ shell input tap "${TAPS[0]%,*}" "${TAPS[0]#*,}"
  sleep "$GAP"
fi
for i in $(seq 1 "$RUNS"); do
  tap="${TAPS[$(( i % ${#TAPS[@]} ))]}"
  if [ "$MODE" = idle ]; then
    echo "run $i: waiting ${IDLE_WAIT}s idle"
    sleep "$IDLE_WAIT"
  fi
  ms="$(record_and_tap "$i" "$tap")" || die "run $i failed"
  echo "run $i ($MODE, tap $tap): ${ms} ms"
  results+=("$ms")
  if [ "$MODE" = warm ] && [ "$i" -lt "$RUNS" ]; then sleep "$GAP"; fi
done

median="$(printf '%s\n' "${results[@]}" | sort -n | awk '{ v[NR] = $1 } END { if (NR % 2) print v[(NR + 1) / 2]; else print (v[NR / 2] + v[NR / 2 + 1]) / 2 }')"
echo "median ($MODE, $RUNS runs): ${median} ms"

[ "$KEEP" -eq 1 ] || rm -f "$OUT"/run-*.mp4 "$OUT/ui.xml"
