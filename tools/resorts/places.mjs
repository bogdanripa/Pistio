// Restaurants, bars, toilets and ski rentals on a resort page's map, out of our published map. The apps' rules, from
// OsmImporter.kt and PisteMapStyle.kt (shared/.../core/map): which are on the mountain, and from which zoom each shows. Change them together.

import { LIFTS, metres } from '../articles/map.mjs';
import { x01 } from '../articles/picture.mjs';
import { y01 } from './ground.mjs';
import { latin } from './latin.mjs';
import { slugOf } from './list.mjs';

/** Further than this (m) from any slope or lift station is in the village; more for one that a skier stood at and added. */
const NEAR = 120, NEAR_ADDED = 400;
/** Toilets this close (m) to a hut are the hut's; the same name this close is the same hut, mapped twice. */
const OWN_TOILETS = 60, TWIN = 100;

const kindOf = (t) => (['restaurant', 'fast_food'].includes(t.amenity) || t.tourism === 'alpine_hut' ? 'food' : ['bar', 'pub', 'cafe'].includes(t.amenity) ? 'bar' : t.amenity === 'toilets' ? 'wc' : t.amenity === 'ski_rental' ? 'rent' : null);
/** Where toilets are: 'flat' (no stairs in ski boots), 'stairs', or 'yes' when nobody has said. */
function level(t, prefix) {
  if (t.pistio === 'slope_level' || t[`${prefix}wheelchair`] === 'yes') return 'flat';
  const l = t[`${prefix}level`];
  return l === undefined || l.trim() === '0' ? 'yes' : 'stairs';
}

/** [{ k: food, bar, wc or rent, n: name, at: on the ground, z: the app's zoom it shows from, w: its toilets: flat, stairs, yes, no }], the first ones matter most.
 *  [skiing]: the ids (osm-way-1) of the slopes and lifts on the page. */
export function placesOf(elements, ground, skiing, country) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((n) => [n.id, n])), by = [];
  for (const w of elements) {
    if (w.type !== 'way') continue;
    const lift = LIFTS[w.tags?.aerialway] || w.tags?.railway === 'funicular';
    if (!skiing.has(`osm-way-${w.id}`) && w.tags?.['piste:type'] !== 'connection') continue;
    const pts = (w.nodes || []).map((n) => nodes.get(n)).filter(Boolean);
    // Nobody steps off a lift halfway up.
    by.push(...(lift ? [pts[0], pts.at(-1)].filter(Boolean) : pts));
  }
  const near = (p, reach) => { const d = reach / 110000, e = d / Math.cos((p.lat * Math.PI) / 180); return by.some((q) => Math.abs(q.lat - p.lat) < d && Math.abs(q.lon - p.lon) < e && metres(p, q) <= reach); };
  const all = [];
  for (const e of elements) {
    const k = e.tags && e.type !== 'relation' && kindOf(e.tags);
    if (!k) continue;
    const pts = e.type === 'node' ? [e] : (e.nodes || []).map((n) => nodes.get(n)).filter(Boolean);
    if (pts.length) all.push({ k, t: e.tags, lat: pts.reduce((s, p) => s + p.lat, 0) / pts.length, lon: pts.reduce((s, p) => s + p.lon, 0) / pts.length });
  }
  const here = all.filter((p) => near(p, 'pistio' in p.t ? NEAR_ADDED : NEAR)), toilets = all.filter((p) => p.k === 'wc'), taken = new Set(), out = [];
  for (const p of here.filter((x) => x.k === 'food' || x.k === 'bar')) {
    const own = toilets.filter((t) => metres(t, p) <= OWN_TOILETS), said = level(p.t, 'toilets:');
    for (const t of own) taken.add(t);
    let w = said !== 'yes' || p.t.toilets === 'yes' ? said : p.t.toilets === 'no' ? 'no' : null;
    if (own.length && (!w || w === 'no' || w === 'yes')) w = own.map((t) => level(t.t, '')).find((l) => l !== 'yes') || 'yes';
    const twin = p.t.name && out.find((o) => o.name && metres(o, p) < TWIN && slugOf(o.name) === slugOf(p.t.name));
    if (twin) { if (!twin.w || twin.w === 'yes') twin.w = w || twin.w; continue; }
    out.push({ ...p, name: p.t.name, w });
  }
  for (const p of here) if (p.k === 'rent' || (p.k === 'wc' && !taken.has(p))) out.push({ ...p, name: p.t.name, w: p.k === 'wc' ? level(p.t, '') : null });
  const first = (p) => (p.k === 'rent' || p.w === 'flat' ? 0 : p.k === 'wc' ? 2 : 1);
  return out.sort((a, b) => first(a) - first(b)).map((p) => ({
    k: p.k, ...(p.name ? { n: latin(p.name, country) } : {}), ...(p.w ? { w: p.w } : {}), z: p.w === 'flat' ? 14 : p.k !== 'wc' && p.name ? 13.5 : 15,
    at: [((x01(p.lon) - ground.x) / ground.w) * ground.px[0], ((y01(p.lat) - ground.y) / ground.h) * ground.px[1]].map((v) => Math.round(v * 10) / 10),
  }));
}
