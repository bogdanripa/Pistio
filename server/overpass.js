// Cached Overpass proxy for the apps' ski-area map downloads.
//
// The apps POST the same body they send to a public Overpass server (form field `data` holding
// Overpass QL) and get the same JSON back. Answers are cached in Postgres by the query text: fresh
// for 7 days, then served stale while a refresh runs in the background. Public mirrors are tried in
// turn with retries. Only map-shaped queries are accepted, so this isn't an open Overpass relay.

import crypto from 'node:crypto';

export const MIRRORS = (process.env.OVERPASS_MIRRORS ||
  'https://overpass-api.de/api/interpreter,https://overpass.private.coffee/api/interpreter,' +
  'https://maps.mail.ru/osm/tools/overpass/api/interpreter,https://overpass.kumi.systems/api/interpreter')
  .split(',').map((s) => s.trim()).filter(Boolean);

const FRESH_S = 7 * 86400;
/** Areas opened within this many days are kept fresh; at most [MAX_WARM] per run, busiest first. */
const ACTIVE_DAYS = 30;
const MAX_WARM = 40;
const USER_AGENT = 'Pistio-Server/1.0 (support@pistioapp.com)';

export const OVERPASS_SCHEMA = `
CREATE TABLE IF NOT EXISTS overpass_cache (
  key text PRIMARY KEY,
  query text NOT NULL,
  body text NOT NULL,
  fetched_at double precision NOT NULL,
  hits integer NOT NULL DEFAULT 0
);
ALTER TABLE overpass_cache ADD COLUMN IF NOT EXISTS last_hit double precision;
`;

/** The app's ski-area map query for a box (asks for the same things as OsmImporter.overpassQuery in shared/).
 *  Without [towns], or without [peaks] either: the texts used until December 2026, which older cached answers are filed under. */
export function mapQuery(box, { peaks = true, towns = peaks } = {}) {
  // Rounded outward to 4 decimals (~11 m): phones on different platforms compute the padded box with
  // slightly different last digits, and the published files (maps.js) must match the box a phone asks for.
  const [minLat, minLon, maxLat, maxLon] = roundBox(box);
  const b = `${minLat},${minLon},${maxLat},${maxLon}`;
  return [
    '[out:json][timeout:60];',
    '(',
    `  way["piste:type"~"^(downhill|connection|skitour)$"](${b});`,
    `  way["aerialway"](${b});`,
    `  relation["route"="piste"]["piste:type"="downhill"](${b});`,
    `  node["amenity"~"^(restaurant|cafe|bar|pub|fast_food|toilets)$"](${b});`,
    `  way["amenity"~"^(restaurant|cafe|bar|pub|fast_food|toilets)$"](${b});`,
    `  nw["tourism"="alpine_hut"](${b});`,
    `  node["aerialway"="station"](${b});`,
    ...(peaks ? [`  node["natural"~"^(peak|saddle)$"]["ele"](${b});`] : []),
    ...(towns ? [`  node["place"~"^(city|town|village|hamlet)$"]["name"](${b});`] : []),
    ');',
    '(._;>;);',
    'out body;',
  ].join('\n');
}

/** The same map as asked for before, newest first. */
export const olderQueries = (box) => [mapQuery(box, { towns: false }), mapQuery(box, { peaks: false })];

const r4 = (x, f) => f(Math.round(x * 1e6) / 100) / 1e4;
export const roundBox = ([a, b, c, d]) => [r4(a, Math.floor), r4(b, Math.floor), r4(c, Math.ceil), r4(d, Math.ceil)];

/** The app's catalog box for an area (SkiAreaCatalog.PAD in shared/: widened by 1 km). */
export function catalogBox(minLat, minLon, maxLat, maxLon, pad = 1000) {
  const dLat = pad / 110540.0;
  const dLon = pad / (111320.0 * Math.max(0.1, Math.cos(((minLat + maxLat) / 2) * Math.PI / 180)));
  return [minLat - dLat, minLon - dLon, maxLat + dLat, maxLon + dLon];
}

