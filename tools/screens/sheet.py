#!/usr/bin/env python3
"""Lays a folder of screenshots out on one page, names above: sheet.py <folder> <page.jpg> [columns] [width of each]."""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

folder, page = Path(sys.argv[1]), sys.argv[2]
columns = int(sys.argv[3]) if len(sys.argv) > 3 else 8
wide = int(sys.argv[4]) if len(sys.argv) > 4 else 360
shots = sorted(folder.glob("*.png"))
if not shots:
    sys.exit(f"no pictures in {folder}")
font = ImageFont.load_default(18)
small = []
for s in shots:
    with Image.open(s) as i:
        small.append((s.stem, i.convert("RGB").resize((wide, round(i.height * wide / i.width)))))
high = max(i.height for _, i in small)
rows = -(-len(small) // columns)
out = Image.new("RGB", (columns * (wide + 16) + 16, rows * (high + 44) + 16), (120, 128, 140))
draw = ImageDraw.Draw(out)
for n, (name, i) in enumerate(small):
    x, y = 16 + n % columns * (wide + 16), 16 + n // columns * (high + 44)
    draw.text((x, y), name, fill="white", font=font)
    out.paste(i, (x, y + 28))
out.save(page, quality=85)
print(page, out.size, len(small), "pictures")
