# Pistio website

Static marketing site: landing page, privacy policy, support and terms. The files here are the site. Only `changelog.html` is filled in at deploy, from `CHANGELOG.md` (`tools/changelog/build.py`; `--out` writes a copy to look at).

- Live at https://pistioapp.com, from Cloudflare (Worker `pistio-site`, `cloudflare/`), so the pages stay up when the Raspberry Pi is down. www.pistioapp.com and the old https://pistio-coolify.bogdanripa.com redirect there.
- What the server answers (`/c-…`, `/events/…`, `/download/…`, `/add-event`) goes on to the Pi through the Worker (`cloudflare/worker.mjs`). `/api` and `/.well-known` never touch the Worker.
- `.github/workflows/deploy.yml` publishes this folder on every push to `main`, to Cloudflare and, as a spare, to the Pi (Pironman app `pistio`). `tools/site/build.sh` makes the files; pull requests build them too (`checks.yml`). It needs the repository secret `CLOUDFLARE_API_TOKEN` (Workers Scripts: Edit).
- The routes, by hand in Cloudflare (pistioapp.com > Workers Routes): `pistioapp.com/*` to `pistio-site`, and `pistioapp.com/api/*` and `pistioapp.com/.well-known/*` to no Worker. **Back to the Pi:** delete the `pistioapp.com/*` route; its copy is as new as the last push.
- `cdn.py` writes the HTML with the stylesheet, fonts and images loaded from jsDelivr (pinned to a pushed commit), for publishing through Pironman's text-only `apps_frontend_write` until this deploys from `main`. `inline.py` inlines them instead (about 450 KB).
- Fonts are subsets of Anton and Manrope (SIL OFL, licences in `assets/`), so a CI deploy loads nothing from third parties.
- English only (the apps, notifications and App Store listing are also in Romanian). `X.ro.html` only forwards old links to `X.html`; keep them.
- `/articles/`, `sitemap.xml`, `llms.txt` and the homepage's newest three articles are made at deploy by `tools/articles/build.mjs` from `articles/`. A daily run writes them (`articles/GUIDE.md`, what about: `articles/TYPES.md`). To look at them here: `node tools/articles/build.mjs`, then `git checkout site/index.html`.
- `/resorts/` and one page per resort in `live-status/resorts`, with an address for every slope and lift (`/resorts/<resort>/<slope>/`): `tools/resorts/build.mjs` makes them at deploy from our published maps, and `ground.mjs` draws the ground under them (kept between deploys in the Actions cache). A new resort shows up by itself; its address and name can be set in `tools/resorts/names.json`, and an address stays for good.
  - What's live comes from the Pi (`server/resortpages.js`) and is written into the HTML by the Worker (`cloudflare/resorts.mjs`). With the Pi off, it uses the last copy in the public maps bucket (`live/<area id>.json`) and says how old it is.
  - Only a person on a monitored resort's page makes the server read that resort's board. Robots, searches and resorts we don't monitor never do, and nothing on the web starts the live status routine.
  - To look at them here: `node tools/articles/build.mjs && node tools/resorts/build.mjs`, then `node tools/resorts/dev.mjs` (made-up live data; `?pi=night`, `off`, `old`, `none`).
