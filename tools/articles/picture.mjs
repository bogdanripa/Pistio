// The map picture of a ski area's article: its slopes and lifts over terrain, woods, water, villages and roads.
//   facts.mjs makes it; alone:   node tools/articles/picture.mjs <area id> <slug>
//   -> articles/maps/<slug>-wide.jpg and <slug>-tall.jpg (for phones), framed on where most of the skiing is.
// Sources: our published map, OpenStreetMap (ODbL) for what's around it, and Terrain Tiles for the relief (credits: /terms.html).
// Needs a Chromium: Playwright's, or the machine's own Chrome.

import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { catalog, drawn, loadMap } from './map.mjs';
import { browser } from './browser.mjs';

const MIRRORS = ['https://overpass-api.de/api/interpreter', 'https://overpass.private.coffee/api/interpreter'];
const HEIGHTS = 'https://s3.amazonaws.com/elevation-tiles-prod/terrarium';
const AGENT = { 'user-agent': 'Pistio-Articles/1.0 (support@pistioapp.com)' };
export const SIZES = { wide: [760, 440], tall: [375, 440] };

// ---------- where to look ----------
export const x01 = (lon) => (lon + 180) / 360, y01 = (lat) => { const s = Math.sin((lat * Math.PI) / 180); return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI); };
const lonOf = (x) => x * 360 - 180, latOf = (y) => (Math.atan(Math.sinh(Math.PI * (1 - 2 * y))) * 180) / Math.PI;
const boxOf = (lines) => { const b = [1, 1, 0, 0]; for (const [x, y] of lines.flat()) { b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.max(b[2], x); b[3] = Math.max(b[3], y); } return b; };
const join = (a, b) => [Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])];

/** The box with most of the skiing. A few slopes far from the rest would make everything small, so they stay out. */
export function focus({ slopes, lifts }) {
  const items = [...slopes, ...lifts.map((l) => ({ ...l, m: l.m / 4 }))].map((s) => ({ m: s.m, line: s.line.map(([lon, lat]) => [x01(lon), y01(lat)]) }));
  const metre = 1 / (40075017 * Math.cos((latOf(items[0].line[0][1]) * Math.PI) / 180)), near = 400 * metre;
  const groups = [];
  for (const it of items) {
    const box = boxOf([it.line]), touch = groups.filter((g) => g.lines.some((l) => l.some(([x, y]) => x > box[0] - near && x < box[2] + near && y > box[1] - near && y < box[3] + near && it.line.some(([a, b]) => Math.hypot(a - x, b - y) < near))));
    const all = { m: it.m, lines: [it.line] };
    for (const g of touch) { all.m += g.m; all.lines.push(...g.lines); groups.splice(groups.indexOf(g), 1); }
    groups.push(all);
  }
  groups.sort((a, b) => b.m - a.m);
  const total = groups.reduce((s, g) => s + g.m, 0), size = (b) => Math.max(b[2] - b[0], (b[3] - b[1]) * 1.6);
  let box = boxOf(groups[0].lines), seen = groups[0].m;
  for (const g of groups.slice(1)) {
    const more = join(box, boxOf(g.lines));
    // Worth it when it hardly makes the picture smaller, or when too much would be missing.
    if (size(more) < size(box) * 1.15 || seen < total * 0.7) { box = more; seen += g.m; }
  }
  return box;
}

/** The view of [w] x [h] pixels around [box]: { x, y, z }, the corner and pixels per unit. */
export function view(box, [w, h]) {
  const z = Math.min((w - 76) / Math.max(box[2] - box[0], 2e-5), (h - 84) / Math.max(box[3] - box[1], 1.2e-5));
  return { w, h, z, x: (box[0] + box[2]) / 2 - w / 2 / z, y: (box[1] + box[3]) / 2 - h / 2 / z };
}

