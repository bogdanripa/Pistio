// Where an area's weather is taken: the median point and the real stations. No database, no network.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import zlib from 'node:zlib';
import { areaPoints, createTerrain, findArea, readPng } from '../areapoints.js';
import { catalogBox } from '../overpass.js';

/** A mountainside: 1,000 m at latitude 45, 100 m higher every 0.01° north. */
const hill = async (pts) => pts.map((p) => 1000 + (p.lat - 45) * 10000);
let id = 0;
function way(tags, coords, eles = []) {
  const nodes = coords.map(([lat, lon], i) => ({ type: 'node', id: ++id, lat, lon, tags: eles[i] ? { ele: eles[i] } : undefined }));
  return [...nodes, { type: 'way', id: ++id, nodes: nodes.map((n) => n.id), tags }];
}
const slope = (...c) => way({ 'piste:type': 'downhill' }, c);
const lift = (...c) => way({ aerialway: 'chair_lift' }, c);

test('the median point is on a slope of the bigger sector, not in the gap between the two', async () => {
  const p = await areaPoints([
    ...slope([45.10, 25.00], [45.08, 25.00]), ...slope([45.10, 25.01], [45.08, 25.01]), ...lift([45.08, 25.005], [45.10, 25.005]),
    ...slope([45.10, 25.10], [45.09, 25.10]),
  ], null, hill);
  assert.ok(p.mid.lon <= 25.01, JSON.stringify(p.mid));
  assert.ok(Math.abs(p.mid.alt - 1900) <= 60, JSON.stringify(p.mid));
  assert.equal(p.top.alt, 2000); assert.equal(p.base.alt, 1800);
});

test('two sides of a valley: the middle is up on a slope, at the median height', async () => {
  // Height goes up with the distance from longitude 25.05, the valley floor at 1,000 m.
  const valley = async (pts) => pts.map((p) => 1000 + Math.abs(p.lon - 25.05) * 30000);
  const p = await areaPoints([...slope([45, 25.00], [45, 25.05]), ...slope([45, 25.05], [45, 25.10])], null, valley);
  assert.ok(Math.abs(p.mid.alt - 1750) <= 60, JSON.stringify(p.mid));
});

test('goods lifts, zip lines, disused lifts and a neighbour over the edge are not the top', async () => {
  const el = [...slope([45.05, 25], [45.02, 25]), ...lift([45.02, 25], [45.05, 25]),
    ...way({ aerialway: 'goods' }, [[45.02, 25], [45.09, 25]]), ...way({ aerialway: 'chair_lift', disused: 'yes' }, [[45.02, 25], [45.08, 25]]),
    ...lift([45.065, 25], [45.07, 25])];
  assert.equal((await areaPoints(el, [45.01, 24.99, 45.06, 25.01], hill)).top.alt, 1500);
  assert.equal(await areaPoints([{ type: 'node', id: 1, lat: 45, lon: 25 }], null, hill), null);
});

test('skiing above every mapped lift: the top is the highest slope, never below the middle', async () => {
  const p = await areaPoints([...slope([45.09, 25], [45.03, 25]), ...lift([45.02, 25], [45.03, 25])], null, hill);
  assert.equal(p.top.alt, 1900); assert.equal(p.base.alt, 1200); assert.ok(p.mid.alt < 1900);
});

test("a station's mapped height is used, unless it can't be true", async () => {
  const p = await areaPoints(way({ aerialway: 'gondola' }, [[45.02, 25], [45.05, 25]], ['12', '1,540 m']), null, hill);
  assert.equal(p.top.alt, 1540); assert.equal(p.base.alt, 1200);
});

test('a phone is matched to its area by id, else by the middle and radius it sends', () => {
  const small = { id: 'ska-s', box: catalogBox(45.0, 25.0, 45.02, 25.02) }; const big = { id: 'ska-b', box: catalogBox(44.95, 24.95, 45.1, 25.1) };
  assert.equal(findArea([big, small], { center: { lat: 45.01, lon: 25.01 }, r: 2600 }).id, 'ska-s');
  assert.equal(findArea([small, big], { center: { lat: 45.025, lon: 25.025 }, r: 12000 }).id, 'ska-b');
  assert.equal(findArea([big, small], { center: { lat: 45.01, lon: 25.01 }, r: 2600, top: { lat: 45.09, lon: 25 } }).id, 'ska-b');
  assert.equal(findArea([big, small], { id: 'ska-b' }).id, 'ska-b');
  assert.equal(findArea([big, small], { id: 'area-1', center: { lat: 45.01, lon: 25.01 } }), null);
  assert.equal(findArea([big, small], { center: { lat: 10, lon: 10 }, r: 2600 }), null);
});

/** A PNG whose rows use every filter type in turn. */
function png(width, rgb) {
  const row = width * 3, out = [];
  for (let y = 0; y < rgb.length / row; y++) {
    const f = y % 5; out.push(f);
    for (let x = 0; x < row; x++) {
      const at = y * row + x, l = x >= 3 ? rgb[at - 3] : 0, u = y ? rgb[at - row] : 0, c = x >= 3 && y ? rgb[at - row - 3] : 0;
      const p = l + u - c; const near = [l, u, c].sort((a, b) => Math.abs(p - a) - Math.abs(p - b))[0];
      out.push((rgb[at] - [0, l, u, (l + u) >> 1, near][f]) & 255);
    }
  }
  const chunk = (type, data) => { const n = Buffer.alloc(4); n.writeUInt32BE(data.length); return Buffer.concat([n, Buffer.from(type), data, Buffer.alloc(4)]); };
  const head = Buffer.alloc(13); head.writeUInt32BE(width, 0); head.writeUInt32BE(width, 4); head[8] = 8; head[9] = 2;
  return Buffer.concat([Buffer.alloc(8), chunk('IHDR', head), chunk('IDAT', zlib.deflateSync(Buffer.from(out))), chunk('IEND', Buffer.alloc(0))]);
}

test("heights are taken between the pixels around a point, not from the nearest", async () => {
  const rgb = Buffer.concat(Array.from({ length: 4 }, () => Buffer.concat([0, 40, 80, 120].map((h) => Buffer.from([128, h, 0])))));
  const at = createTerrain(async () => ({ ok: true, arrayBuffer: async () => png(4, rgb) }));
  const lon = (px) => ((2048 + px / 4) / 4096) * 360 - 180;
  assert.deepEqual((await at([0.5, 1, 1.5, 2.25, 3.9].map((px) => ({ lat: 45, lon: lon(px) })))).map(Math.round), [0, 20, 40, 70, 120]);
});

test('terrain tiles are decoded, and one tile serves all the points on it', async () => {
  const rgb = Buffer.from(Array.from({ length: 16 * 16 * 3 }, (_, i) => (i * 37 + (i >> 4) * 11) & 255));
  assert.deepEqual(readPng(png(16, rgb)).rgb, rgb);
  const flat = png(4, Buffer.concat(Array.from({ length: 16 }, () => Buffer.from([135, 208, 128])))); // 135*256+208+0.5-32768
  const asked = [];
  const at = createTerrain(async (u) => { asked.push(String(u)); return { ok: true, arrayBuffer: async () => flat }; });
  assert.deepEqual(await at([{ lat: 45.3587, lon: 25.4928 }, { lat: 45.359, lon: 25.493 }]), [2000.5, 2000.5]);
  assert.equal(asked.length, 1); assert.match(asked[0], /terrarium\/12\/2338\/\d+\.png$/);
  await assert.rejects(createTerrain(async () => ({ ok: false, status: 503 }))([{ lat: 1, lon: 1 }]), /503/);
});
