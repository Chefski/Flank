#!/bin/sh
# Renders kickoff.html to the two images an App Store in-app event needs: 3840x2160 for its
# card and 2160x3840 for its page. Needs Google Chrome and ffmpeg.
set -eu
cd "$(dirname "$0")"
chrome="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

shot() { # name, width, height, query
  "$chrome" --headless=new --user-data-dir="$tmp/profile" --allow-file-access-from-files \
    --hide-scrollbars --force-device-scale-factor=2 --window-size="$2,$3" \
    --virtual-time-budget=2000 --screenshot="$tmp/shot.png" "file://$PWD/kickoff.html$4" 2>/dev/null
  ffmpeg -v error -y -i "$tmp/shot.png" -pix_fmt rgb24 "$1.png"
}
shot kickoff-card 1920 1080 ""
shot kickoff-page 1080 1920 "?p=1"
