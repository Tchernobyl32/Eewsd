#!/usr/bin/env bash
# Updates TV Home on the TV to the latest dist/tvhome.apk and resets its wallpapers:
#   deletes every old wallpaper (downloaded and pushed), pushes the images in the repo's
#   wallpapers/ folder, and starts a fresh download (anime / black-and-white / Batman).
# Keeps your dock. Takes screenshots like the other scripts.
set -uo pipefail
source "$(dirname "$0")/lib.sh"
load_tv
require_backup

APK="$REPO_DIR/dist/tvhome.apk"
APPDIR="/sdcard/Android/data/$HOME_PKG/files"
pkg_exists "$HOME_PKG" || die "TV Home is not installed yet. Run tv/install-home.sh first."

info "Updating TV Home ..."
a install -r "$APK" | tail -1
ash am force-stop "$HOME_PKG" >/dev/null

info "Deleting old wallpapers on the TV ..."
ash rm -rf "$APPDIR/downloaded" "$APPDIR/wallpapers" >/dev/null
ash mkdir -p "$APPDIR/wallpapers" >/dev/null
left="$(ash "ls $APPDIR/downloaded 2>/dev/null" | grep -c '\.jpg$' || true)"
[ "${left:-0}" = 0 ] && ok "Old wallpapers deleted" || warn "$left old files still there"

shopt -s nullglob nocaseglob
mine=("$REPO_DIR"/wallpapers/*.{jpg,jpeg,png,webp})
shopt -u nocaseglob
if [ ${#mine[@]} -gt 0 ]; then
  info "Pushing ${#mine[@]} of your images from wallpapers/ ..."
  for f in "${mine[@]}"; do a push "$f" "$APPDIR/wallpapers/" >/dev/null; done
  ok "$(ash ls "$APPDIR/wallpapers" | grep -c .) of your images on the TV"
else
  info "No images in wallpapers/ (optional: put .jpg/.png/.webp there and rerun)"
fi

ash am start -n "$HOME_COMPONENT" --ez refresh_wallpapers true >/dev/null
info "Waiting up to 90 s for new wallpapers to download on the TV ..."
n=0
for i in $(seq 1 18); do
  n="$(ash "ls $APPDIR/downloaded 2>/dev/null" | grep -c '\.jpg$' || true)"
  [ "${n:-0}" -ge 1 ] && break
  sleep 5
done
if [ "${n:-0}" -ge 1 ]; then
  ok "$n new wallpapers downloaded"
else
  warn "No downloads yet (TV offline, or wallhaven.cc blocked). Your own images still show."
  info "TV Home's log (send this to Claude):"
  a logcat -d -s TVHome:* | tail -25
fi

go_home
shot update-home
info "Waiting for the next wallpaper change (45 s) ..."
sleep 48
shot update-home-next
ok "Done. Screenshots: $SHOTS"
