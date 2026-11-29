#!/usr/bin/env bash
# Windows (MSYS2 / Git Bash): downloads Google's platform-tools into ~/platform-tools
# and adds it to PATH in ~/.bashrc. Run once: tv/setup-adb-windows.sh
set -euo pipefail
cd ~
if [ ! -x "$HOME/platform-tools/adb.exe" ]; then
  echo "Downloading Android platform-tools from Google ..."
  curl -fL -o pt.zip https://dl.google.com/android/repository/platform-tools-latest-windows.zip
  /c/Windows/System32/tar.exe -xf pt.zip
  rm -f pt.zip
fi
grep -q 'platform-tools' ~/.bashrc 2>/dev/null || echo 'export PATH="$PATH:$HOME/platform-tools"' >>~/.bashrc
"$HOME/platform-tools/adb.exe" version | head -1
echo
echo "adb is ready. Now type:  source ~/.bashrc  then:  tv/run-all.sh 10.0.0.241"
