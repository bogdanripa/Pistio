// "A new version is available": against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { quietHours, CHANNEL_URLS, PLAY_FAILURES, androidBuild, playVersion } from '../versions.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
let playShows = '1.0.8', playReads = 0;
const told = [];
const android = { version: '1.0.8', build: 80 };
const playHtml = (v) => `<script>x({"141":[[["${v}"]],[[[36]],[[[26,"8.0"]]]]]})</script>`;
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
    versionTiming: { sweepMs: 0, quiet: () => false, android, notifyAdmin: async (text) => { told.push(text); }, readPlay: async () => { playReads++; return playHtml(playShows); } },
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
  assert.match(ro.title, /versiune nouă/);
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

test('Google Play: a build is the newest once its own page there shows it', async () => {
  const latest = async () => (await call('GET', '/api/app/latest?channel=play')).body;
  await app.versions.checkPlay();
  assert.deepEqual(await latest(), { channel: 'play', version: '1.0.8', build: 80, url: CHANNEL_URLS.play });
  // Known now: Play isn't asked again until main has a newer build.
  playReads = 0;
  await app.versions.checkPlay();
  assert.equal(playReads, 0);
  // 90 is in review: the page still shows 80. Then main moves on to 100, and Play publishes 90.
  Object.assign(android, { version: '1.0.9', build: 90 });
  await app.versions.checkPlay();
  assert.equal((await latest()).build, 80);
  Object.assign(android, { version: '1.0.10', build: 100 });
  playShows = '1.0.9';
  await app.versions.checkPlay();
  assert.equal((await latest()).build, 90);
});

test('Google Play unreadable for hours: Bogdan is told, once', async () => {
  playShows = 'gone';
  for (let i = 1; i < PLAY_FAILURES; i++) await assert.rejects(app.versions.checkPlay());
  assert.equal(told.length, 0);
  await assert.rejects(app.versions.checkPlay());
  await assert.rejects(app.versions.checkPlay());
  assert.equal(told.length, 1);
  assert.match(told[0], /Google Play/);
  // Works again: the count starts over.
  playShows = '1.0.10';
  await app.versions.checkPlay();
  assert.equal((await call('GET', '/api/app/latest?channel=play')).body.build, 100);
});

test('this commit\'s Android build and the version on a Play page', () => {
  const gradle = readFileSync(new URL('../../androidApp/build.gradle.kts', import.meta.url), 'utf8');
  const own = androidBuild(gradle);
  assert.ok(own.build >= 57);
  assert.match(own.version, /^\d+\.\d+\.\d+$/);
  assert.equal(playVersion(playHtml('1.0.13')), '1.0.13');
  assert.equal(playVersion('<html>Plus everything from 1.0.13 (56)</html>'), null);
});
