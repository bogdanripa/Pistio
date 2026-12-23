// Test accounts for the build Mac, without a database: a fake pool records the queries.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createApp } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { testConfig, testKeyMatches, testUser, worldOf, worldSql, isSandbox, TEST_PREFIX } from '../testaccounts.js';
import { sameWorld } from '../rideshare.js';

const KEY = 'k'.repeat(20) + '-0123456789abcdef';
const ENV = { PISTIO_TEST_KEY: KEY };

test('config needs a key of at least 32 characters', () => {
  assert.equal(testConfig({}), null);
  assert.equal(testConfig({ PISTIO_TEST_KEY: 'short' }), null);
  assert.equal(testConfig({ PISTIO_TEST_KEY: ' '.repeat(40) }), null);
  assert.deepEqual(testConfig(ENV), { key: KEY });
});

test('key check is exact', () => {
  const cfg = testConfig(ENV);
  assert.ok(testKeyMatches(cfg, KEY));
  assert.ok(!testKeyMatches(cfg, KEY + ' '));
  assert.ok(!testKeyMatches(cfg, KEY.toUpperCase()));
  assert.ok(!testKeyMatches(cfg, ''));
  assert.ok(!testKeyMatches(cfg, undefined));
  assert.ok(!testKeyMatches(null, KEY));
});

test('slots: lowercase letters and digits only, never a real Google id', () => {
  assert.deepEqual(testUser('a'), { id: 'google:pistio-test-a', name: 'Test A' });
  assert.deepEqual(testUser('phone2'), { id: 'google:pistio-test-phone2', name: 'Test PHONE2' });
  for (const bad of ['', 'A', 'a b', 'a:b', '../x', 'a%', 'x'.repeat(17), 7, null, undefined]) assert.equal(testUser(bad), null, String(bad));
  // Real Google subs are digits only, so `google:pistio-test-…` can never be a real person.
  assert.ok(!/^\d+$/.test(testUser('a').id.slice('google:'.length)));
});

test('three worlds that never mix', () => {
  assert.equal(worldOf('google:1234'), 'real');
  assert.equal(worldOf('apple:abc'), 'real');
  assert.equal(worldOf('review:play'), 'review');
  assert.equal(worldOf(TEST_PREFIX + 'a'), 'test');
  assert.ok(sameWorld(TEST_PREFIX + 'a', TEST_PREFIX + 'b'));
  assert.ok(!sameWorld(TEST_PREFIX + 'a', 'google:1234'));
  assert.ok(!sameWorld(TEST_PREFIX + 'a', 'review:play'));
  assert.ok(sameWorld('google:1', 'apple:2'));
  assert.ok(isSandbox('review:x') && isSandbox(TEST_PREFIX + 'x') && !isSandbox('google:1'));
  assert.match(worldSql('user_id'), /user_id LIKE 'google:pistio-test-%' THEN 'test'/);
});

async function withApp(env, fn, limit) {
  const queries = [];
  const pool = {
    query: async (text, params = []) => {
      queries.push({ text, params });
      if (/^INSERT INTO users/.test(text.trim())) return { rows: [{ name: params[1], existed: false }], rowCount: 1 };
      if (/^SELECT .* AS picture FROM users/.test(text.trim())) return { rows: [{ picture: null }], rowCount: 1 };
      return { rows: [], rowCount: 1 };
    },
  };
  const logs = [];
  const orig = console.log;
  console.log = (...a) => logs.push(a.join(' '));
  const app = createApp({ pool, env, overpass: {}, latestApk: async () => null, ...(limit ? { testLimit: limit } : {}) });
  const server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const post = async (body) => {
    const r = await fetch(`${base}/api/auth/test`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    return { status: r.status, body: await r.json() };
  };
  try { await fn({ post, queries, logs }); } finally { console.log = orig; server.close(); }
}

test('endpoint is 404 without a key on the server', async () => {
  await withApp({}, async ({ post, queries }) => {
    assert.equal((await post({ key: KEY, slot: 'a' })).status, 404);
    assert.equal(queries.length, 0);
  });
  await withApp({ PISTIO_TEST_KEY: 'too-short' }, async ({ post }) => {
    assert.equal((await post({ key: 'too-short', slot: 'a' })).status, 404);
  });
});

test('wrong key: 401, nothing written, key never logged', async () => {
  await withApp(ENV, async ({ post, queries, logs }) => {
    const r = await post({ key: 'guess-guess-guess-guess-guess-guess', slot: 'a' });
    assert.equal(r.status, 401);
    assert.equal(queries.length, 0);
    assert.ok(!logs.some((l) => l.includes('guess-guess')));
  });
});

test('bad slot: 400, nothing written', async () => {
  await withApp(ENV, async ({ post, queries }) => {
    assert.equal((await post({ key: KEY, slot: '1234; DROP' })).status, 400);
    assert.equal(queries.length, 0);
  });
});

test('right key: a session for google:pistio-test-<slot>, key never logged', async () => {
  await withApp(ENV, async ({ post, queries, logs }) => {
    const r = await post({ key: KEY, slot: 'b' });
    assert.equal(r.status, 200);
    assert.ok(r.body.token.length > 20);
    assert.equal(r.body.user.id, 'google:pistio-test-b');
    assert.equal(r.body.user.name, 'Test B');
    assert.ok(queries.some((q) => /INSERT INTO sessions/.test(q.text) && q.params[1] === 'google:pistio-test-b'));
    assert.ok(logs.some((l) => l.includes('test sign-in: ok')));
    assert.ok(!logs.some((l) => l.includes(KEY)));
  });
});

test('rate limited per IP', async () => {
  await withApp(ENV, async ({ post }) => {
    assert.equal((await post({ key: 'x', slot: 'a' })).status, 401);
    assert.equal((await post({ key: 'y', slot: 'a' })).status, 401);
    assert.equal((await post({ key: KEY, slot: 'a' })).status, 429);
  }, createRateLimiter({ max: 2, windowMs: 60_000 }));
});
