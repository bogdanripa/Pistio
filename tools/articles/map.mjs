// What Pistio's own map says about a ski area: slopes by colour, the longest ones, lifts, heights, and a drawing of it.
// Source: the published maps (server/maps.js), OpenStreetMap data (ODbL) with terrain heights.

import { readFileSync } from 'node:fs';

const root = new URL('../../', import.meta.url);
const LIFTS = { cable_car: 'cable cars', gondola: 'gondolas', mixed_lift: 'gondola and chair mixes', chair_lift: 'chairlifts', drag_lift: 'drag lifts', 't-bar': 'drag lifts', 'j-bar': 'drag lifts', platter: 'drag lifts', rope_tow: 'drag lifts', magic_carpet: 'magic carpets' };
const EUROPE = { novice: 'green', easy: 'blue', intermediate: 'red', advanced: 'black', expert: 'black' };
const AMERICA = { novice: 'green', easy: 'green', intermediate: 'blue', advanced: 'black', expert: 'black' };
const JAPAN = { novice: 'green', easy: 'green', intermediate: 'red', advanced: 'black', expert: 'black' };
const colours = (country) => (['US', 'CA', 'AU', 'NZ', 'CL', 'AR'].includes(country) ? AMERICA : country === 'JP' ? JAPAN : EUROPE);
const PRESETS = { 'madonna-di-campiglio': 'ska-fd830ae87b', 'poiana-brasov': 'ska-e057dafbfd' };

/** Every ski area we have a map of: { id, name, country, box }. */
export const catalog = () => readFileSync(new URL('shared/catalog/skiareas.tsv', root), 'utf8').trim().split('\n').slice(1).map((l) => {
  const [id, name, country, ...box] = l.split('\t');
  return { id: `ska-${id}`, name, country, box: box.slice(0, 4).map(Number) };
});

export async function loadMap(id) {
  const file = Object.entries(PRESETS).find(([, ska]) => ska === id)?.[0] || id;
  const r = await fetch(`https://maps.pistioapp.com/v1/${file}.json`, { signal: AbortSignal.timeout(60000) });
  if (!r.ok) throw new Error(`map of ${id}: ${r.status}`);
  return (await r.json()).elements;
}

const metres = (a, b) => {
  const r = Math.PI / 180;
  return Math.hypot((b.lon - a.lon) * r * Math.cos(((a.lat + b.lat) / 2) * r), (b.lat - a.lat) * r) * 6371000;
};
const height = (n) => (Number.isFinite(n?.h) ? n.h : null);
const lengthOf = (pts) => pts.reduce((s, p, i) => (i ? s + Math.hypot(metres(pts[i - 1], p), (height(p) ?? 0) - (height(pts[i - 1]) ?? 0)) : 0), 0);

/** The slopes and lifts of the area itself, without the margin its map is fetched with. */
function ways(elements, area) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((n) => [n.id, n]));
  // Slopes that are only mapped as a route relation carry their tags there.
  const routes = new Map();
  for (const e of elements) if (e.type === 'relation' && e.tags?.['piste:type'] === 'downhill') for (const m of e.members || []) if (m.type === 'way') routes.set(m.ref, e.tags);
  const [a, b, c, d] = area.box;
  const own = (p) => p.lat >= a && p.lat <= c && p.lon >= b && p.lon <= d;
  const slopes = [], outlines = [], lifts = [];
  for (const w of elements) {
    if (w.type !== 'way' || w.tags?.disused === 'yes' || w.tags?.abandoned === 'yes') continue;
    const tags = { ...(w.tags?.aerialway ? {} : routes.get(w.id)), ...w.tags };
    const pts = (w.nodes || []).map((id) => nodes.get(id)).filter(Boolean);
    if (pts.length < 2 || !pts.some(own)) continue;
    if (LIFTS[tags.aerialway]) lifts.push({ tags, pts });
    else if (tags['piste:type'] === 'downhill') {
      const closed = tags.area === 'yes' || tags['area:piste'] === 'yes' || (pts.length > 3 && pts[0] === pts.at(-1));
      (closed ? outlines : slopes).push({ tags, pts });
    }
  }
  return { slopes, outlines, lifts };
}

/** The longest way down one slope's pieces, each piece turned downhill. */
function longestWay(pieces) {
  const from = new Map();
  for (const p of pieces) {
    const h0 = height(p.pts[0]), h1 = height(p.pts.at(-1));
    const pts = h0 !== null && h1 !== null && h1 > h0 + 5 ? [...p.pts].reverse() : p.pts;
    for (let i = 1; i < pts.length; i++) {
      if (!from.has(pts[i - 1].id)) from.set(pts[i - 1].id, []);
      from.get(pts[i - 1].id).push({ a: pts[i - 1], b: pts[i], d: lengthOf([pts[i - 1], pts[i]]) });
    }
  }
  const best = new Map(), busy = new Set();
  const go = (id) => {
    if (best.has(id)) return best.get(id);
    if (busy.has(id)) return { d: 0, end: null };
    busy.add(id);
    let top = { d: 0, end: null };
    for (const e of from.get(id) || []) { const n = go(e.b.id); if (e.d + n.d > top.d) top = { d: e.d + n.d, end: n.end || e.b }; }
    busy.delete(id); best.set(id, top);
    return top;
  };
  let out = { d: 0 };
  for (const [id, edges] of from) { const r = go(id); if (r.d > out.d) out = { ...r, start: edges[0].a }; }
  return out;
}

