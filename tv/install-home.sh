#!/usr/bin/env bash
# Installs TV Home, sets up the dock and wallpapers, then (if you agree) makes it the
# default home screen in place of the ad-filled Google TV home. Checks every step with
# screenshots, and rolls back on its own if the TV doesn't land on TV Home.
# Usage: tv/install-home.sh             everything
#        tv/install-home.sh --home-only only make TV Home the default home screen
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_tv
require_backup

GTV_HOME=com.google.android.apps.tv.launcherx
SETUP=com.google.android.tungsten.setupwraith
APK="$REPO_DIR/dist/tvhome.apk"
DEFAULT_DOCK=(com.google.android.youtube.tv com.netflix.ninja com.amazon.amazonvideo.livingroom)

on_tvhome() { [ "$(focused_pkg)" = "$HOME_PKG" ]; }

# --home-only: skip install/dock/wallpapers and only make TV Home the default home.
home_only=0; [ "${1:-}" = "--home-only" ] && home_only=1
if [ $home_only = 1 ]; then
  pkg_exists "$HOME_PKG" || die "TV Home is not installed yet. Run tv/install-home.sh first."
else

# ---- 1. Install ----
if [ ! -f "$APK" ]; then
  info "No prebuilt APK, building ..."
  "$REPO_DIR/launcher/build.sh" && APK="$REPO_DIR/launcher/build/tvhome.apk" || die "Build failed"
fi
was_installed=0; pkg_exists "$HOME_PKG" && was_installed=1
info "Installing $APK ..."
a install -r "$APK" | tail -1
ash pm path "$HOME_PKG" | grep -q base.apk || die "Install failed; nothing else changed."
[ $was_installed = 1 ] || log_change "install $HOME_PKG"
ok "TV Home installed"

# ---- 2. Dock ----
dock=()
for p in "${DEFAULT_DOCK[@]}"; do
  if pkg_enabled "$p"; then dock+=("$p"); else warn "$p not installed; left out of the dock (install it from Play Store later, then add it from All Apps)"; fi
done
echo
info "Dock: ${dock[*]:-(empty)}"
others=()
while read -r p; do
  [ -z "$p" ] && continue
  [[ " ${dock[*]:-} " == *" $p "* ]] && continue
  [ "$p" = "$HOME_PKG" ] && continue
  others+=("$p")
done < <(ash cmd package query-activities --brief -a android.intent.action.MAIN \
           -c android.intent.category.LEANBACK_LAUNCHER | grep / | cut -d/ -f1 | sort -u)
