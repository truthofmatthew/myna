#!/bin/zsh
# Renders Myna's pictures from src/*.html with Edge: Cafe Bazaar's six 1080x1920 screenshots, 1024x500 cover and 512 icon,
# plus the README banner, the site's link preview (site/og.jpg) and its transparent scenes (site/scene-*.png).
set -euo pipefail
cd "$(dirname "$0")"
edge="/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"
# Its own profile, so it renders even while Edge is open.
shot() { "$edge" --headless=new --disable-gpu --hide-scrollbars --user-data-dir="${TMPDIR:-/tmp}/myna-shots-$RANDOM" --force-device-scale-factor=${4:-1} --virtual-time-budget=4000 \
  --default-background-color=00000000 --window-size=$2 --screenshot="$PWD/$3" "file://$PWD/src/$1" 2>/dev/null; }
for p in 1-hero 2-messages 3-calls 4-clipboard 5-ads 6-private; do shot $p.html 1080,1920 screenshot-$p.png; done
shot cover.html 1024,500 cover-1024x500.png
shot banner.html 1200,630 ../../site/og.png
shot banner.html 1280,620 ../../banner.png
for l in en fa; do shot "banner.html?$l" 1200,440 ../../site/scene-$l.png; done
sips -s format jpeg -s formatOptions 88 ../../site/og.png --out ../../site/og.jpg >/dev/null; rm ../../site/og.png
sips -s format png -z 512 512 ../../icon-art.png --out icon-512.png >/dev/null
ls -1 *.png
