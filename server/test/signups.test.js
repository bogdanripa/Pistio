// Runs against a real Postgres: TEST_DATABASE_URL=postgres://... node --test test/signups.test.js
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { TEST_PREFIX } from '../testaccounts.js';

const KEY = 'k'.repeat(40);
const ENV = { WA_GATEWAY_URL: 'https://gateway.test/api', WA_GATEWAY_TOKEN: 'secret', SIGNUP_WHATSAPP_TO: '40700000000', PISTIO_TEST_KEY: KEY,
  PISTIO_REVIEW_EMAIL: 'review@pistio.app', PISTIO_REVIEW_PASSWORD: 'test-only' };
const verify = async (t, provider) => ({ id: `${provider}:${t}`, name: provider === 'apple' ? 'Skier' : `Ana ${t}` });
let pool;

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
});
after(() => pool.end());

/** Runs [fn] with a server; `answers` are the gateway's, one per call, the last one repeated. */
async function withApp(fn, { env = ENV, answers = [200], nameWait = { every: 20, named: 40, unnamed: 80 } } = {}) {
  const sent = [], errors = [];
  const fetchImpl = async (url, options) => {
    const status = answers[Math.min(sent.length, answers.length - 1)];
    const b = JSON.parse(options.body);
    sent.push({ url, auth: options.headers.authorization, to: b.to, text: b.text.body });
    if (status === 'hang') return new Promise(() => {});
    return new Response('', { status });
  };
  const server = http.createServer(createApp({ pool, env, verify, overpass: {}, latestApk: async () => null,
    signupOptions: { fetchImpl, retryMs: [1, 1], nameWait, log: { error: (...a) => errors.push(a.join(' ')) } } }));
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const post = async (path, body, token, method = 'POST') => {
    const r = await fetch(`http://127.0.0.1:${server.address().port}${path}`, { method,
      headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) }, body: JSON.stringify(body) });
    return { status: r.status, body: await r.json() };
  };
  try { await fn({ post, sent, errors }); } finally { server.close(); }
}
const settle = () => new Promise((r) => setTimeout(r, 250));

test('one message per new account, not per sign-in, with the name', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '1' })).status, 200);
    await settle();
    assert.deepEqual(sent, [{ url: 'https://gateway.test/api/gepetel/messages', auth: 'Bearer secret', to: '40700000000', text: '🎿 New Pistio account: Ana 1 (Google, in the app).\n1 skier so far.' }]);

    await post('/api/session', { idToken: '1' });
    await post('/api/session', { idToken: '2', provider: 'apple' });
    await settle();
    assert.deepEqual(sent.slice(1).map((s) => s.text), ['🎿 New Pistio account, no name yet (Apple, in the app).\n2 skiers so far.']);
  });
});

test('waits for the name they pick on the first screen', async () => {
  await withApp(async ({ post, sent }) => {
    for (const [idToken, provider, name] of [['8', 'apple', 'Gabriel'], ['9', 'google', 'Annie\nB.']]) {
      const { token } = (await post('/api/session', { idToken, provider })).body;
      await new Promise((r) => setTimeout(r, 10));
      assert.equal((await post('/api/me', { name }, token, 'PUT')).status, 200);
      await settle();
    }
    assert.deepEqual(sent.map((s) => s.text.split('\n')[0]),
      ['🎿 New Pistio account: Gabriel (Apple, in the app).', '🎿 New Pistio account: Annie B. (Google, in the app).']);
    await pool.query(`DELETE FROM users WHERE id IN ('apple:8', 'google:9')`);
  }, { nameWait: { every: 20, named: 5000, unnamed: 5000 } }); // long enough for a slow machine to send the name
});

test('an account made on an invite page counts too', async () => {
  await withApp(async ({ post, sent }) => {
    const { token } = (await post('/api/session', { idToken: '1' })).body;
    await post('/api/invites', { id: 'inv-signup', expiresAt: Date.now() / 1000 + 86400 }, token);
    assert.equal((await post('/api/invites/inv-signup/web', { credential: '3' })).status, 200);
    await settle();
    assert.deepEqual(sent.map((s) => s.text), ['🎿 New Pistio account: Ana 3 (Google, on an invite page).\n3 skiers so far.']);
  });
});

test('store reviewers and test accounts send nothing', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/auth/test', { key: KEY, slot: 'a' })).body.user.id, `${TEST_PREFIX}a`);
    assert.equal((await post('/api/auth/review', { email: ENV.PISTIO_REVIEW_EMAIL, password: ENV.PISTIO_REVIEW_PASSWORD })).status, 200);
    await settle();
    assert.deepEqual(sent, []);
  });
});

test('signing up does not wait for the message', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '4' })).status, 200);
    await settle();
    assert.equal(sent.length, 1);
  }, { answers: ['hang'] });
});

test('tries again when the gateway is down, then gives up', async () => {
  await withApp(async ({ post, sent, errors }) => {
    await post('/api/session', { idToken: '5' });
    await settle();
    assert.equal(sent.length, 2);
    assert.deepEqual(errors, []);
  }, { answers: [502, 200] });
  await withApp(async ({ post, sent, errors }) => {
    assert.equal((await post('/api/session', { idToken: '6' })).status, 200);
    await settle();
    assert.equal(sent.length, 3);
    assert.deepEqual(errors, ['sign-up notice: status 502']);
  }, { answers: [502] });
});

test('off unless both settings are there', async () => {
  await withApp(async ({ post, sent }) => {
    assert.equal((await post('/api/session', { idToken: '7' })).status, 200);
    await settle();
    assert.deepEqual(sent, []);
  }, { env: { ...ENV, WA_GATEWAY_TOKEN: '' } });
});
