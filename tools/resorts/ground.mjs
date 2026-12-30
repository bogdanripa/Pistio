// The ground under a resort page's map: relief, woods, water, roads and houses, without slopes, lifts or names (the page draws those).
//   node tools/resorts/ground.mjs [area id ...] [--again]     the resorts that have none yet, or these; and Europe's, for /resorts/
//   -> build/ground/<id>.jpg, and <id>.json: where it is, and the villages and summits on it
// Sources: our published map (what has to fit), OpenStreetMap (ODbL), Terrain Tiles. Needs a Chromium, see tools/articles/browser.mjs.
// Kept from one deploy to the next (deploy.yml): the ground doesn't change, and OpenStreetMap's servers are shared.

import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { browser } from '../articles/browser.mjs';
import { around, heights, paint, sorted, x01 } from '../articles/picture.mjs';
import { TOWNS } from '../../server/eventsubmit.js';
import { GRID, features } from './features.mjs';
import { listedOf, others, resorts } from './list.mjs';
import { mapOf } from './maps.mjs';

const dir = new URL('../../build/ground/', import.meta.url);
export const y01 = (lat) => { const s = Math.sin((lat * Math.PI) / 180); return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI); };
export const groundOf = (id) => { const f = new URL(`${id}.json`, dir); return existsSync(f) ? JSON.parse(readFileSync(f, 'utf8')) : null; };
export const pictureOf = (id) => new URL(`${id}.jpg`, dir);
/** Pixels of the longer side, before the double density. */
const LONG = 1300;

/** Drawn before heights() knew about holes in the relief: once more. */
const HOLED = ['ska-35a6ed0e1f', 'ska-a82f34f376', 'ska-1164f5d49e', 'ska-94cb050e1e', 'ska-0476a1aa89'];
const holed = (id) => HOLED.includes(id) && !groundOf(id)?.whole;

async function shoot(chrome, id, v, land, relief, more = {}) {
  const page = await chrome.newPage({ viewport: { width: v.w, height: v.h }, deviceScaleFactor: 2 });
  await page.setContent('<style>body{margin:0}</style>');
  await page.evaluate(paint, { v, ski: { slopes: [], lifts: [] }, land, relief, bare: true });
  mkdirSync(dir, { recursive: true });
  writeFileSync(pictureOf(id), await page.screenshot({ type: 'jpeg', quality: 70 }));
  await page.close();
  writeFileSync(new URL(`${id}.json`, dir), `${JSON.stringify({ ...placeOf(v), ...more, ...(HOLED.includes(id) ? { whole: true } : {}) })}\n`);
}
const round = (n) => Number(n.toFixed(9));
/** A view as the pages keep it: its corner and size on the world map (0 to 1), and in pixels. */
const placeOf = (v) => ({ x: round(v.x), y: round(v.y), w: round(v.w / v.z), h: round(v.h / v.z), px: [v.w, v.h] });

/** The view of everything there is to ski ([points] on the world map), with room around it: wide, for big screens. Phones show its middle. */
export function frame(points) {
  const b = [Math.min(...points.map((q) => q[0])), Math.min(...points.map((q) => q[1])), Math.max(...points.map((q) => q[0])), Math.max(...points.map((q) => q[1]))];
  const w = b[2] - b[0], h = b[3] - b[1], side = Math.max(w, h, 3e-5), c = Math.max(h * 1.3, side * 1.2), a = Math.max(w * 1.3, c * 1.3), z = LONG / Math.max(a, c);
  return { x: (b[0] + b[2]) / 2 - a / 2, y: (b[1] + b[3]) / 2 - c / 2, w: Math.round(a * z), h: Math.round(c * z), z };
}
const edges = (v) => [v.x, v.y, v.x + v.w / v.z, v.y + v.h / v.z];
/** The whole world as a ground, fine enough for a slope's points. */
const FINE = 2e8, WHOLE = { x: 0, y: 0, w: 1, h: 1, px: [FINE, FINE] };
/** Every point the page of [r] draws, on the world map: also of the slopes that only its live list has, outside its area's box. */
function pointsOf(elements, r) {
  const out = [];
  for (const f of features(elements, r.area, WHOLE, listedOf(r))) for (const { p } of f.g) for (let i = 0; i < p.length; i += 2) out.push([p[i] / FINE / GRID, p[i + 1] / FINE / GRID]);
  return out;
}
const viewOf = (elements, r) => frame(pointsOf(elements, r));
/** Whether [points] are all on the ground [g]. A live list can grow after its picture was drawn. */
export const holds = (g, points) => points.every(([x, y]) => x >= g.x && x <= g.x + g.w && y >= g.y && y <= g.y + g.h);
/** Where the map is when there's no picture of its ground. */
export const bareGround = (elements, r) => ({ ...placeOf(viewOf(elements, r)), places: [], peaks: [], blank: true });

