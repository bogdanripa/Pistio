// Restaurants and toilets skiers add where they stand: who decides, what gets on the published map and what's forgotten.
// Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { samePlace, withFoundPlaces } from '../foundplaces.js';
import { tidy } from '../maps.js';

const GOOGLE_WEB_CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const LAT = 45.6, LON = 25.55;
const north = (m) => LAT + m / 111_200;
let pool, server, inbox, base, dropped = [], app, mails = 0, n = 0;

before(async () => {
  inbox = http.createServer((_req, res) => { mails++; res.end(); }); await new Promise((r) => inbox.listen(0, '127.0.0.1', r));
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  const verify = async (t) => ({ id: `google:${t}`, email: `${t}@example.com`, emailVerified: true, audience: GOOGLE_WEB_CLIENT, name: t });
  const maps = { ways: async () => null, dropFrom: async (a) => { dropped.push(a); return true; }, fetchAgain: async () => true };
  app = createApp({ pool, maps, verify, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    env: { ANALYTICS_EMAIL: 'owner@example.com', WHATSAPP_NOTIFY_URL: `http://127.0.0.1:${inbox.address().port}` }, dayStartTiming: { sweepMs: 0 } });
  server = http.createServer(app); await new Promise((r) => server.listen(0, '127.0.0.1', r)); base = `http://127.0.0.1:${server.address().port}/api/`;
});
after(async () => { server.close(); inbox.close(); await pool.end(); });

