// Who looks at pistioapp.com, live and per day, for /admin/ and /admin/website/. The site's own pages say what happens on
// them (site/visit.js), so requests from the apps, our tests and robots that run no scripts never count.
//
// No cookie, and nobody can be followed from one day to the next: a visitor is a hash of their address and browser
// with a secret made for that day. Secret, hashes and what each visitor did go when the day is over; only the day's
// totals stay. Never what someone typed, nor a name: site/visit.js sends only addresses of our pages and the words in DID.
// The privacy page says all this (#website): change both together.
//
// The same server serves the app to people on the slopes, so visitors never cost it much, however many an ad brings: a
// report is answered from memory, and written with everybody else's in one go every few seconds. When many are here, their
// pages report less often (`every`); what's still too much is dropped, and the numbers are then a little low.

import crypto from 'node:crypto';
import { BlockList, isIPv6 } from 'node:net';
import { gathered } from './jobs.js';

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
/** Pages tell 'here' this often, in seconds; less often once there are more than CALM reports a second. */
const EVERY = 30, RARELY = 300, CALM = 100;
/** More reports than this in one second aren't read at all; nor is more kept in memory than so many visitors and steps at once. */
const MOST_A_SECOND = 1000, MOST_WAITING = 20_000;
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

const bucharest = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Bucharest' });
const CAME_MS = 120_000;

