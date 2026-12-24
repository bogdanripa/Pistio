// Where a ski area's weather is taken, worked out once from its map (and again when the map is refreshed):
//
// - mid:  where most slopes and lifts are, a median in height and on the map: at the height half of the skiing is above
//         and half below, the spot on a slope with the least total distance to everything skiable. Always on a real
//         slope, never on a peak nobody skis or in the gap between two sectors, and not in the valley the sectors of a
//         big area share (on the map alone, the middle of Les 3 Vallées is the village of Méribel).
// - top, base: the highest and lowest lift stations. Where the skiing is above every mapped lift (closed or missing
//         ones), the ends of the slopes count too.
//
// Heights are the terrain's, from the public Terrain Tiles on AWS (about 27 m a pixel in the Alps; credits on the site's
// terms page), or OpenStreetMap's own for a station that has one. Not from Open-Meteo: its free tier counts every point as
// a call, and thousands of areas would eat the weather's share.

import zlib from 'node:zlib';

export const POINTS_SCHEMA = `
CREATE TABLE IF NOT EXISTS area_points (
  id text PRIMARY KEY,
  points jsonb NOT NULL,
  computed_at double precision NOT NULL
);
`;

/** The aerialways skiers ride (LiftType in shared/): not goods lifts, zip lines, stations or pylons. */
const LIFTS = new Set(['chair_lift', 'gondola', 'cable_car', 'mixed_lift', 'drag_lift', 't-bar', 'j-bar', 'platter', 'rope_tow', 'magic_carpet']);
/** The finest spacing (m) of the points a way is measured by, and about how many an area gets in all. */
const SPACING_M = 50, SAMPLES = 1500;
/** How far (m) mid may be from the median height. */
const NEAR_MEDIAN_M = 50;
/** A mapped station height further than this from the terrain is a typo. */
const ELE_TRUST_M = 100;
const TILES = 'https://s3.amazonaws.com/elevation-tiles-prod/terrarium', ZOOM = 12, KEPT_TILES = 40;

const metres = (a, b) => {
  const r = Math.PI / 180;
  return Math.hypot((b.lon - a.lon) * r * Math.cos(((a.lat + b.lat) / 2) * r), (b.lat - a.lat) * r) * 6371000;
};
const inside = ([a, b, c, d], p) => p.lat >= a && p.lat <= c && p.lon >= b && p.lon <= d;
const ele = (v) => { const n = Number(String(v ?? '').trim().replace(/\s*m$/i, '').replace(',', '') || NaN); return Number.isFinite(n) ? n : null; };

/**
 * { samples, stations, ends } from an Overpass answer's elements; null without a slope or lift. [core]: the area without the
 * margin its map is fetched with, so a neighbour's lift just over the edge isn't this area's top.
 */
