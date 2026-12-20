// Notification settings, arrival, season openings and fresh snow: against a real Postgres (TEST_DATABASE_URL).
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { seasonOf, NOTIFY_TYPES, allows } from '../reengage.js';
import { createPush } from '../push.js';
import crypto from 'node:crypto';

const ecKey = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' }).privateKey.export({ type: 'pkcs8', format: 'pem' });

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, app;
const pushes = [];
const push = { send: async (tokens, msg) => { pushes.push({ tokens: tokens.map((t) => t.token), msg }); return { sent: tokens.length, gone: [], skipped: 0 }; } };
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name: name || 'Skier', email: null }; };
let snowCm = 0;

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  app = createApp({
    pool, verify, push, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0, graceS: 0, batchS: 600 },
    versionTiming: { sweepMs: 0, quiet: () => false },
    reengageTiming: { sweepMs: 0, quiet: () => false, snowAt: async () => snowCm, log: { error: () => {} } },
  });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, {
    method, headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
}
const signIn = async (sub, name) => (await call('POST', '/api/session', null, { idToken: `${sub}|${name}` })).body.token;
const nowS = () => Date.now() / 1000;
const befriend = (a, b) => pool.query(
  `INSERT INTO friendships (user_id, friend_id, since, via_invite) VALUES ($1, $2, 0, 'x'), ($2, $1, 0, 'x') ON CONFLICT DO NOTHING`, [a, b]);
const SINAIA = { lat: 45.35, lon: 25.52, area: 'sinaia', areaName: 'Sinaia' };
const ski = (token, extra = {}) => call('PUT', '/api/location', token, { ...SINAIA, activity: 'SKIING', dayStart: nowS() - 600, ...extra });

test('season names and the type list', () => {
  assert.equal(seasonOf(Date.UTC(2026, 11, 20) / 1000), '2026/27');
  assert.equal(seasonOf(Date.UTC(2027, 2, 1) / 1000), '2026/27');
  assert.equal(seasonOf(Date.UTC(2027, 7, 1) / 1000), '2027/28');
  assert.ok(NOTIFY_TYPES.includes('snow'));
  assert.throws(() => allows('nope'));
});

test('settings per type: all on by default, saved, friendDays kept in step', async () => {
  const me = await signIn('n-me', 'Me');
  const all = (await call('GET', '/api/notifications', me)).body;
  assert.deepEqual(Object.keys(all).sort(), [...NOTIFY_TYPES].sort());
  assert.ok(Object.values(all).every((v) => v === true));
  const off = (await call('PUT', '/api/notifications', me, { snow: false, friendDays: false, bogus: false, groups: 'no' })).body;
  assert.equal(off.snow, false); assert.equal(off.friendDays, false); assert.equal(off.groups, true); assert.equal('bogus' in off, false);
  const u = (await pool.query(`SELECT notify_friend_days FROM users WHERE id = 'google:n-me'`)).rows[0];
  assert.equal(u.notify_friend_days, false);
});

test('a switched-off type gets no push; "Need help" always does', async () => {
  const a = await signIn('n-a', 'Ana'); const b = await signIn('n-b', 'Bo');
  await befriend('google:n-a', 'google:n-b');
  await call('PUT', '/api/push-token', b, { token: 'tok-b', platform: 'android', build: 27, channel: 'play' });
  await call('PUT', '/api/notifications', b, { messages: false });
  pushes.length = 0;
  assert.equal((await call('POST', '/api/messages', a, { id: crypto.randomUUID(), toId: 'google:n-b', code: 'wait_for_me' })).status, 200);
  assert.equal((await call('POST', '/api/messages', a, { id: crypto.randomUUID(), toId: 'google:n-b', code: 'need_help', lat: 45.35, lon: 25.52 })).status, 200);
  await new Promise((r) => setTimeout(r, 300));
  const codes = pushes.map((p) => p.msg.data?.code);
  assert.ok(!codes.includes('wait_for_me'), JSON.stringify(codes));
  assert.ok(codes.includes('need_help'), JSON.stringify(codes));
});

test('arrival: only friends really skiing at the same ski area', async () => {
  const me = await signIn('r-me', 'Anca');
  const bogdan = await signIn('r-bogdan', 'Bogdan'); const home = await signIn('r-home', 'Homer');
  const stale = await signIn('r-stale', 'Stale'); const stranger = await signIn('r-x', 'Stranger');
  for (const f of ['r-bogdan', 'r-home', 'r-stale']) await befriend('google:r-me', `google:${f}`);
  await ski(bogdan); await ski(stranger); await ski(stale);
  await pool.query(`UPDATE locations SET updated_at = updated_at - 1200 WHERE user_id = 'google:r-stale'`);
  await call('PUT', '/api/location', home, { lat: 44.43, lon: 26.1, activity: 'STOPPED' });
  const r = (await call('POST', '/api/arrival', me, SINAIA)).body.skiing;
  assert.deepEqual(r.map((x) => x.name), ['Bogdan']);
  assert.equal((await call('POST', '/api/arrival', me, { lat: 44.43, lon: 26.1 })).body.skiing.length, 0);
  assert.equal((await call('POST', '/api/arrival', me, { area: 'x' })).status, 400);
});

