// Who may see what, and what one phone may use up. Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createOverpass } from '../overpass.js';
import { createBudget, createRateLimiter } from '../testflight.js';
import { createPlaces } from '../places.js';
import { purgeTelemetry } from '../telemetry.js';

let pool, server, base, overpass, fetched = 0;
const HOUR = 3600 * 1000;
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name: name || 'Skier', email: null }; };
const uid = (sub) => `google:${sub}`;
const nowS = () => Date.now() / 1000;
const week = () => nowS() + 7 * 86400;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  overpass = createOverpass({ pool, retryMs: 0, log: { log() {}, error() {} },
    fetchImpl: async () => { fetched++; return new Response('{"elements":[]}', { status: 200 }); } });
  server = http.createServer(createApp({
    pool, verify, overpass, env: {}, push: { send: async () => ({ sent: 0, gone: [], skipped: 0 }) },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 },
    logLimit: createRateLimiter({ max: 5, windowMs: HOUR }), anonLogBudget: createBudget({ max: 3000 }),
    areaFetchLimit: createRateLimiter({ max: 2, windowMs: HOUR }),
  }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body, headers = {}) {
  const r = await fetch(base + path, {
    method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}), ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name = sub) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [uid(a), uid(b)]);
const members = async (g) => (await pool.query('SELECT user_id FROM group_members WHERE group_id = $1 ORDER BY 1', [g])).rows.map((r) => r.user_id);

test('removed from a group means out: the old link and their invites stop working, a new link works', async () => {
  const [own, ex, pal, late] = await Promise.all(['own', 'ex', 'pal', 'late'].map((x) => signIn(x)));
  await befriend('own', 'ex');
  await call('POST', '/api/groups', own, { id: 'g1', name: 'Crew', memberIds: [uid('ex')] });
  const link = (await call('POST', '/api/groups/g1/link', ex, {})).body.invite.id;
  assert.equal((await call('POST', '/api/invites', ex, { id: 'ex-before', expiresAt: week(), groupId: 'g1' })).status, 200);
  assert.equal((await call('DELETE', `/api/groups/g1/members/${uid('ex')}`, own)).status, 200);

  assert.equal((await call('POST', `/api/invites/${link}/accept`, ex)).status, 404);
  assert.equal((await call('POST', '/api/invites/ex-before/accept', pal)).status, 404);
  // A new invite is refused and leaves nothing behind for a second account to open.
  assert.equal((await call('POST', '/api/invites', ex, { id: 'ex-after', expiresAt: week(), groupId: 'g1' })).status, 403);
  assert.equal((await call('POST', '/api/invites/ex-after/accept', pal)).status, 404);
  assert.deepEqual(await members('g1'), [uid('own')]);

  const fresh = (await call('POST', '/api/groups/g1/link', own, {})).body.invite.id;
  assert.notEqual(fresh, link);
  assert.equal((await call('POST', `/api/invites/${fresh}/accept`, late)).body.joined, true);
});

test('an invite from someone who left makes us friends, but no longer opens the group; a full group stays full', async () => {
  const [a, b, c, d] = await Promise.all(['lv-a', 'lv-b', 'lv-c', 'lv-d'].map((x) => signIn(x)));
  await befriend('lv-a', 'lv-b');
  await call('POST', '/api/groups', a, { id: 'g2', name: 'Crew', memberIds: [uid('lv-b')] });
  await call('POST', '/api/invites', b, { id: 'b-inv', expiresAt: week(), groupId: 'g2' });
  await call('POST', '/api/groups/g2/leave', b, {});
  const r = await call('POST', '/api/invites/b-inv/accept', c);
  assert.equal(r.body.friend.id, uid('lv-b'));
  assert.equal(r.body.group, undefined);
  assert.deepEqual(await members('g2'), [uid('lv-a')]);

  const link = (await call('POST', '/api/groups/g2/link', a, {})).body.invite.id;
  await pool.query(`INSERT INTO users (id, name) SELECT 'google:fill' || i, 'F' FROM generate_series(1, 49) i`);
  await pool.query(`INSERT INTO group_members (group_id, user_id) SELECT 'g2', 'google:fill' || i FROM generate_series(1, 49) i`);
  assert.equal((await call('POST', `/api/invites/${link}/accept`, d)).body.error, 'group_full');
  // An older app still makes its group with the first invite.
  assert.equal((await call('POST', '/api/invites', d, { id: 'd-inv', expiresAt: week(), groupId: 'g-old', groupName: 'Old' })).status, 200);
  assert.equal((await call('POST', '/api/invites/d-inv/accept', c)).body.group.id, 'g-old');
});

