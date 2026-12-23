// Writes shared/catalog/countries.tsv: which country a point is in, offline (shared/…/events/Countries.kt reads it).
// Source: Natural Earth 1:50m countries (public domain) as packed by the npm package world-atlas.
//   cd tools/countries && npm install --no-save world-atlas@2 topojson-client@3 i18n-iso-countries@7 && node build.mjs
//
// One line per country: its ISO 3166-1 alpha-2 code, then one field per outline (holes too: a point is inside when it's in
// an odd number of outlines): "south,west,north,east encoded-polyline", the numbers in 1/1000 degree, the line in
// Google's polyline format at 4 decimals. Shared borders are simplified once, so neighbours never overlap or leave gaps.
import { readFileSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { feature } from 'topojson-client';

const require = createRequire(import.meta.url);
const iso = require('i18n-iso-countries');
const topo = JSON.parse(readFileSync(require.resolve('world-atlas/countries-50m.json')));
const out = new URL('../../shared/catalog/countries.tsv', import.meta.url);

/** How far a simplified line may be from the original: under what the app allows for (Countries.BORDER_M). Coasts, with nobody on the other side, need less. */
const BORDER_M = 500;
const COAST_M = 2000;
/** Without an ISO number in Natural Earth. Areas nobody agrees on aren't given to anyone. */
const BY_NAME = { Kosovo: 'XK', 'N. Cyprus': 'CY', Somaliland: 'SO' };

const { scale: [sx, sy], translate: [tx, ty] } = topo.transform;
const uses = new Map();
for (const g of topo.objects.countries.geometries) {
  for (const i of g.arcs.flat(Infinity)) { const a = i < 0 ? ~i : i; uses.set(a, (uses.get(a) || 0) + 1); }
}
topo.arcs = topo.arcs.map((arc, i) => {
  let x = 0; let y = 0;
  return simplify(arc.map(([dx, dy]) => [(x += dx) * sx + tx, (y += dy) * sy + ty]), uses.get(i) > 1 ? BORDER_M : COAST_M);
});
delete topo.transform;

function simplify(points, tolerance) {
  const keep = new Uint8Array(points.length); keep[0] = keep[points.length - 1] = 1;
  const closed = points[0][0] === points.at(-1)[0] && points[0][1] === points.at(-1)[1];
  const stack = [[0, points.length - 1]];
  while (stack.length) {
    const [a, b] = stack.pop(); let far = -1; let at = -1;
    for (let i = a + 1; i < b; i++) { const d = fromLine(points[i], points[a], points[b]); if (d > far) { far = d; at = i; } }
    if (at > 0 && (far > tolerance || (closed && a === 0 && b === points.length - 1))) { keep[at] = 1; stack.push([a, at], [at, b]); }
  }
  return points.filter((_, i) => keep[i]);
}

function fromLine(p, a, b) {
  const k = Math.cos((p[1] * Math.PI) / 180) * 111320; const m = 110574;
  const bx = (b[0] - a[0]) * k; const by = (b[1] - a[1]) * m; const px = (p[0] - a[0]) * k; const py = (p[1] - a[1]) * m;
  const l = bx * bx + by * by; const t = l ? Math.max(0, Math.min(1, (px * bx + py * by) / l)) : 0;
  return Math.hypot(px - t * bx, py - t * by);
}

function polyline(ring) {
  let s = ''; let la = 0; let lo = 0;
  const put = (v) => { let n = v < 0 ? ~(v << 1) : v << 1; while (n >= 0x20) { s += String.fromCharCode((0x20 | (n & 0x1f)) + 63); n >>= 5; } s += String.fromCharCode(n + 63); };
  for (const [lon, lat] of ring) { const a = Math.round(lat * 1e4); const o = Math.round(lon * 1e4); put(a - la); put(o - lo); la = a; lo = o; }
  return s;
}

const countries = new Map();
for (const f of feature(topo, topo.objects.countries).features) {
  const code = (f.id && iso.numericToAlpha2(f.id)) || BY_NAME[f.properties.name];
  if (!code) { console.error('left out:', f.properties.name, f.id ?? ''); continue; }
  const rings = f.geometry.type === 'Polygon' ? f.geometry.coordinates : f.geometry.coordinates.flat();
  const fields = rings.filter((r) => r.length >= 4).map((r) => {
    const lat = r.map((p) => p[1]); const lon = r.map((p) => p[0]);
    const box = [Math.floor(Math.min(...lat) * 1e3), Math.floor(Math.min(...lon) * 1e3), Math.ceil(Math.max(...lat) * 1e3), Math.ceil(Math.max(...lon) * 1e3)];
    return `${box.join(',')} ${polyline(r)}`;
  });
  countries.set(code, [...(countries.get(code) || []), ...fields]);
}
const text = [...countries].sort(([a], [b]) => (a < b ? -1 : 1)).map(([c, f]) => [c, ...f].join('\t')).join('\n') + '\n';
writeFileSync(out, text);
console.log(`${countries.size} countries, ${(text.length / 1024).toFixed(0)} KB`);