export function mapPoints(elements, core = null) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((n) => [n.id, n]));
  // Slopes that are only mapped as a route relation carry their tags there.
  const routes = new Set(elements.filter((e) => e.type === 'relation' && e.tags?.['piste:type'] === 'downhill').flatMap((e) => (e.members || []).filter((m) => m.type === 'way').map((m) => m.ref)));
  const kind = (w) => {
    if (w.tags?.disused === 'yes' || w.tags?.abandoned === 'yes') return null;
    if (LIFTS.has(w.tags?.aerialway)) return 'lift';
    return w.tags?.['piste:type'] === 'downhill' || (routes.has(w.id) && !w.tags?.aerialway && !w.tags?.['piste:type']) ? 'slope' : null;
  };
  let ways = elements.filter((e) => e.type === 'way').map((w) => ({
    kind: kind(w), pts: (w.nodes || []).map((id) => nodes.get(id)).filter(Boolean), outline: w.tags?.area === 'yes' || w.tags?.['area:piste'] === 'yes' || (w.nodes?.length > 3 && w.nodes[0] === w.nodes.at(-1)),
  })).filter((w) => w.kind && w.pts.length > 1);
  if (core) { const own = ways.filter((w) => w.pts.some((p) => inside(core, p))); if (own.length) ways = own; }
  // An outline is the edge of a slope, usually one that's also drawn as a line.
  const lines = ways.filter((w) => !w.outline);
  if (lines.some((w) => w.kind === 'slope')) ways = lines;
  if (!ways.length) return null;

  const length = (w) => w.pts.reduce((s, p, i) => (i ? s + metres(w.pts[i - 1], p) : 0), 0);
  const total = ways.reduce((s, w) => s + length(w), 0);
  const step = Math.max(SPACING_M, total / SAMPLES);
  // One point every [step] m along everything, carried on from way to way, so each metre counts the same.
  const samples = []; let next = step / 2;
  for (const w of ways) {
    for (let i = 1; i < w.pts.length; i++) {
      const a = w.pts[i - 1], b = w.pts[i], d = metres(a, b);
      for (; next <= d; next += step) samples.push({ lat: a.lat + (b.lat - a.lat) * next / d, lon: a.lon + (b.lon - a.lon) * next / d, kind: w.kind });
      next -= d;
    }
  }
  if (!samples.length) samples.push({ ...ways[0].pts[0], kind: ways[0].kind });

  const lifts = ways.filter((w) => w.kind === 'lift');
  const both = (list) => list.flatMap((w) => [w.pts[0], w.pts.at(-1)]).map((n) => ({ lat: n.lat, lon: n.lon, ele: ele(n.tags?.ele) }));
  return { samples, stations: both(lifts), ends: both(ways.filter((w) => w.kind === 'slope')) };
}

/** The median of [samples] ({ lat, lon, alt, kind }) in height and on the map. */
export function middle(samples) {
  const alts = samples.map((s) => s.alt).sort((a, b) => a - b);
  const median = alts[alts.length >> 1];
  const slopes = samples.filter((s) => s.kind === 'slope');
  const on = slopes.length ? slopes : samples;
  const off = (s) => Math.abs(s.alt - median);
  // Where no slope is at that height: the ones nearest to it.
  const reach = Math.max(NEAR_MEDIAN_M, Math.min(...on.map(off)));
  let mid = null, least = Infinity;
  for (const c of on) {
    if (off(c) > reach) continue;
    let sum = 0;
    for (const s of samples) { sum += metres(c, s); if (sum >= least) break; }
    if (sum < least) { least = sum; mid = c; }
  }
  return mid;
}

/** An 8-bit RGB PNG (what the terrain tiles are) as { width, rgb }. */
export function readPng(png) {
  const idat = []; let width = 0;
  for (let i = 8; i < png.length;) {
    const n = png.readUInt32BE(i), type = png.toString('latin1', i + 4, i + 8), data = png.subarray(i + 8, i + 8 + n);
    if (type === 'IHDR') { width = data.readUInt32BE(0); if (data[8] !== 8 || data[9] !== 2 || data[12] !== 0) throw new Error('terrain: not a plain RGB tile'); }
    if (type === 'IDAT') idat.push(data);
    i += n + 12;
  }
  const raw = zlib.inflateSync(Buffer.concat(idat)), row = width * 3, rows = raw.length / (row + 1), rgb = Buffer.alloc(row * rows);
  for (let y = 0; y < rows; y++) {
    const filter = raw[y * (row + 1)];
    for (let x = 0; x < row; x++) {
      const at = y * row + x;
      const left = x >= 3 ? rgb[at - 3] : 0, up = y ? rgb[at - row] : 0, corner = x >= 3 && y ? rgb[at - row - 3] : 0;
      let guess = 0;
      if (filter === 1) guess = left;
      else if (filter === 2) guess = up;
      else if (filter === 3) guess = (left + up) >> 1;
      else if (filter === 4) {
        const p = left + up - corner, a = Math.abs(p - left), b = Math.abs(p - up), c = Math.abs(p - corner);
        guess = a <= b && a <= c ? left : b <= c ? up : corner;
      }
      rgb[at] = raw[y * (row + 1) + 1 + x] + guess;
    }
  }
  return { width, rgb };
}

