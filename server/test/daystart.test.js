// "Filip started skiing": against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { dayStartText, DAILY_CAP } from '../daystart.js';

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
    env: { PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' },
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
/** Pretend the last batch went out [s] seconds earlier. */
const age = (s) => pool.query('UPDATE day_start_notices SET sent_at = sent_at - $1, created_at = created_at - $1 WHERE sent_at IS NOT NULL', [s]);

test('push words, both languages, one and several friends', () => {
  assert.equal(dayStartText(['Filip'], 'Madonna di Campiglio', 'en').title, 'Filip started skiing at Madonna di Campiglio');
  assert.equal(dayStartText(['Filip'], 'Madonna di Campiglio', 'ro').title, 'Filip a început ziua de schi la Madonna di Campiglio');
  assert.equal(dayStartText(['Filip', 'Daniel'], null, 'en').title, 'Filip and Daniel are skiing');
  assert.equal(dayStartText(['Filip', 'Daniel', 'Ana'], 'Madonna', 'ro').title, 'Filip, Daniel și Ana schiază la Madonna');
});

test('a friend starting at my area: pushed once, batched, quiet while I ski, capped, toggle', async () => {
  const me = await signIn('ds-me', 'Bogdan');
  const filip = await signIn('ds-filip', 'Filip');
  const daniel = await signIn('ds-daniel', 'Daniel');
  const ana = await signIn('ds-ana', 'Ana');
  const far = await signIn('ds-far', 'Faraway');
  const stranger = await signIn('ds-stranger', 'Stranger');
  for (const f of ['google:ds-filip', 'google:ds-daniel', 'google:ds-ana', 'google:ds-far']) await befriend('google:ds-me', f);
  await call('PUT', '/api/push-token', me, { token: 'a'.repeat(64), platform: 'ios', env: 'production', lang: 'en' });
  // I was at Madonna yesterday afternoon (not recording today yet).
  await at(me, 'madonna');
  await pool.query(`UPDATE locations SET updated_at = updated_at - 20 * 3600 WHERE user_id = 'google:ds-me'`);
  await at(far, 'cervinia');
  await at(stranger, 'madonna');

  // Filip starts: one push, after the grace (0 here), and it's not chatty while I'm not skiing.
  pushes.length = 0;
  await at(filip, 'madonna', { dayStart: nowS() - 30, areaName: 'Madonna di Campiglio' });
  await settle();
  assert.equal(pushes.length, 1);
  assert.equal(pushes[0].msg.title, 'Filip started skiing at Madonna di Campiglio');
  assert.equal(pushes[0].msg.quiet, false);
  assert.equal(pushes[0].msg.data.kind, 'friend_day');

  // Every later update of the same day: nothing new.
  await at(filip, 'madonna', { dayStart: nowS() - 30, areaName: 'Madonna di Campiglio' });
  await at(filip, 'madonna', { areaName: 'Madonna di Campiglio' });
  await settle();
  assert.equal(pushes.length, 1);

  // A friend at another resort starting: I don't hear (and neither does the stranger, not a friend).
  await at(far, 'cervinia', { dayStart: nowS(), areaName: 'Cervinia' });
  await settle();
  assert.equal(pushes.length, 1);

  // Daniel and Ana start within 10 minutes of Filip: held, then one push together.
  await at(daniel, 'madonna', { dayStart: nowS(), areaName: 'Madonna di Campiglio' });
  await at(ana, 'madonna', { dayStart: nowS(), areaName: 'Madonna di Campiglio' });
  await settle();
  assert.equal(pushes.length, 1);
  await age(601);
  // Meanwhile I started recording and I'm going down a run: delivered without a sound.
  await at(me, 'madonna', { activity: 'SKIING' });
  assert.equal(await app.dayStarts.flush(), 1);
  assert.equal(pushes.length, 2);
  assert.equal(pushes[1].msg.title, 'Daniel and Ana are skiing at Madonna di Campiglio');
  assert.equal(pushes[1].msg.quiet, true);

  // Pushed starts don't show again in the app.
  assert.deepEqual((await call('GET', '/api/social', me)).body.skiing, []);

  // Third push of the day is fine; past the cap they wait in the app instead.
  for (let i = 0; i < DAILY_CAP - 1; i++) {
    await pool.query(`UPDATE locations SET day_start = NULL WHERE user_id = 'google:ds-filip'`);
    await age(601);
    await at(filip, 'madonna', { dayStart: nowS() - i, areaName: 'Madonna di Campiglio' });
    await settle();
    await app.dayStarts.flush();
  }
  assert.equal(pushes.length, DAILY_CAP);
  const inApp = (await call('GET', '/api/social', me)).body.skiing;
  assert.equal(inApp.length, 1);
  assert.equal(inApp[0].name, 'Filip');
  assert.equal(inApp[0].areaName, 'Madonna di Campiglio');

  // Turned off: no more notes at all.
  assert.deepEqual((await call('PUT', '/api/notifications', me, { friendDays: false })).body, { friendDays: false });
  await pool.query(`UPDATE locations SET day_start = NULL WHERE user_id = 'google:ds-daniel'`);
  await at(daniel, 'madonna', { dayStart: nowS() + 1, areaName: 'Madonna di Campiglio' });
  await settle();
  const n = (await pool.query(`SELECT count(*) FROM day_start_notices WHERE recipient_id = 'google:ds-me' AND friend_id = 'google:ds-daniel'`)).rows[0].count;
  assert.equal(Number(n), 1);
  assert.deepEqual((await call('PUT', '/api/notifications', me, {})).body, { friendDays: false });
});

test('without push set up: the start shows in the app; old days and stale starts are ignored', async () => {
  const sergiu = await signIn('ds-sergiu', 'Sergiu');
  const filip = await signIn('ds-filip2', 'Filip');
  await befriend('google:ds-sergiu', 'google:ds-filip2');
  await at(sergiu, 'madonna');
  pushes.length = 0;
  // An app reconnecting two hours into its day: not news.
  await at(filip, 'madonna', { dayStart: nowS() - 7200 });
  await settle();
  assert.deepEqual((await call('GET', '/api/social', sergiu)).body.skiing, []);
  // Next morning: a fresh start.
  await pool.query(`UPDATE locations SET day_start = day_start - 86400 WHERE user_id = 'google:ds-filip2'`);
  await at(filip, 'madonna', { dayStart: nowS(), areaName: 'Madonna di Campiglio' });
  await settle();
  assert.equal(pushes.length, 0);
  const s = (await call('GET', '/api/social', sergiu)).body.skiing;
  assert.equal(s.length, 1);
  assert.equal(s[0].friendId, 'google:ds-filip2');

  // On the bus home, 70 km from the resort: his phone no longer reports the ski area. No "already skiing".
  await call('PUT', '/api/location', filip, { lat: 45.95, lon: 10.25, activity: 'MOVING' });
  assert.deepEqual((await call('GET', '/api/social', sergiu)).body.skiing, []);
  // Back at the resort, same day: shows again.
  await at(filip, 'madonna');
  assert.equal((await call('GET', '/api/social', sergiu)).body.skiing.length, 1);
  // Day finished (his phone went quiet over 15 minutes ago): gone.
  await pool.query(`UPDATE locations SET updated_at = updated_at - 16 * 60 WHERE user_id = 'google:ds-filip2'`);
  assert.deepEqual((await call('GET', '/api/social', sergiu)).body.skiing, []);
});

test('review accounts never hear about real people, and never get pushes', async () => {
  const filip = await signIn('ds-filip3', 'Filip');
  await befriend('review:ds-rev', 'google:ds-filip3').catch(async () => {
    await pool.query(`INSERT INTO users (id, name) VALUES ('review:ds-rev', 'Reviewer') ON CONFLICT DO NOTHING`);
    await befriend('review:ds-rev', 'google:ds-filip3');
  });
  await pool.query(`INSERT INTO locations (user_id, lat, lon, updated_at, area) VALUES ('review:ds-rev', 46.22, 10.83, $1, 'madonna')
                    ON CONFLICT (user_id) DO UPDATE SET updated_at = EXCLUDED.updated_at`, [nowS()]);
  pushes.length = 0;
  await at(filip, 'madonna', { dayStart: nowS(), areaName: 'Madonna di Campiglio' });
  await settle();
  const n = (await pool.query(`SELECT count(*) FROM day_start_notices WHERE recipient_id = 'review:ds-rev'`)).rows[0].count;
  assert.equal(Number(n), 0);
  assert.equal(pushes.length, 0);
});
