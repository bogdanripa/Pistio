"""Writes a copy of the site whose assets load from jsDelivr, pinned to a pushed commit.

Pironman's apps_frontend_write publishes text files only, so this is how the site goes
live without CI. Usage: python3 site/cdn.py OUT_DIR COMMIT_SHA
"""
import pathlib, re, sys

root = pathlib.Path(__file__).parent
out, sha = pathlib.Path(sys.argv[1]), sys.argv[2]
out.mkdir(parents=True, exist_ok=True)
base = f"https://cdn.jsdelivr.net/gh/bogdanripa/Pistio@{sha}/site/assets/"
for f in sorted(root.glob("*.html")):
    html = re.sub(r'(src="|href=")/?assets/', lambda m: m.group(1) + base, f.read_text())
    # The stylesheet comes from the CDN too; its relative asset URLs then resolve there.
    (out / f.name).write_text(re.sub(r'href="/?style\.css"', f'href="{base[:-len("assets/")]}style.css"', html))
