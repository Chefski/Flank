#!/bin/sh
# Renders index.html?i=0..7 to screenshots/*.png at 1320x2868, the App Store's 6.9" size.
# Needs Google Chrome and ffmpeg (which drops the alpha channel App Store Connect rejects).
set -eu
cd "$(dirname "$0")"
chrome="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

i=0
for name in matches round-replay player-stats round-results brackets team-maps reminders rankings; do
  "$chrome" --headless=new --user-data-dir="$tmp/profile" --allow-file-access-from-files \
    --hide-scrollbars --force-device-scale-factor=1 --window-size=1320,2868 \
    --virtual-time-budget=4000 --screenshot="$tmp/shot.png" "file://$PWD/index.html?i=$i" 2>/dev/null
  i=$((i + 1))
  ffmpeg -v error -y -i "$tmp/shot.png" -pix_fmt rgb24 "screenshots/0$i-$name.png"
done
