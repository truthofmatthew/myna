# Writes Myna's app icons from docs/icon-art.png (a 2048 px full-bleed square, made with Higgsfield):
# the Mac app icon set, the Android launcher icons, the Chrome extension's icons, docs/icon.png and docs/site's icon and favicon.
# Run from the repo root with Pillow: python3 docs/make-icon.py
from PIL import Image, ImageDraw, ImageFilter

art = Image.open("docs/icon-art.png").convert("RGBA")

def mac(px):
    # Apple's grid: an 824 px squircle-ish rounded square inside 1024, with a soft shadow.
    s = 1024
    body = art.resize((824, 824), Image.LANCZOS)
    mask = Image.new("L", (824, 824), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, 823, 823), radius=185, fill=255)
    canvas = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    shadow = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    shadow.paste((0, 0, 0, 110), (100, 112), mask)
    canvas = Image.alpha_composite(canvas, shadow.filter(ImageFilter.GaussianBlur(14)))
    canvas.paste(body, (100, 100), mask)
    return canvas.resize((px, px), Image.LANCZOS)

for px in [16, 32, 64, 128, 256, 512, 1024]:
    mac(px).save(f"mac/Sources/Assets.xcassets/AppIcon.appiconset/icon_{px}.png")
# Android masks the launcher icon itself, so it gets the full square.
for density, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    art.resize((px, px), Image.LANCZOS).convert("RGB").save(f"android/app/src/main/res/mipmap-{density}/ic_launcher.png")
mac(512).save("docs/icon.png")
mac(512).save("docs/site/icon.png")
mac(64).save("docs/site/favicon.png")
for px in [16, 32, 48, 128]:
    mac(px).save(f"chrome/icons/icon-{px}.png")
