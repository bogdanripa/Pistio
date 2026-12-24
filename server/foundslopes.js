// Slopes the maps don't have, learned from the skiers: phones send the stretches skied between two known slopes or lifts
// where the map shows nothing (shared NewSlopes.kt). The same way skied by several people on different days is probably a
// slope; one of us looks at it (/admin/found/) before it goes on everyone's map (maps.js). The pieces are deleted then.

import { distanceM } from './conditions.js';
import { isSandbox, worldSql } from './testaccounts.js';

/** This many people, on at least this many days: friends following each other off-piste once isn't a slope. */
const PEOPLE = 3, DAYS = 2;
const KEEP_DAYS = 365;
const MAX_RUNS = 30, MAX_POINTS = 400, SHORTEST_M = 200, LONGEST_M = 9000;
/** Two skiers are on the same way when nearly all of each line (share) is this close to the other's (m). */
const SAME_M = 35, SAME_SHARE = 0.8;
/** Something the map has by now: that much of the line runs along its slopes. */
const ON_MAP_M = 30;
/** Our own ids: far above OpenStreetMap's, and still 15 digits, so a slope of ours can be closed for good like any other. */
const FIRST_ID = 800_000_000_000_000;
/** How far (m) its ends may be from the slope or station they lead to. */
const REACH_M = 80;
const COLOURS = ['novice', 'easy', 'intermediate', 'advanced', 'expert'];

export const FOUND_SCHEMA = `
CREATE TABLE IF NOT EXISTS found_runs (
  id bigserial PRIMARY KEY,
  area text NOT NULL,
  user_id text NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  day date NOT NULL,
  line jsonb NOT NULL,
  drop_m integer,
  UNIQUE (user_id, area, day, line)
);
CREATE INDEX IF NOT EXISTS found_runs_area ON found_runs (area);
CREATE TABLE IF NOT EXISTS found_slopes (
  id serial PRIMARY KEY,
  area text NOT NULL,
  line jsonb NOT NULL,
  added boolean NOT NULL,
  name text,
  colour text,
  at double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS found_slopes_area ON found_slopes (area);
`;

const spot = ([lat, lon]) => ({ lat, lon });
const metres = (line) => line.reduce((m, p, i) => (i ? m + distanceM(spot(line[i - 1]), spot(p)) : 0), 0);

/** A point about every [step] metres of [line]. */
function spaced(line, step = 25) {
  const out = [line[0]];
  for (let i = 1; i < line.length; i++) {
    const [a, b] = [line[i - 1], line[i]], n = Math.max(1, Math.round(distanceM(spot(a), spot(b)) / step));
    for (let k = 1; k <= n; k++) out.push([a[0] + ((b[0] - a[0]) * k) / n, a[1] + ((b[1] - a[1]) * k) / n]);
  }
  return out;
}

/** Metres from [p] to the closest point of [line]. */
function away(p, line) {
  const kx = 111_320 * Math.cos((p[0] * Math.PI) / 180), ky = 110_540;
  let best = Infinity;
  for (let i = 1; i < line.length; i++) {
    const ax = (line[i - 1][1] - p[1]) * kx, ay = (line[i - 1][0] - p[0]) * ky, dx = (line[i][1] - line[i - 1][1]) * kx, dy = (line[i][0] - line[i - 1][0]) * ky;
    const t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / (dx * dx + dy * dy || 1)));
    best = Math.min(best, Math.hypot(ax + t * dx, ay + t * dy));
  }
  return best;
}
const share = (line, near) => { const p = spaced(line); return p.filter(near).length / p.length; };

/** Whether [a] and [b] are the same way down. */
export const sameWay = (a, b) => distanceM(spot(a[0]), spot(b[0])) < distanceM(spot(a[0]), spot(b.at(-1)))
  && share(a, (p) => away(p, b) <= SAME_M) >= SAME_SHARE && share(b, (p) => away(p, a) <= SAME_M) >= SAME_SHARE;

/** The ways skied by enough people in [runs] ({ id, user_id, day, line }): each with the line most of the others are close to. */
export function likelySlopes(runs) {
  const alike = runs.map((a) => runs.filter((b) => a === b || sameWay(a.line, b.line)));
  const order = runs.map((_, i) => i).sort((x, y) => people(alike[y]) - people(alike[x]) || alike[y].length - alike[x].length);
  const used = new Set(), out = [];
  for (const i of order) {
    const group = alike[i].filter((r) => !used.has(r));
    if (used.has(runs[i]) || people(group) < PEOPLE || new Set(group.map((r) => r.day)).size < DAYS) continue;
    group.forEach((r) => used.add(r));
    out.push({ line: runs[i].line, runs: group });
  }
  return out;
}
const people = (runs) => new Set(runs.map((r) => r.user_id)).size;

