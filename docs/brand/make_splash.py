"""Generates the launch-screen art ("powered by La Monitori") for Android and iOS.

    python3 -m venv /tmp/v && /tmp/v/bin/pip install pillow cairosvg
    /tmp/v/bin/python docs/brand/make_splash.py

lamonitori.svg is a vector trace of La Monitori's logo (lamonitori-source.png, the
largest version on lamonitori.ro). Outputs:
  androidApp/src/main/res/drawable-{x,xx,xxx}hdpi/splash_branding.png   (200x80 dp)
  Pistio/Resources/Assets.xcassets/LaunchImage.imageset/              (300x640 pt)
"""
import io, json, os
import cairosvg
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SVG = os.path.join(ROOT, "docs/brand/lamonitori.svg")
FONT = os.path.join(ROOT, "androidApp/src/main/res/font/manrope_bold.ttf")
ICON = os.path.join(ROOT, "Pistio/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon.png")
LOGO_W, LOGO_H = 152, 110  # the SVG's viewBox


def logo(height_px):
    width_px = round(height_px * LOGO_W / LOGO_H)
    png = cairosvg.svg2png(url=SVG, output_width=width_px, output_height=height_px)
    return Image.open(io.BytesIO(png)).convert("RGBA")


def branding(canvas, scale, top):
    """'POWERED BY' + logo, centred horizontally, starting at `top` (in units of `scale`)."""
    w, _ = canvas.size
    d = ImageDraw.Draw(canvas)
    font = ImageFont.truetype(FONT, round(10 * scale))
    text, tracking = "POWERED BY", 2.2 * scale
    widths = [d.textlength(c, font=font) for c in text]
    total = sum(widths) + tracking * (len(text) - 1)
    x = (w - total) / 2
    for c, cw in zip(text, widths):
        d.text((x, top * scale), c, font=font, fill=(255, 255, 255, 170))
        x += cw + tracking
    lg = logo(round(54 * scale))
    canvas.alpha_composite(lg, ((w - lg.width) // 2, round((top + 18) * scale)))


def android():
    for folder, s in [("xhdpi", 2), ("xxhdpi", 3), ("xxxhdpi", 4)]:
        img = Image.new("RGBA", (200 * s, 80 * s), (0, 0, 0, 0))
        branding(img, s, top=4)
        out = os.path.join(ROOT, f"androidApp/src/main/res/drawable-{folder}")
        os.makedirs(out, exist_ok=True)
        img.save(os.path.join(out, "splash_branding.png"), optimize=True)


def ios():
    out = os.path.join(ROOT, "Pistio/Resources/Assets.xcassets/LaunchImage.imageset")
    os.makedirs(out, exist_ok=True)
    W, H = 300, 640  # points; centred on screen by UILaunchScreen
    images = []
    for s in (1, 2, 3):
        img = Image.new("RGBA", (W * s, H * s), (0, 0, 0, 0))
        # Pistio icon tile, centred.
        size = 112 * s
        icon = Image.open(ICON).convert("RGBA").resize((size, size), Image.LANCZOS)
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).rounded_rectangle((0, 0, size - 1, size - 1), radius=round(size * 0.225), fill=255)
        icon.putalpha(mask)
        img.alpha_composite(icon, ((W * s - size) // 2, (H * s - size) // 2))
        branding(img, s, top=H - 82)
        name = f"LaunchImage@{s}x.png" if s > 1 else "LaunchImage.png"
        img.save(os.path.join(out, name), optimize=True)
        images.append({"idiom": "universal", "filename": name, "scale": f"{s}x"})
    json.dump({"images": images, "info": {"author": "xcode", "version": 1}},
              open(os.path.join(out, "Contents.json"), "w"), indent=2)
    color = os.path.join(ROOT, "Pistio/Resources/Assets.xcassets/LaunchBackground.colorset")
    os.makedirs(color, exist_ok=True)
    json.dump({"colors": [{"idiom": "universal", "color": {"color-space": "srgb", "components": {
        "red": "0x02", "green": "0x0B", "blue": "0x22", "alpha": "1.000"}}}],
        "info": {"author": "xcode", "version": 1}}, open(os.path.join(color, "Contents.json"), "w"), indent=2)


if __name__ == "__main__":
    android()
    ios()
