#!/usr/bin/env bash
# Snapshots the TV's state before anything changes: package states, settings, default
# home, device info, plus a "before" screenshot. Writes tv-backups/<tv>/backup-<time>/.
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_tv

BACKUP_DIR="$DEV_DIR/backup-$(date +%Y%m%d-%H%M%S)"
SHOTS="$BACKUP_DIR/screenshots"
mkdir -p "$SHOTS"
info "Backing up $SERIAL to $BACKUP_DIR"

save() { # file cmd...
  local f="$BACKUP_DIR/$1"; shift
  ash "$@" >"$f"
  [ -s "$f" ] && ok "$(basename "$f") ($(wc -l <"$f" | tr -d ' ') lines)" || warn "$(basename "$f") is empty"
}

save device-props.txt        getprop
save packages-all.txt        pm list packages -u -f
save packages-enabled.txt    pm list packages -e
save packages-disabled.txt   pm list packages -d
save packages-system.txt     pm list packages -s
save packages-thirdparty.txt pm list packages -3
save settings-global.txt     settings list global
save settings-secure.txt     settings list secure
save settings-system.txt     settings list system
save home-activity.txt       cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
save launcher-apps.txt       cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER
ash dumpsys meminfo | head -40 >"$BACKUP_DIR/meminfo-before.txt"

# The changing scripts refuse to run without these two files.
[ -s "$BACKUP_DIR/packages-enabled.txt" ] || die "Package list backup failed; nothing changed."
[ -s "$BACKUP_DIR/home-activity.txt" ]    || die "Home activity backup failed; nothing changed."
: >"$BACKUP_DIR/changes.log"

go_home
shot before-home
ok "Backup complete. Home screen is $(tail -1 "$BACKUP_DIR/home-activity.txt"). Next: tv/debloat.sh"
