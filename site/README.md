# Pistio website

Static marketing site: landing page, privacy policy, support and terms. No build step; the files here are the site. Only `changelog.html` is filled in at deploy, from `CHANGELOG.md` (`tools/changelog/build.py`; `--out` writes a copy to look at).

- Live at https://pistioapp.com (Pironman app `pistio`; also www.pistioapp.com, and the generated https://pistio-coolify.bogdanripa.com, which redirects browsers to pistioapp.com except /api and /.well-known).
- `.github/workflows/deploy.yml` uploads this folder on every push to `main`.
- `cdn.py` writes the HTML with the stylesheet, fonts and images loaded from jsDelivr (pinned to a pushed commit), for publishing through Pironman's text-only `apps_frontend_write` until this deploys from `main`. `inline.py` inlines them instead (about 450 KB).
- Fonts are subsets of Anton and Manrope (SIL OFL, licences in `assets/`), so a CI deploy loads nothing from third parties.
- English only (the apps, notifications and App Store listing are also in Romanian). `X.ro.html` only forwards old links to `X.html`; keep them.
- `/articles/`, `sitemap.xml`, `llms.txt` and the homepage's newest three articles are made at deploy by `tools/articles/build.mjs` from `articles/`. A daily run writes them (`articles/GUIDE.md`, what about: `articles/TYPES.md`). To look at them here: `node tools/articles/build.mjs`, then `git checkout site/index.html`.
