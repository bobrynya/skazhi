#!/bin/bash
# Apply commands.json to an installed APK without rebuilding it.
set -euo pipefail
[ "$#" = 2 ] || { echo "usage: $0 <tv-ip>:5555 commands.json" >&2; exit 2; }
[ "$(wc -c < "$2")" -le 49152 ] || { echo "commands.json exceeds 48 KiB" >&2; exit 1; }
payload=$(base64 < "$2" | tr -d '\r\n')
adb connect "$1" >/dev/null
# Keep the Base64 payload out of ADB's length-limited command header.
result=$(printf '%s\n' "$payload" | adb -s "$1" shell -T \
    'read -r payload && am broadcast -n ru.home.skazhi/.SetCommands --es commands "$payload"')
echo "$result"
grep -q 'Broadcast completed: result=-1' <<<"$result"
