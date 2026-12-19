#!/bin/zsh
# Renders the Cafe Bazaar images from src/*.html with Edge: 1080x1920 screenshots, the 1024x500 cover and the 512 icon.
set -euo pipefail
cd "$(dirname "$0")"
edge="/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"
shot() { "$edge" --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 --virtual-time-budget=4000 \
  --window-size=$2 --screenshot="$PWD/$3" "file://$PWD/src/$1.html" 2>/dev/null; }
for p in 1-hero 2-messages 3-calls 4-clipboard 5-ads 6-settings; do shot $p 1080,1920 screenshot-$p.png; done
shot cover 1024,500 cover-1024x500.png
sips -s format png -z 512 512 ../../icon-art.png --out icon-512.png >/dev/null
ls -1 *.png
