#!/usr/bin/env bash
# Finds the Android TV on your Wi-Fi and connects ADB to it.
#
# Before running, on the TV:
#   Settings > System > About > click "Android TV OS build" 7 times (enables Developer options)
#   Settings > System > Developer options > turn on "USB debugging"
#     (newer Google TV builds: also turn on "Wireless debugging")
#
# Usage: tv/find-tv.sh            scan the local /24 network
#        tv/find-tv.sh 192.168.1.42[:5555]   connect to a known address
set -uo pipefail
source "$(dirname "$0")/lib.sh"
need_adb
mkdir -p "$STATE_DIR"

local_ip() {
  local ip=""
  if command -v ip >/dev/null 2>&1; then
    ip="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src") print $(i+1)}')"
  fi
  if [ -z "$ip" ] && command -v ipconfig >/dev/null 2>&1; then
    for ifc in en0 en1 en2; do ip="$(ipconfig getifaddr "$ifc" 2>/dev/null)" && [ -n "$ip" ] && break; done
  fi
  if [ -z "$ip" ]; then
    ip="$(ifconfig 2>/dev/null | awk '/inet /{print $2}' | sed 's/addr://' | grep -v '^127\.' | head -1)"
  fi
  echo "$ip"
}

port_open() { # host port
  if command -v nc >/dev/null 2>&1; then
    nc -z -w 1 "$1" "$2" >/dev/null 2>&1
  else
    (exec 3<>"/dev/tcp/$1/$2") >/dev/null 2>&1
  fi
}

wait_authorized() { # serial
  local s="$1" st i
  for i in $(seq 1 60); do
    st="$(adb -s "$s" get-state 2>/dev/null || true)"
    [ "$st" = device ] && return 0
    if [ "$i" = 1 ] || [ $((i % 10)) = 0 ]; then
      warn "On the TV, accept 'Allow USB debugging?' (tick 'Always allow from this computer'). Waiting... ($st)"
    fi
    sleep 1
  done
  return 1
}

describe() { # serial
  local s="$1"
  local brand model rel gtv=""
  brand="$(adb -s "$s" shell getprop ro.product.manufacturer | tr -d '\r')"
  model="$(adb -s "$s" shell getprop ro.product.model | tr -d '\r')"
  rel="$(adb -s "$s" shell getprop ro.build.version.release | tr -d '\r')"
  adb -s "$s" shell pm list packages 2>/dev/null | tr -d '\r' | grep -q 'package:com.google.android.apps.tv.launcherx' && gtv=" (Google TV)"
  echo "$brand $model, Android $rel$gtv"
}

candidates=()

if [ $# -ge 1 ]; then
  t="$1"; [[ "$t" == *:* ]] || t="$t:5555"
  candidates+=("$t")
else
  # 1) Newer Google TV: Wireless debugging advertises itself over mDNS.
  if adb mdns check >/dev/null 2>&1; then
    while read -r name type addr; do
      case "$type" in
        _adb-tls-connect._tcp*) candidates+=("$addr") ;;
        _adb-tls-pairing._tcp*)
          warn "Found a TV waiting for pairing at $addr."
          echo "On the TV: Developer options > Wireless debugging > Pair device with pairing code."
          read -r -p "Enter the pairing 'IP address & Port' shown on the TV [$addr]: " pa </dev/tty; pa="${pa:-$addr}"
          read -r -p "Enter the 6-digit pairing code: " code </dev/tty
          adb pair "$pa" "$code" </dev/null ;;
      esac
    done < <(adb mdns services 2>/dev/null | tail -n +2)
    # Re-read after pairing so the connect service shows up.
    while read -r name type addr; do
      [[ "$type" == _adb-tls-connect._tcp* ]] && candidates+=("$addr")
    done < <(adb mdns services 2>/dev/null | tail -n +2)
  fi

  # 2) Classic network ADB on port 5555 (Chromecast with Google TV, most boxes).
  ip="$(local_ip)"
  [ -n "$ip" ] || die "Could not find this computer's IP. Pass the TV's IP: tv/find-tv.sh 192.168.1.42"
  base="${ip%.*}"
  info "Scanning $base.1-254 for ADB (port 5555) from $ip ..."
  tmp="$(mktemp)"
  for i in $(seq 1 254); do
    h="$base.$i"; [ "$h" = "$ip" ] && continue
    ( port_open "$h" 5555 && echo "$h:5555" >>"$tmp" ) &
    (( i % 64 == 0 )) && wait
  done
  wait
  while read -r h; do candidates+=("$h"); done <"$tmp"
  rm -f "$tmp"
fi

# De-duplicate.
uniq_c=(); for c in "${candidates[@]:-}"; do [ -z "$c" ] && continue; [[ " ${uniq_c[*]:-} " == *" $c "* ]] || uniq_c+=("$c"); done

if [ ${#uniq_c[@]} -eq 0 ]; then
  die "No TV found. Check: TV and computer on the same Wi-Fi, USB debugging on, then retry.
  You can also pass the TV's IP (Settings > Network & Internet > your Wi-Fi): tv/find-tv.sh 192.168.1.42"
fi

found=()
for c in "${uniq_c[@]}"; do
  info "Connecting to $c ..."
  out="$(adb connect "$c" 2>&1 </dev/null | tr -d '\r')"
  if echo "$out" | grep -qiE 'cannot|failed|refused|unable'; then
    warn "$c: $out"
    warn "Port closed. On the TV: Developer options > Wireless debugging > ON, then use the"
    warn "'IP address & Port' it shows: tv/run-all.sh IP:PORT (pair first if asked, see README)."
    continue
  fi
  if wait_authorized "$c"; then
    found+=("$c"); ok "$c: $(describe "$c")"
  else
    warn "$c did not authorise ADB."
  fi
done

[ ${#found[@]} -gt 0 ] || die "Found ADB ports but none authorised. Accept the prompt on the TV and rerun."

pick="${found[0]}"
if [ ${#found[@]} -gt 1 ]; then
  echo "Several devices answered:"
  for i in "${!found[@]}"; do echo "  $((i+1))) ${found[$i]}  $(describe "${found[$i]}")"; done
  read -r -p "Which one is your TV? [1] " n </dev/tty; n="${n:-1}"
  pick="${found[$((n-1))]}"
fi
echo "$pick" >"$CURRENT_FILE"
ok "Selected TV: $pick ($(describe "$pick")). Next: tv/backup.sh"
