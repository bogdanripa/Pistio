// Ski-area maps as ready-made files. Every area of the apps' bundled catalog (and the presets) is one gzipped file in
// a public Cloudflare R2 bucket, so phones download it from Cloudflare instead of from this server:
//
//   https://maps.pistioapp.com/v1/<area id>.json    what POST /api/area answers for that area (Overpass JSON)
//
// A phone that has the file asks again with its ETag (shared MapFiles.kt), so the bytes only change when the map does:
// Overpass' own timestamps are left out. Data © OpenStreetMap contributors, ODbL: every file says so.
// Areas outside the catalog keep going through POST /api/area and the overpass_cache table.

import zlib from 'node:zlib';
import { promisify } from 'node:util';
import { areaPoints, createTerrain, findArea } from './areapoints.js';
import { createStore } from './backup.js';
import { closedForGood, CLOSED_RULES, CLOSED_SCHEMA } from './closedways.js';
import { FOUND_SCHEMA, foundOn, withFound } from './foundslopes.js';
import { PLACE_SCHEMA, placesOn, withFoundPlaces } from './foundplaces.js';
import { PLACES_RULES, withPlaces } from './extraplaces.js';
import { LUPULUI_RULES, splitLupului } from './lupului.js';
import { mapQuery, olderQueries, parseCatalog, PRESETS, queryKey, roundBox } from './overpass.js';

const gzip = promisify(zlib.gzip);
const gunzip = promisify(zlib.gunzip);

/** Bumped when the content changes in a way older apps can't read; they keep reading their own folder. */
const FOLDER = 'v1';
const HEADERS = { 'content-type': 'application/json', 'content-encoding': 'gzip', 'cache-control': 'public, max-age=3600' };

const DAY = 86400;
/** Areas someone opened lately are fetched again this often, the others less: the public map servers are shared. */
const OPENED_DAYS = 6, OTHER_DAYS = 30;
const PAUSE_MS = 45_000;
/** Between two areas whose weather points are worked out from a file that's already there. */
const POINTS_PAUSE_MS = 500;
/** What a published file has been gone through for: closed ways, our own places and Lupului's two parts, each raised by one when it changes. */
const RULES = CLOSED_RULES + PLACES_RULES + LUPULUI_RULES;

export const MAPS_SCHEMA = CLOSED_SCHEMA + FOUND_SCHEMA + PLACE_SCHEMA + `
CREATE TABLE IF NOT EXISTS map_files (
  id text PRIMARY KEY,
  fetched_at double precision NOT NULL,
  ways integer NOT NULL,
  doubt integer,
  complete boolean NOT NULL DEFAULT true,
  opened_at double precision
);
ALTER TABLE map_files ADD COLUMN IF NOT EXISTS closed_rules integer NOT NULL DEFAULT 0;
ALTER TABLE map_files ADD COLUMN IF NOT EXISTS heights boolean NOT NULL DEFAULT false;
ALTER TABLE map_files ADD COLUMN IF NOT EXISTS towns boolean NOT NULL DEFAULT false;
`;

export const fileKey = (id) => `${FOLDER}/${id}.json`;

/** The public maps bucket, or null when it isn't configured. It never shares the private backups' bucket. */
export function createMapStore(env, fetchImpl) {
  if (!env.R2_MAPS_BUCKET || env.R2_MAPS_BUCKET === env.R2_BUCKET) return null;
  return createStore({ ...env, R2_BUCKET: env.R2_MAPS_BUCKET }, fetchImpl);
}

/** The phones name an area's towns only when they're this far apart (Towns.SPREAD in shared/), so a smaller area's map doesn't need them. */
const TOWNS_APART_M = 3000;
/** Metres from corner to corner of [box]. */
function across([minLat, minLon, maxLat, maxLon]) {
  const r = Math.PI / 180;
  return Math.hypot((maxLon - minLon) * Math.cos(((minLat + maxLat) / 2) * r), maxLat - minLat) * r * 6371000;
}
/** Whether [box] is big enough for towns that far apart. */
export const wideEnough = (box) => across(box) >= TOWNS_APART_M;

