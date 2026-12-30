#!/usr/bin/env bash
# The website as it goes live, in build/site/ and build/site.zip: the articles, the changelog page, and a new address for every
# style and script. Fills in files under site/ on the way: don't commit those (git checkout site/).
#   tools/site/build.sh <commit>       needs node, python3, zip and rsvg-convert (librsvg2-bin)
set -euo pipefail
cd "$(dirname "$0")/../.."
commit=${1:?which commit}
node tools/articles/build.mjs
node tools/resorts/build.mjs $([ -n "${DRAW_GROUND:-}" ] && echo --draw)
python3 tools/changelog/build.py

rm -rf build/site build/site.zip; mkdir -p build/site
# -i is an ALLOWLIST of web assets and -x removes what matches it by
# extension but is not the site. It is an allowlist on purpose: a gap
# here makes one asset 404, which you will notice; a gap in a
# denylist publishes source code on the public URL, which nobody
# notices. If an asset is missing from the deployed site, it is
# almost certainly an extension not in the -i list.
(cd site && zip -qr ../build/files.zip . \
  -i '*.html' '*.htm' '*.css' '*.js' '*.mjs' \
     '*.map' '*.json' '*.txt' '*.xml' '*.svg' \
     '*.png' '*.jpg' '*.jpeg' '*.gif' '*.webp' \
     '*.avif' '*.ico' '*.bmp' '*.woff' '*.woff2' \
     '*.ttf' '*.otf' '*.eot' '*.mp3' '*.mp4' \
     '*.webm' '*.ogg' '*.wav' '*.pdf' '*.webmanifest' \
     '*.csv' \
  -x '.git/*' '.github/*' '.gitignore' 'node_modules/*' 'package.json' \
     'package-lock.json' 'yarn.lock' 'pnpm-lock.yaml' 'Dockerfile*' '.dockerignore' \
     'docker-compose*' 'test/*' 'tests/*' '__tests__/*' '*.test.js' \
     '*.spec.js' 'migrations/*' '*.sql' '*.md' '.env' \
     '.env.*')
unzip -q build/files.zip -d build/site; rm build/files.zip

cd build/site
# Browsers keep styles and scripts for hours, so new HTML could meet
# old ones. A new address on every deploy makes them fetch it.
find . -name '*.html' -exec sed -i -E "s#((href|src)=\"/?([a-z-]+/)*[a-z-]+\.(css|js))\"#\1?v=${commit::8}\"#" {} +
if grep -rnE --include='*.html' '(href|src)="[^":]*\.(css|js)"' .; then echo "stylesheet or script without a version"; exit 1; fi
zip -qr ../site.zip .
# Everything in it is PUBLIC, so what went in is worth one line of log.
unzip -l ../site.zip
# Only Cloudflare reads these.
cp ../../cloudflare/_headers ../../cloudflare/_redirects .
