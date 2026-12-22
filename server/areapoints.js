// Where a ski area's weather is taken, worked out once from its map (and again when the map is refreshed):
//
// - mid:  where most slopes and lifts are. The median point: the spot on a slope with the least total distance to
//         everything skiable. Always on a real slope, so never down in the valley, on a peak nobody skis or in the gap
//         between two sectors, as the middle of the area's box can be.
// - top, base: the highest and lowest lift stations.
//
// Heights are the terrain's (Open-Meteo's elevation service), or OpenStreetMap's own for a station that has one. Only
// ski-area coordinates are sent there, never a skier's.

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
/** A mapped station height further than this from the terrain is a typo. */
const ELE_TRUST_M = 100;
/** Open-Meteo takes this many points a call. */
const PER_CALL = 100;

const metres = (a, b) => {
  const r = Math.PI / 180;
  return Math.hypot((b.lon - a.lon) * r * Math.cos(((a.lat + b.lat) / 2) * r), (b.lat - a.lat) * r) * 6371000;
};
const inside = ([a, b, c, d], p) => p.lat >= a && p.lat <= c && p.lon >= b && p.lon <= d;
const ele = (v) => { const n = Number(String(v ?? '').trim().replace(/\s*m$/i, '').replace(',', '') || NaN); return Number.isFinite(n) ? n : null; };

/**
 * { mid, stations } from an Overpass answer's elements; null without a slope or lift. [core]: the area without the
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
  const slopes = samples.filter((s) => s.kind === 'slope');
  let mid = null, least = Infinity;
  for (const c of slopes.length ? slopes : samples) {
    let sum = 0;
    for (const s of samples) { sum += metres(c, s); if (sum >= least) break; }
    if (sum < least) { least = sum; mid = c; }
  }

  const lifts = ways.filter((w) => w.kind === 'lift');
  const stations = (lifts.length ? lifts : ways).flatMap((w) => [w.pts[0], w.pts.at(-1)]).map((n) => ({ lat: n.lat, lon: n.lon, ele: ele(n.tags?.ele) }));
  return { mid: { lat: mid.lat, lon: mid.lon }, stations };
}

/** The terrain's height (m) at each point, from Open-Meteo. */
export async function terrain(points, fetchImpl = fetch) {
  const out = [];
  for (let i = 0; i < points.length; i += PER_CALL) {
    const some = points.slice(i, i + PER_CALL);
    const list = (k) => some.map((p) => p[k].toFixed(5)).join(',');
    const r = await fetchImpl(`https://api.open-meteo.com/v1/elevation?latitude=${list('lat')}&longitude=${list('lon')}`, { signal: AbortSignal.timeout(10000) });
    if (!r.ok) throw new Error(`open-meteo elevation ${r.status}`);
    const { elevation } = await r.json();
    if (elevation?.length !== some.length || !elevation.every(Number.isFinite)) throw new Error('open-meteo elevation: bad answer');
    out.push(...elevation);
  }
  return out;
}

/** { mid, top, base }, each { lat, lon, alt }, or null. */
export async function areaPoints(elements, core, heightsAt = terrain) {
  const m = mapPoints(elements, core);
  if (!m) return null;
  const [alt, ...ground] = await heightsAt([m.mid, ...m.stations]);
  const at = (p, h) => ({ lat: Math.round(p.lat * 1e5) / 1e5, lon: Math.round(p.lon * 1e5) / 1e5, alt: Math.round(h) });
  const stations = m.stations.map((s, i) => at(s, s.ele !== null && Math.abs(s.ele - ground[i]) <= ELE_TRUST_M ? s.ele : ground[i])).sort((a, b) => a.alt - b.alt);
  return { mid: at(m.mid, alt), top: stations.at(-1), base: stations[0] };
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
