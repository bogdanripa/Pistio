import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp } from '../server.js';
import { REACTIVATION_SCHEMA, render, rollup } from '../reactivation.js';

const url = process.env.TEST_DATABASE_URL;
test('daily metrics retain aggregates and match notice, account, device and time', { skip: !url }, async t => {
  const db = new pg.Client({ connectionString: url });
  await db.connect();
  t.after(() => db.end());
  await db.query('BEGIN');
  await db.query('CREATE TEMP TABLE logs (id serial, ts timestamptz, user_id text, platform text, device_id text, category text, event text, data jsonb)');
  await db.query(REACTIVATION_SCHEMA.replace('CREATE TABLE', 'CREATE TEMP TABLE'));
  const cutoff = new Date('2026-12-22T00:00:00Z');
  const log = (event, hours, noticeId, action, account = 'userA', device = 'phone') =>
    db.query(`INSERT INTO logs (ts,user_id,platform,device_id,category,event,data)
      VALUES ($1,$2,'ios',$3,$4,$5,$6)`, [new Date(+cutoff - hours * 3600000), account, device,
      event === 'screen' ? 'ui' : ['start','resume'].includes(event) ? 'recording' : 'presence',
      event, JSON.stringify(event === 'access' ? { background: 'granted', notifications: 'not_granted' }
        : { noticeId, action, kind: 'welcome' })]);
  await log('screen', 2);
  await log('access', 1);
  await log('scheduled', 10, 'too-new');
  await log('scheduled', 40, 'a');
  await log('scheduled', 40, 'a');
  await log('interaction', 39, 'a', 'open');
  await log('start', 38);
  await log('scheduled', 80, 'b');
  await log('interaction', 79, 'b', 'decline');
  await log('interaction', 78, 'other', 'open');
  await log('start', 77, null, null, 'userB');
  await log('start', 77, null, null, 'userA', 'tablet');
  await log('resume', 77);
  await log('start', 56);
  await log('scheduled', 120, 'c');
  await log('start', 119);
  await log('interaction', 118, 'c', 'open');
  await rollup(db, cutoff);
  const latest = async () => (await db.query('SELECT * FROM reactivation_daily ORDER BY cutoff DESC LIMIT 1')).rows[0];
  const row = await latest();
  assert.equal(row.access_counts[0].notifications_off, 1);
  assert.deepEqual(row.notification_counts, [{ platform: 'ios', kind: 'welcome', scheduled: 3, accounts: 1,
    interacted: 3, declined: 1, opened: 2, started: 2, after_open: 1 }]);
  const html = render([{ ...row, day: '2026-12-22' }]);
  assert.match(html, /Welcome/);
  assert.match(html, /1 <small>50.0%/);
  assert.doesNotMatch(html, /NaN|undefined|userA|phone|noticeId/);
  await log('start', 76);
  await rollup(db, cutoff);
  assert.equal((await latest()).notification_counts[0].started, 3);
  assert.equal((await db.query('SELECT * FROM reactivation_daily')).rowCount, 6);
  await db.query('DELETE FROM logs');
  await rollup(db, new Date('2027-01-15T00:00:00Z'));
  const saved = (await db.query("SELECT * FROM reactivation_daily WHERE cutoff = '2026-12-22'")).rows[0];
  assert.equal(saved.notification_counts[0].started, 3);
  assert.doesNotMatch(JSON.stringify(saved), /userA|phone|noticeId/);
});

test('dashboard rejects unauthorized readers and serves aggregate HTML only', async t => {
  const env = {};
  const pool = { query: async () => ({ rows: [{ day: '2026-12-22', access_counts: [], notification_counts: [] }] }) };
  let client;
  const verify = async (token, provider) => {
    if (provider !== 'google' || token === 'expired') throw Error('invalid');
    return { audience: token === 'other-client' ? 'wrong' : client, emailVerified: token !== 'unverified',
      email: token === 'other' ? 'other@gmail.com' : 'owner@gmail.com' };
  };
  const server = http.createServer(createApp({ env, pool, verify }));
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const endpoint = 'http://127.0.0.1:' + server.address().port + '/api/admin/reactivation';
  const post = (credential, origin = 'https://pistioapp.com') => fetch(endpoint, {
    method: 'POST', headers: { origin, 'content-type': 'application/json' }, body: JSON.stringify({ credential }),
  });
  assert.equal((await fetch(endpoint)).status, 404);
  env.ANALYTICS_EMAIL = 'owner@gmail.com';
  const login = await (await fetch(endpoint)).text();
  assert.match(login, /accounts.google.com\/gsi\/client/);
  assert.doesNotMatch(login, /owner@gmail|Week ending/);
  client = login.match(/data-client_id="([^"]+)"/)[1];
  assert.equal((await post('owner', 'https://other.example')).status, 403);
  for (const token of ['other', 'unverified', 'other-client']) assert.equal((await post(token)).status, 403);
  assert.equal((await post('expired')).status, 401);
  const signedIn = await post('owner');
  assert.equal(signedIn.status, 204);
  const cookie = signedIn.headers.get('set-cookie');
  assert.match(cookie, /Secure; HttpOnly; SameSite=Strict/);
  const response = await fetch(endpoint, { headers: { cookie: cookie.split(';')[0] } });
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('cache-control'), 'no-store');
  assert.match(await response.text(), /Week ending before 2026-12-22 UTC/);
  const expired = await fetch(endpoint, { headers: { cookie: '__Secure-pistioAnalytics=expired' } });
  assert.doesNotMatch(await expired.text(), /Week ending/);
});
