# Shared helpers for the TV scripts. Sourced, not run.
# shellcheck shell=bash

TV_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$TV_DIR/.." && pwd)"
STATE_DIR="${STATE_DIR:-$REPO_DIR/tv-backups}"
CURRENT_FILE="$STATE_DIR/.current-tv"
HOME_PKG="com.eewsd.tvhome"
HOME_COMPONENT="$HOME_PKG/.HomeActivity"

c_bold=$'\033[1m'; c_red=$'\033[31m'; c_grn=$'\033[32m'; c_yel=$'\033[33m'; c_off=$'\033[0m'
info() { printf '%s\n' "${c_bold}==>${c_off} $*"; }
ok()   { printf '%s\n' "${c_grn}OK${c_off}  $*"; }
warn() { printf '%s\n' "${c_yel}!!${c_off}  $*"; }
die()  { printf '%s\n' "${c_red}ERROR${c_off} $*" >&2; exit 1; }

need_adb() {
  command -v adb >/dev/null 2>&1 && return 0
  die "adb not found. Install Android platform-tools:
    macOS:   brew install android-platform-tools
    Debian:  sudo apt install adb
    Windows: use WSL or Git Bash with platform-tools from https://developer.android.com/tools/releases/platform-tools"
}

# ask "Question" default(y|n) -> returns 0 for yes
ask() {
  local q="$1" def="${2:-n}" hint ans
  [ "$def" = y ] && hint="[Y/n]" || hint="[y/N]"
  if [ -n "${ASSUME_YES:-}" ]; then echo "$q $hint -> $def (ASSUME_YES)"; [ "$def" = y ]; return; fi
  read -r -p "$q $hint " ans </dev/tty || ans=""
  ans="${ans:-$def}"
  case "$ans" in [Yy]*) return 0 ;; *) return 1 ;; esac
}

load_tv() {
  need_adb
  SERIAL="${TV:-}"
  [ -z "$SERIAL" ] && [ -f "$CURRENT_FILE" ] && SERIAL="$(cat "$CURRENT_FILE")"
  [ -n "$SERIAL" ] || die "No TV selected. Run tv/find-tv.sh first (or set TV=ip:port)."
  if [[ "$SERIAL" == *:* ]]; then adb connect "$SERIAL" >/dev/null 2>&1 || true; fi
  local st; st="$(adb -s "$SERIAL" get-state 2>/dev/null || true)"
  [ "$st" = device ] || die "TV $SERIAL not reachable (state: ${st:-offline}). Check it is on and run tv/find-tv.sh."
  # Backups are keyed by the TV's hardware serial, not ip:port: wireless debugging
  # changes port often, and a new port must still find the original backup.
  local hw; hw="$(adb -s "$SERIAL" shell getprop ro.serialno </dev/null 2>/dev/null | tr -d '\r' | tr -c 'A-Za-z0-9._-' '_')"
  [ -n "$hw" ] && [ "$hw" != "_" ] || hw="$(echo "$SERIAL" | tr -c 'A-Za-z0-9._-' '_')"
  DEV_DIR="$STATE_DIR/tv-$hw"
  if ! ls -d "$DEV_DIR"/backup-* >/dev/null 2>&1; then
    # Use (never move: Windows may lock it) a backup folder made under the old
    # ip:port naming: same IP, or the only such folder when connected by mDNS name.
    local ip="${SERIAL%%:*}" old=""
    old="$(ls -1d "$STATE_DIR/${ip}_"* 2>/dev/null | head -1)"
    if [ -z "$old" ] && [ "$(ls -1d "$STATE_DIR"/[0-9]*_* 2>/dev/null | wc -l | tr -d ' ')" = 1 ]; then
      old="$(ls -1d "$STATE_DIR"/[0-9]*_*)"
    fi
    if [ -n "$old" ] && ls -d "$old"/backup-* >/dev/null 2>&1; then
      DEV_DIR="$old"
    fi
  fi
  mkdir -p "$DEV_DIR"
}

a()   { adb -s "$SERIAL" "$@" </dev/null; }
ash() { adb -s "$SERIAL" shell "$@" </dev/null 2>&1 | tr -d '\r'; }

