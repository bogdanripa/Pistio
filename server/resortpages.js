// What the resort pages on the web show live (pistioapp.com/resorts, tools/resorts, cloudflare/worker.mjs): the resort's own status,
// weather and webcams. Nothing about skiers.
//
// - The pages are at Cloudflare. Everything here is also copied to the public maps bucket, so with this server off they show the
//   last known status, with its time: https://maps.pistioapp.com/live/<area id>.json and live/all.json.
// - Opening a page reads nothing at the resort. Only a person does (Bogdan, 2026-12-30: "only for humans please, not robots"): the page
//   asks for it (POST look) after a real touch, scroll or key press, and known robots are refused here too. Then the apps'
//   rule for looking from afar counts (live.js look): at most one read per resort every half an hour, 7:00-18:00 there.

import zlib from 'node:zlib';
import { promisify } from 'node:util';
import { RAW, clientIp } from './http.js';
import { boardAt } from './liveboard.js';
import { createRateLimiter } from './testflight.js';
import { robot } from './visits.js';

/** How often each ski area was picked in the search on /resorts/: which ones to read next. Nothing about who, nor what was typed. */
export const RESORT_PAGES_SCHEMA = `CREATE TABLE IF NOT EXISTS resort_searches (day date NOT NULL, area text NOT NULL, n integer NOT NULL, PRIMARY KEY (day, area));`;
const gzip = promisify(zlib.gzip);
const HEADERS = { 'content-type': 'application/json', 'content-encoding': 'gzip', 'cache-control': 'public, max-age=60' };
export const ALL = 'all';
export const liveKey = (id) => `live/${id}.json`;
/** Everyone who opens a page within this time gets the same answer. */
const KEEP_MS = 30_000, AROUND_MS = 10 * 60_000;
/** A copy at Cloudflare is made anew at most this often, besides after each read of the resort's board. */
const COPY_S = 600;