/** [flushMs]: how long reports wait to be written together; [rest]: the staff page's numbers are kept this many times as long as they took to work out. */
export function createVisits({ q, log = console, flushMs = 3000, rest = 20 }) {
  let today = null, starting = null, forgetting = null; // { day, secret, steps: who -> how many }
  let early = [], people = new Map(), left = new Map(), steps = [];

  /** The day's secret, once a day from the database. Whoever comes in the meantime waits in [early]. */
  function newDay(day) {
    starting ??= (async () => {
      await writing.flush();
      const made = await q('INSERT INTO site_secret (day, secret) VALUES ($1, $2) ON CONFLICT DO NOTHING', [day, crypto.randomBytes(32).toString('hex')]);
      const { secret } = (await q('SELECT secret FROM site_secret WHERE day = $1', [day])).rows[0];
      if (made.rowCount) forgetting = forgetVisitors(q).catch((e) => log.error('website visitors:', e.message));
      today = { day, secret, steps: new Map() };
      const all = early; early = []; for (const x of all) take(...x);
    })().catch((e) => { early = []; log.error('website visitors:', e.message); }).finally(() => { starting = null; });
  }

  /** Someone on one of our pages. [told]: what the page says, { did, page, from }; an older copy of the script says nothing. */
  function count(ip, browser, told = {}, land = '') {
    const did = told.did === undefined ? 'open' : told.did;
    if (!DID.has(did) || robot(ip, browser)) return;
    const seen = { ip, browser, did, page: pageOf(told.page), source: did === 'open' ? campaignOf(ip, browser) || siteOf(told.from) : null, country: /^[A-Z]{2}$/.test(land) && land !== 'XX' ? land : null, at: Date.now() / 1000 };
    const day = bucharest.format();
    if (today?.day === day) take(seen);
    else { if (early.length < MOST_WAITING) early.push([seen]); newDay(day); }
  }
  function take({ ip, browser, did, page, source, country, at }) {
    const who = crypto.createHmac('sha256', today.secret).update(`${ip}\n${browser}`).digest('hex'), had = people.get(who);
    if (!had && people.size >= MOST_WAITING) return;
    writing.soon();
    if (did === 'away') {
      // A page that's left says so after the next one opened, sometimes: only the page they're on counts.
      if (!had) left.set(who, { day: today.day, page, at }); else if (had.page === page) { had.here = false; had.seen = at; }
      return;
    }
    left.delete(who);
    const p = had || { day: today.day, first: at, page: null, source: null, country: null, device: deviceOf(browser) };
    people.set(who, Object.assign(p, { seen: at, here: page !== null, page: page ?? p.page, source: source ?? p.source, country: country ?? p.country }));
    if (!page || did === 'here' || steps.length >= MOST_WAITING) return;
    if (today.steps.size > 200_000) today.steps.clear();
    const n = today.steps.get(who) || 0; if (n >= MOST_STEPS) return;
    today.steps.set(who, n + 1); steps.push({ day: today.day, who, at, did, page });
  }

  const writing = gathered(flushMs, 'website visitors', async () => {
    const some = [...people].map(([who, p]) => ({ who, ...p })).sort((a, b) => (a.who < b.who ? -1 : 1)), gone = [...left].map(([who, l]) => ({ who, ...l })), did = steps;
    people = new Map(); left = new Map(); steps = [];
    const col = (rows, ...names) => names.map((k) => rows.map((r) => r[k]));
    if (some.length) await q(`WITH seen AS (INSERT INTO site_seen AS s (day, who, here, page, source, country, device, first_at, seen_at)
        SELECT day, who, here, page, source, country, device, to_timestamp(first), to_timestamp(seen)
        FROM unnest($1::date[], $2::text[], $3::boolean[], $4::text[], $5::text[], $6::text[], $7::text[], $8::float8[], $9::float8[]) u(day, who, here, page, source, country, device, first, seen)
        ON CONFLICT (day, who) DO UPDATE SET seen_at = excluded.seen_at, here = excluded.here, page = COALESCE(excluded.page, s.page), source = COALESCE(excluded.source, s.source), country = COALESCE(excluded.country, s.country), device = excluded.device
        RETURNING day, xmax = 0 AS fresh)
      INSERT INTO site_daily (day, visitors) SELECT day, count(*) FROM seen WHERE fresh GROUP BY day ON CONFLICT (day) DO UPDATE SET visitors = site_daily.visitors + excluded.visitors`,
    col(some, 'day', 'who', 'here', 'page', 'source', 'country', 'device', 'first', 'seen'));
    if (gone.length) await q(`UPDATE site_seen s SET here = false, seen_at = to_timestamp(u.at) FROM unnest($1::date[], $2::text[], $3::text[], $4::float8[]) u(day, who, page, at)
      WHERE s.day = u.day AND s.who = u.who AND s.page = u.page`, col(gone, 'day', 'who', 'page', 'at'));
    if (did.length) await q(`INSERT INTO site_steps (day, who, at, did, page) SELECT day, who, to_timestamp(at), did, page
      FROM unnest($1::date[], $2::text[], $3::float8[], $4::text[], $5::text[]) WITH ORDINALITY u(day, who, at, did, page, i) ORDER BY i`, col(did, 'day', 'who', 'at', 'did', 'page'));
  }, { log });

  // Who just tapped a campaign's link (campaigns.js), until their browser opens the homepage a moment later. Only in memory.
  const came = new Map(), key = (ip, browser) => `${ip}\n${browser}`;
  function cameBy(ip, browser, code) {
    // The oldest are first.
    for (const [k, c] of came) { if (Date.now() - c.at <= CAME_MS && came.size < MOST_WAITING) break; came.delete(k); }
    came.delete(key(ip, browser)); came.set(key(ip, browser), { code: `c-${code}`, at: Date.now() });
  }
  function campaignOf(ip, browser) {
    const c = came.get(key(ip, browser)); came.delete(key(ip, browser));
    return c && Date.now() - c.at <= CAME_MS ? c.code : null;
  }

  // How busy it is: reports in this second, and in the last ten, which set how often pages say "here".
  let second = 0, inSecond = 0, since = 0, reports = 0, every = EVERY, longest = EVERY;
  /** Whether there's room for one more report now. */
  function room() {
    const t = Date.now(), s = Math.floor(t / 1000);
    if (s !== second) { second = s; inSecond = 0; }
    if (t - since > 10_000) {
      const rate = t - since > 60_000 ? 0 : (reports * 1000) / (t - since);
      every = Math.round(Math.min(RARELY, Math.max(EVERY, (every * rate) / CALM))); longest = Math.max(every, longest * 0.95);
      since = t; reports = 0;
    }
    reports++;
    return ++inSecond <= MOST_A_SECOND;
  }

  const kept = new Map();
  /** [work]'s answer, kept for longer the longer it took, and one for everybody who asks. */
  function keep(name, work) {
    const had = kept.get(name);
    if (had && Date.now() < had.until) return had.answer;
    const at = Date.now(), entry = { until: Infinity, answer: work() }; kept.set(name, entry);
    entry.answer.then(() => { entry.until = Date.now() + (Date.now() - at) * rest; }, () => kept.delete(name));
    return entry.answer;
  }
  const HERE = () => `here AND seen_at > now() - interval '${Math.ceil(longest * 2.5)} seconds'`, now = `day = ${TODAY}`, SHOW = 40;
  async function latest() {
    await writing.flush();
    // The last to come first, so that the list stays put while people look around; then the last to leave.
    const visitors = (await q(`SELECT who, ${HERE()} AS here, extract(epoch FROM first_at)::float8 AS first, extract(epoch FROM seen_at)::float8 AS last, page, source, country, device
      FROM site_seen WHERE ${now} AND page IS NOT NULL ORDER BY 2 DESC, CASE WHEN ${HERE()} THEN first_at ELSE seen_at END DESC LIMIT ${SHOW}`)).rows;
    const did = (await q(`SELECT who, did, page, extract(epoch FROM at)::float8 AS at FROM site_steps WHERE ${now} AND who = ANY($1) ORDER BY id`, [visitors.map((p) => p.who)])).rows;
    const of = new Map(visitors.map((p) => [p.who, []])); for (const { who, ...s } of did) of.get(who).push(s);
    const here = (await q(`SELECT count(*)::int AS n FROM site_seen WHERE ${now} AND ${HERE()}`)).rows[0].n;
    return { now: here, people: visitors.map(({ who, ...p }) => ({ id: who.slice(0, 12), ...p, steps: of.get(who) })) };
  }
  async function sums(days) {
    const { visitors } = (await q(`SELECT COALESCE(sum(visitors), 0)::int AS visitors FROM site_daily WHERE day > ${TODAY} - $1::int`, [days])).rows[0];
    const rows = (await q(`SELECT kind, name, sum(people)::int AS people FROM (SELECT * FROM site_totals WHERE day > ${TODAY} - $1::int AND day < ${TODAY} UNION ALL ${totals(now)}) t
      GROUP BY kind, name ORDER BY people DESC, name`, [days])).rows;
    const kinds = { page: [], did: [], store: [], source: [], country: [], device: [] };
    for (const s of rows) if (kinds[s.kind].length < 100) kinds[s.kind].push([s.name, s.people]);
    const campaigns = Object.fromEntries((await q('SELECT code, name FROM campaigns WHERE name IS NOT NULL')).rows.map((c) => [`c-${c.code}`, c.name]));
    return { visitors, totals: kinds, campaigns };
  }

  return {
    count, room, cameBy, flush: async () => { while (starting) await starting; await forgetting; await writing.flush(); },
    /** What a page is told back: how many seconds until it says "here" again. */
    get every() { return every; },
    /**
     * What /admin/website/ shows: the last visitors of today with what each did, and the totals of the last [days] days.
     * { now, people: [{ id, here, first, last, page, source, country, device, steps: [{ did, page, at }] }], visitors, totals: { kind: [[name, people], ...] }, campaigns: { code: name } }
     */
    async report(days = 1) { const live = await keep('live', latest); return { ...live, ...(await keep(days, () => sums(days))) }; },
  };
}
