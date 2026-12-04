#!/usr/bin/env bash
# Journey 15 (M6): External file change while a note is open in the editor.
#
# Opens "How leaves work" (reading-list.org) in Edit mode, pushes a modified
# reading-list.org into the debug vault with `adb push` (simulating Syncthing),
# makes a local edit and taps Save, asserts the stale-file banner appears,
# taps Reload, and asserts the external edit is loaded in the editor.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=lib-emulator.sh
source "$ROOT/scripts/lib-emulator.sh"

echo "== Journey 15: external file change while editing ($SERIAL, API $API) =="

run_maestro "$ROOT/subflows/external-change-open-editor.yaml"

tmpfile="$(mktemp)"
trap 'rm -f "$tmpfile"' EXIT
cat > "$tmpfile" <<'EOF'
#+TITLE: Reading list

* Articles
** How leaves work
   The process of photosynthesis converts light into chemical energy.
   EXTERNAL-SYNCTHING-EDIT
** Rust ownership, revisited
   Notes on borrow-checker ergonomics.
EOF

# Push the external edit while the note stays open in the editor.
adb_emu push "$tmpfile" "$VAULT/reading-list.org" >/dev/null
echo "PASS: pushed external edit to $VAULT/reading-list.org"

run_maestro "$ROOT/subflows/external-change-save-and-reload.yaml"
echo "PASS: Journey 15 (external file change)"
