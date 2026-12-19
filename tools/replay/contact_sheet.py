#!/usr/bin/env python3
"""Grid of replay screenshots with captions: contact_sheet.py out.png "caption=path.png" ... (needs Pillow)."""
import sys

from PIL import Image, ImageDraw, ImageFont

COLS, W, CAP = 4, 360, 64


def font(size):
    for f in ("/System/Library/Fonts/SFNS.ttf", "/System/Library/Fonts/Helvetica.ttc", "/Library/Fonts/Arial.ttf"):
        try:
            return ImageFont.truetype(f, size)
        except OSError:
            pass
    return ImageFont.load_default()


def main():
    out, items = sys.argv[1], [a.split("=", 1) for a in sys.argv[2:]]
    tiles = []
    for caption, path in items:
        im = Image.open(path).convert("RGB")
        h = round(im.height * W / im.width)
        tiles.append((caption, im.resize((W, h), Image.LANCZOS)))
    th = max(t[1].height for t in tiles) + CAP
    rows = (len(tiles) + COLS - 1) // COLS
    sheet = Image.new("RGB", (COLS * (W + 16) + 16, rows * (th + 16) + 16), (245, 246, 248))
    d = ImageDraw.Draw(sheet)
    f = font(17)
    for i, (caption, im) in enumerate(tiles):
        x, y = 16 + (i % COLS) * (W + 16), 16 + (i // COLS) * (th + 16)
        sheet.paste(im, (x, y))
        lines, line = [], ""
        for word in caption.split():
            if d.textlength(line + " " + word, font=f) > W and line:
                lines.append(line)
                line = word
            else:
                line = (line + " " + word).strip()
        lines.append(line)
        for j, l in enumerate(lines[:3]):
            d.text((x, y + im.height + 6 + j * 20), l, fill=(20, 24, 40), font=f)
    sheet.save(out, optimize=True)


if __name__ == "__main__":
    main()
