// Test accounts (testaccounts.js) never reach real people, and real people never reach them. Against a real
// Postgres: TEST_DATABASE_URL=postgres://... node --test test/sandbox.test.js
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import crypto from 'node:crypto';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createShakeMatcher } from '../shake.js';
import { TEST_IDLE_DAYS } from '../sessions.js';
import { WEBCAM_SEEDS } from '../webcams-seed.js';

const KEY = crypto.randomBytes(24).toString('hex');
let pool, server, base, app, offServer, offBase;
const admin = [];
const verify = async (t) => ({ id: `google:${t}`, name: t, email: null });
const hash = (t) => crypto.createHash('sha256').update(t).digest('hex');
const opts = (env) => ({
  pool, verify, env, push: { send: async () => ({ sent: 0, gone: [], skipped: 0 }) },
  overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
  dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 },
  conditionsOptions: { weatherAt: async () => null, areaPoints: async () => null, notifyAdmin: async (t) => { admin.push(t); } },
});
const listen = async (handler) => {
  const s = http.createServer(handler);
  await new Promise((r) => s.listen(0, '127.0.0.1', r));
  return [s, `http://127.0.0.1:${s.address().port}`];
};

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp(opts({ PISTIO_TEST_KEY: KEY, RELEASE_KEY: 'rk' }));
  [server, base] = await listen(app);
  // The same database after the key is taken off the server.
  [offServer, offBase] = await listen(createApp(opts({})));
  await app.conditions.seed(WEBCAM_SEEDS);
});
after(async () => { server.close(); offServer.close(); await pool.end(); });

async function call(method, path, token, body, at = base) {
  const r = await fetch(at + path, { method, body: body === undefined ? undefined : JSON.stringify(body),
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) } });
  return { status: r.status, body: await r.json() };
}
const real = async (who) => (await call('POST', '/api/session', null, { idToken: who })).body.token;
const tester = async (slot) => (await call('POST', '/api/auth/test', null, { key: KEY, slot })).body.token;
const nowS = () => Date.now() / 1000;
const rows = async (sql, params) => (await pool.query(sql, params)).rowCount;

test('shake: a test phone never matches a real one, two test phones do', async () => {
  const shakes = createShakeMatcher({ waitMs: 200, gatherMs: 20 });
  const [t, r] = await Promise.all([shakes.shake('google:pistio-test-a'), shakes.shake('google:123')]);
  assert.deepEqual([t, r], [[], []]);
  const [a, b] = await Promise.all([shakes.shake('google:pistio-test-a'), shakes.shake('google:pistio-test-b')]);
  assert.deepEqual([a, b], [['google:pistio-test-b'], ['google:pistio-test-a']]);
  const [rv, rl] = await Promise.all([shakes.shake('review:play'), shakes.shake('google:456')]);
  assert.deepEqual([rv, rl], [[], []]);
});

test('invites across worlds do not exist, both ways, and change nothing', async () => {
  const [ta, ann] = [await tester('a'), await real('ann')];
  const exp = nowS() + 3600;
  assert.equal((await call('POST', '/api/invites', ta, { id: 'inv-test', expiresAt: exp })).status, 200);
  assert.equal((await call('POST', '/api/invites', ann, { id: 'inv-ann', expiresAt: exp })).status, 200);
  assert.equal((await call('POST', '/api/invites/inv-test/accept', ann)).status, 404);
  assert.equal((await call('POST', '/api/invites/inv-ann/accept', ta)).status, 404);
  assert.equal(await rows(`SELECT 1 FROM friendships WHERE user_id IN ('google:ann', 'google:pistio-test-a')`), 0);
  // Same world still works.
  const tb = await tester('b');
  assert.equal((await call('POST', '/api/invites/inv-test/accept', tb)).status, 200);
  assert.equal(await rows(`SELECT 1 FROM friendships WHERE user_id = 'google:pistio-test-b' AND friend_id = 'google:pistio-test-a'`), 1);
});

