#!/usr/bin/env bash
# Runs the script-driven Maestro journeys (share-sheet intake, external file
# change while editing, reminder notification clock-in, calendar day-sheet
# toggle) on an emulator.
#
# Called by the `e2e-maestro` CI job after `maestro test .maestro/flows`, and
# runnable locally against a single emulator (set MAESTRO_SERIAL=emulator-NNNN
# if multiple emulators are running; physical devices are ignored).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

"$ROOT/scripts/14-share-intake.sh"
"$ROOT/scripts/15-external-file-change.sh"
"$ROOT/scripts/16-reminder-clock-in.sh"
"$ROOT/scripts/17-calendar.sh"