// ---------- what's around ----------
/** [houses]: not for a big area, where they'd be specks and most of the download. */
export async function around([x0, y0, x1, y1], houses = true, tries = 6) {
  const b = [latOf(y1), lonOf(x0), latOf(y0), lonOf(x1)].map((v) => v.toFixed(5)).join(',');
  const q = `[out:json][timeout:60];(way["highway"~"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|pedestrian)(_link)?$"](${b});way["railway"="rail"](${b});${houses ? `way["building"](${b});` : ''}way["waterway"~"^(river|stream|canal)$"](${b});wr["natural"~"^(water|wood)$"](${b});wr["landuse"="forest"](${b}););out geom;(node["place"~"^(city|town|village|hamlet|suburb)$"]["name"](${b});node["natural"="peak"]["name"]["ele"](${b}););out;`;
  for (let n = 0; ; n++) {
    try {
      const r = await fetch(MIRRORS[n % MIRRORS.length], { method: 'POST', headers: AGENT, body: new URLSearchParams({ data: q }), signal: AbortSignal.timeout(90000) });
      if (!r.ok) throw new Error(`${r.status}`);
      const got = await r.json();
      if (!got.elements?.length) throw new Error('nothing');
      return got.elements;
    } catch (e) { if (n + 1 >= tries) throw new Error(`the map around it: ${e.message}. Try again in a few minutes.`); await new Promise((f) => setTimeout(f, 5000 * (n + 1))); }
  }
}
/** The relief's tiles for a view. Where the closest ones have holes (rows without heights in the French and Italian Alps), one step coarser. */
export async function heights(box, z01) {
  const z = Math.min(14, Math.max(2, Math.round(Math.log2(z01 / 256)))), near = await tilesOf(box, z), holes = (r) => r.tiles.filter((t) => t.png.length < 1500).length / r.tiles.length;
  if (z < 13 || !holes(near)) return near;
  const far = await tilesOf(box, z - 1);
  // The sea is empty at every step: that's no hole.
  return holes(far) < holes(near) / 2 ? far : near;
}
async function tilesOf(box, z) {
  const n = 2 ** z, out = [];
  for (let x = Math.floor(box[0] * n); x <= Math.floor(box[2] * n); x++) for (let y = Math.floor(box[1] * n); y <= Math.floor(box[3] * n); y++) out.push({ x, y });
  await Promise.all(out.map(async (t) => {
    const r = await fetch(`${HEIGHTS}/${z}/${t.x}/${t.y}.png`, { headers: AGENT, signal: AbortSignal.timeout(30000) });
    if (!r.ok) throw new Error(`heights: ${r.status}`);
    t.png = `data:image/png;base64,${Buffer.from(await r.arrayBuffer()).toString('base64')}`;
  }));
  return { z, tiles: out };
}

const name = (t) => { const own = t.name || '', latin = t['name:en'] || t['name:latin'] || t.int_name; return /[^\u0000-\u024f\u1e00-\u1eff\s\p{P}]/u.test(own) && latin ? latin : own; };
/** Overpass' answer as what the picture draws. A wood or lake made of many pieces is put back together. */
export function sorted(elements) {
  const out = { woods: [], water: [], streams: [], roads: [], rails: [], houses: [], places: [], peaks: [] };
  const pts = (g) => g.filter(Boolean).map((p) => [p.lon, p.lat]);
  const rings = (e) => {
    if (e.type === 'way') return [pts(e.geometry)];
    const open = e.members.filter((m) => m.geometry).map((m) => pts(m.geometry)), done = [], same = (a, b) => a[0] === b[0] && a[1] === b[1];
    while (open.length) {
      let ring = open.pop();
      for (let go = true; go && !same(ring[0], ring.at(-1));) {
        const i = open.findIndex((o) => same(o[0], ring.at(-1)) || same(o.at(-1), ring.at(-1)));
        go = i >= 0;
        if (go) { const [o] = open.splice(i, 1); ring = ring.concat((same(o[0], ring.at(-1)) ? o : [...o].reverse()).slice(1)); }
      }
      done.push(ring);
    }
    return done;
  };
  for (const e of elements) {
    const t = e.tags || {};
    if (e.type === 'node') { if (t.place) out.places.push({ name: name(t), kind: t.place, at: [e.lon, e.lat] }); else out.peaks.push({ name: name(t), m: parseInt(t.ele, 10), at: [e.lon, e.lat] }); }
    else if (!e.geometry && !e.members) continue;
    else if (t.natural === 'water') out.water.push(rings(e));
    else if (t.natural === 'wood' || t.landuse === 'forest') out.woods.push(rings(e));
    else if (e.type !== 'way') continue;
    else if (t.waterway) out.streams.push({ big: t.waterway === 'river', line: pts(e.geometry) });
    else if (t.railway) { if (!t.tunnel) out.rails.push(pts(e.geometry)); }
    else if (t.highway) { if (!t.tunnel) out.roads.push({ big: /^(motorway|trunk|primary|secondary)/.test(t.highway), line: pts(e.geometry) }); }
    else if (t.building) out.houses.push(pts(e.geometry));
  }
  return out;
}