/** A resort without live status: only its relief, and the towns we know. No question to OpenStreetMap's servers, there will be many. */
async function plain(chrome, r) {
  const v = viewOf(await mapOf(r.id, true), r), at = ([lon, lat]) => [Math.round((x01(lon) - v.x) * v.z * 10) / 10, Math.round((y01(lat) - v.y) * v.z * 10) / 10];
  const places = TOWNS.map(([n, , lat, lon]) => ({ n, k: 2, at: at([lon, lat]) })).filter((p) => p.at[0] > 0 && p.at[1] > 0 && p.at[0] < v.w && p.at[1] < v.h);
  await shoot(chrome, r.id, v, NOTHING, await heights(edges(v), v.z * 2), { places, peaks: [], plain: true });
}
async function resort(chrome, r, quick) {
  const v = viewOf(await mapOf(r.id), r), km = (v.w / v.z) * 40075 * Math.cos((r.area.box[0] * Math.PI) / 180);
  // Relief alone is better than nothing; the next deploy tries again (poor).
  let poor = false;
  const land = sorted(quick ? (poor = true, []) : await around(edges(v), km < 16, Number(process.env.GROUND_TRIES) || 4).catch((e) => { console.log(`::warning::${r.name}: ${e.message}`); poor = true; return []; })), at = ([lon, lat]) => [Math.round((x01(lon) - v.x) * v.z * 10) / 10, Math.round((y01(lat) - v.y) * v.z * 10) / 10];
  const inside = (p) => p[0] > 0 && p[1] > 0 && p[0] < v.w && p[1] < v.h, rank = ['city', 'town', 'village', 'suburb', 'hamlet'];
  await shoot(chrome, r.id, v, land, await heights(edges(v), v.z * 2), {
    places: land.places.map((p) => ({ n: p.name, k: rank.indexOf(p.kind), at: at(p.at) })).filter((p) => p.n && inside(p.at)).sort((a, b) => a.k - b.k).slice(0, 60),
    peaks: land.peaks.filter((p) => p.m).sort((a, b) => b.m - a.m).map((p) => ({ n: p.name, m: p.m, at: at(p.at) })).filter((p) => inside(p.at)).slice(0, 25), ...(poor ? { poor } : {}),
  });
}

/** The borders of the countries, from the apps' outlines (shared/catalog/countries.tsv, Google's polylines with 4 decimals). */
function borders(west = -181, east = 181, south = -91, north = 91) {
  return readFileSync(new URL('../../shared/catalog/countries.tsv', import.meta.url), 'utf8').split('\n').flatMap((row) => row.split('\t').slice(1)).map((f) => {
    const s = f.slice(f.indexOf(' ') + 1), out = []; let i = 0, lat = 0, lon = 0;
    const next = () => { let v = 0, shift = 0, b; do { b = s.charCodeAt(i++) - 63; v |= (b & 31) << shift; shift += 5; } while (b >= 32); return v & 1 ? ~(v >> 1) : v >> 1; };
    while (i < s.length) { lat += next(); lon += next(); out.push([lon / 1e4, lat / 1e4]); }
    // One that goes round the back of the world is two.
    const parts = [[]]; out.forEach((q, i) => { if (i && Math.abs(q[0] - out[i - 1][0]) > 180) parts.push([]); parts.at(-1).push(q); });
    return parts;
  }).flat().filter((l) => l.some(([lon, lat]) => lon > west && lon < east && lat > south && lat < north));
}
const CITIES = [['Vienna', 48.208, 16.373], ['Munich', 48.137, 11.575], ['Zurich', 47.377, 8.541], ['Milan', 45.464, 9.19], ['Lyon', 45.764, 4.836], ['Venice', 45.44, 12.316], ['Ljubljana', 46.056, 14.506], ['Zagreb', 45.815, 15.982], ['Budapest', 47.498, 19.04],
  ['Belgrade', 44.787, 20.457], ['Bucharest', 44.427, 26.103], ['Sofia', 42.698, 23.322], ['Cluj-Napoca', 46.771, 23.624], ['Turin', 45.07, 7.687], ['Bratislava', 48.149, 17.107], ['Salzburg', 47.81, 13.055], ['Innsbruck', 47.269, 11.404], ['Geneva', 46.204, 6.143], ['Thessaloniki', 40.64, 22.944], ['Sarajevo', 43.856, 18.413]];