/** [elements] of a map (Overpass) with [slopes] (rows of found_slopes) added, joined to what's at their ends; not one the map has by itself. */
export function withFound(elements, slopes) {
  const mine = (e) => e.id >= FIRST_ID && e.id < FIRST_ID * 1.1;
  const osm = elements.filter((e) => !mine(e));
  if (!slopes.length) return osm.length < elements.length ? osm : elements;
  const nodes = new Map(osm.filter((e) => e.type === 'node').map((e) => [e.id, e]));
  const line = (w) => (w.nodes || []).map((id) => nodes.get(id)).filter(Boolean);
  const pistes = osm.filter((e) => e.type === 'way' && ['downhill', 'connection'].includes(e.tags?.['piste:type'])).map(line).filter((l) => l.length > 1);
  const stations = osm.filter((e) => e.type === 'way' && e.tags?.aerialway).map(line).filter((l) => l.length > 1);
  const nearest = (p, all) => all.reduce((best, n) => { const m = distanceM(spot(p), n); return m <= REACH_M && m < (best?.m ?? Infinity) ? { n, m } : best; }, null)?.n;
  const slopeNodes = pistes.flat();
  const out = [...osm];
  for (const s of slopes) {
    const known = pistes.map((l) => l.map((n) => [n.lat, n.lon]));
    if (share(s.line, (p) => known.some((l) => away(p, l) <= ON_MAP_M)) >= SAME_SHARE) continue;
    const own = s.line.map(([lat, lon], i) => ({ type: 'node', id: FIRST_ID + s.id * 1000 + i, lat, lon }));
    const from = nearest(s.line[0], [...slopeNodes, ...stations.map((l) => l.at(-1))]);
    const to = nearest(s.line.at(-1), [...slopeNodes, ...stations.map((l) => l[0])]);
    out.push(...own, { type: 'way', id: FIRST_ID + s.id, nodes: [from, ...own, to].filter(Boolean).map((n) => n.id),
      tags: { 'piste:type': 'downhill', ...(s.colour ? { 'piste:difficulty': s.colour } : {}), ...(s.name ? { 'piste:name': s.name } : {}) } });
  }
  return out;
}

/** The slopes we put on [area]'s map. */
export const foundOn = async (q, area) => (await q('SELECT id, line, name, colour FROM found_slopes WHERE area = $1 AND added ORDER BY id', [area])).rows;

