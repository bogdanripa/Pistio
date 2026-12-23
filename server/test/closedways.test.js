// "Closed for good": reported from anywhere, off everyone's map once enough agree or we decide, and back again.
// Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import zlib from 'node:zlib';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createOverpass } from '../overpass.js';
import { createMaps, fileKey } from '../maps.js';
import { communityRoutes } from '../community.js';

let pool, server, base, maps, fetched = 0;
const objects = new Map(), quiet = { log() {}, error() {} };
const store = { async put(k, bytes) { objects.set(k, Buffer.from(bytes)); }, async get(k) { return objects.get(k) ?? null; } };
const area = 'ska-a', path = '/api/community/reports', GOOD = 'CLOSED_FOR_GOOD';
const osm = JSON.stringify({ elements: [{ type: 'node', id: 9, lat: 45, lon: 25 },
  ...[1, 2, 3].map((id) => ({ type: 'way', id, nodes: [9], tags: { aerialway: 'chair_lift' } }))] });
const lifts = () => JSON.parse(zlib.gunzipSync(objects.get(fileKey(area)))).elements.filter((e) => e.type === 'way').map((e) => e.id);
const nowS = () => Date.now() / 1000;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  const overpass = createOverpass({ pool, log: quiet, fetchImpl: async () => { fetched++; return { ok: true, status: 200, text: async () => osm }; } });
  maps = createMaps({ pool, overpass, store, areas: [{ id: area, box: [45, 25, 45.1, 25.1] }], heightsAt: async (p) => p.map(() => 1000), log: quiet });
  await maps.run({ sleep: async () => {} });
  server = http.createServer(createApp({ pool, overpass, maps, env: { RELEASE_KEY: 'rk', ADMIN_NOTIFY_TO: 'boss@example.com', ADMIN_USER_IDS: 'google:old' }, dayStartTiming: { sweepMs: 0 },
    verify: async (t) => ({ id: `google:${t}`, name: t, email: t === 'boss' ? 'boss@example.com' : null }) }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, url, token, body) {
  const r = await fetch(base + url, { method, headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` },
    body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub) => (await call('POST', '/api/session', '', { idToken: sub })).body.token;
let tick = 0;
const vote = async (token, v, wayId = 'osm-way-2') => {
  const { body } = await call('PUT', path, token, { area, wayId, kind: GOOD, vote: v, observedAt: nowS() - 100 + ++tick });
  return body.reports.find((r) => r.wayId === wayId);
};

test('three people who know the place take it off for everyone; one who sees it running brings it back', async () => {
  const [a, b, c, d] = await Promise.all(['ana', 'bob', 'cat', 'dan'].map(signIn));
  const first = await vote(a, 'confirm');
  assert.deepEqual([first.confirmed, first.avoid, first.required, first.mine], [false, false, 3, 'confirm']);
  assert.ok(first.expiresAt > nowS() + 364 * 86400);
  assert.equal((await vote(a, 'confirm')).confirmations, 1, 'the same person counts once');
  assert.equal((await vote(b, 'confirm')).avoid, false, 'two would do for a live closure, not for this');
  assert.equal((await vote(c, 'confirm')).avoid, true);
  assert.equal((await vote(d, 'dispute')).avoid, false);
  assert.equal((await vote(d, 'withdraw')).avoid, true);
});

test('we see what waits for a decision, take it off the published map without a fetch, and can put it back', async () => {
  assert.equal((await call('GET', '/api/closed-ways', 'nope')).status, 401);
  assert.equal((await call('PUT', '/api/closed-ways/osm-way-2', 'nope', { closed: true, area, note: 'x' })).status, 401);
  const waiting = (await call('GET', '/api/closed-ways', 'rk')).body;
  assert.deepEqual(waiting.reported.map((r) => [r.area, r.wayId, r.closed, r.runs]), [[area, 'osm-way-2', 3, 0]]);

  assert.equal((await call('PUT', '/api/closed-ways/osm-way-2', 'rk', { closed: true, area })).status, 400, 'a source is needed');
  assert.equal((await call('PUT', '/api/closed-ways/way-2', 'rk', { closed: true, area, note: 'x' })).status, 400);
  const before = fetched;
  assert.deepEqual((await call('PUT', '/api/closed-ways/osm-way-2', 'rk', { closed: true, area, note: 'operator' })).body, { ok: true, published: true });
  assert.deepEqual(lifts(), [1, 3]);
  assert.equal(fetched, before);
  const after = (await call('GET', '/api/closed-ways', 'rk')).body;
  assert.deepEqual([after.reported.length, after.decided[0].id, after.decided[0].note], [0, '2', 'operator']);

  // The next refresh of the map keeps it off.
  await pool.query('UPDATE map_files SET fetched_at = 0');
  await maps.run({ sleep: async () => {} });
  assert.deepEqual(lifts(), [1, 3]);

  assert.deepEqual((await call('PUT', '/api/closed-ways/osm-way-2', 'rk', { closed: false, area })).body, { ok: true, published: true });
  assert.deepEqual(lifts(), [1, 2, 3]);
  assert.equal((await pool.query(`SELECT 1 FROM way_votes WHERE kind = '${GOOD}'`)).rowCount, 0);
});

test('the admin needs nobody to agree, but can be outvoted', async () => {
  const [boss, eve] = await Promise.all(['boss', 'eve'].map(signIn));
  const said = await vote(boss, 'confirm', 'osm-way-1');
  assert.deepEqual([said.confirmed, said.avoid, said.required, said.trusted], [true, true, 1, undefined]);
  assert.equal((await call('GET', '/api/closed-ways', 'rk')).body.reported.find((r) => r.wayId === 'osm-way-1').trusted, true);
  assert.equal((await vote(eve, 'dispute', 'osm-way-1')).avoid, false);
  assert.equal(await vote(boss, 'withdraw', 'osm-way-1'), undefined);
});

test('an admin account without an email hash counts by its id', async () => {
  const old = await signIn('old');
  assert.equal((await pool.query(`SELECT email_hash FROM users WHERE id = 'google:old'`)).rows[0].email_hash, null);
  assert.equal((await vote(old, 'confirm', 'osm-way-3')).required, 1);
  assert.equal((await call('GET', '/api/closed-ways', 'rk')).body.reported.find((r) => r.wayId === 'osm-way-3').trusted, true);
  assert.equal(await vote(old, 'withdraw', 'osm-way-3'), undefined);
});

test('we hear about each one when it is first reported and when enough agree, never from test accounts', async () => {
  const mails = [];
  const routes = communityRoutes({ q: (t, p) => pool.query(t, p), readJson: async (r) => r.body, HttpError: Error, now: nowS, env: {},
    notifyAdmin: async (t) => { mails.push(t); }, tellAfterMs: 1500 });
  const later = () => new Promise((r) => setTimeout(r, 2000)); // the votes of one slope must fit in the wait, also on a busy machine
  const say = (me, v, wayId = 'osm-way-3') => routes['PUT /api/community/reports']({ body: { area, wayId, kind: GOOD, vote: v, observedAt: nowS() - 50 + ++tick } }, me);
  await say('google:ana', 'confirm'); await say('google:ana', 'withdraw'); await say('google:ana', 'confirm');
  await say('google:ana', 'confirm', 'osm-way-1'); await later();
  assert.equal(mails.length, 1, 'the pieces of a slope are one message');
  assert.match(mails[0], /osm-way-3 and 1 more\n/);
  assert.match(mails[0], /way\/1\n/);
  assert.match(mails[0], /openstreetmap\.org\/way\/3/);
  assert.doesNotMatch(mails[0], /ana/);
  await say('google:bob', 'confirm'); await say('google:cat', 'confirm'); await later();
  assert.equal(mails.length, 2);
  assert.match(mails[1], /off everyone's map/);
  await pool.query(`INSERT INTO users (id, name) VALUES ('review:apple', 'R') ON CONFLICT DO NOTHING`).catch(() => {});
  await say('review:apple', 'confirm', 'osm-way-2').catch(() => {}); await later();
  assert.equal(mails.length, 2);
});