export const EUROPE = 'europe';
export const middleOf = (r) => { const [a, b, c, d] = r.area.box; return [x01((b + d) / 2), y01((a + c) / 2)]; };
/** Whether every resort is well inside Europe's picture: a new one far from the others needs a new picture. */
export const covers = (g, all) => all.every((r) => { const [x, y] = middleOf(r); return x > g.x + g.w * 0.03 && x < g.x + g.w * 0.97 && y > g.y + g.h * 0.05 && y < g.y + g.h * 0.97; });
function wide(all) {
  const at = all.map(middleOf), b = [Math.min(...at.map((p) => p[0])), Math.min(...at.map((p) => p[1])), Math.max(...at.map((p) => p[0])), Math.max(...at.map((p) => p[1]))];
  const w = (b[2] - b[0]) * 1.2, h = Math.max((b[3] - b[1]) * 1.4, w * 0.62), z = 1400 / w;
  return { x: (b[0] + b[2]) / 2 - w / 2, y: (b[1] + b[3]) / 2 - h / 2, w: 1400, h: Math.round(h * z), z, raise: 3.5, sea: true };
}
const cities = (v) => CITIES.map(([n, lat, lon]) => ({ n, k: 1, at: [Math.round((x01(lon) - v.x) * v.z * 10) / 10, Math.round((y01(lat) - v.y) * v.z * 10) / 10] })).filter((p) => p.at[0] > 0 && p.at[1] > 0 && p.at[0] < v.w && p.at[1] < v.h);
export const bareEurope = (all) => { const v = wide(all); return { ...placeOf(v), places: cities(v), peaks: [], blank: true }; };
/** The rest of the world for /resorts/: all of it once, coarse, and closer where there's skiing. [south, west, north, east]. */
export const WORLD = { world: [-56, -179.9, 71, 179.9], 'north-of-the-alps': [46, 4, 57, 40], 'west-europe': [35, -10, 50, 8], 'south-europe': [34, 7, 46, 31], britain: [50, -11, 60, 2], 'north-america': [32, -128, 56, -64], alaska: [54, -165, 66, -130], andes: [-46, -76, -28, -66], nordics: [54, 3, 71, 34], caucasus: [34, 25, 47, 60], russia: [48, 32, 63, 66],
  'central-asia': [34, 64, 56, 100], china: [36, 100, 54, 132], japan: [33, 124, 46, 147], anzac: [-48, 143, -34, 180] };
const NOTHING = { woods: [], water: [], streams: [], roads: [], rails: [], houses: [], places: [], peaks: [] };
async function part(chrome, id) {
  const [s, w, n, e] = WORLD[id], long = id === 'world' ? 1700 : id === 'north-of-the-alps' || id === 'west-europe' ? 1800 : 1000, a = x01(e) - x01(w), h = y01(s) - y01(n), z = long / Math.max(a, h), v = { x: x01(w), y: y01(n), w: Math.round(a * z), h: Math.round(h * z), z, raise: id === 'world' ? 9 : 5, sea: true };
  await shoot(chrome, id, v, { ...NOTHING, borders: borders() }, await heights([v.x, v.y, Math.min(0.99999, v.x + a), v.y + h], z * 1.6));
}
async function europe(chrome, all) {
  const v = wide(all);
  await shoot(chrome, EUROPE, v, { ...NOTHING, borders: borders(-15, 45, 30, 72) }, await heights(edges(v), v.z * 2), { places: cities(v), peaks: [] });
}

/** Makes what's missing; answers what couldn't be made. A resort whose ground can't be drawn now goes without: its page still works.
 *  After [GROUND_MINUTES] the rest only gets its relief, and OpenStreetMap is asked at the next deploy. */
export async function fill(only = [], again = false) {
  const all = resorts(), small = new Set();
  for (const r of [...all, ...others()]) if (groundOf(r.id) && !(await mapOf(r.id, r.quiet).then((m) => holds(groundOf(r.id), pointsOf(m, r)), () => true))) small.add(r.id);
  const todo = all.filter((r) => (only.length ? only.includes(r.id) : true) && (again || small.has(r.id) || !groundOf(r.id) || groundOf(r.id).poor || groundOf(r.id).plain || holed(r.id))), more = others().filter((r) => (only.length ? only.includes(r.id) : true) && (again || small.has(r.id) || !groundOf(r.id) || holed(r.id))), g = groundOf(EUROPE), far = !g || !covers(g, all) || (again && only.includes(EUROPE)), rest = Object.keys(WORLD).filter((id) => (!only.length && !groundOf(id)) || (only.includes(id) && (again || !groundOf(id))));
  if (!todo.length && !more.length && !far && !rest.length) return [];
  const chrome = await browser(), failed = [], until = Date.now() + (Number(process.env.GROUND_MINUTES) || 60) * 60e3;
  try {
    if (far) await europe(chrome, all).catch((e) => failed.push(`${EUROPE}: ${e.message}`));
    for (const id of rest) await part(chrome, id).catch((e) => failed.push(`${id}: ${e.message}`));
    for (const r of todo) { console.log(`ground of ${r.id} ${r.name}`); const late = Date.now() > until; if (late && groundOf(r.id)) continue; await resort(chrome, r, late).catch((e) => failed.push(`${r.id} ${r.name}: ${e.message}`)); }
    // The rest of these at the next deploy: until then their page has its map without a ground.
    const next = async () => { for (let r; (r = Date.now() < until && more.shift());) { console.log(`relief of ${r.id} ${r.name}`); await plain(chrome, r).catch((e) => failed.push(`${r.id} ${r.name}: ${e.message}`)); } };
    await Promise.all([next(), next(), next()]);
  } finally { await chrome.close(); }
  return failed;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const args = process.argv.slice(2), failed = await fill(args.filter((a) => a !== '--again'), args.includes('--again'));
  // Not an error: the pages go out without, and the next deploy tries again.
  for (const f of failed) console.log(`::warning::no ground: ${f}`);
}
