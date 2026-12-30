// Who looks at pistioapp.com, live and per day, for /admin/ and /admin/website/. The site's own pages say what happens on
// them (site/visit.js), so requests from the apps, our tests and robots that run no scripts never count.
//
// No cookie, and nobody can be followed from one day to the next: a visitor is a hash of their address and browser
// with a secret made for that day. Secret, hashes and what each visitor did go when the day is over; only the day's
// totals stay. Never what someone typed, nor a name: site/visit.js sends only addresses of our pages and the words in DID.
// The privacy page says all this (#website): change both together.

import crypto from 'node:crypto';
import { BlockList, isIPv6 } from 'node:net';

export const VISITS_SCHEMA = `
CREATE TABLE IF NOT EXISTS site_daily (day date PRIMARY KEY, visitors integer NOT NULL);
CREATE TABLE IF NOT EXISTS site_secret (day date PRIMARY KEY, secret text NOT NULL);
CREATE TABLE IF NOT EXISTS site_seen (day date NOT NULL, who text NOT NULL, PRIMARY KEY (day, who));
ALTER TABLE site_seen ADD COLUMN IF NOT EXISTS first_at timestamptz NOT NULL DEFAULT now(), ADD COLUMN IF NOT EXISTS seen_at timestamptz NOT NULL DEFAULT now(),
  ADD COLUMN IF NOT EXISTS here boolean NOT NULL DEFAULT false, ADD COLUMN IF NOT EXISTS page text, ADD COLUMN IF NOT EXISTS source text,
  ADD COLUMN IF NOT EXISTS country text, ADD COLUMN IF NOT EXISTS device text;
CREATE TABLE IF NOT EXISTS site_steps (id bigserial PRIMARY KEY, day date NOT NULL, who text NOT NULL, at timestamptz NOT NULL DEFAULT now(), did text NOT NULL, page text NOT NULL);
CREATE INDEX IF NOT EXISTS site_steps_who ON site_steps (day, who);
CREATE TABLE IF NOT EXISTS site_totals (day date NOT NULL, kind text NOT NULL, name text NOT NULL, people integer NOT NULL, PRIMARY KEY (day, kind, name));
`;

/** Robots by the name they give, and apps fetching a shared link for its preview. */
const ROBOT = /bot|crawl|spider|slurp|headless|lighthouse|preview|facebookexternalhit|meta-external|^whatsapp\/|python|curl/i;
// Meta opens an ad's link over and over to check it, often as an ordinary Chrome, so only the address gives it away.
// Its networks: what AS32934 announces (whois -h whois.radb.net -- '-i origin AS32934', 2026-12-25). Phones never browse from them.
const META = new BlockList();
for (const net of ['31.13.24.0/21', '31.13.64.0/18', '45.64.40.0/22', '57.141.0.0/19', '57.141.32.0/22', '57.144.0.0/14', '66.220.144.0/20', '69.63.176.0/20', '69.171.224.0/19',
  '74.119.76.0/22', '102.132.96.0/20', '103.4.96.0/22', '129.134.0.0/16', '157.240.0.0/16', '163.70.128.0/17', '163.77.128.0/17', '173.252.64.0/18', '179.60.192.0/22', '185.60.216.0/22',
  '185.89.216.0/22', '204.15.20.0/22', '2401:db00::/32', '2620:0:1c00::/40', '2803:6080::/29', '2a03:2880::/31', '2a03:83e0::/30']) {
  const [at, bits] = net.split('/'); META.addSubnet(at, +bits, isIPv6(at) ? 'ipv6' : 'ipv4');
}
/** Whether nobody is behind a request: no browser name, a robot's, or an address of Meta's own. */
export const robot = (ip, browser) => !browser || ROBOT.test(browser) || META.check(ip, isIPv6(ip) ? 'ipv6' : 'ipv4');
const TODAY = `(now() AT TIME ZONE 'Europe/Bucharest')::date`;