# Most recent backup for this TV. Changing scripts refuse to run without one.
require_backup() {
  BACKUP_DIR="$(ls -1d "$DEV_DIR"/backup-* 2>/dev/null | sort | tail -1)"
  [ -n "$BACKUP_DIR" ] && [ -f "$BACKUP_DIR/packages-enabled.txt" ] \
    || die "No backup for $SERIAL yet. Run tv/backup.sh first."
  CHANGES="$BACKUP_DIR/changes.log"
  SHOTS="$BACKUP_DIR/screenshots"
  mkdir -p "$SHOTS"
  touch "$CHANGES"
}

# Every change goes in changes.log so restore.sh can undo it.
log_change() { printf '%s\t%s\n' "$(date +%Y-%m-%dT%H:%M:%S)" "$*" >>"$CHANGES"; }

# shot NAME -> screenshots/NN-NAME.png, verified non-empty PNG.
shot() {
  local n; n=$(ls -1 "$SHOTS" 2>/dev/null | wc -l | tr -d ' ')
  local f; f="$SHOTS/$(printf '%02d' "$n")-$1.png"
  a exec-out screencap -p >"$f" 2>/dev/null
  if [ -s "$f" ] && head -c 4 "$f" | grep -q PNG; then
    ok "screenshot: $f"
  else
    rm -f "$f"; warn "screenshot failed for step '$1' (some DRM screens block capture)"
  fi
}

go_home() { a shell input keyevent KEYCODE_HOME; sleep 3; }

pkg_exists()   { ash pm list packages -u 2>/dev/null | grep -qx "package:$1"; }
pkg_enabled()  { ash pm list packages -e 2>/dev/null | grep -qx "package:$1"; }
pkg_disabled() { ash pm list packages -d 2>/dev/null | grep -qx "package:$1"; }

# Reversible disable for user 0. Never uninstalls.
disable_pkg() {
  local p="$1"
  pkg_exists "$p"  || { info "skip $p (not on this TV)"; return 0; }
  pkg_enabled "$p" || { info "skip $p (already disabled)"; return 0; }
  local out; out="$(ash pm disable-user --user 0 "$p")"
  if pkg_disabled "$p"; then
    log_change "disable $p"
    ok "disabled $p"
  else
    warn "could not disable $p: $out"
    return 1
  fi
}

enable_pkg() {
  local p="$1"
  pkg_exists "$p" || return 0
  ash pm enable --user 0 "$p" >/dev/null
  if pkg_enabled "$p"; then ok "enabled $p"; else warn "could not re-enable $p"; fi
}

# set_setting NS KEY VALUE, logging the old value (or "null").
set_setting() {
  local ns="$1" k="$2" v="$3" old
  old="$(ash settings get "$ns" "$k")"
  [ "$old" = "$v" ] && { info "setting $ns/$k already $v"; return 0; }
  ash settings put "$ns" "$k" "$v" >/dev/null
  if [ "$(ash settings get "$ns" "$k")" = "$v" ]; then
    log_change "setting $ns $k ${old:-null}"
    ok "$ns/$k: ${old:-null} -> $v"
  else
    warn "could not set $ns/$k"
  fi
}

current_home() {
  ash cmd package resolve-activity --brief -a android.intent.action.MAIN \
      -c android.intent.category.HOME | tail -1
}

# Package of the app on screen. Retries: right after a key press the TV can briefly
# report no focused window ("mCurrentFocus=null").
focused_pkg() {
  local p="" try
  for try in 1 2 3 4 5 6; do
    p="$(ash dumpsys activity activities 2>/dev/null \
          | grep -m1 -E 'topResumedActivity|mResumedActivity|ResumedActivity:' \
          | grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+' | head -1 | cut -d/ -f1)"
    [ -z "$p" ] && p="$(ash dumpsys window 2>/dev/null | grep -m1 -E 'mCurrentFocus=Window' \
          | grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+' | head -1 | cut -d/ -f1)"
    [ -n "$p" ] && break
    sleep 1
  done
  echo "$p"
}
