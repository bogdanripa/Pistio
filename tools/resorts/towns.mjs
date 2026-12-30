// The towns named on the map of a ski area that goes across several of them, the same ones as in the app: a copy of shared
// Towns.kt and of its zooms in PisteMapStyle.kt. Change the rules there and here together; the tests ask both for the same answers.

import { LIFTS } from '../articles/map.mjs';

const SPREAD = 3000, OWN_STATIONS = 1200, SKI_HAMLET = 3, SAME_PLACE = 1500, PAD = 1000;
/** What OpenStreetMap says of a place: how far from a lift it still counts (m), and its head start. */
const KINDS = { city: [1500, 6], town: [1500, 4], village: [1500, 2], hamlet: [500, 0] };
/** The first few, best known ones show from the first zoom, then more. The browser hides them from TOWNS_UNTIL (web/map.js). */
const ZOOMS = [[6, 8.5], [18, 10], [Infinity, 11.25]];

const RAD = Math.PI / 180;
function metres(a, b) {
  const h = Math.sin(((b.lat - a.lat) * RAD) / 2) ** 2 + Math.cos(a.lat * RAD) * Math.cos(b.lat * RAD) * Math.sin(((b.lon - a.lon) * RAD) / 2) ** 2;
  return 2 * 6371000 * Math.asin(Math.sqrt(h));
}
const words = (s) => s.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/ß/g, 's').replace(/[^a-z0-9 ]/g, ' ').split(' ').filter((w) => w && !['the', 'a', 'an'].includes(w)).join(' ');

/** The name as written there; one of several languages, and the international one for another script. */
export function nameOf(t) {
  const name = t.name?.trim();
  if (!name) return null;
  const several = name.split(/ - | \/ | – /), foreign = [...name].some((c) => /\p{L}/u.test(c) && c.codePointAt(0) >= 0x370 && !(c.codePointAt(0) >= 0x1e00 && c.codePointAt(0) <= 0x1eff));
  if (several.length === 1 && !foreign) return name;
  const other = (t['name:en'] ?? t.int_name ?? (several.length > 1 ? t['name:it'] : null))?.trim();
  return other && !/ - | \/ /.test(other) ? other : several[0].trim();
}

/** Of [places] ({ tags, lat, lon }), the towns to name, the best known first; none when they're all in one spot. [stations]: { lat, lon }; [areas]: the ski areas around, { name, box }. */
export function across(places, stations, areas = []) {
  const spots = [...new Map(stations.map((s) => [`${s.lat} ${s.lon}`, s])).values()], resorts = areas.map((a) => ({ name: a.name, words: words(a.name), box: a.box })).filter((a) => a.words);
  const named = (r, name, at) => {
    const [a, b, c, d] = r.box, up = PAD / 111320, side = up / Math.cos(((a + c) / 2) * RAD);
    return at.lat >= a - up && at.lat <= c + up && at.lon >= b - side && at.lon <= d + side && `${words(name)} `.startsWith(`${r.words} `);
  };
  const all = places.flatMap((p) => {
    const kind = Object.hasOwn(KINDS, p.tags.place) ? KINDS[p.tags.place] : null, name = kind && nameOf(p.tags);
    if (!name) return [];
    const away = spots.map((s) => metres(s, p)), own = away.filter((m) => m <= OWN_STATIONS).length, hamlet = p.tags.place === 'hamlet', nearest = Math.min(...away);
    if (!(nearest <= kind[0]) || (hamlet && own < SKI_HAMLET)) return [];
    return [{ n: name, lat: p.lat, lon: p.lon, rank: resorts.some((r) => named(r, name, p)) ? 2 : hamlet ? 0 : 1, score: kind[1] + own + ('population' in p.tags ? 2 : 0), people: Number((p.tags.population || '').replace(/\D/g, '')) || 0, nearest }];
  }).sort((a, b) => b.rank - a.rank || b.score - a.score || b.people - a.people || a.nearest - b.nearest || (a.n < b.n ? -1 : 1));
  const seen = new Set(), found = [];
  for (const t of all) { const w = words(t.n); if (seen.has(w)) continue; seen.add(w); if (!found.some((k) => metres(k, t) < SAME_PLACE)) found.push(t); }
  if (!found.some((a) => found.some((b) => metres(a, b) >= SPREAD))) return [];
  // Where no town has a ski area's own name, the best known one called after it gets it: "Meribel-les-Allues" is Méribel.
  for (const r of resorts) if (!found.some((t) => words(t.n) === r.words)) { const t = found.find((f) => named(r, f.n, f)); if (t) t.n = r.name; }
  return found.map(({ n, lat, lon }, i) => ({ n, lat, lon, z: ZOOMS.find(([most]) => i < most)[1] }));
}

/** The towns of a published map. */
export function townsOf(elements, areas) {
  const nodes = new Map(elements.filter((e) => e.type === 'node').map((n) => [n.id, n])), ways = elements.filter((e) => e.type === 'way' && (e.nodes || []).length > 1);
  const stations = ways.filter((w) => LIFTS[w.tags?.aerialway] || w.tags?.railway === 'funicular').flatMap((w) => [w.nodes[0], w.nodes.at(-1)]).map((i) => nodes.get(i)).filter(Boolean);
  const box = [Infinity, Infinity, -Infinity, -Infinity];
  for (const w of ways) for (const i of w.nodes) { const n = nodes.get(i); if (n) { box[0] = Math.min(box[0], n.lat); box[1] = Math.min(box[1], n.lon); box[2] = Math.max(box[2], n.lat); box[3] = Math.max(box[3], n.lon); } }
  const around = areas.filter(({ name, box: [a, b, c, d] }) => name && (a + c) / 2 >= box[0] && (a + c) / 2 <= box[2] && (b + d) / 2 >= box[1] && (b + d) / 2 <= box[3]);
  return across([...nodes.values()].filter((n) => n.tags?.place), stations, around);
}