export function resortPageRoutes({ q, live, conditions, boxes, store = null, now, limit = createRateLimiter({ max: 30, windowMs: 3600 * 1000 }), weatherLimit = createRateLimiter({ max: 60, windowMs: 3600 * 1000 }), log = console }) {
  const kept = new Map(), copied = new Map(), packed = new WeakMap(), arounds = new Map();

  async function put(id, answer) {
    if (!store) return;
    copied.set(id, now());
    try { await store.put(liveKey(id), await gzip(JSON.stringify(answer), { level: 9 }), HEADERS); } catch (e) { copied.delete(id); log.error(`resort pages: copy of ${id}`, e.message); }
  }

  /** Everything one resort's page shows. The weather or the webcams may be missing, the rest still counts. */
  async function make(id) {
    const [status, around] = await Promise.all([live.forPage(id, now()), conditions.forPage(id, boxes.get(id)).catch((e) => { log.error(`resort pages: conditions of ${id}`, e.message); return {}; })]);
    return { area: id, now: now(), status, weather: around.weather ?? null, webcams: around.webcams ?? [] };
  }

  function answerFor(id, { fresh = false } = {}) {
    const hit = kept.get(id);
    if (hit && !fresh && Date.now() - hit.at < KEEP_MS) return hit.answer;
    const answer = make(id);
    kept.set(id, { at: Date.now(), answer });
    answer.then((a) => { if (now() - (copied.get(id) ?? 0) > COPY_S) put(id, a); }, () => kept.delete(id));
    return answer;
  }

  /** Packed once, however many ask: a big resort's status is 60 KB, and all of it leaves through the Pi's own line. */
  async function sendPacked(req, res, answer) {
    if (!/\bgzip\b/.test(req.headers['accept-encoding'] || '')) return answer;
    if (!packed.has(answer)) packed.set(answer, gzip(JSON.stringify(answer)));
    const body = await packed.get(answer);
    res.writeHead(200, { 'content-type': 'application/json', 'content-encoding': 'gzip', 'cache-control': 'no-store' });
    res.end(body);
    return RAW;
  }
  /** Weather and webcams of [id], kept for a while: the same for everyone. */
  function around(id) {
    const hit = arounds.get(id);
    if (hit && Date.now() - hit.at < AROUND_MS) return hit.answer;
    if (arounds.size >= 500) arounds.delete(arounds.keys().next().value);
    const answer = conditions.forPage(id, boxes.get(id));
    arounds.set(id, { at: Date.now(), answer });
    // One without weather is asked for again: Open-Meteo may answer next time.
    answer.then((a) => { if (!a.weather) arounds.delete(id); }, () => arounds.delete(id));
    return answer;
  }

  /** One line per resort, for the map of all of them. */
  function short(a) {
    const b = boardAt(a, a.now), w = a.weather, at = w?.mid || w?.top;
    return { mode: b.mode, lifts: b.lifts, slopes: b.slopes, opens: b.opens, checkedAt: a.status?.checkedAt ?? null, tz: a.status?.tz ?? null, tempC: at?.tempC ?? null, code: at?.code ?? null, alt: at?.alt ?? null, snowCm: w?.days?.[0]?.snowCm ?? null };
  }
  let all = null;
  function overview() {
    if (all && Date.now() - all.at < KEEP_MS * 2) return all.answer;
    const answer = (async () => {
      const out = {};
      // A few at a time: the first call of the day also asks for all the weather.
      const ids = live.known();
      for (let i = 0; i < ids.length; i += 4) await Promise.all(ids.slice(i, i + 4).map(async (id) => { try { out[id] = short(await answerFor(id)); } catch (e) { log.error(`resort pages: ${id}`, e.message); } }));
      return { now: now(), resorts: out };
    })();
    all = { at: Date.now(), answer };
    answer.then((a) => { if (now() - (copied.get(ALL) ?? 0) > COPY_S) put(ALL, a); }, () => { all = null; });
    return answer;
  }

  const known = (id, HttpError) => { if (!live.known().includes(id)) throw new HttpError(404, 'no_such_resort'); return id; };
  /** A person on one of our own pages, as far as a request can tell. */
  function person(req, count = limit) {
    const ip = clientIp(req), site = req.headers['sec-fetch-site'];
    return !robot(ip, String(req.headers['user-agent'] || '')) && (!site || site === 'same-origin') && count(ip);
  }
  const routes = (HttpError) => ({
    /** For /resorts/: { now, resorts: { id: { mode, lifts, slopes, opens, checkedAt, tempC, ... } } }. */
    'GET /api/resorts': async () => overview(),
    /** For a resort's page: { now, status (as GET /api/live, plus `was` per item), weather, webcams }. Never reads the resort's board. */
    'GET /api/resorts/:id/live': async (req, _me, { id }, res) => sendPacked(req, res, await answerFor(known(id, HttpError))),
    /** The same, after reading the board again if it's time: someone is really there. */
    'POST /api/resorts/:id/look': async (req, _me, { id }, res) => {
      known(id, HttpError);
      return sendPacked(req, res, await answerFor(id, { fresh: person(req) && await live.visit(id, now()) }));
    },
    /** Weather and webcams of any ski area, for the pages without live status (tools/resorts/more.tsv): it asks nothing at the resort and
     *  starts nothing. Not for robots: there are thousands of areas, and each asks Open-Meteo. */
    'GET /api/resorts/:id/around': async (req, _me, { id }) => {
      if (!boxes.has(id)) throw new HttpError(404, 'no_such_resort');
      if (!person(req, weatherLimit)) throw new HttpError(403, 'not_for_robots');
      return { now: now(), weather: null, webcams: [], ...(await around(id)) };
    },
    /** Someone picked this ski area in the search, with or without a page. */
    'POST /api/resorts/:id/searched': async (req, _me, { id }) => {
      if (!boxes.has(id)) throw new HttpError(404, 'no_such_resort');
      if (person(req)) await q(`INSERT INTO resort_searches (day, area, n) VALUES ((now() AT TIME ZONE 'Europe/Bucharest')::date, $1, 1) ON CONFLICT (day, area) DO UPDATE SET n = resort_searches.n + 1`, [id]);
      return { ok: true };
    },
  });

  /** The board of [id] was just read. */
  const wasRead = async (id) => { if (live.known().includes(id)) await put(id, await answerFor(id, { fresh: true })); };
  /** Once an hour: the copies stay good to show, also of a resort nobody looked at. */
  const copy = async () => { all = null; await overview(); };
  return { routes, wasRead, copy, open: new Set(['GET /api/resorts', 'GET /api/resorts/:id/live', 'POST /api/resorts/:id/look', 'POST /api/resorts/:id/searched', 'GET /api/resorts/:id/around']) };
}
