// Website download flow: latest APK redirect and iOS TestFlight requests.
// Runs against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createApkResolver } from '../apk.js';
import { createRateLimiter } from '../testflight.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base;
const notices = [];
let githubCalls = 0;

const releases = [
  { draft: true, tag_name: 'v1.0.0-android-9', assets: [{ name: 'Pistio-1.0.0-9.apk', browser_download_url: 'https://x/9.apk', size: 9, updated_at: '2026-12-20T00:00:00Z' }] },
  { draft: false, tag_name: 'v1.0.0-android-3', assets: [{ name: 'Pistio-1.0.0-3.apk', browser_download_url: 'https://x/3.apk', size: 3, updated_at: '2026-12-17T17:00:00Z' }] },
  { draft: false, tag_name: 'v1.0.0-android-4', assets: [
    { name: 'notes.txt', browser_download_url: 'https://x/notes', size: 1, updated_at: '2026-12-18T00:00:00Z' },
    { name: 'Pistio-1.0.0-4.apk', browser_download_url: 'https://x/4.apk', size: 4, updated_at: '2026-12-17T18:00:00Z' }] },
];

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  const latestApk = createApkResolver({ fetchImpl: async () => { githubCalls++; return new Response(JSON.stringify(releases)); } });
  server = http.createServer(createApp({
    pool, latestApk,
    notifyTestflight: async (r) => { notices.push(r); return null; },
    testflightLimit: createRateLimiter({ max: 4, windowMs: 60000 }),
  }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

const post = async (body, ip = '1.1.1.1') => {
  const r = await fetch(base + '/api/testflight', {
    method: 'POST', headers: { 'content-type': 'application/json', 'x-forwarded-for': ip }, body: JSON.stringify(body),
  });
  return { status: r.status, body: await r.json() };
};
const settle = () => new Promise((r) => setTimeout(r, 50));

test('the APK link redirects to the newest published build, cached', async () => {
  const r = await fetch(base + '/download/pistio.apk', { redirect: 'manual' });
  assert.equal(r.status, 302);
  assert.equal(r.headers.get('location'), 'https://x/4.apk');
  const info = await (await fetch(base + '/api/android/latest')).json();
  assert.deepEqual(info, { available: true, version: '1.0.0 (4)', size: 4, url: '/download/pistio.apk', playTest: false });
  assert.equal(githubCalls, 1);
});

test('no published APK answers 503', async () => {
  const s = http.createServer(createApp({ pool, latestApk: createApkResolver({ fetchImpl: async () => new Response('[]') }) }));
  await new Promise((r) => s.listen(0, '127.0.0.1', r));
  const r = await fetch(`http://127.0.0.1:${s.address().port}/download/pistio.apk`, { redirect: 'manual' });
  assert.equal(r.status, 503);
  s.close();
});

test('a TestFlight request is stored and notified once a day per email', async () => {
  assert.deepEqual((await post({ email: ' Ana@Example.com ', name: 'Ana', t: 5000 })).body, { ok: true });
  await settle();
  assert.equal(notices.length, 1);
  assert.equal(notices[0].email, 'ana@example.com');
  await post({ email: 'ana@example.com', t: 5000 }, '2.2.2.2');
  await settle();
  assert.equal(notices.length, 1, 'repeat within a day is stored but not re-sent');
  const rows = (await pool.query('SELECT email, notified_at FROM testflight_requests ORDER BY id')).rows;
  assert.equal(rows.length, 2);
  assert.ok(rows[0].notified_at);
});

test('Android Play test requests carry their platform and dedupe separately from iOS', async () => {
  const n = notices.length;
  await post({ email: 'ana@example.com', platform: 'android', t: 5000 }, '4.4.4.4');
  await settle();
  assert.equal(notices.length, n + 1);
  assert.equal(notices.at(-1).platform, 'android');
  const row = (await pool.query(`SELECT platform FROM testflight_requests ORDER BY id DESC LIMIT 1`)).rows[0];
  assert.equal(row.platform, 'android');
});

test('bad emails are refused; honeypot and too-fast forms are quietly dropped', async () => {
  assert.equal((await post({ email: 'not-an-email', t: 5000 }, '3.3.3.3')).status, 400);
  const before = (await pool.query('SELECT count(*)::int AS n FROM testflight_requests')).rows[0].n;
  assert.equal((await post({ email: 'bot@spam.com', website: 'http://spam', t: 5000 }, '3.3.3.3')).status, 200);
  assert.equal((await post({ email: 'bot2@spam.com', t: 200 }, '3.3.3.3')).status, 200);
  const after = (await pool.query('SELECT count(*)::int AS n FROM testflight_requests')).rows[0].n;
  assert.equal(after, before);
});

test('rate limited per IP', async () => {
  for (let i = 0; i < 4; i++) assert.equal((await post({ email: `p${i}@x.com`, t: 5000 }, '9.9.9.9')).status, 200);
  assert.equal((await post({ email: 'p5@x.com', t: 5000 }, '9.9.9.9')).status, 429);
});