const tokens = {};
async function post(who, body) {
  tokens[who] ??= (await (await fetch(`${base}session`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ idToken: who }) })).json()).token;
  const r = await fetch(`${base}problems`, { method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${tokens[who]}` },
    body: JSON.stringify({ id: `report-${++n}-abc`, kind: 'MAP_WRONG', text: 'Missing on the map', at: 1000, area: 'poiana-brasov', lat: LAT, lon: LON, client: 'test', ...body }) });
  return r.status;
}
const add = (who, id, place, metres = 0, more = {}) => post(who, { contributionId: id, place, lat: north(metres), ...more });
async function staff(body) {
  const r = await fetch(`${base}admin/found`, { method: body ? 'POST' : 'GET', headers: { 'content-type': 'application/json', origin: 'https://pistioapp.com', cookie: '__Secure-pistioStaff=owner' }, body: body && JSON.stringify(body) });
  return { status: r.status, ...(await r.json()) };
}
const reports = async () => (await pool.query('SELECT count(*)::int AS n FROM problem_reports')).rows[0].n;

test('the same place: a kind, 40 metres, and no other name', () => {
  const p = (kind, name, m = 0) => ({ kind, name, lat: north(m), lon: LON });
  assert.ok(samePlace(p('RESTAURANT', 'La Bufnița'), p('BAR', 'la bufnita', 30)));
  assert.ok(samePlace(p('RESTAURANT', 'La Bufnița'), p('RESTAURANT', null, 30)));
  assert.ok(!samePlace(p('RESTAURANT', 'La Bufnița'), p('RESTAURANT', 'Panoramic', 30)));
  assert.ok(!samePlace(p('RESTAURANT', null), p('RESTAURANT', null, 50)));
  assert.ok(!samePlace(p('RESTAURANT', null), p('TOILETS', null)));
});

test('one waits for us, once, not as a problem report; we name it and it goes on everyone’s map', async () => {
  for (const place of [{ kind: 'CASTLE' }, {}, 'x']) assert.equal(await add('ana', 'bad', place), 400);
  assert.equal(await post('ana', { contributionId: 'bad', place: { kind: 'BAR' }, lat: null }), 400);
  assert.equal(await add('ana', 'c1', { kind: 'RESTAURANT', name: 'La Bufnita' }), 200);
  assert.equal(await add('ana', 'c1', { kind: 'RESTAURANT', name: 'La Bufnita' }), 200);
  assert.deepEqual([mails, await reports()], [1, 0]);
  const { places: [p, ...more], placesOn } = await staff();
  assert.deepEqual([more.length, placesOn.length, p.name, p.kind, p.lat], [0, 0, 'La Bufnita', 'RESTAURANT', LAT]);
  assert.ok(!JSON.stringify(p).includes('google:'), 'not who');
  assert.equal((await staff({ place: 999, add: true, kind: 'BAR' })).status, 404);
  assert.equal((await staff({ place: p.id, add: true, kind: 'CASTLE' })).status, 400);
  assert.equal((await staff({ place: p.id, add: true, kind: 'RESTAURANT', name: 'La Bufnița', toilets: 'STAIRS' })).published, true);
  assert.deepEqual(dropped, ['poiana-brasov']);
  const row = (await pool.query('SELECT user_id, name, toilets, added FROM found_places')).rows;
  assert.deepEqual(row, [{ user_id: null, name: 'La Bufnița', toilets: 'STAIRS', added: true }]);
  await add('bob', 'c2', { kind: 'RESTAURANT' }, 20);
  assert.equal((await staff()).places.length, 0, 'known by now');
  assert.equal((await staff({ place: p.id, add: false })).published, true);
  assert.deepEqual((await staff()).placesOn, []);
});

test('a second skier is enough when they agree; the same one twice, a store reviewer or another name is not', async () => {
  dropped = [];
  await add('ana', 't1', { kind: 'TOILETS' });
  await add('ana', 't2', { kind: 'TOILETS' }, 5);
  await pool.query("INSERT INTO users (id, name) VALUES ('review:x', 'x')");
  await pool.query("INSERT INTO found_places (area, user_id, contribution, kind, lat, lon, at) VALUES ('poiana-brasov', 'review:x', 'rx', 'TOILETS', $1, $2, 1000)", [LAT, LON]);
  await add('ana', 't3', { kind: 'TOILETS' }, 5);
  assert.deepEqual(dropped, []);
  await add('bob', 't4', { kind: 'TOILETS', toilets: 'SLOPE_LEVEL' }, 20);
  assert.deepEqual(dropped, ['poiana-brasov']);
  let l = await staff();
  assert.deepEqual([l.places.length, l.placesOn.map((p) => [p.kind, p.toilets])], [0, [['TOILETS', 'SLOPE_LEVEL']]]);
  await add('ana', 'n1', { kind: 'BAR', name: 'Panoramic' }, 500);
  await add('bob', 'n2', { kind: 'BAR' }, 500);
  await add('cat', 'n3', { kind: 'BAR', name: 'Other' }, 500);
  l = await staff();
  assert.deepEqual([l.places.length, l.placesOn.length], [3, 1], 'names differ: we look');
  const p = l.places.find((x) => x.name === 'Panoramic');
  await staff({ place: p.id, add: true, kind: 'BAR', name: 'Panoramic' });
  l = await staff();
  assert.deepEqual([l.places.map((x) => x.name), l.placesOn.length], [['Other'], 2], 'the one without a name was the same');
});

test('taken back while it waits it is gone; after that, or by someone else, we get a report', async () => {
  await pool.query('DELETE FROM found_places');
  await add('ana', 'b1', { kind: 'TOILETS' });
  await post('bob', { contributionId: 'b1', takenBack: true });
  assert.deepEqual([(await staff()).places.length, await reports()], [1, 1]);
  await post('ana', { contributionId: 'b1', takenBack: true });
  assert.deepEqual([(await staff()).places.length, await reports()], [0, 1]);
  await post('ana', { contributionId: 'b1', takenBack: true });
  assert.equal(await reports(), 2);
});

test('it goes with the account, and after a year', async () => {
  await add('ana', 'd1', { kind: 'TOILETS' }); await add('bob', 'd2', { kind: 'BAR' }, 0, { at: 1000 });
  await fetch(`${base}me`, { method: 'DELETE', headers: { authorization: `Bearer ${tokens.ana}` } });
  assert.deepEqual((await staff()).places.map((p) => p.kind), ['BAR']);
  await app.foundPlaces.purge();
  assert.equal((await pool.query('SELECT 1 FROM found_places')).rowCount, 0);
});

test('on the published map it is a place like any other, until the map has it by itself', () => {
  const lift = [{ type: 'node', id: 1, lat: LAT, lon: LON }, { type: 'node', id: 2, lat: north(900), lon: LON }, { type: 'way', id: 10, nodes: [1, 2], tags: { aerialway: 'chair_lift' } }];
  const place = { id: 7, kind: 'RESTAURANT', name: 'La Bufnița', toilets: 'STAIRS', lat: north(10), lon: LON };
  const out = withFoundPlaces(lift, [place, { ...place, id: 8, kind: 'TOILETS', name: null, toilets: 'SLOPE_LEVEL' }]);
  assert.deepEqual(out.slice(3).map((e) => e.tags), [{ amenity: 'restaurant', name: 'La Bufnița', toilets: 'yes', 'toilets:level': '1', pistio: 'yes' }, { amenity: 'toilets', pistio: 'slope_level' }]);
  const once = tidy(JSON.stringify({ elements: lift }), new Set(), null, [], [place]);
  assert.equal(tidy(once.text, new Set(), null, [], [place]).text, once.text, 'the same file again');
  assert.deepEqual(JSON.parse(tidy(once.text, new Set(), null, [], []).text).elements, lift, 'taken off');
  const hut = { type: 'node', id: 3, lat: north(30), lon: LON, tags: { amenity: 'cafe', name: 'La Bufnita' } };
  assert.equal(withFoundPlaces([...lift, hut], [place]).length, 4);
  assert.equal(withFoundPlaces([...lift, { ...hut, tags: { amenity: 'bar', name: 'Next door' } }], [place]).length, 5);
});
