// Campaign links: what counts as a click, where it leads, and the staff's list.
// Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { campaignRoutes } from '../campaigns.js';

const CLIENT = '1034522380993-5hkufctglrlm0ssbnrp7e972ur8i04mg.apps.googleusercontent.com';
const PHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 26_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148';
let pool, server, base;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);
  const verify = async (t) => ({ id: `google:${t}`, email: `${t}@example.com`, emailVerified: true, audience: CLIENT });
  server = http.createServer(createApp({ pool, verify, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    env: { ANALYTICS_EMAIL: 'owner@example.com', EVENTS_STAFF: 'helper@example.com' }, dayStartTiming: { sweepMs: 0 } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r)); base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

/** Follows a campaign link: to the homepage, with the link's query. */
async function click(path, { agent = PHONE, method = 'GET', ip = '1.1.1.1', ...headers } = {}) {
  const r = await fetch(base + path, { method, redirect: 'manual', headers: { 'user-agent': agent, 'cf-connecting-ip': ip, ...headers } });
  assert.deepEqual([r.status, r.headers.get('location'), r.headers.get('cache-control')], [302, `/${path.match(/\?.*/)?.[0] ?? ''}`, 'no-store'], path);
}
async function api(body, who = 'owner') {
  const r = await fetch(`${base}/api/admin/campaigns`, { method: body ? 'POST' : 'GET', headers: { 'content-type': 'application/json', origin: 'https://pistioapp.com', cookie: `__Secure-pistioStaff=${who}` }, body: body && JSON.stringify(body) });
  return { status: r.status, body: await r.json() };
}
const clicks = async () => Object.fromEntries((await api()).body.campaigns.map((c) => [c.code, c.clicks]));

test('every click counts for its own campaign, and leads to the homepage', async () => {
  await click('/c-madonna'); await click('/c-Madonna/?fbclid=1'); await click('/c-friends');
  assert.deepEqual(await clicks(), { madonna: 2, friends: 1 });
});

test('what the ad adds to its link reaches the homepage unchanged', async () => {
  const query = '?fbclid=IwAR0_a-B&utm_source=ig&utm_campaign=Madonna%20reel&next=//evil.example';
  await click(`/c-query${query}`); await click(`/c-query/${query}`); await click(`/c-query${query}`, { method: 'HEAD' });
  assert.equal((await clicks()).query, 2);
  await pool.query("DELETE FROM campaigns WHERE code = 'query'");
});

test('inside Instagram and Facebook people count; what previews a link, or loads it ahead, does not', async () => {
  await click('/c-ad', { agent: `${PHONE} Instagram 410.0.0.29.70 (iPhone17,1; iOS 26_1)` });
  await click('/c-ad', { agent: `${PHONE} [FBAN/FBIOS;FBAV/500.0.0.0]` });
  for (const agent of ['WhatsApp/2.24.20.89 A', 'facebookexternalhit/1.1 Facebot Twitterbot/1.0', 'meta-externalagent/1.1 (+https://developers.facebook.com/docs/sharing/webmasters/crawler)', 'TelegramBot (like TwitterBot)', 'Slackbot-LinkExpanding 1.0', '']) await click('/c-ad', { agent });
  await click('/c-ad', { 'sec-purpose': 'prefetch;prerender' }); await click('/c-ad', { method: 'HEAD' });
  assert.equal((await clicks()).ad, 2);
});

test('Meta checking an ad does not count, even as an ordinary browser', async () => {
  const had = (await clicks()).ad, query = '?fbclid=x';
  for (const ip of ['2a03:2880:f800:1::', '173.252.95.10', '31.13.127.1']) await click(`/c-ad${query}`, { ip });
  assert.equal((await clicks()).ad, had);
  for (const ip of ['2a02:2f0e:1::5', '151.38.1.1', 'unknown']) await click(`/c-ad${query}`, { ip });
  assert.equal((await clicks()).ad, had + 3);
});

test('nobody fills the list with made-up codes, and what cannot be a code still opens the homepage', async () => {
  const had = Object.keys(await clicks()).length;
  await click('/c-a.b'); await click(`/c-${'x'.repeat(61)}`);
  assert.equal(Object.keys(await clicks()).length, had);
  for (let i = 0; i < 25; i++) await click(`/c-junk${i}`, { ip: '6.6.6.6' });
  assert.equal(Object.keys(await clicks()).length, had + 20);
  await click('/c-madonna', { ip: '6.6.6.6' }); assert.equal((await clicks()).madonna, 3, 'known ones still count');
  await pool.query("DELETE FROM campaigns WHERE code LIKE 'junk%'");
});

test('a failing database costs a count, not the visit', async () => {
  let to; const { routes } = campaignRoutes({ q: async () => { throw new Error('down'); }, log: { error() {} } });
  await routes['GET /c-:code']({ url: '/c-ad', headers: { 'user-agent': PHONE, 'cf-connecting-ip': '1.1.1.1' } }, null, { code: 'ad' }, { writeHead: (s, h) => { to = [s, h.location]; }, end() {} });
  assert.deepEqual(to, [302, '/']);
});

test('the owner sees clicks by period, names campaigns and removes them', async () => {
  assert.equal((await api(undefined, 'helper')).status, 403);
  await pool.query("INSERT INTO campaign_clicks SELECT 'madonna', (now() AT TIME ZONE 'Europe/Bucharest')::date - n, 10 FROM unnest(ARRAY[6, 7]) n");
  const one = async () => (await api()).body.campaigns.find((c) => c.code === 'madonna');
  const c = await one(); assert.deepEqual([c.name, c.clicks, c.today, c.week], [null, 23, 3, 13]); assert.ok(Math.abs(c.last - Date.now() / 1000) < 60);
  assert.equal((await api({ code: 'madonna', name: '  ' })).status, 400);
  assert.equal((await api({ code: 'nope', name: 'x' })).status, 404);
  assert.equal((await api({ code: 'madonna', name: ' Reel, Madonna ' })).status, 200);
  await click('/c-madonna'); assert.deepEqual([(await one()).name, (await one()).clicks], ['Reel, Madonna', 24]);
  assert.equal((await api({ code: 'madonna', remove: true })).status, 200);
  assert.equal(await one(), undefined);
});
