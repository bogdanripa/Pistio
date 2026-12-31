// Runs against a real Postgres: TEST_DATABASE_URL=postgres://... node --test test/skidays.test.js
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';

const KEY = 'k'.repeat(40);
const ENV = { WA_GATEWAY_URL: 'https://gateway.test/api', WA_GATEWAY_TOKEN: 'secret', SIGNUP_WHATSAPP_TO: '40700000000', PISTIO_TEST_KEY: KEY };
let pool;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
});
after(() => pool.end());

const settle = () => new Promise((r) => setTimeout(r, 200));
const nowS = () => Date.now() / 1000;
let nextId = 0;
const start = (ts = nowS(), area = 'ska-728ca28d6c') => ({ id: `e${nextId++}`, ts, category: 'recording', event: 'start', area });
const end = (ts = nowS(), area = 'ska-728ca28d6c') => ({ ...start(ts, area), event: 'day_finished' });

async function withApp(fn, env = ENV) {
  const sent = [];
  const fetchImpl = async (_url, o) => { const b = JSON.parse(o.body); sent.push({ to: b.to, text: b.text.body }); return new Response('', { status: 200 }); };
  const server = http.createServer(createApp({ pool, env, overpass: {}, resortBoxes: new Map([['ska-728ca28d6c', [45.3, 25.4, 45.5, 25.6]]]), latestApk: async () => null, verify: async (t) => ({ id: `google:${t}`, name: `Ana ${t}` }),
    signupOptions: { fetchImpl: async () => new Response('') }, skiDayOptions: { fetchImpl, retryMs: [], endWaitMs: 100 } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const post = async (path, body, token) => (await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method: 'POST',
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) }, body: JSON.stringify(body) })).json();
  const logs = async (token, ...events) => { const r = await post('/api/logs', { deviceId: 'phone', platform: 'ios', events }, token); await settle(); return r; };
  try { await fn({ post, logs, sent, signIn: async (t) => (await post('/api/session', { idToken: t })).token }); } finally { server.close(); }
}

test('one message per person per day, with their name and the ski area', async () => {
  await withApp(async ({ logs, sent, signIn }) => {
    const ana = await signIn('1'), ben = await signIn('2'), noName = await signIn('5'), first = start();
    await pool.query(`UPDATE users SET name = 'Skier' WHERE id = 'google:5'`);
    assert.equal((await logs(ana, { id: 'x', ts: nowS(), category: 'app', event: 'start' }, first)).stored, 2);
    assert.deepEqual(sent, [{ to: '40700000000', text: '⛷️ Ana 1 started their ski day at Pârtia Kalinderu.' }]);
    // The resort's live status starts from it too (live.js dayStarted).
    assert.ok((await pool.query('SELECT here_at FROM live_areas WHERE area = $1', ['ska-728ca28d6c'])).rows[0].here_at >= first.ts);
    await logs(ana, first); // the phone sends it again
    await logs(ana, start()); // stopped and started again
    assert.equal(sent.length, 1);
    await logs(ben, start(nowS(), null), start());
    await logs(noName, start(nowS(), 'not one of ours'));
    assert.deepEqual(sent.slice(1).map((s) => s.text), ['⛷️ Ana 2 started their ski day.', '⛷️ Someone started their ski day.']);
  });
});

test('yesterday does not hide today, and a late one says when', async () => {
  await withApp(async ({ logs, sent, signIn }) => {
    const eva = await signIn('3');
    await logs(eva, start(nowS() - 3 * 86400));
    assert.equal(sent.length, 0);
    await logs(eva, start(nowS() - 23 * 3600));
    assert.match(sent[0].text, /^⛷️ Ana 3 started their ski day at Pârtia Kalinderu, at \d\d:\d\d Romanian time\.$/);
    await pool.query(`UPDATE logs SET ts = ts - interval '1 day' WHERE user_id = 'google:3'`);
    await logs(eva, start());
    assert.equal(sent.length, 2);
  });
});

test('the end of a day, at the ski area where it started', async () => {
  await withApp(async ({ logs, sent, signIn }) => {
    const ina = await signIn('6'), last = end(nowS(), null), texts = () => sent.map((s) => s.text);
    await logs(ina, start(nowS() - 600), last);
    assert.deepEqual(texts(), ['⛷️ Ana 6 started their ski day at Pârtia Kalinderu.', '🏁 Ana 6 ended their ski day at Pârtia Kalinderu.']);
    await logs(ina, last); // the phone sends it again
    await logs(ina, { ...start(), event: 'discard' }, { ...start(), event: 'stop' });
    assert.equal(sent.length, 2);
    // Finished by mistake and started again at once: only the real end counts.
    const oana = await signIn('7'), t = nowS();
    await logs(oana, start(t - 7200), end(t - 3600), start(t - 3599.95), end(t));
    assert.deepEqual(texts().slice(2).map((t) => t.replace(/, at \d\d:\d\d Romanian time/, '')), ['⛷️ Ana 7 started their ski day at Pârtia Kalinderu.', '🏁 Ana 7 ended their ski day at Pârtia Kalinderu.']);
    // Sent hours later by a phone that was offline.
    await logs(await signIn('8'), end(nowS() - 7200));
    assert.match(sent.at(-1).text, /^🏁 Ana 8 ended their ski day at Pârtia Kalinderu, at \d\d:\d\d Romanian time\.$/);
  });
});

test('nothing for test accounts, phones without an account, or with it switched off', async () => {
  await withApp(async ({ post, logs, sent }) => {
    await logs((await post('/api/auth/test', { key: KEY, slot: 'a' })).token, start(), end());
    await logs(null, start(), end());
    assert.deepEqual(sent, []);
  });
  await withApp(async ({ logs, sent, signIn }) => {
    assert.equal((await logs(await signIn('4'), start())).stored, 1);
    assert.deepEqual(sent, []);
  }, { ...ENV, WA_GATEWAY_TOKEN: '' });
});
