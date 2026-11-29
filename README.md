# Eewsd: Android TV debloat + TV Home

Scripts that make a slow, ad-filled Google TV fast again, and **TV Home**, a minimal
Apple TV-style home screen with a dock of your favourite apps and rotating nature wallpapers.

Nothing is uninstalled. Apps are *disabled* (`pm disable-user --user 0`), every change is
logged, and `tv/restore.sh` puts the TV back the way the first backup found it.

## What you need

- A computer on the **same Wi-Fi** as the TV, with `adb`:
  - macOS: `brew install android-platform-tools`
  - Debian/Ubuntu: `sudo apt install adb`
  - Windows: WSL or Git Bash, with [platform-tools](https://developer.android.com/tools/releases/platform-tools)
- On the TV:
  1. Settings > System > About > select **Android TV OS build** 7 times ("You are now a developer").
  2. Settings > System > Developer options > turn on **USB debugging**.
     On newer Google TV builds, also turn on **Wireless debugging**.

## Run it

```bash
git clone <this repo> && cd Eewsd
tv/run-all.sh            # or: tv/run-all.sh 192.168.1.42  if you know the TV's IP
```

When the TV shows **Allow USB debugging?**, tick *Always allow from this computer* and choose Allow.

`run-all.sh` runs these steps; you can run them one by one:

| Step | Script | What it does |
|---|---|---|
| 1 | `tv/find-tv.sh [ip]` | Scans your /24 network (port 5555 + Wireless-debugging mDNS), connects, identifies the TV. |
| 2 | `tv/backup.sh` | Saves package states, all settings, default home, device info and a "before" screenshot to `tv-backups/<tv>/backup-<time>/`. The next steps refuse to run without it. |
| 3 | `tv/debloat.sh` | Disables ads, telemetry and junk (one confirmation), then asks you one by one about features you might use (default: keep). Optional 0.5x animations. |
| 4 | `tv/install-home.sh` | Installs TV Home, sets up your dock, waits for wallpapers, then (if you agree) makes it the home screen. Rolls back by itself if the Home button doesn't land on TV Home. |

Every step takes screenshots from the TV into the backup's `screenshots/` folder. Send them
to me if anything looks off.

### What gets disabled

See [`tv/packages.conf`](tv/packages.conf). In short:

- **Without asking twice:** sponsored recommendations, Google feedback uploader, Play Games, print spooler, partner bookmarks.
- **Asked one by one (default keep):** Ambient mode screensaver, Chromecast built-in, Live Channels, Google TV movie store, YouTube Music, YouTube Kids.
- **Google TV home** (`launcherx`, where the ads are): only in `install-home.sh`, only after TV Home works, and only if you agree.
- **Never touched:** Google Assistant / voice, Play Store, Play services, setup wizard (unless you approve it as a fallback fix), TV settings, remote services.

To see other preinstalled apps that the list doesn't cover: `tv/debloat.sh --review` (changes nothing).

## Undo everything

```bash
tv/restore.sh                  # re-enable all, restore settings and home, offer to uninstall TV Home
tv/restore.sh --keep-launcher  # same, but keep TV Home installed
```

It undoes every logged change, and also re-enables anything that was enabled in the first
backup but is disabled now. Safe to run more than once.

If the TV ever gets stuck without a home screen, `tv/restore.sh` fixes it over ADB.

## TV Home

- Dock: YouTube, Netflix, Prime Video by default (only installed ones show), plus **All Apps** and **Settings**.
  It is a wheel: the app tiles sit on a circle whose centre is below the screen, so only the
  top half shows. Left/Right turn it, endlessly; the selected app is at the top, upright,
  in colour, with its name underneath.
- **Hold OK** (or press Menu) on the centre app to move it or remove it. In All Apps, hold OK to add or remove an app.
- Look: black and white, film grain, thin clock, red accent. App tiles are grey until focused.
- Wallpapers crossfade every 45 s:
  1. Your own images: put `.jpg`/`.png`/`.webp` files in `wallpapers/`, then run `tv/update-home.sh`.
     Portrait (phone) images are shown whole on black instead of cropped.
  2. Wallpapers downloaded on the TV from Wallhaven (safe-for-work only, landscape, 1920x1080+):
     only JJK, One Piece, Chainsaw Man, Demon Slayer, Berserk, Vinland Saga, Batman,
     Spider-Man, classical statues and dark paintings with a colour accent. All of them are
     shown in black and white with extra contrast, except the colour-accent paintings.
     Refreshed once a day, max 30 cached.
  3. A black gradient while offline.
- `tv/update-home.sh` installs the latest APK, deletes all old wallpapers on the TV, pushes
  `wallpapers/` and downloads a fresh set. Your dock is kept.
- Fast: 32 KB APK, no libraries, no background services, wallpapers decoded at screen size in RGB_565.

Prebuilt APK: `dist/tvhome.apk`. Build it yourself with `launcher/build.sh` (Android SDK
platform 34 + build-tools 34.0.0, JDK 17+, no Gradle). Android only accepts an update signed
with the same key: a fresh build with a new key needs `adb uninstall com.eewsd.tvhome` first
(you lose only the dock order).

## Test without a TV

```bash
tv/test/dry-run.sh                # full flow + restore against a fake TV
MOCK_STUCK=1 tv/test/dry-run.sh   # TV that refuses the new home: checks the auto-rollback
```