/** A town with the tags the phones read: big ones have a hundred translations. */
const slimTown = (e) => (e.type === 'node' && e.tags?.place
  ? { ...e, tags: Object.fromEntries(['place', 'name', 'name:en', 'name:it', 'int_name', 'population'].filter((k) => e.tags[k]).map((k) => [k, e.tags[k]])) } : e);

/** The areas that get a file: the presets, then the catalog, biggest first. */
export const mapAreas = (tsv) => [...Object.entries(PRESETS).map(([id, box]) => ({ id, box })), ...parseCatalog(tsv)];

/**
 * An Overpass answer as it's published: compact, without the timestamps and without the slopes and lifts that are
 * closed for good (also those in [checked], see closedways.js), with the slopes and [places] skiers [found], our own places in [box] and the licence. Throws if it isn't one.
 */
export function tidy(body, checked, box = null, found = [], places = []) {
  const { elements: all } = JSON.parse(body);
  if (!Array.isArray(all)) throw new Error('no elements');
  const open = withFoundPlaces(withFound(splitLupului(all), found), places).filter((e) => !closedForGood(e, checked)).map(slimTown);
  const elements = box ? withPlaces(open, box) : open;
  const ways = elements.filter((e) => e.type === 'way' && (e.tags?.['piste:type'] || e.tags?.aerialway)).length;
  const text = JSON.stringify({ copyright: 'Map data © OpenStreetMap contributors, ODbL: https://www.openstreetmap.org/copyright', elements });
  return { text, ways };
}

/**
 * [text], a published map, with the terrain's height `h` (whole metres) on every point of its slopes, lifts and paths.
 * Phones route on them: OpenStreetMap has few heights, and a walk in ski boots is only fine on the flat.
 */
export async function withHeights(text, heightsAt) {
  const map = JSON.parse(text);
  const used = new Set(map.elements.filter((e) => e.type === 'way' && (e.tags?.aerialway || e.tags?.['piste:type'] || e.tags?.railway)).flatMap((w) => w.nodes || []));
  for (const r of map.elements) if (r.type === 'relation') for (const m of r.members || []) if (m.type === 'way') used.add(`way ${m.ref}`);
  for (const w of map.elements) if (w.type === 'way' && used.has(`way ${w.id}`)) for (const n of w.nodes || []) used.add(n);
  const bare = map.elements.filter((e) => e.type === 'node' && e.h === undefined && used.has(e.id));
  if (!bare.length) return text;
  const heights = await heightsAt(bare);
  const at = new Map(bare.map((n, i) => [n.id, Math.round(heights[i])]));
  return JSON.stringify({ ...map, elements: map.elements.map((e) => (e.type === 'node' && at.has(e.id) ? { ...e, h: at.get(e.id) } : e)) });
}

