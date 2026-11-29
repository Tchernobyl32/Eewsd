#!/usr/bin/env bash
# Disables ads, telemetry and junk (reversibly) and asks about features you might use.
# Every change is logged in the latest backup's changes.log; tv/restore.sh undoes it.
#
# Usage: tv/debloat.sh            interactive
#        tv/debloat.sh --review   only list enabled system apps not covered by packages.conf
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_tv
require_backup
CONF="$TV_DIR/packages.conf"

if [ "${1:-}" = "--review" ]; then
  info "Enabled system apps on $SERIAL that packages.conf does not mention:"
  known="$(grep -v '^#' "$CONF" | cut -d'|' -f2)"
  ash pm list packages -s -e | sed 's/^package://' | sort | while read -r p; do
    grep -qx "$p" <<<"$known" || echo "  $p"
  done
  echo "Send me this list if you want more of it reviewed. Nothing was changed."
  exit 0
fi

info "Using backup $BACKUP_DIR"
go_home
shot debloat-start

# ---- AUTO group: present on this TV and still enabled ----
auto=()
while IFS='|' read -r grp pkg desc; do
  [ "$grp" = AUTO ] || continue
  pkg_enabled "$pkg" && auto+=("$pkg|$desc")
done < <(grep -v '^#' "$CONF" | grep '|')

if [ ${#auto[@]} -gt 0 ]; then
  echo
  info "Ads / telemetry / junk found on your TV:"
  for e in "${auto[@]}"; do printf '    %-50s %s\n' "${e%%|*}" "${e#*|}"; done
  if ask "Disable all of these?" y; then
    for e in "${auto[@]}"; do disable_pkg "${e%%|*}"; done
  elif ask "Choose one by one instead?" y; then
    for e in "${auto[@]}"; do ask "Disable ${e%%|*} (${e#*|})?" y && disable_pkg "${e%%|*}"; done
  fi
else
  ok "No known ad/telemetry packages enabled."
fi

# ---- ASK group: one by one, default keep ----
echo
info "Features you might use. Default is KEEP; answer y to disable."
while IFS='|' read -r grp pkg desc; do
  [ "$grp" = ASK ] || continue
  pkg_enabled "$pkg" || continue
  ask "Disable $pkg — $desc?" n && disable_pkg "$pkg"
done < <(grep -v '^#' "$CONF" | grep '|')

# ---- Speed: shorter system animations ----
echo
info "Speed tweak: halve system animation times (menus feel snappier)."
if ask "Set animation scales to 0.5x?" y; then
  for k in window_animation_scale transition_animation_scale animator_duration_scale; do
    set_setting global "$k" 0.5
  done
fi

# ---- Check: TV still healthy ----
echo
info "Checking the TV still works ..."
go_home
shot debloat-home
home="$(current_home)"
ok "Home screen: $home"
for p in com.google.android.katniss com.android.vending com.google.android.gms; do
  if pkg_exists "$p"; then pkg_enabled "$p" && ok "$p still enabled" || warn "$p is disabled!"; fi
done
ash dumpsys meminfo | head -40 >"$BACKUP_DIR/meminfo-after-debloat.txt"
ok "Debloat done. Changes: $(grep -c . "$CHANGES") logged in $CHANGES. Next: tv/install-home.sh"
