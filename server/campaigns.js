// Campaign links, https://pistioapp.com/c-<code>: each one counts its clicks and opens the homepage. A code needs no
// setting up: the first click on it makes the campaign, and /admin/campaigns/ (site/admin/campaigns) gives it a name.
// Only a number per day is kept. Which link brought a visitor is part of what visits.js knows for that day: the privacy page says so.

import { HttpError, RAW, clientIp, str } from './http.js';
import { createRateLimiter } from './testflight.js';
import { gathered } from './jobs.js';
import { robot } from './visits.js';

export const CAMPAIGNS_SCHEMA = `
CREATE TABLE IF NOT EXISTS campaigns (code text PRIMARY KEY, name text, created_at timestamptz NOT NULL DEFAULT now(), last_click timestamptz);
CREATE TABLE IF NOT EXISTS campaign_clicks (
  code text NOT NULL REFERENCES campaigns(code) ON DELETE CASCADE, day date NOT NULL, clicks integer NOT NULL, PRIMARY KEY (code, day));
`;

const HOUR = 3600 * 1000;
const TODAY = `(now() AT TIME ZONE 'Europe/Bucharest')::date`;
/** The code as we keep it: capitals make no difference. Null when it can't be one. */
const codeOf = (s) => (/^[a-z0-9_-]{1,60}$/i.test(s) ? s.toLowerCase() : null);
/** A browser loading the page ahead of time, before anyone clicked. */
const ahead = (req) => /prefetch|prerender|preview/i.test(`${req.headers['sec-purpose'] || ''} ${req.headers.purpose || ''} ${req.headers['x-purpose'] || ''}`);

export function campaignRoutes({ q, log = console, cameBy = () => {},
  clickLimit = createRateLimiter({ max: 120, windowMs: HOUR }), // per address: many phones share one on mobile internet
  newLimit = createRateLimiter({ max: 20, windowMs: HOUR }) }) { // so that nobody fills the list with made-up codes

  // An ad can bring many at once: clicks are gathered and written together, and nobody waits for that.
  let clicks = new Map(), codes = null;
  const known = () => (codes ||= q('SELECT code FROM campaigns').then((r) => new Set(r.rows.map((c) => c.code)), (e) => { codes = null; throw e; }));
  const writing = gathered(3000, 'campaign clicks', async () => {
    const some = [...clicks].sort(); clicks = new Map();
    if (some.length) await q(`WITH new AS (SELECT * FROM unnest($1::text[], $2::int[]) u(code, n)),
        c AS (INSERT INTO campaigns (code, last_click) SELECT code, now() FROM new ON CONFLICT (code) DO UPDATE SET last_click = now() RETURNING code)
      INSERT INTO campaign_clicks (code, day, clicks) SELECT code, ${TODAY}, n FROM c JOIN new USING (code) ON CONFLICT (code, day) DO UPDATE SET clicks = campaign_clicks.clicks + excluded.clicks`,
    [some.map(([code]) => code), some.map(([, n]) => n)]);
  }, { log });

  async function count(req, code) {
    const ip = clientIp(req), browser = str(req.headers['user-agent'], 300);
    if (!code || robot(ip, browser) || ahead(req) || !clickLimit(ip)) return;
    cameBy(ip, browser, code);
    const all = await known();
    if (!all.has(code) && !newLimit(ip)) return;
    all.add(code); clicks.set(code, (clicks.get(code) || 0) + 1); writing.soon();
  }

  // Whatever goes wrong with the counting, the visitor gets the homepage. Apps that preview a shared link follow it there too.
  // The query goes along (?fbclid=, ?utm_…): Meta's pixel there matches the visit to the ad by it. We don't keep it.
  const open = (counts) => async (req, _me, { code }, res) => {
    if (counts) await count(req, codeOf(code)).catch((e) => log.error('campaign click:', e.message));
    res.writeHead(302, { location: `/${new URL(req.url, 'http://x').search}`, 'cache-control': 'no-store' });
    res.end();
    return RAW;
  };
  const routes = { 'GET /c-:code': open(true), 'GET /c-:code/': open(true), 'HEAD /c-:code': open(false), 'HEAD /c-:code/': open(false) };

  /** What /admin/campaigns/ shows and does: see desk in staff.js. */
  const staff = {
    list: async () => { await writing.flush(); return { campaigns: (await q(`SELECT c.code, c.name, extract(epoch FROM c.last_click)::float8 AS last,
        COALESCE(sum(d.clicks), 0)::int AS clicks,
        COALESCE(sum(d.clicks) FILTER (WHERE d.day = ${TODAY}), 0)::int AS today,
        COALESCE(sum(d.clicks) FILTER (WHERE d.day > ${TODAY} - 7), 0)::int AS week
      FROM campaigns c LEFT JOIN campaign_clicks d ON d.code = c.code GROUP BY c.code ORDER BY c.last_click DESC NULLS LAST, c.code`)).rows }; },
    async decide({ code, name, remove }) {
      const named = str(name, 80);
      if (typeof code !== 'string' || (remove !== true && !named)) throw new HttpError(400, 'bad_action');
      await writing.flush();
      const r = remove === true ? await q('DELETE FROM campaigns WHERE code = $1', [code]) : await q('UPDATE campaigns SET name = $2 WHERE code = $1', [code, named]);
      if (!r.rowCount) throw new HttpError(404, 'not_found');
      if (remove === true) codes = null;
      return { ok: true };
    },
  };

  return { routes, open: new Set(Object.keys(routes)), staff, flush: writing.flush };
}