if [ ${#others[@]} -gt 0 ]; then
  echo "Other TV apps you could add to the dock:"
  for i in "${!others[@]}"; do echo "  $((i+1))) ${others[$i]}"; done
  read -r -p "Numbers to add, separated by spaces (Enter for none): " picks </dev/tty || picks=""
  for n in $picks; do
    [[ "$n" =~ ^[0-9]+$ ]] && [ "$n" -ge 1 ] && [ "$n" -le ${#others[@]} ] && dock+=("${others[$((n-1))]}")
  done
fi
dock_csv="$(IFS=,; echo "${dock[*]:-}")"
ok "Dock order: $dock_csv (change later: hold OK on a tile)"

# ---- 3. Your own wallpapers (optional) ----
WP_REMOTE="/sdcard/Android/data/$HOME_PKG/files/wallpapers"
if ls "$REPO_DIR"/wallpapers/*.{jpg,jpeg,png,webp,JPG,JPEG,PNG} >/dev/null 2>&1; then
  info "Pushing your photos from wallpapers/ ..."
  ash mkdir -p "$WP_REMOTE" >/dev/null
  for f in "$REPO_DIR"/wallpapers/*.{jpg,jpeg,png,webp,JPG,JPEG,PNG}; do [ -f "$f" ] && a push "$f" "$WP_REMOTE/" >/dev/null; done
  ok "$(ash ls "$WP_REMOTE" | wc -l | tr -d ' ') photos on the TV"
fi

# ---- 4. Launch and check ----
ash am start -n "$HOME_COMPONENT" --es dock "$dock_csv" --ez refresh_wallpapers true >/dev/null
sleep 5
on_tvhome && ok "TV Home is running" || warn "TV Home didn't come to the front (focus: $(focused_pkg))"
shot tvhome-first-launch

info "Waiting up to 90 s for nature wallpapers to download on the TV ..."
for i in $(seq 1 18); do
  n="$(ash ls "/sdcard/Android/data/$HOME_PKG/files/downloaded" 2>/dev/null | grep -c '\.jpg$')"
  [ "${n:-0}" -ge 1 ] && break
  sleep 5
done
if [ "${n:-0}" -ge 1 ]; then
  ok "$n wallpapers downloaded"
  ash am start -n "$HOME_COMPONENT" >/dev/null; sleep 50   # first rotation is 45 s after resume
  shot tvhome-wallpaper
else
  warn "No wallpapers yet (TV offline, or Wikimedia/Bing blocked). A dark gradient shows until they arrive; it retries daily."
fi

fi  # end of steps 1-4

# ---- 5. Default home ----
echo
info "Make TV Home your home screen? The Home button will open it."
info "Google TV home ($GTV_HOME) is where the ads live. It is never uninstalled; restore.sh re-enables it."
if ! ask "Make TV Home the default home screen?" y; then
  ok "Left your home screen as is. Open TV Home from the apps row any time."
  exit 0
fi

old_home="$(tail -1 "$BACKUP_DIR/home-activity.txt")"
awk -F'\t' '$2 ~ /^home /{f=1} END{exit !f}' "$CHANGES" || log_change "home $old_home"

rollback() {
  warn "Rolling back: TV did not land on TV Home."
  if [ "$(adb -s "$SERIAL" get-state 2>/dev/null)" != device ]; then
    die "Lost the connection to the TV, so nothing was rolled back. Reconnect (adb connect IP:PORT)
  and run tv/restore.sh if the Home button doesn't work. Changes so far are in $CHANGES."
  fi
  pkg_disabled "$SETUP"    && enable_pkg "$SETUP"
  pkg_disabled "$GTV_HOME" && enable_pkg "$GTV_HOME"
  [ -n "$old_home" ] && ash cmd package set-home-activity "$old_home" >/dev/null
  go_home; shot rollback-home
  die "Home screen restored to $old_home. Send me the screenshots in $SHOTS."
}

ash cmd package set-home-activity "$HOME_COMPONENT" >/dev/null
go_home
if on_tvhome; then
  ok "Home button opens TV Home (Google TV home still enabled in the background)"
  if pkg_enabled "$GTV_HOME" && ask "Also disable Google TV home so it stops loading ads in the background?" y; then
    disable_pkg "$GTV_HOME"
  fi
elif pkg_enabled "$GTV_HOME"; then
  info "This TV forces Google TV home. Disabling it so Home opens TV Home ..."
  disable_pkg "$GTV_HOME" || rollback
  ash cmd package set-home-activity "$HOME_COMPONENT" >/dev/null
  go_home
fi

if ! on_tvhome; then
  now="$(focused_pkg)"
  warn "Home button opened '$now' instead of TV Home."
  if [ "$now" = "$SETUP" ] && pkg_enabled "$SETUP"; then
    warn "That is the setup wizard ($SETUP) taking over Home. Disabling it is the usual fix;"
    warn "it is only needed for factory reset setup and restore.sh re-enables it."
    if ask "Disable the setup wizard's home takeover?" n; then
      disable_pkg "$SETUP" || rollback
      ash cmd package set-home-activity "$HOME_COMPONENT" >/dev/null
      go_home
    fi
  fi
fi
on_tvhome || rollback

# ---- 6. Final checks ----
shot home-button-tvhome
ok "Default home: $(current_home)"
a shell input keyevent KEYCODE_DPAD_RIGHT; sleep 1; shot dock-focus-next
for i in $(seq 1 12); do a shell input keyevent KEYCODE_DPAD_RIGHT; done; sleep 1
a shell input keyevent KEYCODE_DPAD_LEFT; sleep 1
a shell input keyevent KEYCODE_DPAD_CENTER; sleep 3; shot all-apps
a shell input keyevent KEYCODE_BACK; sleep 1
go_home; shot final-home
ash dumpsys meminfo | head -40 >"$BACKUP_DIR/meminfo-after-home.txt"
ok "Done. Screenshots: $SHOTS. Undo everything: tv/restore.sh"