test('places: a few a day, a known one always, forgotten after a day', () => {
  let t = 0;
  const allow = createPlaces({ max: 2, now: () => t });
  assert.ok(allow('u', { lat: 46.2, lon: 10.8 }));
  assert.ok(allow('u', { lat: 45.3, lon: 25.5 }));
  assert.ok(!allow('u', { lat: 45.9, lon: 6.9 }));
  assert.ok(allow('u', { lat: 46.25, lon: 10.85 }), 'same resort');
  assert.ok(allow('v', { lat: 45.9, lon: 6.9 }), 'someone else');
  t = 25 * HOUR;
  assert.ok(allow('u', { lat: 45.9, lon: 6.9 }));
});

test('one account cannot go through resorts to find a friend, nor name an area it is far from', async () => {
  const [me, friend] = await Promise.all(['seek', 'hide'].map((x) => signIn(x)));
  await befriend('seek', 'hide');
  await call('PUT', '/api/location', friend, { lat: 46.2, lon: 10.8, area: 'madonna' });
  const look = async (lat, lon, area) => (await call('GET', `/api/locations?lat=${lat}&lon=${lon}&area=${area}`, me)).body.friends.length;
  assert.equal(await look(44.4, 26.1, 'madonna'), 0, 'the right area from the wrong end of Europe');
  assert.equal(await look(46.2, 10.8, 'madonna'), 1);
  // Older than a few hours: only once I share a position there myself.
  await pool.query('UPDATE locations SET updated_at = $2 WHERE user_id = $1', [uid('hide'), nowS() - 5 * 3600]);
  assert.equal(await look(46.2, 10.8, 'madonna'), 0);
  await call('PUT', '/api/location', me, { lat: 46.21, lon: 10.81, area: 'madonna' });
  assert.equal(await look(46.2, 10.8, 'madonna'), 1);
  await look(45.9, 6.9, 'chamonix'); await look(47.1, 13.1, 'zell');
  await call('PUT', '/api/location', friend, { lat: 45.35, lon: 25.5, area: 'sinaia' });
  assert.equal(await look(45.35, 25.5, 'sinaia'), 0, 'the fifth place of the day');
  await call('PUT', '/api/location', me, { lat: 45.35, lon: 25.5, area: 'sinaia', dayStart: nowS() });
  assert.equal((await call('GET', '/api/locations', me)).body.friends.length, 0, 'not by sharing a made-up position either');
  assert.equal((await pool.query('SELECT 1 FROM ski_visits WHERE user_id = $1', [uid('seek')])).rowCount, 0);
});

test('logs and lift waits do not say who skied somewhere', async () => {
  const [spy, skier] = await Promise.all(['spy', 'skier'].map((x) => signIn(x)));
  await call('PUT', '/api/location', skier, { lat: 46.8, lon: 9.8, area: 'davos', dayStart: nowS() });
  await call('POST', '/api/logs', spy, { deviceId: 's', events: [{ event: 'x', category: 'y', area: 'davos' }] });
  await call('POST', '/api/queues', spy, { area: 'davos', samples: [{ liftId: 'l', wait: 60, measuredAt: nowS(), ride: 300 }] });
  assert.deepEqual((await call('GET', '/api/friend-requests/people', spy)).body.people, []);
  await call('PUT', '/api/location', spy, { lat: 46.8, lon: 9.8, area: 'davos', dayStart: nowS() });
  assert.deepEqual((await call('GET', '/api/friend-requests/people', spy)).body.people.map((p) => p.id), [uid('skier')]);
});

test('logs without an account: limited by address whatever the device id, and by size for everyone together', async () => {
  const post = (i, ip, text = '') => call('POST', '/api/logs', null, { deviceId: `d${i}`, events: [{ event: 'x', category: 'y', data: { text } }] }, { 'cf-connecting-ip': ip });
  for (let i = 0; i < 5; i++) assert.equal((await post(i, '1.1.1.1')).status, 200);
  assert.equal((await post(6, '1.1.1.1')).status, 429);
  assert.equal((await post(7, '2.2.2.2')).status, 200);
  assert.equal((await post(8, '3.3.3.3', 'x'.repeat(3000))).status, 429);
  assert.equal((await call('POST', '/api/logs', await signIn('logger'), { deviceId: 'z', events: [{ event: 'x', category: 'y' }] })).status, 200);
});