// ---------- the drawing, inside the browser ----------
/* global document, Image, Path2D */
/** [bare]: only the ground, for a map that draws the rest itself (tools/resorts). [v].raise: how much steeper than it is, so mountains show from far. */
export async function paint({ v, ski, land, relief, bare = false }) {
  const COLOUR = { green: '#1E9E4A', blue: '#1450e0', red: '#e0281c', black: '#10131c', unrated: '#7A56C2' };
  const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;');
  const px = ([lon, lat]) => { const s = Math.sin((lat * Math.PI) / 180); return [((lon + 180) / 360 - v.x) * v.z, (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI) - v.y) * v.z]; };
  const path = (line, close) => `M${line.map((p) => px(p).map((n) => n.toFixed(1)).join(' ')).join('L')}${close ? 'Z' : ''}`;
  const area = (rings) => rings.map((r) => path(r, true)).join('');
  await document.fonts.ready;

  // Relief: light from the north-west, as on paper maps.
  const k = 2, W = v.w * k, H = v.h * k, n = 2 ** relief.z, sheet = document.createElement('canvas');
  const tx = Math.min(...relief.tiles.map((t) => t.x)), ty = Math.min(...relief.tiles.map((t) => t.y));
  sheet.width = 256 * (Math.max(...relief.tiles.map((t) => t.x)) - tx + 1); sheet.height = 256 * (Math.max(...relief.tiles.map((t) => t.y)) - ty + 1);
  const g = sheet.getContext('2d', { willReadFrequently: true });
  for (const t of relief.tiles) { const i = new Image(); i.src = t.png; await i.decode(); g.drawImage(i, (t.x - tx) * 256, (t.y - ty) * 256); }
  const raw = g.getImageData(0, 0, sheet.width, sheet.height).data, sw = sheet.width, sh = sheet.height;
  const at = (x, y) => { const i = (Math.max(0, Math.min(sh - 1, y)) * sw + Math.max(0, Math.min(sw - 1, x))) * 4; return raw[i] * 256 + raw[i + 1] + raw[i + 2] / 256 - 32768; };
  const raise = v.raise || 1;
  const h = (x, y) => { const a = Math.floor(x), b = Math.floor(y), p = x - a, q = y - b; return (at(a, b) * (1 - p) + at(a + 1, b) * p) * (1 - q) + (at(a, b + 1) * (1 - p) + at(a + 1, b + 1) * p) * q; };
  const shade = document.createElement('canvas'); shade.width = W; shade.height = H;
  const s = shade.getContext('2d'), img = s.createImageData(W, H), lat = Math.atan(Math.sinh(Math.PI * (1 - 2 * (v.y + v.h / 2 / v.z)))), metre = (40075017 * Math.cos(lat)) / (256 * n);
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const u = ((v.x + x / k / v.z) * n - tx) * 256 - 0.5, w = ((v.y + y / k / v.z) * n - ty) * 256 - 0.5;
    const o = 2.2, dx = (h(u + o, w) - h(u - o, w)) / (2 * o * metre) * raise, dy = (h(u, w + o) - h(u, w - o)) / (2 * o * metre) * raise, len = Math.hypot(dx, dy, 1);
    const light = (dx * 0.5 + dy * 0.5 + 0.7071) / len, i = (y * W + x) * 4, steep = 1 - 1 / len, d = 0.7071 - light;
    if (v.sea && h(u, w) <= 0) { img.data[i] = 156; img.data[i + 1] = 199; img.data[i + 2] = 238; img.data[i + 3] = 255; continue; }
    // Shadows in blue; steep ground is a little darker on the sunny side too, so every mountain shows.
    img.data[i] = 30; img.data[i + 1] = 52; img.data[i + 2] = 104; img.data[i + 3] = Math.min(150, Math.max(0, d) * 170 + steep * 230);
  }
  s.putImageData(img, 0, 0);

  // A big ski area in a small picture: thinner slopes, fewer names, and those beside the slopes instead of on them.
  const far = (40075017 * Math.cos(lat)) / v.z > 14, wide = far ? [5, 2.6, 2.6, 1.2, 1.7] : [6.4, 3.4, 3.6, 1.6, 2.8];
  const lines = (list, style) => `<path d="${list.map((l) => path(l)).join('')}" ${style}/>`;
  const big = land.roads.filter((r) => r.big).map((r) => r.line), small = land.roads.filter((r) => !r.big).map((r) => r.line);
  const order = ['unrated', 'green', 'blue', 'red', 'black'], of = (c) => ski.slopes.filter((x) => x.colour === c).map((x) => x.line);
  // Woods, unless only a few of them are mapped: one lonely green square says there are no others.
  const test = document.createElement('canvas').getContext('2d'); test.canvas.width = v.w / 5; test.canvas.height = v.h / 5; test.scale(0.2, 0.2); test.fill(new Path2D(land.woods.map(area).join('')));
  const wood = test.getImageData(0, 0, test.canvas.width, test.canvas.height).data, wooded = wood.filter((a, i) => i % 4 === 3 && a > 127).length > wood.length / 4 * 0.25;
  let svg = `<rect width="${v.w}" height="${v.h}" fill="#F6F8FC"/>
${wooded ? `<path d="${land.woods.map(area).join('')}" fill="#D3E4DA" fill-rule="nonzero"/>` : ''}
<image href="${shade.toDataURL()}" width="${v.w}" height="${v.h}"/>
<path d="${land.water.map(area).join('')}" fill="#9CC7EE" fill-rule="evenodd"/>
<g fill="none" stroke-linecap="round" stroke-linejoin="round">${lines(land.streams.filter((x) => !x.big).map((x) => x.line), 'stroke="#9CC7EE" stroke-width="1"')}${lines(land.streams.filter((x) => x.big).map((x) => x.line), 'stroke="#8DBCE8" stroke-width="2.4"')}
${lines(small, 'stroke="#B4BDCE" stroke-width="2.6"')}${lines(small, 'stroke="#fff" stroke-width="1.6"')}${lines(big, 'stroke="#B99A55" stroke-width="4.4"')}${lines(big, 'stroke="#FFE7AE" stroke-width="3"')}${lines(land.borders || [], 'stroke="#fff" stroke-width="2.4" stroke-opacity=".7"')}${lines(land.borders || [], 'stroke="#8391B3" stroke-width="1"')}${lines(land.rails, 'stroke="#6B7489" stroke-width="1.4" stroke-dasharray="5 3"')}</g>
<path d="${land.houses.map((x) => path(x, true)).join('')}" fill="#A9B1C4"/>
<g fill="none" stroke-linecap="round" stroke-linejoin="round">${lines(ski.slopes.map((x) => x.line), `stroke="#fff" stroke-width="${wide[0]}"`)}${order.map((c) => lines(of(c), `stroke="${COLOUR[c]}" stroke-width="${wide[1]}"`)).join('')}
${lines(ski.lifts.map((x) => x.line), `stroke="#fff" stroke-width="${wide[2]}"`)}${lines(ski.lifts.map((x) => x.line), `stroke="#051840" stroke-width="${wide[3]}"`)}</g>
${ski.lifts.flatMap((l) => [l.line[0], l.line.at(-1)]).map((p) => { const [x, y] = px(p); return `<circle cx="${x.toFixed(1)}" cy="${y.toFixed(1)}" r="${wide[4]}" fill="#fff" stroke="#051840" stroke-width="${wide[3]}"/>`; }).join('')}`;

  const show = async () => {
    document.body.innerHTML = `<svg xmlns="http://www.w3.org/2000/svg" width="${v.w}" height="${v.h}" viewBox="0 0 ${v.w} ${v.h}" font-family="Manrope, sans-serif" style="display:block">${svg}</svg>`;
    await document.querySelector('image')?.decode?.();
  };
  if (bare) { await show(); return []; }

  // ---------- names: the important ones first, and only where there's room ----------
  const pen = document.createElement('canvas').getContext('2d'), taken = [[0, v.h - 38, v.w * 0.24 + 20, v.h]], shown = []; // the scale's corner is taken
  const free = (b) => b[0] >= 6 && b[1] >= 6 && b[2] <= v.w - 6 && b[3] <= v.h - 6 && taken.every((o) => b[2] + 3 < o[0] || b[0] - 3 > o[2] || b[3] + 2 < o[1] || b[1] - 2 > o[3]);
  const skiing = [...ski.slopes, ...ski.lifts].flatMap((x) => { const p = x.line.map(px); return p.flatMap((q, i) => { if (!i) return [q]; const o = p[i - 1], n = Math.ceil(Math.hypot(q[0] - o[0], q[1] - o[1]) / 6); return Array.from({ length: n }, (_, k) => [o[0] + ((q[0] - o[0]) * (k + 1)) / n, o[1] + ((q[1] - o[1]) * (k + 1)) / n]); }); });
  const dots = ([x, y, a, b]) => (a === undefined ? [] : Array.from({ length: 25 }, (_, i) => [x + ((a - x) * i) / 24, y + ((b - y) * i) / 24]));
  const put = (text, font, spots, draw, pad = [0, 0], off = false) => {
    pen.font = font;
    const w = pen.measureText(text).width + pad[0] * 2, hh = parseInt(font.match(/(\d+)px/)[1], 10) + pad[1] * 2;
    for (const spot of spots) { const [x, y] = spot, own = dots(spot), b = [x - w / 2, y - hh / 2, x + w / 2, y + hh / 2]; if (!free(b) || (off && skiing.some(([p, q]) => p > b[0] - 2 && p < b[2] + 2 && q > b[1] - 2 && q < b[3] + 2)) || own.some(([p, q]) => taken.some((o) => p > o[0] - 2 && p < o[2] + 2 && q > o[1] - 2 && q < o[3] + 2))) continue; taken.push(b); skiing.push(...own); shown.push(text); svg += draw(x, y, w, hh); return true; }
    return false;
  };
  const along = (line, parts) => {
    const p = line.map(px), d = p.map((q, i) => (i ? Math.hypot(q[0] - p[i - 1][0], q[1] - p[i - 1][1]) : 0)), all = d.reduce((a, b) => a + b, 0);
    return parts.map((f) => { let left = all * f; for (let i = 1; i < p.length; i++) { if (left <= d[i] && d[i]) { const t = left / d[i]; return [p[i - 1][0] + (p[i][0] - p[i - 1][0]) * t, p[i - 1][1] + (p[i][1] - p[i - 1][1]) * t]; } left -= d[i]; } return p.at(-1); });
  };
  const halo = (size, weight, fill) => (text) => (x, y) => `<text x="${x.toFixed(1)}" y="${(y + size * 0.36).toFixed(1)}" text-anchor="middle" font-size="${size}" font-weight="${weight}" fill="${fill}" stroke="#fff" stroke-width="3.4" stroke-linejoin="round" paint-order="stroke">${esc(text)}</text>`;
  const beside = (p) => { const [x, y] = px(p.at); return skiing.some(([a, b]) => Math.hypot(a - x, b - y) < 60); };
  const rank = { city: 0, town: 1, village: 2, suburb: 3, hamlet: 4 };
  const places = land.places.sort((a, b) => rank[a.kind] - rank[b.kind]), main = places.filter((p) => rank[p.kind] < 3 && (!far || beside(p)));
  const town = (p, size) => { const [x, y] = px(p.at), wide = p.name.length * size * 0.31 + 10, c = Math.max(wide, Math.min(v.w - wide, x)); put(p.name, `800 ${size}px Manrope`, [[x, y], [x, y - 16], [x, y + 16], [x - 30, y], [x + 30, y], [x - 45, y - 14], [x + 45, y - 14], [x - 45, y + 14], [x + 45, y + 14], [c, y - 24], [c, y + 24], [c, y - 40], [c, y + 40]], halo(size, 800, '#051840')(p.name), [0, 0], true); };
  for (const p of main) town(p, rank[p.kind] < 2 ? 15 : 14);
  const pill = (text, size, fill, ink, edge) => (x, y, w, hh) => `<rect x="${(x - w / 2).toFixed(1)}" y="${(y - hh / 2).toFixed(1)}" width="${w.toFixed(1)}" height="${hh}" rx="${hh / 2}" fill="${fill}" stroke="${edge}" stroke-width="1.2"/><text x="${x.toFixed(1)}" y="${(y + size * 0.36).toFixed(1)}" text-anchor="middle" font-size="${size}" font-weight="700" fill="${ink}">${esc(text)}</text>`;
  const short = (t) => (t.length > 24 ? `${t.slice(0, 23).trim()}…` : t);
  // A slope in many pieces is named once, on its longest piece.
  const once = (list) => { const m = new Map(); for (const x of list) if (x.name) { const o = m.get(x.name); if (!o) m.set(x.name, { ...x, all: x.m }); else { o.all += x.m; if (x.m > o.m) Object.assign(o, x, { all: o.all }); } } return [...m.values()].sort((a, b) => b.all - a.all); };
  const parts = [0.5, 0.4, 0.6, 0.3, 0.7, 0.2, 0.8], most = v.w > 500 ? 14 : 8;
  const near = (list) => list.flatMap(([x, y]) => [[x, y], [x, y - 14], [x, y + 14]]);
  // Beside the slopes, with a line to the one it names.
  const pointed = (x, size, fill, ink, edge, line) => {
    const t = short(x.name), spots = along(x.line, parts).flatMap(([a, b]) => [24, 36, 50, 66].flatMap((d) => [[0, -d], [0, d], [-d - 30, 0], [d + 30, 0], [-d - 20, -d * 0.7], [d + 20, -d * 0.7], [-d - 20, d * 0.7], [d + 20, d * 0.7]].map(([p, q]) => [a + p, b + q, a, b])));
    const from = new Map(spots.map(([p, q, a, b]) => [`${p} ${q}`, [a, b]])), draw = pill(t, size, fill, ink, edge);
    put(t, `700 ${size}px Manrope`, spots.sort((p, q) => Math.hypot(p[0] - p[2], p[1] - p[3]) - Math.hypot(q[0] - q[2], q[1] - q[3])), (p, q, w, hh) => { const [a, b] = from.get(`${p} ${q}`); return `<path d="M${a.toFixed(1)} ${b.toFixed(1)}L${p.toFixed(1)} ${q.toFixed(1)}" stroke="#fff" stroke-width="3"/><path d="M${a.toFixed(1)} ${b.toFixed(1)}L${p.toFixed(1)} ${q.toFixed(1)}" stroke="${line}" stroke-width="1.3"/>${draw(p, q, w, hh)}`; }, [6, 3], true);
  };
  if (far) {
    once(ski.slopes).slice(0, v.w > 500 ? 7 : 4).forEach((x) => pointed(x, 11, COLOUR[x.colour], '#fff', '#fff', COLOUR[x.colour]));
    once(ski.lifts).slice(0, v.w > 500 ? 5 : 2).forEach((x) => pointed(x, 10, '#fff', '#051840', '#051840', '#051840'));
  } else {
    once(ski.slopes).slice(0, most).forEach((x) => { const t = short(x.name); put(t, '700 11px Manrope', near(along(x.line, parts)), pill(t, 11, COLOUR[x.colour], '#fff', '#fff'), [6, 3]); });
    once(ski.lifts).slice(0, most).forEach((x) => { const t = short(x.name); put(t, '700 10px Manrope', near(along(x.line, parts)), pill(t, 10, '#fff', '#051840', '#051840'), [6, 3]); });
  }
  for (const p of land.peaks.filter((x) => x.m).sort((a, b) => b.m - a.m).slice(0, v.w > 500 ? 8 : 4)) { const [x, y] = px(p.at), t = `▲ ${p.name} ${p.m} m`; put(t, '700 11px Manrope', [[x, y], [x, y - 12], [x, y + 12], [x + 50, y], [x - 50, y]], halo(11, 700, '#5A4632')(t), [0, 0], true); }
  if (!far) for (const p of places.filter((x) => !main.includes(x))) town(p, 11);

  // How far is that?
  const per = (40075017 * Math.cos(lat)) / v.z, step = [100, 200, 500, 1000, 2000, 5000].findLast((m) => m / per < v.w * 0.22) || 100, bar = step / per;
  svg += `<g transform="translate(14 ${v.h - 14})"><path d="M0 -6V0H${bar.toFixed(1)}V-6" fill="none" stroke="#fff" stroke-width="4.5"/><path d="M0 -6V0H${bar.toFixed(1)}V-6" fill="none" stroke="#051840" stroke-width="1.8"/><text x="${(bar / 2).toFixed(1)}" y="-6" text-anchor="middle" font-size="11" font-weight="700" fill="#051840" stroke="#fff" stroke-width="3" paint-order="stroke">${step < 1000 ? `${step} m` : `${step / 1000} km`}</text></g>`;
  await show();
  return shown;
}