test("a test group's link doesn't let a real person in, nor a real group's link a tester", async () => {
  const [tc, bob] = [await tester('c'), await real('bob')];
  assert.equal((await call('POST', '/api/groups', tc, { id: 'grp-test', name: 'Lab', memberIds: [] })).status, 200);
  assert.equal((await call('POST', '/api/groups', bob, { id: 'grp-real', name: 'Crew', memberIds: [] })).status, 200);
  const testLink = (await call('POST', '/api/groups/grp-test/link', tc, {})).body.invite;
  const realLink = (await call('POST', '/api/groups/grp-real/link', bob, {})).body.invite;
  assert.equal((await call('POST', `/api/invites/${testLink.id}/accept`, bob)).status, 404);
  assert.equal((await call('POST', `/api/invites/${realLink.id}/accept`, tc)).status, 404);
  assert.equal(await rows(`SELECT 1 FROM group_members WHERE (group_id = 'grp-test' AND user_id = 'google:bob')
    OR (group_id = 'grp-real' AND user_id = 'google:pistio-test-c')`), 0);
});

test('a test ski day is no visit; its reports, lift waits and webcam notes reach nobody', async () => {
  const [td, cat] = [await tester('d'), await real('cat')];
  const day = { lat: 45.355, lon: 25.50, area: 'sinaia', activity: 'SKIING', dayStart: nowS() - 600 };
  for (const t of [td, cat]) assert.equal((await call('PUT', '/api/location', t, day)).status, 200);
  assert.equal(await rows(`SELECT 1 FROM ski_visits WHERE user_id = 'google:pistio-test-d'`), 0);
  assert.equal(await rows(`SELECT 1 FROM ski_visits WHERE user_id = 'google:cat'`), 1);

  assert.equal((await call('POST', '/api/conditions/reports', td, { kind: 'sunny' })).status, 200);
  assert.equal(await rows(`SELECT 1 FROM condition_reports WHERE user_id = 'google:pistio-test-d'`), 0);

  const q = await call('POST', '/api/queues', td, { area: 'sinaia', samples: [{ liftId: 'l', wait: 60, measuredAt: nowS(), ride: 300 }] });
  assert.deepEqual([q.status, q.body.stored], [200, 0]);
  assert.equal(await rows(`SELECT 1 FROM queue_samples WHERE user_id = 'google:pistio-test-d'`), 0);

  const sent = admin.length;
  const s = await call('POST', '/api/webcams', td, { name: 'Fake cam', lat: 45.37, lon: 25.48, pageUrl: 'https://example.org/cam' });
  assert.deepEqual([s.status, s.body.id], [200, null]);
  assert.equal(await rows(`SELECT 1 FROM webcams WHERE added_by = 'google:pistio-test-d'`), 0);
  const live = (await pool.query(`SELECT id FROM webcams WHERE status = 'live' ORDER BY id LIMIT 1`)).rows[0].id;
  for (const slot of ['e', 'f', 'g']) {
    const t = await tester(slot);
    assert.equal((await call('POST', `/api/webcams/${live}/report`, t, { reason: 'broken' })).status, 200);
    assert.equal((await call('POST', `/api/webcams/${live}/report`, t, { reason: 'private' })).status, 200);
  }
  assert.equal((await pool.query('SELECT status FROM webcams WHERE id = $1', [live])).rows[0].status, 'live');
  assert.equal(await rows('SELECT 1 FROM webcam_reports WHERE webcam_id = $1', [live]), 0);
  assert.equal(admin.length, sent, 'no admin email');
});

test('test sessions: short-lived, and dead once the key is off the server', async () => {
  const t = await tester('h');
  assert.equal((await call('GET', '/api/me', t)).status, 200);
  const off = await call('GET', '/api/me', t, undefined, offBase);
  assert.deepEqual([off.status, off.body.error], [401, 'no_session']);
  assert.equal((await call('POST', '/api/auth/test', null, { key: KEY, slot: 'h' }, offBase)).status, 404);
  // A real person's session is unaffected by the key.
  assert.equal((await call('GET', '/api/me', await real('dan'), undefined, offBase)).status, 200);
  await pool.query(`UPDATE sessions SET last_used = now() - make_interval(days => $2) WHERE token_hash = $1`, [hash(t), TEST_IDLE_DAYS + 1]);
  assert.equal((await call('GET', '/api/me', t)).body.error, 'no_session');
});