test('maps we do not have are limited per address; ones we have are not; the cache keeps the latest', async () => {
  const area = (i) => call('POST', '/api/area', null, { bbox: [40 + i, 10, 40.1 + i, 10.1] }, { 'cf-connecting-ip': '9.9.9.9' });
  assert.equal((await area(1)).status, 200); assert.equal((await area(2)).status, 200);
  const before = fetched;
  assert.equal((await area(3)).status, 429);
  assert.equal((await area(1)).status, 200);
  assert.equal(fetched, before);
  await overpass.prune(1);
  assert.deepEqual([await overpass.has([41, 10, 41.1, 10.1]), await overpass.has([42, 10, 42.1, 10.1])], [true, false]);
});

test('deleting the account takes its logs, waits and name along; the group gets a new owner', async () => {
  const [gone, stays] = await Promise.all([signIn('gone', 'Gone'), signIn('stays', 'Stays')]);
  await befriend('gone', 'stays');
  await call('POST', '/api/groups', gone, { id: 'g3', name: 'Crew', memberIds: [uid('stays')] });
  await pool.query(`INSERT INTO logs (ts, user_id, device_id) VALUES (now(), $1, 'dev-gone'), (now(), NULL, 'dev-gone'), (now(), NULL, 'other-dev')`, [uid('gone')]);
  await pool.query(`INSERT INTO queue_samples (area, lift_id, wait_s, measured_at, user_id) VALUES ('a', 'l', 1, $2, $1), ('a', 'l', 1, $2, $3)`, [uid('gone'), nowS(), uid('stays')]);
  await pool.query(`INSERT INTO queue_samples_dupes_20261218 (id, measured_at, user_id) VALUES (1, $2, $1)`, [uid('gone'), nowS()]);
  await pool.query(`INSERT INTO webcams (name, lat, lon, image_url, source, status, added_by, created_at) VALUES ('w', 1, 1, 'https://x/y.jpg', 's', 'live', $1, 0)`, [uid('gone')]);
  assert.equal((await call('DELETE', '/api/me', gone)).status, 200);
  const n = async (sql, p = []) => Number((await pool.query(sql, p)).rows[0].n);
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE user_id = $1 OR device_id = 'dev-gone'`, [uid('gone')]), 0);
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE device_id = 'other-dev'`), 1);
  assert.equal(await n('SELECT count(*) n FROM queue_samples WHERE user_id = $1', [uid('gone')]), 0);
  assert.equal(await n('SELECT count(*) n FROM queue_samples WHERE user_id = $1', [uid('stays')]), 1);
  assert.equal(await n('SELECT count(*) n FROM queue_samples_dupes_20261218'), 0);
  assert.equal(await n('SELECT count(*) n FROM webcams WHERE added_by IS NOT NULL'), 0);
  assert.equal(await n(`SELECT count(*) n FROM webcams WHERE name = 'w'`), 1);
  assert.equal(await n(`SELECT count(*) n FROM group_notices WHERE by_name = 'Gone' OR who = 'Gone'`), 0);
  assert.equal((await pool.query(`SELECT owner_id FROM ski_groups WHERE id = 'g3'`)).rows[0].owner_id, uid('stays'));
  // Something that arrived late goes with the daily cleanup.
  await pool.query(`INSERT INTO logs (ts, user_id, device_id) VALUES (now(), $1, 'late')`, [uid('gone')]);
  // Logs stay 90 days, as the privacy page says.
  await pool.query("INSERT INTO logs (ts, device_id, category, event) VALUES (now() - interval '89 days', 'days-89', 'app', 'x'), (now() - interval '91 days', 'days-91', 'app', 'x')");
  await purgeTelemetry((t, p) => pool.query(t, p));
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE device_id = 'days-89'`), 1);
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE device_id = 'days-91'`), 0);
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE device_id = 'late'`), 0);
  assert.equal(await n(`SELECT count(*) n FROM logs WHERE device_id = 'other-dev'`), 1);
});
