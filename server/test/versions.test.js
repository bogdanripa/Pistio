// "A new version is available": against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { quietHours, CHANNEL_URLS } from '../versions.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t, provider) => {
  const [sub, name] = t.split('|');
  return { id: `${provider === 'apple' ? 'apple' : 'google'}:${sub}`, name: name || 'Skier', email: null };
};

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0, graceS: 0, batchS: 600 },
    versionTiming: { sweepMs: 0, quiet: () => false },
    env: { RELEASE_KEY: 'rk' },
  });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method,
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const settle = () => new Promise((r) => setTimeout(r, 400));
const nowS = () => Date.now() / 1000;
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [a, b]);
const at = (token, area, extra = {}) => call('PUT', '/api/location', token,
  { lat: 46.22, lon: 10.83, activity: 'STOPPED', area, ...extra });


async function publish(channel, build, key = 'rk', version = '1.0.2') {
  const r = await fetch(base + '/api/app/builds', {
    method: 'POST', headers: { 'content-type': 'application/json', authorization: `Bearer ${key}` },
    body: JSON.stringify({ channel, version, build, url: 'https://evil.example/x' }),
  });
  return { status: r.status, body: await r.json() };
}

test('quiet hours are the Alps night', () => {
  assert.equal(quietHours(Date.UTC(2026, 11, 20, 22) / 1000), true);
  assert.equal(quietHours(Date.UTC(2026, 11, 20, 5) / 1000), true);
  assert.equal(quietHours(Date.UTC(2026, 11, 20, 9) / 1000), false);
});

test('latest build per channel, set by the release pipeline only', async () => {
  assert.equal((await publish('testflight', 25, 'wrong')).status, 401);
  assert.equal((await publish('nope', 25)).status, 400);
  assert.deepEqual((await call('GET', '/api/app/latest?channel=play')).body, { channel: 'play', build: null });
  assert.equal((await publish('appstore', 24)).status, 200);
  assert.equal((await publish('testflight', 25)).status, 200);
  await publish('testflight', 23); // never goes back
  const tf = (await call('GET', '/api/app/latest?channel=testflight')).body;
  assert.equal(tf.build, 25);
  // App Store builds only ever link to the App Store, whatever the pipeline sends.
  assert.equal((await call('GET', '/api/app/latest?channel=appstore')).body.url, CHANNEL_URLS.appstore);
});

test('one push per phone on an older build, none while recording, sent after the day', async () => {
  const old = await signIn('v-old', 'Old');
  const fresh = await signIn('v-fresh', 'Fresh');
  const skier = await signIn('v-ski', 'Skier');
  const store = await signIn('v-store', 'Store');
  await call('PUT', '/api/push-token', old, { token: 'tok-old', platform: 'android', lang: 'ro', build: 24, channel: 'play' });
  await call('PUT', '/api/push-token', fresh, { token: 'tok-fresh', platform: 'android', build: 25, channel: 'play' });
  await call('PUT', '/api/push-token', skier, { token: 'tok-ski', platform: 'android', build: 24, channel: 'play' });
  await call('PUT', '/api/push-token', store, { token: 'tok-store', platform: 'ios', build: 20, channel: 'appstore' });
  await at(skier, 'campiglio'); // recording a day right now
  await publish('play', 25);
  pushes.length = 0;
  await app.versions.flush();
  assert.deepEqual(pushes.map((p) => p.tokens[0]).sort(), ['tok-old', 'tok-store']);
  const ro = pushes.find((p) => p.tokens[0] === 'tok-old').msg;
  assert.match(ro.title, /Versiune nouă/);
  assert.equal(ro.data.url, CHANNEL_URLS.play);
  assert.equal(pushes.find((p) => p.tokens[0] === 'tok-store').msg.data.url, CHANNEL_URLS.appstore);
  // Once per build.
  pushes.length = 0;
  await app.versions.flush();
  assert.equal(pushes.length, 0);
  // The skier's day ended (no position for a while): delivered then.
  await pool.query('UPDATE locations SET updated_at = updated_at - 3600');
  await app.versions.flush();
  assert.deepEqual(pushes.map((p) => p.tokens[0]), ['tok-ski']);
  // Skiing with no friends: one position a day is all we get, so the update waits until they've left (or 6 h).
  const solo = await signIn('v-solo', 'Solo');
  await call('PUT', '/api/push-token', solo, { token: 'tok-solo', platform: 'android', build: 24, channel: 'play' });
  await at(solo, 'campiglio', { dayStart: Date.now() / 1000 - 7200, at: Date.now() / 1000 - 3600 });
  pushes.length = 0;
  await app.versions.flush();
  assert.equal(pushes.length, 0);
  await call('PUT', '/api/location', solo, { away: true });
  await app.versions.flush();
  assert.deepEqual(pushes.map((p) => p.tokens[0]), ['tok-solo']);
  // Re-registering without build info keeps what we knew.
  await call('PUT', '/api/push-token', old, { token: 'tok-old', platform: 'android' });
  const row = (await pool.query("SELECT app_build, channel FROM push_tokens WHERE token = 'tok-old'")).rows[0];
  assert.deepEqual(row, { app_build: 24, channel: 'play' });
});
