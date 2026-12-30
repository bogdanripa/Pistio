"""Makes every size of the Pistio logo from docs/brand/logo-mark.svg (the drawing Bogdan chose, 30 Dec 2026).

    python3 -m venv /tmp/v && /tmp/v/bin/pip install pillow cairosvg
    /tmp/v/bin/python docs/brand/make_logo.py
    /tmp/v/bin/python docs/brand/make_splash.py   # the launch screen shows the app icon

The letters "pistio" come from docs/brand/wordmark.png (white, cut out). Nothing here redraws the mark: it is only
scaled, so that no phone's icon shape (Android's circle, the round watch) cuts the mountain.
"""
import io, os, re
import cairosvg
from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SVG = open(os.path.join(ROOT, "docs/brand/logo-mark.svg")).read()
MOUNTAIN, LEFT, RIGHT = re.findall(r' d="([^"]+)"', SVG)
BLUE, WHITE, TEAL = "#1C46F0", "#FFFFFF", "#62D3CB"
NAVY = (5, 24, 64)
ANDROID = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def path(*parts):
    return os.path.join(ROOT, *parts)


def mark(size, scale=1.0, background=None, radius=0.0, colours=(WHITE, WHITE, TEAL)):
    """The logo, `size` px wide. `scale` shrinks the drawing around the middle, `radius` rounds the tile (0..0.5)."""
    move = 512 * (1 - scale)
    tile = f'<rect width="1024" height="1024" rx="{1024 * radius}" fill="{background}"/>' if background else ""
    shapes = "".join(f'<path fill="{c}" d="{d}"/>' for c, d in zip(colours, (MOUNTAIN, LEFT, RIGHT)))
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024">{tile}'
           f'<g transform="translate({move} {move}) scale({scale})">{shapes}</g></svg>')
    # Drawn four times larger, then scaled down: clean edges at 32 px too.
    big = Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode(), output_width=size * 4, output_height=size * 4)))
    return big.convert("RGBa").resize((size, size), Image.LANCZOS).convert("RGBA")


def save(img, *parts, opaque=False):
    out = path(*parts)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    (img.convert("RGB") if opaque else img).save(out, optimize=True)


def with_letters(ink):
    """The blue tile and "pistio", 1752 x 522."""
    img = Image.new("RGBA", (1752, 522), (0, 0, 0, 0))
    letters = Image.open(path("docs/brand/wordmark.png")).convert("RGBA").getchannel("A")
    colour = Image.new("RGBA", letters.size, ink + (255,))
    colour.putalpha(letters)
    img.alpha_composite(colour, (1752 - letters.width, 522 - letters.height))
    img.alpha_composite(mark(476, background=BLUE, radius=0.225), (0, 23))
    return img


def main():
    # iPhone: the full square, iOS rounds it. Tinted is grey on black, iOS adds the colour.
    icons = "Pistio/Resources/Assets.xcassets/AppIcon.appiconset"
    for f in ("AppIcon.png", "AppIconDark.png"):  # the same in dark mode; without a file iOS makes its own
        save(mark(1024, background=BLUE), icons, f, opaque=True)
    save(mark(1024, background="#000000", colours=(WHITE, WHITE, "#A6A6A6")), icons, "AppIconTinted.png", opaque=True)
    # Apple Watch: a circle, so the drawing is a little smaller.
    save(mark(1024, 0.86, background=BLUE), "PistioWatch/Assets.xcassets/AppIcon.appiconset/AppIcon.png", opaque=True)

    # Android and Wear OS: 108 dp, of which a circle of 66 dp is never cut. The colour is ic_launcher_background.
    for app in ("androidApp", "wearApp"):
        for folder, s in ANDROID.items():
            res = f"{app}/src/main/res/mipmap-{folder}"
            save(mark(round(108 * s), 64 / 108), res, "ic_launcher_foreground.png")
            save(mark(round(108 * s), 64 / 108, colours=("#000",) * 3), res, "ic_launcher_monochrome.png")

    # In the apps: the tile with the letters, navy on light, white on dark.
    light, dark = with_letters(NAVY), with_letters((255, 255, 255))
    small = lambda i: i.convert("RGBa").resize((876, 261), Image.LANCZOS).convert("RGBA")
    logo = "Pistio/Resources/Assets.xcassets/Logo.imageset"
    save(small(light), logo, "Logo.png")
    save(small(dark), logo, "LogoDark.png")
    res = "androidApp/src/main/res"
    save(small(light), res, "drawable-nodpi/pistio_logo.png")
    save(small(dark), res, "drawable-night-nodpi/pistio_logo.png")
    save(small(dark), res, "drawable-nodpi/pistio_logo_on_dark.png")  # screens that are always night

    # Website. Browsers keep /assets/* for a year (cloudflare/_headers): a changed picture needs a new name here and in every page.
    save(mark(192, background=BLUE), "site/assets/logo-2.png", opaque=True)
    save(mark(32, background=BLUE, radius=0.2), "site/assets/tab-2.png")

    # Stores and everything else.
    save(light, "docs/brand/logo.png")
    save(dark, "docs/brand/logo-dark.png")
    for f in ("docs/brand/icon-512.png", "docs/store/android/icon-512.png"):
        save(mark(512, background=BLUE), f, opaque=True)

    # Google Play's wide picture: only the tile on it changes, in its place.
    wide = Image.open(path("docs/store/android/feature-graphic.png")).convert("RGBA")
    wide.alpha_composite(mark(202, background=BLUE, radius=0.225), (731, 119))
    save(wide, "docs/store/android/feature-graphic.png", opaque=True)


if __name__ == "__main__":
    main()
