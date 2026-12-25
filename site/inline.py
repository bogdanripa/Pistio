"""Builds a text-only copy of the site with assets inlined as data URIs.

Pironman's apps_frontend_write publishes text files only, so images and fonts
are embedded. Usage: python3 site/inline.py OUT_DIR
"""
import base64, mimetypes, pathlib, re, sys

root = pathlib.Path(__file__).parent
out = pathlib.Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
mime = {".woff2": "font/woff2", ".png": "image/png", ".jpg": "image/jpeg", ".webp": "image/webp"}

def data_uri(m):
    path = root / "assets" / m.group(2)
    return m.group(1) + f"data:{mime[path.suffix]};base64," + base64.b64encode(path.read_bytes()).decode()

pat = re.compile(r'(url\(|src="|href=")/?assets/([\w.-]+\.(?:woff2|png|jpg|webp))')
for f in sorted(root.glob("*.html")) + [root / "style.css"]:
    (out / f.name).write_text(pat.sub(data_uri, f.read_text()))