/** What a page can tell: 'open' (a page), 'here' (still looking), 'away' (left, or another tab), and what someone tapped or did. */
const DID = new Set(['open', 'here', 'away', 'get_app', 'store_ios', 'store_android', 'apk', 'open_app', 'screens', 'map', 'map_full', 'search', 'share', 'partners', 'link', 'mail', 'ads_yes', 'ads_no', 'end']);
/** Pages tell 'here' every 30 seconds: whoever was silent for longer than this is gone. */
const HERE_S = 75;
/** Nobody does this much in a day: what comes after isn't written down. */
const MOST_STEPS = 300;

const pageOf = (s) => (typeof s === 'string' && /^\/[\w./-]{0,159}$/.test(s) ? s : null);
/** Another website by its name: "instagram.com" for l.instagram.com. Null for our own. */
function siteOf(s) {
  if (typeof s !== 'string' || !/^[a-z0-9-]+(\.[a-z0-9-]+)+$/i.test(s) || s.length > 100) return null;
  const host = s.toLowerCase().replace(/^(www|l|lm|m|out)\.(?=.+\.)/, '');
  return host === 'pistioapp.com' ? null : host;
}
const deviceOf = (browser) => (/iPhone|iPod/.test(browser) ? 'iphone' : /iPad/.test(browser) ? 'ipad' : /Android/.test(browser) ? 'android' : 'computer');

// Who just tapped a campaign's link (campaigns.js), until their browser opens the homepage a moment later. Only in memory.
const CAME_MS = 120_000, came = new Map();
const key = (ip, browser) => `${ip}\n${browser}`;
export function cameBy(ip, browser, code) {
  for (const [k, c] of came) if (Date.now() - c.at > CAME_MS || came.size > 1000) came.delete(k);
  came.set(key(ip, browser), { code: `c-${code}`, at: Date.now() });
}
function campaignOf(ip, browser) {
  const c = came.get(key(ip, browser)); came.delete(key(ip, browser));
  return c && Date.now() - c.at <= CAME_MS ? c.code : null;
}

/** Each page, tap, source, country and device of [table]'s days, with how many people. */
const totals = (days) => `
  SELECT day, 'page' AS kind, page AS name, count(DISTINCT who)::int AS people FROM site_steps WHERE ${days} AND did = 'open' GROUP BY day, page
  UNION ALL SELECT day, 'did', did, count(DISTINCT who)::int FROM site_steps WHERE ${days} AND did <> 'open' GROUP BY day, did
  UNION ALL SELECT day, 'store', 'any', count(DISTINCT who)::int FROM site_steps WHERE ${days} AND did IN ('store_ios', 'store_android', 'apk') GROUP BY day
  UNION ALL SELECT day, 'source', COALESCE(source, ''), count(*)::int FROM site_seen WHERE ${days} AND page IS NOT NULL GROUP BY day, source
  UNION ALL SELECT day, 'country', COALESCE(country, ''), count(*)::int FROM site_seen WHERE ${days} AND page IS NOT NULL GROUP BY day, country
  UNION ALL SELECT day, 'device', device, count(*)::int FROM site_seen WHERE ${days} AND device IS NOT NULL GROUP BY day, device`;

/** Keeps the totals of earlier days, and forgets who visited then. */
export async function forgetVisitors(q) {
  await q(`INSERT INTO site_totals (day, kind, name, people) SELECT * FROM (${totals(`day < ${TODAY}`)}) t ON CONFLICT DO NOTHING`);
  await q(`DELETE FROM site_steps WHERE day < ${TODAY}`);
  await q(`DELETE FROM site_seen WHERE day < ${TODAY}`);
  await q(`DELETE FROM site_secret WHERE day < ${TODAY}`);
}

