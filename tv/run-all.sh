#!/usr/bin/env bash
# Whole flow: find the TV, back up, debloat, install TV Home. Stops at the first failure.
# Usage: tv/run-all.sh [tv-ip]
set -euo pipefail
d="$(cd "$(dirname "$0")" && pwd)"
"$d/find-tv.sh" "$@"
"$d/backup.sh"
"$d/debloat.sh"
"$d/install-home.sh"
echo
echo "All done. Undo everything any time with: $d/restore.sh"