const label = (t) => [t.ref || t['piste:ref'], t['piste:name'] || t.name].filter(Boolean).filter((v, i, l) => l.indexOf(v) === i).join(' ').trim();
const offPiste = (t) => t['piste:difficulty'] === 'freeride' || t['piste:grooming'] === 'backcountry';

/** The slopes with a name or a number, longest first: { name, colour, km, drop, top, bottom }. */
export function longest(elements, area, n = 5) {
  const groups = new Map();
  for (const s of ways(elements, area).slopes) {
    if (offPiste(s.tags) || !label(s.tags)) continue;
    const colour = colours(area.country)[s.tags['piste:difficulty']] || null, key = `${label(s.tags)}|${colour}`;
    if (!groups.has(key)) groups.set(key, { name: label(s.tags), colour, pieces: [] });
    groups.get(key).pieces.push(s);
  }
  return [...groups.values()].map((g) => {
    const w = longestWay(g.pieces), top = height(w.start), bottom = height(w.end);
    return { name: g.name, colour: g.colour, km: Math.round(w.d / 100) / 10, ...(top !== null && bottom !== null ? { top: Math.round(top), bottom: Math.round(bottom), drop: Math.round(top - bottom) } : {}) };
  }).filter((s) => s.km >= 0.3).sort((x, y) => y.km - x.km || (y.drop || 0) - (x.drop || 0))
    // A slope that changes colour on the way is listed once, by its longest part.
    .filter((s, i, all) => all.findIndex((o) => o.name === s.name) === i).slice(0, n);
}

/** Where to ask for the weather: on a slope, at the height half of the slopes are above. */
export function middle(elements, area) {
  const w = ways(elements, area), pts = [...w.slopes, ...w.outlines, ...w.lifts].flatMap((s) => s.pts).filter((p) => height(p) !== null).sort((x, y) => x.h - y.h);
  if (!pts.length) return null;
  const p = pts[pts.length >> 1];
  return { lat: p.lat, lon: p.lon, alt: Math.round(p.h) };
}

/** The area drawn in 1200 x 630: slopes in their colours, lifts as thin lines. */
function drawing({ slopes, outlines, lifts }, of) {
  const shown = slopes.length ? slopes : outlines, all = [...shown, ...lifts].flatMap((w) => w.pts);
  const lat0 = all.reduce((s, p) => s + p.lat, 0) / all.length, k = Math.cos((lat0 * Math.PI) / 180);
  const xs = all.map((p) => p.lon * k), ys = all.map((p) => -p.lat);
  const x0 = xs.reduce((m, v) => Math.min(m, v)), x1 = xs.reduce((m, v) => Math.max(m, v)), y0 = ys.reduce((m, v) => Math.min(m, v)), y1 = ys.reduce((m, v) => Math.max(m, v));
  const z = Math.min(1080 / (x1 - x0 || 1e-6), 510 / (y1 - y0 || 1e-6)), dx = (1200 - (x1 - x0) * z) / 2, dy = (630 - (y1 - y0) * z) / 2;
  const line = (pts) => {
    let last = null; const out = [];
    pts.forEach((p, i) => {
      const x = Math.round((p.lon * k - x0) * z + dx), y = Math.round((-p.lat - y0) * z + dy);
      if (last && i < pts.length - 1 && Math.hypot(x - last[0], y - last[1]) < 5) return;
      out.push(`${last ? '' : 'M'}${x} ${y}`); last = [x, y];
    });
    return out.join(' ');
  };
  const art = { lifts: lifts.map((l) => line(l.pts)).join('') };
  for (const s of shown) { const c = of[s.tags['piste:difficulty']] || 'blue'; art[c] = (art[c] || '') + line(s.pts); }
  return art;
}

/** Everything an article's tables and picture need. */
export function facts(elements, area) {
  const w = ways(elements, area), of = colours(area.country);
  const km = {}, names = new Set();
  for (const s of w.slopes) {
    if (offPiste(s.tags)) continue;
    const c = of[s.tags['piste:difficulty']] || 'unrated';
    km[c] = (km[c] || 0) + lengthOf(s.pts) / 1000;
    if (label(s.tags)) names.add(label(s.tags));
  }
  const lifts = {};
  for (const l of w.lifts) lifts[LIFTS[l.tags.aerialway]] = (lifts[LIFTS[l.tags.aerialway]] || 0) + 1;
  const ends = w.lifts.flatMap((l) => [l.pts[0], l.pts.at(-1)]).map(height).filter((h) => h !== null).sort((x, y) => x - y);
  return {
    id: area.id, name: area.name, country: area.country,
    slopeKm: Object.fromEntries(Object.entries(km).map(([c, v]) => [c, Math.round(v * 10) / 10])), named: names.size, lifts,
    ...(ends.length ? { base: Math.round(ends[0]), top: Math.round(ends.at(-1)) } : {}),
    longest: longest(elements, area), art: drawing(w, of),
  };
}
