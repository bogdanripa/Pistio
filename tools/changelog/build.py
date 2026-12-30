#!/usr/bin/env python3
"""CHANGELOG.md -> the website's "What's new" page.

  build.py            fills site/changelog.html in place (deploy.yml does this; don't commit the result)
  build.py --out FILE writes the filled page to FILE, to look at it
  build.py --check    fails unless the changelog can be read and its newest entry is the version both apps build
"""
import argparse
import html
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PAGE = ROOT / 'site/changelog.html'
MARK = '<!-- versions -->'
HEAD = re.compile(r'## (\d+\.\d+\.\d+) - (\d{1,2} [A-Z][a-z]+ \d{4})')


def read(text):
    """[{version, date, title, items}], newest first, and the closing note."""
    versions, note = [], ''
    for n, line in enumerate(text.splitlines(), 1):
        line = line.strip()
        if line.startswith('## '):
            m = HEAD.fullmatch(line)
            if not m:
                sys.exit(f'CHANGELOG.md:{n}: expected "## 1.2.3 - 30 December 2026"')
            versions.append({'version': m[1], 'date': m[2], 'title': '', 'items': []})
        elif not versions or not line:
            continue
        elif line.startswith('- '):
            versions[-1]['items'].append(line[2:])
        elif re.fullmatch(r'\*\*.+\*\*', line):
            versions[-1]['title'] = line[2:-2]
        elif re.fullmatch(r'\*[^*].*\*', line):
            note = line[1:-1]
        else:
            sys.exit(f'CHANGELOG.md:{n}: not a heading, a bold line or a list item')
    if not versions:
        sys.exit('CHANGELOG.md: no versions')
    for v in versions:
        if not v['title'] or not v['items']:
            sys.exit(f"CHANGELOG.md: {v['version']} needs its bold line and at least one list item")
    order = [tuple(map(int, v['version'].split('.'))) for v in versions]
    if order != sorted(set(order), reverse=True):
        sys.exit('CHANGELOG.md: versions must go from newest to oldest, each once')
    return versions, note


def render(versions, note):
    out = []
    for i, v in enumerate(versions):
        esc = {k: html.escape(v[k]) for k in ('version', 'date', 'title')}
        out.append(f'''  <section class="version" id="v{esc['version']}">
    <div class="version-no"><h2><a href="#v{esc['version']}">{esc['version']}</a></h2>{'<b>Newest</b>' if i == 0 else ''}<span>{esc['date']}</span></div>
    <div><h3>{esc['title']}</h3>
    <ul>
''' + ''.join(f'      <li>{html.escape(item)}</li>\n' for item in v['items']) + '    </ul></div>\n  </section>')
    if note:
        out.append(f'  <p class="version-note">{html.escape(note)}</p>')
    return '\n'.join(out)


def app_versions():
    ios = re.search(r'MARKETING_VERSION: "([^"]+)"', (ROOT / 'project.yml').read_text(encoding='utf-8'))
    android = re.search(r'versionName = "([^"]+)"', (ROOT / 'androidApp/build.gradle.kts').read_text(encoding='utf-8'))
    return {'project.yml': ios and ios[1], 'androidApp/build.gradle.kts': android and android[1]}


def main():
    args = argparse.ArgumentParser()
    args.add_argument('--check', action='store_true')
    args.add_argument('--out', type=Path, default=PAGE)
    args = args.parse_args()
    versions, note = read((ROOT / 'CHANGELOG.md').read_text(encoding='utf-8'))
    page = PAGE.read_text(encoding='utf-8')
    if page.count(MARK) != 1:
        sys.exit(f'site/changelog.html must hold {MARK} once')
    if args.check:
        for file, version in app_versions().items():
            if version != versions[0]['version']:
                sys.exit(f"{file} builds {version}, but CHANGELOG.md's newest entry is {versions[0]['version']}. "
                         'Add what is new in this version on top of CHANGELOG.md.')
        print(f"CHANGELOG.md is up to date: {versions[0]['version']}, {len(versions)} versions")
        return
    args.out.write_text(page.replace(MARK, render(versions, note)), encoding='utf-8')


if __name__ == '__main__':
    main()