test('season opening: people who skied there before, once a season, only if they want it', async () => {
  const old = await signIn('s-old', 'Old'); const off = await signIn('s-off', 'Off'); const first = await signIn('s-first', 'First');
  await call('PUT', '/api/push-token', old, { token: 'tok-old', platform: 'ios', lang: 'ro', build: 27, channel: 'testflight' });
  await call('PUT', '/api/push-token', off, { token: 'tok-off', platform: 'ios', build: 27, channel: 'testflight' });
  await call('PUT', '/api/notifications', off, { season: false });
  const lastSeason = nowS() - 330 * 86400;
  for (const u of ['google:s-old', 'google:s-off']) {
    await pool.query(`INSERT INTO ski_visits (user_id, area, area_name, lat, lon, day, season, first_at) VALUES ($1, 'poiana', 'Poiana Brașov', 45.59, 25.55, '2026-01-10', $2, $3)`,
      [u, seasonOf(lastSeason), lastSeason]);
  }
  // Nobody has skied there this season and no date is announced: nothing.
  pushes.length = 0;
  await app.reengage.seasons();
  assert.equal(pushes.length, 0);
  // The first Pistio skier of the season records a day there: the visit is noted from the location update.
  await call('PUT', '/api/location', first, { lat: 45.59, lon: 25.55, area: 'poiana', areaName: 'Poiana Brașov', activity: 'SKIING', dayStart: nowS() - 60 });
  await app.reengage.seasons();
  assert.deepEqual(pushes.map((p) => p.tokens[0]), ['tok-old']);
  assert.match(pushes[0].msg.title, /Poiana Brașov/);
  assert.equal(pushes[0].msg.data.kind, 'season');
  await app.reengage.seasons();
  assert.equal(pushes.length, 1); // once a season
});

test('fresh snow: silent, for recent visitors, at most every 3 days, new apps only', async () => {
  const s = await signIn('f-s', 'Snow'); const oldApp = await signIn('f-old', 'OldApp');
  await call('PUT', '/api/push-token', s, { token: 'tok-snow', platform: 'android', build: 27, channel: 'play' });
  await call('PUT', '/api/push-token', oldApp, { token: 'tok-oldapp', platform: 'android', build: 26, channel: 'play' });
  await ski(s, { lat: 45.36, alt: 1980 }); await ski(oldApp);
  pushes.length = 0;
  snowCm = 8; await app.reengage.snow();
  assert.equal(pushes.length, 0);
  snowCm = 35; await app.reengage.snow();
  const mine = pushes.filter((p) => p.tokens.includes('tok-snow'));
  assert.equal(mine.length, 1);
  assert.equal(mine[0].msg.silent, true);
  assert.equal(mine[0].msg.data.radiusKm, '250');
  assert.match(mine[0].msg.title, /35 cm/);
  assert.ok(!pushes.some((p) => p.tokens.includes('tok-oldapp')));
  pushes.length = 0;
  await app.reengage.snow();
  assert.equal(pushes.filter((p) => p.tokens.includes('tok-snow')).length, 0);
});

test('silent pushes: background APNs, data-only FCM', async () => {
  const sent = [];
  const fcm = [];
  const p = createPush({ env: { APNS_KEY_ID: 'k', APNS_PRIVATE_KEY: ecKey }, log: { log: () => {} },
    fetchImpl: async (u, o) => { fcm.push(JSON.parse(o.body)); return new Response('{}'); },
    apnsRequest: async (host, path, headers, body) => { sent.push({ headers, body: JSON.parse(body) }); return { status: 200, body: '' }; } });
  await p.send([{ token: 't', platform: 'ios' }], { title: 'T', body: 'B', silent: true, data: { kind: 'snow' } });
  assert.equal(sent.length, 1);
  assert.equal(sent[0].headers['apns-push-type'], 'background');
  assert.equal(sent[0].headers['apns-priority'], '5');
  assert.equal(sent[0].body.aps['content-available'], 1);
  assert.equal(sent[0].body.aps.alert, undefined);
  assert.equal(sent[0].body.title, 'T');
  await p.send([{ token: 't', platform: 'ios' }], { title: 'T', body: 'B', data: { kind: 'x' } });
  assert.equal(sent[1].headers['apns-push-type'], 'alert');
  assert.equal(sent[1].body.aps.alert.title, 'T');
});