/** heightsAt(points) -> metres, from the public terrain tiles; the last few tiles are kept, neighbours share them. */
export function createTerrain(fetchImpl = fetch) {
  const kept = new Map();
  async function tile(x, y) {
    const key = `${x}/${y}`;
    let t = kept.get(key);
    if (!t) {
      const r = await fetchImpl(`${TILES}/${ZOOM}/${key}.png`, { signal: AbortSignal.timeout(20000) });
      if (!r.ok) throw new Error(`terrain ${r.status}`);
      t = readPng(Buffer.from(await r.arrayBuffer()));
      if (kept.size >= KEPT_TILES) kept.delete(kept.keys().next().value);
      kept.set(key, t);
    }
    return t;
  }
  return async (points) => {
    const out = [];
    for (const p of points) {
      const n = 2 ** ZOOM, s = Math.sin(p.lat * Math.PI / 180);
      const x = (p.lon + 180) / 360 * n, y = (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n;
      const { width, rgb } = await tile(Math.floor(x), Math.floor(y));
      // Between the four pixels around it: on a steep slope, one pixel more or less is 10 m of height.
      const inTile = (v) => Math.min(Math.max((v % 1) * width - 0.5, 0), width - 1);
      const px = inTile(x), py = inTile(y), x0 = Math.floor(px), y0 = Math.floor(py), x1 = Math.min(x0 + 1, width - 1), y1 = Math.min(y0 + 1, width - 1);
      const height = (i, j) => { const at = (j * width + i) * 3; return rgb[at] * 256 + rgb[at + 1] + rgb[at + 2] / 256 - 32768; };
      const row = (j) => height(x0, j) * (1 - (px - x0)) + height(x1, j) * (px - x0);
      out.push(row(y0) * (1 - (py - y0)) + row(y1) * (py - y0));
    }
    return out;
  };
}

/** { mid, top, base }, each { lat, lon, alt }, or null. */
export async function areaPoints(elements, core, heightsAt) {
  const m = mapPoints(elements, core);
  if (!m) return null;
  const high = async (list) => { const ground = await heightsAt(list); return list.map((p, i) => ({ ...p, alt: ground[i] })); };
  const mid = middle(await high(m.samples));
  const at = (p, h) => ({ lat: Math.round(p.lat * 1e5) / 1e5, lon: Math.round(p.lon * 1e5) / 1e5, alt: Math.round(h) });
  const heights = async (list) => (await high(list)).map((s) => at(s, s.ele !== null && Math.abs(s.ele - s.alt) <= ELE_TRUST_M ? s.ele : s.alt));
  let stations = await heights(m.stations);
  if (!stations.some((s) => s.alt >= mid.alt)) stations = stations.concat(await heights(m.ends));
  stations.sort((a, b) => a.alt - b.alt);
  return { mid: at(mid, mid.alt), top: stations.at(-1), base: stations[0] };
}

/**
 * The catalog area a phone means: by its [id], or (apps up to build 39 send none) the one whose circle fits best what
 * they sent, the middle and radius of its box or of its open map. A [top] station they named must be inside it.
 */
export function findArea(areas, { id, center, r, top }) {
  if (id) return areas.find((a) => a.id === id) || null;
  let best = null, least = Infinity;
  for (const a of areas) {
    if (!inside(a.box, center) || (top && !inside(a.box, top))) continue;
    const [s, w, n, e] = a.box;
    const c = { lat: (s + n) / 2, lon: (w + e) / 2 };
    const off = metres(c, center) + (Number.isFinite(r) ? Math.abs(Math.min(20000, Math.max(1000, metres(c, { lat: n, lon: e }))) - r) : 0);
    if (off < least) { least = off; best = a; }
  }
  return best;
}