export async function draw(ski, slug, given) {
  let box = focus(ski);
  const w = box[2] - box[0], h = box[3] - box[1], room = Math.max(w, h * 1.6) * 0.6;
  const land = given?.land || await around([box[0] - room, box[1] - room, box[2] + room, box[3] + room]);
  // The village at the foot of the slopes belongs in the picture, when it's this close.
  for (const e of land) if (/^(city|town|village)$/.test(e.tags?.place)) {
    const more = join(box, boxOf([[[x01(e.lon), y01(e.lat)]]]));
    if (Math.max(more[2] - more[0], (more[3] - more[1]) * 1.6) < Math.max(w, h * 1.6) * 1.2) box = more;
  }
  const views = Object.fromEntries(Object.entries(SIZES).map(([k, size]) => [k, view(box, size)]));
  const edges = Object.values(views).map((v) => [v.x, v.y, v.x + v.w / v.z, v.y + v.h / v.z]).reduce(join);
  const relief = await heights(edges, views.wide.z * 1.5);
  const font = (w) => `@font-face{font-family:Manrope;font-weight:${w.weight};src:url(data:font/woff2;base64,${readFileSync(new URL(`../../site/assets/${w.file}`, import.meta.url)).toString('base64')})}`;
  const chrome = await browser(), dir = new URL('../../articles/maps/', import.meta.url);
  mkdirSync(dir, { recursive: true });
  try {
    for (const [k, v] of Object.entries(views)) {
      const page = await chrome.newPage({ viewport: { width: v.w, height: v.h }, deviceScaleFactor: 2 });
      await page.setContent(`<style>${font({ weight: 700, file: 'manrope-bold.woff2' })}${font({ weight: 800, file: 'manrope-extrabold.woff2' })}body{margin:0;font:700 12px Manrope}</style><b style="font-weight:800">.</b>.`);
      const names = await page.evaluate(paint, { v, ski, land: sorted(land), relief });
      writeFileSync(new URL(`${slug}-${k}.jpg`, dir), await page.screenshot({ type: 'jpeg', quality: 82 }));
      console.log(`${slug}-${k}.jpg shows: ${names.join(', ')}`);
      await page.close();
    }
  } finally { await chrome.close(); }
  return { land, relief };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const [id, slug, keep] = process.argv.slice(2), area = catalog().find((a) => a.id === id);
  if (!area || !/^[a-z0-9-]{3,80}$/.test(slug || '')) throw new Error('an area id and a slug, please');
  const ski = drawn(await loadMap(id), area), got = await draw(ski, slug);
  if (keep) writeFileSync(keep, JSON.stringify({ ski, ...got }));
}
