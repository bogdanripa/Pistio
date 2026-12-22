# Pistio website

Static marketing site: landing page, privacy policy, support and terms. No build step; the files here are the site.

- Live at https://pistioapp.com (Pironman app `pistio`; also www.pistioapp.com, and the generated https://pistio-coolify.bogdanripa.com, which redirects browsers to pistioapp.com except /api and /.well-known).
- `.github/workflows/deploy.yml` uploads this folder on every push to `main`.
- `cdn.py` writes the HTML with the stylesheet, fonts and images loaded from jsDelivr (pinned to a pushed commit), for publishing through Pironman's text-only `apps_frontend_write` until this deploys from `main`. `inline.py` inlines them instead (about 450 KB).
- Fonts are subsets of Anton and Manrope (SIL OFL, licences in `assets/`), so a CI deploy loads nothing from third parties.
- Two languages: `X.html` is English, `X.ro.html` Romanian (404 and invite switch by script). **Change both together.** A Romanian browser is sent to the Romanian page; the EN/RO link in the menu switches, and nothing is stored to remember it. For privacy and terms, the English text prevails.
