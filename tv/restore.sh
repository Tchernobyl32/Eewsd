#!/usr/bin/env bash
# Puts the TV back the way the first backup found it:
#   re-enables every package these scripts disabled, restores changed settings,
#   restores the original home screen, and (if you agree) uninstalls TV Home.
# Safe to run more than once. Works even if changes.log was lost: it also re-enables
# anything that was enabled in the first backup but is disabled now.
#
# Usage: tv/restore.sh           restore the selected TV (tv-backups/.current-tv)
#        TV=192.168.1.42:5555 tv/restore.sh
#        tv/restore.sh --keep-launcher   restore everything but leave TV Home installed
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_tv

keep_launcher=0; [ "${1:-}" = "--keep-launcher" ] && keep_launcher=1

backups=( $(ls -1d "$DEV_DIR"/backup-* 2>/dev/null | sort) )
[ ${#backups[@]} -gt 0 ] || die "No backups for $SERIAL in $DEV_DIR"
first="${backups[0]}"
info "Restoring $SERIAL using ${#backups[@]} backup(s); original state from $first"

RESTORE_DIR="$DEV_DIR/restore-$(date +%Y%m%d-%H%M%S)"
SHOTS="$RESTORE_DIR/screenshots"; mkdir -p "$SHOTS"

# All logged changes, newest first.
all="$RESTORE_DIR/all-changes.tsv"
for b in "${backups[@]}"; do [ -f "$b/changes.log" ] && cat "$b/changes.log"; done | sort -r >"$all"
info "$(grep -c . "$all") logged change(s) to undo"

# 1) Packages
while IFS=$'\t' read -r ts action; do
  case "$action" in disable\ *) enable_pkg "${action#disable }" ;; esac
done <"$all"

# Safety net: anything enabled originally but disabled now (except TV Home itself).
while read -r line; do
  p="${line#package:}"
  [ "$p" = "$HOME_PKG" ] && continue
  if pkg_disabled "$p"; then info "re-enabling $p (enabled in original backup)"; enable_pkg "$p"; fi
done <"$first/packages-enabled.txt"

# 2) Settings, newest change first so the oldest (original) value wins.
while IFS=$'\t' read -r ts action; do
  case "$action" in
    setting\ *)
      read -r _ ns key old <<<"$action"
      if [ "$old" = null ]; then ash settings delete "$ns" "$key" >/dev/null; else ash settings put "$ns" "$key" "$old" >/dev/null; fi
      ok "$ns/$key -> $old" ;;
  esac
done <"$all"

# 3) Home screen: the oldest logged original.
orig_home="$(awk -F'\t' '$2 ~ /^home /{sub(/^home /,"",$2); h=$2} END{print h}' "$all")"
[ -z "$orig_home" ] && orig_home="$(tail -1 "$first/home-activity.txt")"
if [ -n "$orig_home" ] && [[ "$orig_home" == */* ]]; then
  ash cmd package set-home-activity "$orig_home" >/dev/null
  ok "home screen set back to $orig_home"
fi

# 4) TV Home itself
if pkg_exists "$HOME_PKG" && [ $keep_launcher = 0 ]; then
  if ask "Uninstall TV Home (the launcher these scripts installed)?" y; then
    a uninstall "$HOME_PKG" | tail -1
  fi
fi

# 5) Check
go_home
shot restored-home
now_home="$(current_home)"
echo
ok "Home screen now: $now_home (focus: $(focused_pkg))"
still="$(for b in "${backups[@]}"; do awk -F'\t' '$2 ~ /^disable /{sub(/^disable /,"",$2); print $2}' "$b/changes.log" 2>/dev/null; done | sort -u | while read -r p; do pkg_disabled "$p" && echo "$p"; done)"
if [ -n "$still" ]; then warn "Still disabled (re-enable failed): $still"; else ok "All packages these scripts disabled are enabled again."; fi
for b in "${backups[@]}"; do [ -f "$b/changes.log" ] && mv "$b/changes.log" "$b/changes.restored-$(date +%Y%m%d-%H%M%S).log"; done
ok "Restore finished. Screenshot: $SHOTS"