/** Catalog rows (`id, name, country, minLat, minLon, maxLat, maxLon` TSV), biggest areas first. */
export function parseCatalog(tsv) {
  return tsv.split('\n').slice(1).map((l) => l.split('\t')).filter((f) => f.length >= 7)
    .map((f) => ({ id: 'ska-' + f[0], box: catalogBox(+f[3], +f[4], +f[5], +f[6]), core: [+f[3], +f[4], +f[5], +f[6]] }))
    .filter((a) => a.box.every(Number.isFinite) && validBox(a.box))
    .sort((x, y) => (y.box[2] - y.box[0]) * (y.box[3] - y.box[1]) - (x.box[2] - x.box[0]) * (x.box[3] - x.box[1]));
}

/** Ski areas kept warm (ResortInfo presets in shared/). */
export const PRESETS = {
  'madonna-di-campiglio': [46.15, 10.72, 46.33, 10.92],
  'poiana-brasov': [45.565, 25.52, 45.61, 25.58],
};

/** A ski-area box [minLat, minLon, maxLat, maxLon], at most about 40 x 40 km. Null if it isn't one. */
export function validBox(b) {
  if (!Array.isArray(b) || b.length !== 4 || !b.every((x) => typeof x === 'number' && Number.isFinite(x))) return null;
  const [minLat, minLon, maxLat, maxLon] = b;
  if (minLat < -90 || maxLat > 90 || minLon < -180 || maxLon > 180) return null;
  if (maxLat <= minLat || maxLon <= minLon || maxLat - minLat > 0.4 || maxLon - minLon > 0.5) return null;
  return b;
}

export const queryKey = (query) => crypto.createHash('sha256').update(query).digest('hex');
const now = () => Date.now() / 1000;

/** When every mirror is busy, the area is fetched again in the background this often, this many times. */
const RETRY_MS = Number(process.env.OVERPASS_RETRY_MS || 90_000);
const RETRY_TRIES = 20;
/** Areas retried at the same time, and how many maps the cache keeps (the ones opened last). */
const MAX_RETRYING = 10;
const MAX_CACHED = 300;