/** Someone on one of our pages. [told]: what the page says, { did, page, from }; an older copy of the script says nothing. */
export async function countVisit(q, ip, browser, told = {}, land = '') {
  if (robot(ip, browser)) return;
  const did = told.did === undefined ? 'open' : told.did, page = pageOf(told.page);
  if (!DID.has(did)) return;
  const made = await q(`INSERT INTO site_secret (day, secret) VALUES (${TODAY}, $1) ON CONFLICT DO NOTHING RETURNING day`, [crypto.randomBytes(32).toString('hex')]);
  if (made.rowCount) await forgetVisitors(q);
  const { day, secret } = (await q(`SELECT to_char(day, 'YYYY-MM-DD') AS day, secret FROM site_secret ORDER BY day DESC LIMIT 1`)).rows[0];
  const who = crypto.createHmac('sha256', secret).update(`${ip}\n${browser}`).digest('hex');
  // A page that's left says so after the next one opened, sometimes: only the page they're on counts.
  if (did === 'away') { await q('UPDATE site_seen SET here = false, seen_at = now() WHERE day = $1 AND who = $2 AND page = $3', [day, who, page]); return; }
  const source = did === 'open' ? campaignOf(ip, browser) || siteOf(told.from) : null, country = /^[A-Z]{2}$/.test(land) && land !== 'XX' ? land : null;
  await q(`WITH fresh AS (INSERT INTO site_seen AS s (day, who, here, page, source, country, device) VALUES ($1, $2, $3::text IS NOT NULL, $3, $4, $5, $6)
      ON CONFLICT (day, who) DO UPDATE SET seen_at = now(), here = excluded.here, page = COALESCE(excluded.page, s.page), source = COALESCE(excluded.source, s.source), country = COALESCE(excluded.country, s.country), device = excluded.device
      RETURNING day, xmax = 0 AS fresh)
    INSERT INTO site_daily (day, visitors) SELECT day, 1 FROM fresh WHERE fresh ON CONFLICT (day) DO UPDATE SET visitors = site_daily.visitors + 1`, [day, who, page, source, country, deviceOf(browser)]);
  if (page && did !== 'here') {
    await q('INSERT INTO site_steps (day, who, did, page) SELECT $1, $2, $3, $4 WHERE (SELECT count(*) FROM site_steps WHERE day = $1 AND who = $2) < $5', [day, who, did, page, MOST_STEPS]);
  }
}

/**
 * What /admin/website/ shows: the visitors of today, the latest first, with what each did; and the totals of the last [days] days.
 * { now, visitors, people: [{ id, here, first, last, page, source, country, device, steps: [{ did, page, at }] }], totals: { kind: [[name, people], ...] }, campaigns: { code: name } }
 */
export async function visitsReport(q, days = 1) {
  const SHOW = 40, today = `day = ${TODAY}`;
  const people = (await q(`SELECT who, here AND seen_at > now() - interval '${HERE_S} seconds' AS here, extract(epoch FROM first_at)::float8 AS first, extract(epoch FROM seen_at)::float8 AS last, page, source, country, device
    FROM site_seen WHERE ${today} AND page IS NOT NULL ORDER BY 2 DESC, seen_at DESC LIMIT ${SHOW}`)).rows;
  const steps = (await q(`SELECT who, did, page, extract(epoch FROM at)::float8 AS at FROM site_steps WHERE ${today} AND who = ANY($1) ORDER BY id`, [people.map((p) => p.who)])).rows;
  const of = new Map(people.map((p) => [p.who, []])); for (const { who, ...s } of steps) of.get(who).push(s);
  const count = (await q(`SELECT (SELECT count(*)::int FROM site_seen WHERE ${today} AND here AND seen_at > now() - interval '${HERE_S} seconds') AS now,
    (SELECT COALESCE(sum(visitors), 0)::int FROM site_daily WHERE day > ${TODAY} - $1::int) AS visitors`, [days])).rows[0];
  const sums = (await q(`SELECT kind, name, sum(people)::int AS people FROM (SELECT * FROM site_totals WHERE day > ${TODAY} - $1::int AND day < ${TODAY} UNION ALL ${totals(today)}) t
    GROUP BY kind, name ORDER BY people DESC, name`, [days])).rows;
  const kinds = { page: [], did: [], store: [], source: [], country: [], device: [] };
  for (const s of sums) if (kinds[s.kind].length < 100) kinds[s.kind].push([s.name, s.people]);
  const campaigns = Object.fromEntries((await q('SELECT code, name FROM campaigns WHERE name IS NOT NULL')).rows.map((c) => [`c-${c.code}`, c.name]));
  return { ...count, people: people.map(({ who, ...p }) => ({ id: who.slice(0, 12), ...p, steps: of.get(who) })), totals: kinds, campaigns };
}
