#!/bin/sh
# Renders index.html?i=0..8 to screenshots/*.png at 1320x2868, the App Store's 6.9" size.
# Needs Google Chrome and ffmpeg (which drops the alpha channel App Store Connect rejects).
set -eu
cd "$(dirname "$0")"
chrome="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

i=0
for name in matches round-replay player-stats schedule tournaments team-maps reminders rankings live-activity; do
  "$chrome" --headless=new --user-data-dir="$tmp/profile" --allow-file-access-from-files \
    --hide-scrollbars --force-device-scale-factor=1 --window-size=1320,2868 \
    --virtual-time-budget=4000 --screenshot="$tmp/shot.png" "file://$PWD/index.html?i=$i" 2>/dev/null
  i=$((i + 1))
  ffmpeg -v error -y -i "$tmp/shot.png" -pix_fmt rgb24 "screenshots/0$i-$name.png"
done

for name in match replay team event schedule; do
  size=2853,2007
  if [ "$name" = schedule ]; then size=1398,2034; fi
  "$chrome" --headless=new --user-data-dir="$tmp/profile" --allow-file-access-from-files \
    --hide-scrollbars --force-device-scale-factor=1 --window-size="$size" \
    --virtual-time-budget=4000 --screenshot="$tmp/shot.png" "file://$PWD/duo.html?$name" 2>/dev/null
  ffmpeg -v error -y -i "$tmp/shot.png" -pix_fmt rgb24 "screenshots/duo/$name.png"
done