export function createOverpass({ pool, fetchImpl = fetch, log = console, retryMs = RETRY_MS }) {
  const inflight = new Map();
  const retrying = new Set();

  /**
   * Public Overpass servers are often all at capacity for a few minutes. The phone gives up, so keep trying
   * here and cache the answer: the next time anyone opens that area it loads at once.
   */
  function retryLater(query, tries = RETRY_TRIES) {
    const k = queryKey(query);
    if (retrying.has(k) || retrying.size >= MAX_RETRYING || !(retryMs > 0)) return;
    retrying.add(k);
    const step = (left) => setTimeout(() => {
      refresh(query).then(() => { retrying.delete(k); log.log('overpass: cached after retry'); })
        .catch((e) => {
          if (left > 1) step(left - 1);
          else { retrying.delete(k); log.error('overpass: gave up retrying', e.message); }
        });
    }, retryMs).unref?.();
    step(tries);
  }

  async function upstream(query) {
    let last = 'no mirror answered';
    for (let attempt = 0; attempt < 2; attempt++) {
      if (attempt) await new Promise((r) => setTimeout(r, 4000));
      for (const url of MIRRORS) {
        try {
          const r = await fetchImpl(url, {
            method: 'POST',
            headers: { 'content-type': 'application/x-www-form-urlencoded', 'user-agent': USER_AGENT, accept: 'application/json' },
            body: new URLSearchParams({ data: query }).toString(),
            signal: AbortSignal.timeout(180_000),
          });
          const text = await r.text();
          if (r.ok && text.trimStart().startsWith('{') && !/"remark":\s*"runtime error/.test(text)) return text;
          last = `${url}: HTTP ${r.status}`;
        } catch (e) {
          last = `${url}: ${e.message}`;
        }
      }
    }
    throw new Error(last);
  }

  /** Fetches and stores; concurrent calls for one query share one upstream request. */
  function refresh(query) {
    const k = queryKey(query);
    if (inflight.has(k)) return inflight.get(k);
    const p = (async () => {
      const body = await upstream(query);
      await pool.query(
        `INSERT INTO overpass_cache (key, query, body, fetched_at) VALUES ($1, $2, $3, $4)
         ON CONFLICT (key) DO UPDATE SET body = EXCLUDED.body, fetched_at = EXCLUDED.fetched_at`,
        [k, query, body, now()]);
      return body;
    })().finally(() => inflight.delete(k));
    inflight.set(k, p);
    return p;
  }

  /** Cached answer (refreshing it in the background when older than 7 days), or a fresh fetch. */
  async function get(query) {
    const r = await pool.query(
      'UPDATE overpass_cache SET hits = hits + 1, last_hit = $2 WHERE key = $1 RETURNING body, fetched_at', [queryKey(query), now()]);
    const row = r.rows[0];
    if (row) {
      if (now() - row.fetched_at > FRESH_S) refresh(query).catch((e) => log.error('overpass refresh', e.message));
      return { body: row.body, cache: now() - row.fetched_at > FRESH_S ? 'stale' : 'hit' };
    }
    try {
      return { body: await refresh(query), cache: 'miss' };
    } catch (e) {
      retryLater(query);
      throw e;
    }
  }

  /** What's cached for [query], without counting it as opened: { body, fetchedAt } or null. */
  async function peek(query) {
    const r = await pool.query('SELECT body, fetched_at FROM overpass_cache WHERE key = $1', [queryKey(query)]);
    return r.rows[0] ? { body: r.rows[0].body, fetchedAt: r.rows[0].fetched_at } : null;
  }

  /** Whether [area] can answer for this box from the cache. */
  async function has(box) {
    const keys = [mapQuery(box), ...olderQueries(box)].map(queryKey);
    return (await pool.query('SELECT 1 FROM overpass_cache WHERE key = ANY($1) LIMIT 1', [keys])).rowCount > 0;
  }

  /** Keeps the [max] maps opened last and drops the rest. */
  async function prune(max = MAX_CACHED) {
    await pool.query(`DELETE FROM overpass_cache WHERE key IN
      (SELECT key FROM overpass_cache ORDER BY GREATEST(COALESCE(last_hit, 0), fetched_at) DESC OFFSET $1)`, [max]);
  }

  /** The map of a ski-area box. An answer from before peaks or towns were asked for is good enough while the full one is fetched. */
  async function area(box) {
    const query = mapQuery(box);
    if (!(await peek(query))) {
      for (const older of olderQueries(box)) {
        const old = await peek(older);
        if (!old) continue;
        refresh(query).catch((e) => log.error('overpass refresh', e.message));
        return { body: old.body, cache: 'stale' };
      }
    }
    return get(query);
  }

  /**
   * Keeps ski areas cached (at start and then daily): the presets, and every area someone opened in the
   * last [ACTIVE_DAYS] days (refreshed a day before they'd go stale), so nobody waits on Overpass twice.
   * Without [presets]: those are published as files instead (maps.js).
   */
  async function warm({ presets = true } = {}) {
    const todo = Object.entries(presets ? PRESETS : {}).map(([id, box]) => ({ id, q: mapQuery(box) }));
    const active = await pool.query(
      `SELECT query FROM overpass_cache WHERE last_hit > $1 AND fetched_at < $2 ORDER BY hits DESC LIMIT $3`,
      [now() - ACTIVE_DAYS * 86400, now() - (FRESH_S - 86400), MAX_WARM]);
    for (const row of active.rows) todo.push({ id: 'active', q: row.query });
    for (const { id, q } of todo) {
      const r = await pool.query('SELECT fetched_at FROM overpass_cache WHERE key = $1', [queryKey(q)]);
      if (r.rows[0] && now() - r.rows[0].fetched_at < FRESH_S - 86400) continue;
      try { await refresh(q); log.log(`overpass: warmed ${id}`); } catch (e) { log.error(`overpass: warming ${id} failed`, e.message); }
    }
  }

  return { get, warm, refresh, retrying, upstream, peek, area, has, prune };
}
