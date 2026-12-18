#!/usr/bin/env bash
# Install + configure the CBC Kiosk app on every TV listed in tvs.txt, in one go.
#
#   KIOSK_SERVER_URL=https://cbc-kiosk.fly.dev KIOSK_KEY=xxxx ./provision.sh app-release.apk [tvs.txt]
#
# Needs: adb (Android platform-tools) and a laptop on the same network as the TVs.
# Each TV needs Developer options > ADB debugging ON. The first connection pops up
# "Allow debugging?" on that TV: pick "Always allow from this computer".
set -uo pipefail

APK="${1:?usage: provision.sh path/to/app.apk [tvs.txt]}"
LIST="${2:-$(dirname "$0")/tvs.txt}"
PKG=org.cinemabaptist.kiosk
SERVER="${KIOSK_SERVER_URL:-}"
KEY="${KIOSK_KEY:-}"

[ -f "$APK" ] || { echo "APK not found: $APK"; exit 1; }
[ -f "$LIST" ] || { echo "TV list not found: $LIST (copy tvs.example.txt to tvs.txt)"; exit 1; }
command -v adb >/dev/null || { echo "adb not found. Install Android platform-tools."; exit 1; }
[ -n "$SERVER" ] || echo "warning: KIOSK_SERVER_URL not set; TVs keep whatever server they already have."

ok=(); bad=()
while read -r ip name; do
  [[ -z "${ip:-}" || "$ip" == \#* ]] && continue
  name="${name:-TV $ip}"
  t="$ip:5555"
  echo "== $name ($t)"
  adb connect "$t" >/dev/null 2>&1
  if ! adb -s "$t" wait-for-device shell true 2>/dev/null; then
    echo "   cannot reach (is ADB debugging on, and was the prompt accepted on the TV?)"; bad+=("$name"); continue
  fi
  if ! adb -s "$t" install -r -g "$APK" | tail -1 | grep -q Success; then
    echo "   install failed"; bad+=("$name"); continue
  fi
  # Allowed to bring itself to the front when the TV wakes up.
  adb -s "$t" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
  # Don't let battery/idle optimisation kill the background service.
  adb -s "$t" shell dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
  args=(--es device_name "'${name//\'/}'" --ez enforce true --ez resume true)
  [ -n "$SERVER" ] && args+=(--es server_url "$SERVER")
  [ -n "$KEY" ] && args+=(--es kiosk_key "$KEY")
  adb -s "$t" shell am broadcast -a $PKG.CONFIGURE -n $PKG/.ConfigReceiver "${args[@]}" | grep -o 'data="[^"]*"' || true
  adb -s "$t" shell am start -n $PKG/.KioskActivity >/dev/null
  echo "   done"; ok+=("$name")
done < "$LIST"

echo
echo "Installed: ${#ok[@]}  ${ok[*]:-}"
[ ${#bad[@]} -eq 0 ] || { echo "Failed:    ${#bad[@]}  ${bad[*]}"; exit 1; }