export function foundSlopeRoutes({ q, HttpError, readJson, str, now, limit, maps, resorts = { name: (id) => id }, notifyAdmin = async () => {} }) {
  /** The valid runs of a POST body: [{ line, drop }]. */
  function clean(b) {
    const area = str(b?.area, 80), day = /^\d{4}-\d\d-\d\d$/.test(b?.day) ? b.day : null, at = Date.parse(day);
    // The phone's date can be a day ahead of ours; one that waited offline is a month old at most.
    if (!area || !Number.isFinite(at) || new Date(at).toISOString().slice(0, 10) !== day || at / 1000 > now() + 86400 || at / 1000 < now() - 40 * 86400 || !Array.isArray(b.runs)) throw new HttpError(400, 'bad_runs');
    const ok = (p) => Array.isArray(p) && p.length === 2 && p.every(Number.isFinite) && Math.abs(p[0]) <= 85 && Math.abs(p[1]) <= 180;
    const runs = b.runs.slice(0, MAX_RUNS).filter((r) => Array.isArray(r?.line) && r.line.length >= 2 && r.line.length <= MAX_POINTS && r.line.every(ok))
      .map((r) => ({ line: r.line, drop: Number.isFinite(r.drop) && Math.abs(r.drop) < 4000 ? Math.round(r.drop) : null }))
      .filter((r) => { const m = metres(r.line); return m >= SHORTEST_M && m <= LONGEST_M; });
    return { area, day, runs };
  }

  const runsOf = async (area) => (await q(`SELECT id::text, user_id, to_char(day, 'YYYY-MM-DD') AS day, line, drop_m FROM found_runs
    WHERE area = $1 AND ${worldSql('user_id')} = 'real' ORDER BY id DESC LIMIT 400`, [area])).rows;
  const decidedIn = async (area) => (await q('SELECT line FROM found_slopes WHERE area = $1', [area])).rows;

  /** What waits for us, worked out again only when something came in or was decided. */
  const ready = new Map();
  async function waitingIn(area) {
    if (!ready.has(area)) ready.set(area, likelySlopes(await runsOf(area)));
    return ready.get(area);
  }
  async function waiting() {
    const { rows } = await q(`SELECT area FROM found_runs GROUP BY area HAVING count(DISTINCT user_id) >= ${PEOPLE} ORDER BY area`);
    const out = [];
    for (const { area } of rows) for (const g of await waitingIn(area)) out.push({ area, ...g });
    return out;
  }
  const told = new Set();
  function tell(area, groups) {
    for (const g of groups) {
      const key = `${area}/${g.line[0].map((x) => x.toFixed(2))}`;
      if (told.has(key)) continue;
      told.add(key);
      notifyAdmin(`A slope we don't have? ${resorts.name(area)}\n\n${people(g.runs)} people skied the same way where the map shows nothing.\n\nLook at it: https://pistioapp.com/admin/found/`).catch(() => {});
    }
  }

  const shown = (g) => ({ area: g.area, resort: resorts.name(g.area), id: g.runs.find((r) => r.line === g.line).id, line: g.line, metres: Math.round(metres(g.line)),
    drop: g.runs.find((r) => r.line === g.line).drop_m, people: people(g.runs), days: new Set(g.runs.map((r) => r.day)).size, others: g.runs.filter((r) => r.line !== g.line).slice(0, 20).map((r) => r.line) });

  async function decide(b) {
    if (b.remove !== undefined) {
      const row = Number.isSafeInteger(b.remove) ? (await q('DELETE FROM found_slopes WHERE id = $1 RETURNING area, added', [b.remove])).rows[0] : null;
      if (!row) throw new HttpError(404, 'not_found');
      ready.delete(row.area);
      return { ok: true, published: row.added ? await maps?.dropFrom(row.area) ?? false : false };
    }
    const area = str(b.area, 80), name = str(b.name, 60), colour = b.colour || null;
    if (!area || typeof b.id !== 'string' || typeof b.add !== 'boolean' || (colour && !COLOURS.includes(colour))) throw new HttpError(400, 'bad_decision');
    const g = (await waitingIn(area)).find((x) => x.runs.some((r) => r.id === b.id && r.line === x.line));
    if (!g) throw new HttpError(404, 'not_found');
    await q('INSERT INTO found_slopes (area, line, added, name, colour, at) VALUES ($1, $2, $3, $4, $5, $6)', [area, JSON.stringify(g.line), b.add, b.add ? name : null, b.add ? colour : null, now()]);
    // Whose it was isn't needed any more.
    await q('DELETE FROM found_runs WHERE id = ANY($1::bigint[])', [g.runs.map((r) => r.id)]);
    ready.delete(area);
    return { ok: true, published: b.add ? await maps?.dropFrom(area) ?? false : false };
  }

  return {
    routes: {
      /** Stretches my phone found off the map in a finished day: { area, day, runs: [{ line: [[lat, lon], …], drop }] }. */
      'POST /api/found-runs': async (req, me) => {
        if (!limit(me)) throw new HttpError(429, 'slow_down');
        const { area, day, runs } = clean(await readJson(req, 262144));
        if (!runs.length || isSandbox(me)) return { ok: true, stored: 0 };
        const decided = await decidedIn(area);
        let stored = 0;
        for (const r of runs) {
          if (decided.some((d) => sameWay(r.line, d.line))) continue;
          stored += (await q('INSERT INTO found_runs (area, user_id, day, line, drop_m) VALUES ($1, $2, $3, $4, $5) ON CONFLICT DO NOTHING', [area, me, day, JSON.stringify(r.line), r.drop])).rowCount;
        }
        if (stored) { ready.delete(area); tell(area, await waitingIn(area)); }
        return { ok: true, stored };
      },
    },
    /** The page at /admin/found/ (staff.js). */
    staff: {
      list: async () => ({ found: (await waiting()).map(shown),
        decided: (await q('SELECT id, area, name, colour, added, line, at FROM found_slopes ORDER BY at DESC LIMIT 200')).rows.map((r) => ({ ...r, resort: resorts.name(r.area), metres: Math.round(metres(r.line)) })) }),
      decide,
      waiting: async () => (await waiting()).length,
    },
    forget: async (me) => { if ((await q('DELETE FROM found_runs WHERE user_id = $1', [me])).rowCount) ready.clear(); },
    purge: async () => { if ((await q('DELETE FROM found_runs WHERE day < $1::date', [new Date((now() - KEEP_DAYS * 86400) * 1000).toISOString().slice(0, 10)])).rowCount) ready.clear(); },
  };
}
