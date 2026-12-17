# Pistio website

Static marketing site: landing page, privacy policy, support and terms. No build step; the files here are the site.

- Live at https://pistio-coolify.bogdanripa.com (Pironman app `pistio`).
- `.github/workflows/deploy.yml` uploads this folder on every push to `main`.
- `cdn.py` writes the HTML with the stylesheet, fonts and images loaded from jsDelivr (pinned to a pushed commit), for publishing through Pironman's text-only `apps_frontend_write` until this deploys from `main`. `inline.py` inlines them instead (about 450 KB).
- Fonts are subsets of Anton and Manrope (SIL OFL, licences in `assets/`), so a CI deploy loads nothing from third parties.