export function createMaps({ pool, overpass, store, areas, heightsAt = createTerrain(), log = console, now = () => Date.now() / 1000 }) {
  const byBox = new Map();
  for (const a of areas) { const k = roundBox(a.box).join(); if (!byBox.has(k)) byBox.set(k, a); }
  const q = (text, params) => pool.query(text, params);

  /** The ways we checked and took off the maps after skiers reported them. */
  const checked = async () => new Set((await q('SELECT way_id FROM closed_ways')).rows.map((r) => Number(r.way_id)));

  /**
   * Stores one area's map and notes it. A map that lost more than half its slopes and lifts (a broken mirror) waits
   * until the next fetch says the same. Returns whether it was stored.
   */
  async function publish(a, body, { fetchedAt = now(), complete = true, towns = complete } = {}) {
    const { text: plain, ways } = tidy(body, await checked(), a.box, await foundOn(q, a.id), await placesOn(q, a.id));
    if (!ways) throw new Error('no slopes or lifts');
    const old = (await q('SELECT ways, doubt FROM map_files WHERE id = $1', [a.id])).rows[0];
    if (old && ways < old.ways / 2 && old.doubt !== ways) {
      await q('UPDATE map_files SET doubt = $2 WHERE id = $1', [a.id, ways]);
      log.error(`maps: ${a.id} went from ${old.ways} to ${ways} slopes and lifts, kept the old one`);
      return false;
    }
    const text = await measured(a.id, plain);
    await store.put(fileKey(a.id), await gzip(text ?? plain, { level: 9 }), HEADERS);
    await q(`INSERT INTO map_files (id, fetched_at, ways, complete, closed_rules, towns, heights) VALUES ($1, $2, $3, $4, $5, $6, $7)
             ON CONFLICT (id) DO UPDATE SET fetched_at = EXCLUDED.fetched_at, ways = EXCLUDED.ways, complete = EXCLUDED.complete, closed_rules = EXCLUDED.closed_rules, towns = EXCLUDED.towns, heights = EXCLUDED.heights, doubt = NULL`,
    [a.id, fetchedAt, ways, complete, RULES, towns, text !== null]);
    // The database copy has done its job.
    await q('DELETE FROM overpass_cache WHERE key = ANY($1)', [[mapQuery(a.box), ...olderQueries(a.box)].map(queryKey)]);
    await notePoints(a, plain).catch((e) => log.error(`maps: points of ${a.id}`, e.message));
    return true;
  }

  /** [text] with its heights, or null when the terrain can't be read now: the map goes out without, [fillHeights] adds them. */
  const measured = (id, text) => withHeights(text, heightsAt).catch((e) => { log.error(`maps: heights of ${id}`, e.message); return null; });

  /** The background job for the files published before maps had heights, or while the terrain couldn't be read. */
  async function fillHeights({ pauseMs = POINTS_PAUSE_MS, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {}) {
    const ids = (await q('SELECT id FROM map_files WHERE NOT heights ORDER BY opened_at DESC NULLS LAST, ways DESC')).rows;
    let n = 0;
    for (const { id } of ids) {
      const a = areas.find((x) => x.id === id);
      if (!a) continue;
      try {
        const body = await read(a);
        const text = body && await measured(id, body);
        if (text) {
          // Published anew meanwhile (a way reported closed, say)? Then that one stays, and this waits for the next run.
          if (await read(a) !== body) continue;
          if (text !== body) await store.put(fileKey(id), await gzip(text, { level: 9 }), HEADERS);
          await q('UPDATE map_files SET heights = true WHERE id = $1', [id]);
          n++;
        }
      } catch (e) { log.error(`maps: heights of ${id}`, e.message); }
      await sleep(pauseMs);
    }
    if (ids.length) log.log(`maps: heights added to ${n} of ${ids.length} areas`);
    return n;
  }

  /** Works out where the area's weather is taken (areapoints.js) from its map. */
  async function notePoints(a, body) {
    const p = await areaPoints(JSON.parse(body).elements, a.core, heightsAt);
    if (p) {
      await q(`INSERT INTO area_points (id, points, computed_at) VALUES ($1, $2, $3)
               ON CONFLICT (id) DO UPDATE SET points = EXCLUDED.points, computed_at = EXCLUDED.computed_at`, [a.id, p, now()]);
    }
    return p;
  }

  async function read(a) {
    const bytes = await store.get(fileKey(a.id));
    if (!bytes) return null;
    // fetch() has already unzipped it, going by its content-encoding.
    return (bytes[0] === 0x1f && bytes[1] === 0x8b ? await gunzip(bytes) : bytes).toString('utf8');
  }

  /** Everything on one area's published map; null when it has none. */
  async function elements(id) {
    const a = areas.find((x) => x.id === id);
    const body = a && await read(a);
    return body ? JSON.parse(body).elements : null;
  }

  /** The tags of every slope and lift on one area's published map, by way id; null when it has none. */
  async function ways(id) {
    const all = await elements(id);
    return all ? new Map(all.filter((e) => e.type === 'way' && e.tags).map((e) => [e.id, e.tags])) : null;
  }

  /** Areas whose points someone is waiting for, so ten phones asking make one fetch. */
  const wanted = new Set();
  let line = Promise.resolve();
  /** Gets one area's points ahead of its turn, in the background: from its file, or by publishing it now. */
  function want(a) {
    if (wanted.has(a.id)) return;
    wanted.add(a.id);
    line = line.then(async () => {
      const body = (await q('SELECT 1 FROM map_files WHERE id = $1', [a.id])).rowCount ? await read(a) : null;
      if (body) await notePoints(a, body); else await publish(a, await overpass.upstream(mapQuery(a.box)));
    }).catch((e) => log.error(`maps: points of ${a.id}`, e.message))
      // A failed one may be asked for again, but not at once.
      .finally(() => setTimeout(() => wanted.delete(a.id), 10 * 60_000).unref());
  }

  /** { mid, top, base } of the ski area a phone means (findArea), or null while they aren't known. */
  async function points(ask) {
    const a = findArea(areas, ask);
    if (!a) return null;
    const row = (await q('SELECT points FROM area_points WHERE id = $1', [a.id])).rows[0];
    if (!row) want(a);
    return row?.points ?? null;
  }

  /** Someone will look at [spot] soon (an event there was published): its area's map is fetched ahead of its turn if it has none, and kept fresh. */
  async function prepare(spot) {
    const a = findArea(areas, { center: spot });
    if (!a) return null;
    if (!(await q('UPDATE map_files SET opened_at = $2 WHERE id = $1', [a.id, now()])).rowCount) want(a);
    return a.id;
  }

  /**
   * The background job for every area whose map was published before its points were worked out, or whose terrain
   * couldn't be read then. New and refreshed maps get theirs in publish().
   */
  async function fillPoints({ pauseMs = POINTS_PAUSE_MS, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {}) {
    const ids = (await q('SELECT id FROM map_files m WHERE NOT EXISTS (SELECT 1 FROM area_points p WHERE p.id = m.id) ORDER BY opened_at DESC NULLS LAST, ways DESC')).rows;
    let n = 0;
    for (const { id } of ids) {
      const a = areas.find((x) => x.id === id);
      if (!a) continue;
      try { const body = await read(a); if (body && await notePoints(a, body)) n++; } catch (e) { log.error(`maps: points of ${id}`, e.message); }
      await sleep(pauseMs);
    }
    if (ids.length) log.log(`maps: points worked out for ${n} of ${ids.length} areas`);
    return n;
  }

  /** Takes what's closed for good out of one published map and puts what skiers found on it, from the file itself. Returns whether the file changed. */
  async function dropFrom(id) {
    const a = areas.find((x) => x.id === id);
    const body = a && await read(a);
    if (!body) return false;
    const { text: plain, ways } = tidy(body, await checked(), a.box, await foundOn(q, a.id), await placesOn(q, a.id));
    const high = await measured(id, plain), text = high ?? plain; // a slope skiers found comes without heights
    const changed = ways > 0 && text !== body;
    if (changed) {
      await store.put(fileKey(id), await gzip(text, { level: 9 }), HEADERS);
      await notePoints(a, text).catch((e) => log.error(`maps: points of ${id}`, e.message));
    }
    await q('UPDATE map_files SET closed_rules = $2, ways = CASE WHEN $3 > 0 THEN $3 ELSE ways END, heights = CASE WHEN $4 THEN $5 ELSE heights END WHERE id = $1', [id, RULES, ways, changed, high !== null]);
    return changed;
  }

  /** Gets one area's map from the map servers now, to put back what was taken off it. */
  async function fetchAgain(id) {
    const a = areas.find((x) => x.id === id);
    return a ? publish(a, await overpass.upstream(mapQuery(a.box))) : false;
  }

  /**
   * Takes what's closed for good out of the maps published before the current rules (closedways.js), from the files
   * themselves: nothing is fetched, and a file without any stays as it is. A failed one waits for the next run.
   */
  async function dropClosed({ pauseMs = POINTS_PAUSE_MS, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {}) {
    const ids = (await q('SELECT id FROM map_files WHERE closed_rules < $1 ORDER BY opened_at DESC NULLS LAST, ways DESC', [RULES])).rows;
    let n = 0;
    for (const { id } of ids) {
      const a = areas.find((x) => x.id === id);
      if (!a) continue;
      try {
        if (await dropFrom(id)) n++;
      } catch (e) { log.error(`maps: closed ways of ${id}`, e.message); }
      await sleep(pauseMs);
    }
    if (ids.length) log.log(`maps: took what's closed for good out of ${n} of ${ids.length} areas`);
    return n;
  }

  /** For apps that still ask this server: the published map of the area with exactly this box, or null. */
  async function get(box) {
    const a = byBox.get(roundBox(box).join());
    if (!a) return null;
    const r = await q('UPDATE map_files SET opened_at = $2 WHERE id = $1', [a.id, now()]);
    if (!r.rowCount) return null;
    try {
      return await read(a);
    } catch (e) {
      log.error('maps: read', e.message);
      return null;
    }
  }

  /** What to fetch now, in order: opened lately and a week old, then no file yet, or one from before peaks (`complete` false) or, where it matters, towns: the biggest areas first, as
   * most people ski there; then a month old. */
  async function due() {
    // Phones fetch files straight from Cloudflare; which areas are in use comes from the apps' diagnostic logs.
    await q(`UPDATE map_files m SET opened_at = GREATEST(m.opened_at, l.at)
               FROM (SELECT data->>'id' AS id, extract(epoch FROM max(ts)) AS at FROM logs
                      WHERE category = 'area' AND event = 'load' GROUP BY 1) l WHERE l.id = m.id`);
    const have = new Map((await q('SELECT id, fetched_at, complete, towns, opened_at FROM map_files')).rows.map((r) => [r.id, r]));
    const t = now();
    const rank = (a) => {
      const f = have.get(a.id);
      if (!f) return 1;
      const age = (t - f.fetched_at) / DAY;
      const opened = f.opened_at && t - f.opened_at < 30 * DAY;
      const complete = f.complete && (f.towns || !wideEnough(a.box));
      if (opened && (age > OPENED_DAYS || !complete)) return 0;
      if (!complete) return 1;
      return age > OTHER_DAYS ? 3 : null;
    };
    return areas.map((a) => ({ a, r: rank(a) })).filter((x) => x.r !== null).sort((x, y) => x.r - y.r || (x.r === 1 ? across(y.a.box) - across(x.a.box) : 0)).map((x) => x.a);
  }

  let running = false;
  /**
   * Publishes what's missing and refreshes what's old, one area every [pauseMs] (polite to the public map servers).
   * Maps this server already had in its database go first, at once. A failed area waits for the next run.
   */
  async function run({ pauseMs = PAUSE_MS, sleep = (ms) => new Promise((r) => setTimeout(r, ms)) } = {}) {
    if (running) return null;
    running = true;
    const n = { moved: 0, fetched: 0, failed: 0 };
    try {
      const todo = await due();
      const known = new Set((await q('SELECT id FROM map_files')).rows.map((r) => r.id));
      const fetch = [];
      for (const a of todo) {
        let row = null, complete = true, towns = true;
        if (!known.has(a.id)) {
          row = await overpass.peek(mapQuery(a.box));
          if (!row) { row = await overpass.peek(mapQuery(a.box, { towns: false })); towns = false; }
          if (!row) { row = await overpass.peek(mapQuery(a.box, { peaks: false })); complete = false; }
        }
        if (!row) { fetch.push(a); continue; }
        try { await publish(a, row.body, { fetchedAt: row.fetchedAt, complete, towns }); n.moved++; } catch (e) { n.failed++; log.error(`maps: moving ${a.id}`, e.message); }
      }
      if (n.moved) log.log(`maps: moved ${n.moved} from the database`);
      for (const a of fetch) {
        try { if (await publish(a, await overpass.upstream(mapQuery(a.box)))) n.fetched++; } catch (e) { n.failed++; log.error(`maps: ${a.id}`, e.message); }
        await sleep(pauseMs);
      }
      log.log(`maps: run done, ${JSON.stringify(n)}`);
      return n;
    } finally { running = false; }
  }

  return { get, run, due, publish, points, prepare, fillPoints, fillHeights, dropClosed, dropFrom, fetchAgain, ways, elements };
}
