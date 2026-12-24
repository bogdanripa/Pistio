// Slopes learned from what people ski: what the server keeps, when it asks us, and how one gets on the published map.
// Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { likelySlopes, sameWay, withFound } from '../foundslopes.js';
import { tidy } from '../maps.js';

const GOOGLE_WEB_CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
/** About 1,100 m down, [east] metres from the first one. */
const way = (east = 0) => [[45.61, 25.55], [45.606, 25.553], [45.6, 25.552]].map(([lat, lon]) => [lat, +(lon + east / 77_900).toFixed(6)]);
const run = (id, user_id, day, line) => ({ id, user_id, day, line });
const date = (daysAgo) => new Date(Date.now() - daysAgo * 86400e3).toISOString().slice(0, 10);
let pool, server, inbox, base, dropped = [], app, mails = 0;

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
async function send(who, body) {
  tokens[who] ??= (await (await fetch(`${base}session`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ idToken: who }) })).json()).token;
  const r = await fetch(`${base}found-runs`, { method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${tokens[who]}` }, body: JSON.stringify(body) });
  return { status: r.status, ...(await r.json()) };
}
const post = (who, line, daysAgo = 1) => send(who, { area: 'poiana-brasov', day: date(daysAgo), runs: [{ line, drop: 210 }] });
async function staff(body) {
  const r = await fetch(`${base}admin/found`, { method: body ? 'POST' : 'GET', headers: { 'content-type': 'application/json', origin: 'https://pistioapp.com', cookie: '__Secure-pistioStaff=owner' }, body: body && JSON.stringify(body) });
  return { status: r.status, ...(await r.json()) };
}

test('the same way: close all along, and in the same direction', () => {
  assert.ok(sameWay(way(), way(20)));
  assert.ok(!sameWay(way(), way(80)));
  assert.ok(!sameWay(way(), [...way()].reverse()));
  assert.ok(!sameWay(way(), way().slice(0, 2)), 'half of it');
});

test('a slope takes three people and two days; the middle line stands for them', () => {
  const [a, b, c] = [run(1, 'a', '2026-01-01', way(-15)), run(2, 'b', '2026-01-01', way()), run(3, 'c', '2026-01-02', way(15))];
  assert.deepEqual(likelySlopes([a, b, { ...c, user_id: 'a' }]), [], 'two people');
  assert.deepEqual(likelySlopes([a, b, { ...c, day: '2026-01-01' }]), [], 'a group, once');
  const far = run(4, 'd', '2026-01-02', way(400));
  assert.deepEqual(likelySlopes([a, b, c, far]).map((g) => g.runs.map((r) => r.id)), [[1, 2, 3]]);
});

test('bad bodies are refused, and store reviewers count for nothing', async () => {
  for (const b of [{}, { area: 'x', day: '2026-02-31', runs: [] }, { area: 'x', day: date(60), runs: [] }, { area: 'x', day: date(-5), runs: [] }, { area: 'x', day: date(1) }]) assert.equal((await send('ana', b)).status, 400, JSON.stringify(b));
  for (const line of [[[45, 25]], [[45, 25], [45, 'x']], [[45, 25], [45, 25.0001]], [[45, 25], [46, 25]], 'x']) assert.equal((await post('ana', line)).stored, 0);
  await pool.query("INSERT INTO users (id, name) VALUES ('review:x', 'x')");
  await pool.query("INSERT INTO found_runs (area, user_id, day, line) VALUES ('poiana-brasov', 'review:x', $1, $2)", [date(3), JSON.stringify(way(5))]);
});

test('we are asked once, it goes on the map with what we say, and whose tracks they were is forgotten', async () => {
  assert.equal((await post('ana', way())).stored, 1);
  assert.equal((await post('ana', way())).stored, 0, 'sent twice');
  await post('bob', way(10));
  assert.deepEqual((await staff()).found, []);
  await post('cat', way(-10), 2); await post('dan', way(12), 2);
  const [g, ...more] = (await staff()).found;
  assert.deepEqual([more.length, g.people, g.days, g.drop, g.others.length, g.metres > 1000], [0, 4, 2, 210, 3, true]);
  assert.ok(!JSON.stringify(g).includes('google:'), 'not who');
  assert.equal(mails, 1);

  assert.equal((await staff({ area: 'poiana-brasov', id: '999', add: true })).status, 404);
  assert.equal((await staff({ area: 'poiana-brasov', id: g.id, add: true, colour: 'pink' })).status, 400);
  assert.equal((await staff({ area: 'poiana-brasov', id: g.id, add: true, name: '77 Fortini', colour: 'intermediate' })).published, true);
  assert.deepEqual(dropped, ['poiana-brasov']);
  assert.equal((await pool.query("SELECT 1 FROM found_runs WHERE user_id LIKE 'google:%'")).rowCount, 0);
  let l = await staff();
  assert.deepEqual([l.found, l.decided.map((r) => [r.name, r.added])], [[], [['77 Fortini', true]]]);
  assert.equal((await post('eve', way(5))).stored, 0, 'known by now');

  assert.equal((await staff({ remove: l.decided[0].id })).published, true);
  assert.deepEqual((await staff()).decided, []);
});

test('deleting an account deletes its pieces, and a year is the longest', async () => {
  await post('ana', way()); await post('bob', way());
  await fetch(`${base}me`, { method: 'DELETE', headers: { authorization: `Bearer ${tokens.ana}` } });
  const left = async () => (await pool.query("SELECT user_id FROM found_runs WHERE user_id LIKE 'google:%'")).rows.map((r) => r.user_id);
  assert.deepEqual(await left(), ['google:bob']);
  await pool.query("UPDATE found_runs SET day = $1 WHERE user_id = 'google:bob'", [date(400)]);
  await app.foundSlopes.purge();
  assert.deepEqual(await left(), []);
});

test('on the map it is joined to what is at its ends, can be closed for good, and leaves once the map has it', () => {
  const n = (id, [lat, lon]) => ({ type: 'node', id, lat, lon }), [top, , bottom] = way();
  const osm = [n(1, bottom), n(2, top), n(3, [45.61, 25.56]), { type: 'way', id: 10, nodes: [1, 2], tags: { aerialway: 'chair_lift' } }, { type: 'way', id: 11, nodes: [2, 3], tags: { 'piste:type': 'downhill' } }];
  const slope = { id: 7, line: way(20), name: '77 Fortini', colour: 'intermediate' };
  const out = withFound(osm, [slope]), added = out.at(-1);
  assert.deepEqual(added.tags, { 'piste:type': 'downhill', 'piste:difficulty': 'intermediate', 'piste:name': '77 Fortini' });
  assert.deepEqual([added.nodes[0], added.nodes.at(-1), added.nodes.length], [2, 1, 5]);
  assert.match(`osm-way-${added.id}`, /^osm-way-\d{15}$/);
  const body = JSON.stringify({ elements: osm }), once = tidy(body, new Set(), null, [slope]);
  assert.equal(once.ways, 3);
  assert.equal(tidy(once.text, new Set(), null, [slope]).text, once.text, 'the same file again');
  assert.equal(tidy(once.text, new Set([added.id]), null, [slope]).ways, 2);
  assert.deepEqual(JSON.parse(tidy(once.text, new Set(), null, []).text).elements, osm, 'taken back');
  const mapped = [...osm, ...way(5).map((p, i) => n(20 + i, p)), { type: 'way', id: 12, nodes: [20, 21, 22], tags: { 'piste:type': 'downhill' } }];
  assert.equal(withFound(mapped, [slope]).length, mapped.length);
});
