// Runs against a real Postgres (TEST_DATABASE_URL); the bucket and the map servers are in-process stand-ins.
import { test, before, after, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import zlib from 'node:zlib';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createOverpass, mapQuery, queryKey } from '../overpass.js';
import { withPlaces } from '../extraplaces.js';
import { createMaps, createMapStore, fileKey, mapAreas, tidy, wideEnough, withHeights } from '../maps.js';

let pool, server, base, maps, overpass;
const objects = new Map(), headers = new Map(), asked = [];
let answer = () => osm(3);
let r2Down = false, noTerrain = false;
const quiet = { log() {}, error() {} };
const store = {
  async put(k, bytes, h) { if (r2Down) throw new Error('r2 PUT 500'); objects.set(k, Buffer.from(bytes)); headers.set(k, h); },
  async get(k) { if (r2Down) throw new Error('r2 GET 500'); return objects.get(k) ?? null; },
};
const areas = [{ id: 'ska-a', box: [45, 25, 45.1, 25.1] }, { id: 'ska-b', box: [46, 25, 46.1, 25.1] }];
const osm = (ways, at = '2026-12-22') => JSON.stringify({ osm3s: { timestamp_osm_base: at }, elements: [
  ...Array.from({ length: ways }, (_, i) => ({ type: 'way', id: i + 1, nodes: [1], tags: { 'piste:type': 'downhill' } })), { type: 'node', id: 1, lat: 45, lon: 25 }] });
const now = () => Date.now() / 1000;
const run = () => maps.run({ sleep: async () => {} });
const file = (id) => JSON.parse(zlib.gunzipSync(objects.get(fileKey(id))));
const cache = (query, body) => pool.query('INSERT INTO overpass_cache (key, query, body, fetched_at) VALUES ($1, $2, $3, $4)', [queryKey(query), query, body, now()]);
const post = (bbox) => fetch(`${base}/api/area`, { method: 'POST', body: JSON.stringify({ id: 'x', bbox }) });

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  const fetchImpl = async (_u, o) => { const q = new URLSearchParams(o.body).get('data'); asked.push(q); return { ok: true, status: 200, text: async () => answer(q) }; };
  overpass = createOverpass({ pool, fetchImpl, log: quiet });
  maps = createMaps({ pool, overpass, store, areas, heightsAt: async (pts) => { if (noTerrain) throw new Error('terrain 503'); return pts.map((p) => 1000 + (p.lat - 45) * 10000); }, log: quiet });
  server = http.createServer(createApp({ pool, overpass, maps, verify: async () => ({}), env: {} }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });
beforeEach(async () => { objects.clear(); headers.clear(); asked.length = 0; r2Down = noTerrain = false; answer = () => osm(3); await pool.query('TRUNCATE map_files, area_points, overpass_cache, logs'); });

test('every area gets a gzipped file with the licence; a second run fetches nothing', async () => {
  assert.deepEqual(await run(), { moved: 0, fetched: 2, failed: 0 });
  assert.deepEqual([...objects.keys()].sort(), ['v1/ska-a.json', 'v1/ska-b.json']);
  assert.equal(headers.get('v1/ska-a.json')['content-encoding'], 'gzip');
  assert.match(file('ska-a').copyright, /OpenStreetMap contributors, ODbL/);
  assert.match(asked[0], /"natural"/);
  assert.deepEqual(await run(), { moved: 0, fetched: 0, failed: 0 });
});

test("a map someone will want is fetched ahead of its turn, once; one that's there is only kept fresh", async () => {
  const [s, w, n, e] = areas.find((a) => a.id === 'ska-a').box; const spot = { lat: (s + n) / 2, lon: (w + e) / 2 };
  assert.equal(await maps.prepare(spot), 'ska-a'); await maps.prepare(spot);
  for (let i = 0; i < 100 && !objects.size; i++) await new Promise((r) => setTimeout(r, 20));
  await maps.prepare(spot); assert.deepEqual([...objects.keys()], ['v1/ska-a.json']); assert.equal(asked.length, 1);
  assert.equal(await maps.prepare({ lat: 0, lon: 0 }), null);
});

test('the same map gives the same bytes, whatever time the map server says it is', () => {
  assert.equal(tidy(osm(3, 'monday')).text, tidy(osm(3, 'tuesday')).text);
});

test('maps already in the database move over at once and leave it; those without peaks are fetched again next', async () => {
  await cache(mapQuery(areas[0].box, { peaks: false }), osm(5));
  await cache(mapQuery([10, 10, 10.1, 10.1]), osm(1));
  assert.deepEqual(await run(), { moved: 1, fetched: 1, failed: 0 });
  assert.equal((await pool.query('SELECT 1 FROM overpass_cache')).rowCount, 1, 'only the area outside the catalog stays');
  assert.deepEqual((await maps.due()).map((a) => a.id), ['ska-a']);
});

