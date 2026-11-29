#!/usr/bin/env bash
# Runs the whole flow and the restore against a fake TV (tv/test/fake-adb), no real TV needed.
# Usage: tv/test/dry-run.sh          normal TV
#        MOCK_STUCK=1 tv/test/dry-run.sh   TV whose setup wizard grabs Home: checks auto-rollback
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d)"
mkdir -p "$work/bin" "$work/state"
cp "$here/fake-adb" "$work/bin/adb"; chmod +x "$work/bin/adb"
export PATH="$work/bin:$PATH" MOCK_STATE="$work/state" STATE_DIR="$work/backups" ASSUME_YES=1
"$here/../run-all.sh" 192.168.1.50 || echo "(run-all stopped; expected with MOCK_STUCK=1)"
"$here/../restore.sh"
python3 - "$work/state/tv.json" <<'PY'
import json, sys
s = json.load(open(sys.argv[1]))
off = [p for p, e in s["pk"].items() if not e]
print("disabled after restore:", off or "none")
print("settings after restore:", s["set"])
assert not off and s["set"] == {"global": {"window_animation_scale": "1.0"}}, "restore incomplete"
print("DRY RUN PASSED")
PY