test('maps from before towns were asked for are fetched again, but only where towns can be far apart', async () => {
  await run();
  assert.match(asked[0], /node\["place"/);
  await pool.query('UPDATE map_files SET towns = false');
  assert.deepEqual((await maps.due()).map((a) => a.id), ['ska-a', 'ska-b']);
  await run();
  assert.deepEqual(await maps.due(), []);
  // The two areas are about 11 x 8 km; a small resort's box is a kilometre of margin on each side and little else.
  assert.ok(wideEnough(areas[0].box));
  assert.ok(!wideEnough([45, 25, 45.02, 25.02]));
});

test('the biggest areas get what they miss first, whether that is a file or its towns', async () => {
  const big = { id: 'ska-big', name: 'Big', box: [45, 6, 45.3, 6.4] };
  await run();
  await pool.query('UPDATE map_files SET towns = false');
  const m = createMaps({ pool, store: { put: async () => {} }, overpass: {}, areas: [areas[0], big, areas[1]] });
  assert.deepEqual((await m.due()).map((a) => a.id), ['ska-big', 'ska-a', 'ska-b']);
});

test('a town keeps only the names the phones show', () => {
  const body = JSON.parse(osm(1));
  body.elements.push({ type: 'node', id: 9, lat: 45, lon: 25, tags: { place: 'village', name: 'Arabba', 'name:en': 'Arabba', 'name:ru': 'Арабба', population: '300', ele: '1602' } });
  assert.deepEqual(JSON.parse(tidy(JSON.stringify(body)).text).elements.at(-1).tags, { place: 'village', name: 'Arabba', 'name:en': 'Arabba', population: '300' });
});

test('opened areas are refreshed weekly, others monthly', async () => {
  await run();
  await pool.query('UPDATE map_files SET fetched_at = $1', [now() - 8 * 86400]);
  assert.deepEqual(await maps.due(), []);
  await pool.query(`INSERT INTO logs (ts, device_id, platform, level, category, event, data) VALUES (now(), 'd', 'ios', 'info', 'area', 'load', '{"id":"ska-b"}')`);
  assert.deepEqual((await maps.due()).map((a) => a.id), ['ska-b']);
  await pool.query('UPDATE map_files SET fetched_at = $1', [now() - 31 * 86400]);
  assert.deepEqual((await maps.due()).map((a) => a.id), ['ska-b', 'ska-a']);
});

test('a map that suddenly lost most slopes is only believed the second time; an empty one never', async () => {
  answer = () => osm(10);
  await run();
  const old = () => pool.query('UPDATE map_files SET fetched_at = 0');
  await old(); answer = () => osm(2);
  assert.equal((await run()).fetched, 0);
  assert.equal(file('ska-a').elements.length, 11);
  assert.equal((await run()).fetched, 2);
  assert.equal(file('ska-a').elements.length, 3);
  await old(); answer = () => osm(0);
  assert.equal((await run()).failed, 2);
  assert.equal(file('ska-a').elements.length, 3);
});

test('older apps still get catalog areas from this server, and anything else as before', async () => {
  await run();
  asked.length = 0;
  const r = await post(areas[0].box.map((x) => x + 1e-12));
  assert.equal(r.headers.get('x-pistio-cache'), 'file');
  assert.equal((await r.json()).elements.length, 4);
  assert.equal(asked.length, 0);
  assert.ok((await pool.query("SELECT opened_at FROM map_files WHERE id = 'ska-a'")).rows[0].opened_at);
  assert.equal((await post([10, 10, 10.1, 10.1])).headers.get('x-pistio-cache'), 'miss');
  // The bucket is down: straight from the map servers.
  r2Down = true;
  assert.equal((await post(areas[0].box)).headers.get('x-pistio-cache'), 'miss');
});

test('an answer cached before peaks were asked for is served at once', async () => {
  const box = [10, 10, 10.1, 10.1];
  await cache(mapQuery(box, { peaks: false }), osm(7));
  const r = await post(box);
  assert.equal(r.headers.get('x-pistio-cache'), 'stale');
  assert.equal((await r.json()).elements.length, 8);
  // The new one is fetched in the background: wait for it, or it lands in the next test's empty cache.
  const fresh = async () => (await pool.query('SELECT 1 FROM overpass_cache WHERE key = $1', [queryKey(mapQuery(box))])).rowCount;
  for (let i = 0; i < 100 && !(await fresh()); i++) await new Promise((r) => setTimeout(r, 20));
  assert.equal(await fresh(), 1);
});

test('with the bucket down nothing is noted as published and nothing leaves the database', async () => {
  await cache(mapQuery(areas[0].box), osm(5));
  r2Down = true;
  assert.deepEqual(await run(), { moved: 0, fetched: 0, failed: 2 });
  assert.equal((await pool.query('SELECT 1 FROM map_files')).rowCount, 0);
  assert.equal((await pool.query('SELECT 1 FROM overpass_cache')).rowCount, 1);
});

test('the maps bucket is never the backups bucket; the presets come first', () => {
  const env = { R2_ENDPOINT: 'https://r2', R2_BUCKET: 'private', R2_ACCESS_KEY_ID: 'k', R2_SECRET_ACCESS_KEY: 's' };
  assert.equal(createMapStore(env), null);
  assert.equal(createMapStore({ ...env, R2_MAPS_BUCKET: 'private' }), null);
  assert.ok(createMapStore({ ...env, R2_MAPS_BUCKET: 'public' }));
  assert.deepEqual(mapAreas('h\n').map((a) => a.id), ['madonna-di-campiglio', 'poiana-brasov']);
});

const way = (id, tags) => ({ type: 'way', id, nodes: [1], tags });
const mixed = JSON.stringify({ elements: [{ type: 'node', id: 1, lat: 45, lon: 25 },
  way(1, { 'piste:type': 'downhill' }), way(2, { 'piste:type': 'downhill', 'piste:status': 'closed' }), way(3, { aerialway: 'chair_lift' }),
  way(4, { 'piste:type': 'downhill', highway: 'track', abandoned: 'yes' }), way(5, { 'piste:type': 'downhill', 'piste:abandoned': 'no' }),
  way(11, { aerialway: 'chair_lift', abandoned: 'yes' }), way(12, { aerialway: 'platter', disused: 'yes' }), way(13, { 'piste:type': 'downhill', abandoned: 'yes' }),
  way(14, { 'piste:type': 'downhill', 'piste:abandoned': 'yes' }), way(1469811660, { aerialway: 'drag_lift', name: 'Teleschi Sorica Sud' }), way(239038569, { 'piste:type': 'downhill', name: 'Pârtia Nouă' })] });
const wayIds = (map) => map.elements.filter((e) => e.type === 'way').map((e) => e.id);

test("slopes and lifts closed for good aren't published; closed for now, or an old road under a slope, are", async () => {
  answer = () => mixed;
  await run();
  assert.deepEqual(wayIds(file('ska-a')), [1, 2, 3, 4, 5]);
  assert.equal((await pool.query("SELECT ways FROM map_files WHERE id = 'ska-a'")).rows[0].ways, 5);
});

test('files published before the rules lose them without a fetch; the others keep their bytes', async () => {
  await run();
  const b = objects.get(fileKey('ska-b')), { elements } = JSON.parse(mixed);
  objects.set(fileKey('ska-a'), zlib.gzipSync(JSON.stringify({ copyright: file('ska-b').copyright, elements })));
  await pool.query('UPDATE map_files SET closed_rules = 0'); asked.length = 0;
  assert.equal(await maps.dropClosed({ sleep: async () => {} }), 1);
  assert.deepEqual(wayIds(file('ska-a')), [1, 2, 3, 4, 5]);
  assert.equal(objects.get(fileKey('ska-b')), b);
  assert.equal(asked.length, 0);
  assert.equal(await maps.dropClosed({ sleep: async () => {} }), 0, 'nothing left to do');
});

/** A real little area: a slope from 45.05 down to 45.03 and its lift. */
const hill = () => JSON.stringify({ elements: [{ type: 'node', id: 1, lat: 45.05, lon: 25.05 }, { type: 'node', id: 2, lat: 45.03, lon: 25.05 },
  { type: 'way', id: 3, nodes: [1, 2], tags: { 'piste:type': 'downhill' } }, { type: 'way', id: 4, nodes: [2, 1], tags: { aerialway: 'chair_lift' } }] });

test('publishing a map works out its weather points; without terrain the map still goes out and the background job fills in', async () => {
  answer = hill; noTerrain = true;
  assert.equal((await run()).fetched, 2);
  assert.equal((await pool.query('SELECT 1 FROM area_points')).rowCount, 0);
  noTerrain = false;
  assert.equal(await maps.fillPoints({ sleep: async () => {} }), 2);
  const p = await maps.points({ id: 'ska-a' });
  assert.equal(p.top.alt, 1500); assert.equal(p.base.alt, 1300); assert.ok(Math.abs(p.mid.alt - 1400) <= 55);
  assert.equal(await maps.fillPoints({ sleep: async () => {} }), 0, 'nothing left to do');
});

test('an area nobody has fetched yet is published as soon as someone asks for its weather, once', async () => {
  answer = hill;
  // Nobody waits for the map: whoever asks first gets nothing yet (a later one may already find it, on a fast disk).
  const first = await Promise.all([1, 2, 3].map(() => maps.points({ id: 'ska-b' })));
  assert.ok(first.includes(null));
  let p = null;
  for (let i = 0; i < 50 && !p; i++) { await new Promise((r) => setTimeout(r, 20)); p = (await pool.query("SELECT points FROM area_points WHERE id = 'ska-b'")).rows[0]; }
  assert.equal(p.points.top.alt, 1500); assert.equal(asked.length, 1);
});

test('every point of a slope or lift gets its height, also when the terrain could only be read later', async () => {
  const heights = () => file('ska-a').elements.filter((e) => e.type === 'node').map((e) => e.h);
  answer = hill; noTerrain = true;
  await run();
  assert.deepEqual(heights(), [undefined, undefined], 'the map goes out without');
  noTerrain = false;
  assert.equal(await maps.fillHeights({ sleep: async () => {} }), 2);
  assert.deepEqual(heights(), [1500, 1300]);
  assert.equal(await maps.fillHeights({ sleep: async () => {} }), 0, 'nothing left to do');
  await pool.query('TRUNCATE map_files, overpass_cache'); objects.clear();
  await run();
  assert.deepEqual(heights(), [1500, 1300], 'a new map has them at once');
});

test('heights are only for what people ski, ride or walk on, slope outlines from relations too', async () => {
  const text = JSON.stringify({ elements: [
    { type: 'node', id: 1, lat: 45, lon: 25 }, { type: 'node', id: 2, lat: 45.01, lon: 25 }, { type: 'node', id: 3, lat: 45.02, lon: 25, tags: { amenity: 'bar' } },
    { type: 'way', id: 4, nodes: [1], tags: { 'piste:type': 'downhill' } }, { type: 'way', id: 5, nodes: [2] },
    { type: 'relation', id: 6, members: [{ type: 'way', ref: 5 }], tags: { 'piste:type': 'downhill' } }] });
  let calls = 0;
  const at = async (pts) => { calls++; return pts.map((p) => p.lat * 10.04); };
  const out = await withHeights(text, at);
  assert.deepEqual(JSON.parse(out).elements.slice(0, 3).map((e) => e.h), [452, 452, undefined]);
  assert.equal(await withHeights(out, at), out); assert.equal(calls, 1);
});

test('our own places are added once, inside the box only, until the map has them itself or we take them off', () => {
  const place = { lat: 45.05, lon: 25.05, tags: { amenity: 'bar', name: 'Our Bar' } }, box = [45, 25, 45.1, 25.1];
  const names = (els) => els.map((e) => e.tags?.name).filter(Boolean);
  const once = withPlaces([], box, [place]);
  assert.deepEqual(names(once), ['Our Bar']); assert.deepEqual(withPlaces(once, box, [place]), once);
  assert.deepEqual(withPlaces([], [46, 25, 46.1, 25.1], [place]), []);
  assert.deepEqual(names(withPlaces([...once, { type: 'node', id: 7, tags: { name: 'our bar' } }], box, [place])), ['our bar']);
  assert.deepEqual(withPlaces(once, box, []), []);
});

test("Casa Belcin's ski rental and Restaurant Imperfect are on Sinaia's map", () => {
  const here = withPlaces([], [45.34, 25.52, 45.355, 25.54]).map((e) => [e.tags.amenity, e.tags.name]);
  assert.deepEqual(here, [['ski_rental', 'Casa Belcin - Rent and go'], ['restaurant', 'Restaurant Imperfect']]);
});

test('Lupului, which its resort opens in parts, is two ways that meet in one point, however often the file is gone through', () => {
  const nodes = [1, 468083786, 2].map((id, i) => ({ type: 'node', id, lat: 45.05 - i / 100, lon: 25.05 }));
  const way = { type: 'way', id: 208664632, nodes: [1, 468083786, 2], tags: { 'piste:type': 'downhill', name: 'Lupului' } };
  const once = tidy(JSON.stringify({ elements: [...nodes, way] }), new Set()), of = (t) => JSON.parse(t).elements.filter((e) => e.type === 'way').map((w) => [w.id, w.nodes, w.tags.name]);
  assert.deepEqual(of(once.text), [[700000208664632, [1, 468083786], 'Lupului'], [208664632, [468083786, 2], 'Lupului']]);
  assert.equal(once.ways, 2);
  assert.equal(tidy(once.text, new Set()).text, once.text);
  // OpenStreetMap moved on: no such point any more.
  assert.equal(of(tidy(JSON.stringify({ elements: [...nodes, { ...way, nodes: [1, 2] }] }), new Set()).text).length, 1);
});
