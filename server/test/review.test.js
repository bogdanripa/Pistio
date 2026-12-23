// Store reviewer sign-in, without a database: a fake pool records the queries.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createApp } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { reviewConfig, reviewCredentialsMatch, seedReviewFriends, REVIEW_USER, REVIEW_FRIENDS, REVIEW_AREA } from '../review.js';

const ENV = { PISTIO_REVIEW_EMAIL: 'Reviewer@Example.com', PISTIO_REVIEW_PASSWORD: 's3cret pass' };

test('config needs both variables', () => {
  assert.equal(reviewConfig({}), null);
  assert.equal(reviewConfig({ PISTIO_REVIEW_EMAIL: 'a@b.c' }), null);
  assert.equal(reviewConfig({ PISTIO_REVIEW_PASSWORD: 'x' }), null);
  assert.equal(reviewConfig({ PISTIO_REVIEW_EMAIL: '  ', PISTIO_REVIEW_PASSWORD: 'x' }), null);
  assert.deepEqual(reviewConfig(ENV), { email: 'Reviewer@Example.com', password: 's3cret pass' });
});

test('credentials: email ignores case and spaces, password is exact', () => {
  const cfg = reviewConfig(ENV);
  assert.ok(reviewCredentialsMatch(cfg, ' reviewer@example.com ', 's3cret pass'));
  assert.ok(!reviewCredentialsMatch(cfg, 'reviewer@example.com', 'S3cret pass'));
  assert.ok(!reviewCredentialsMatch(cfg, 'reviewer@example.com', 's3cret pass '));
  assert.ok(!reviewCredentialsMatch(cfg, 'other@example.com', 's3cret pass'));
  assert.ok(!reviewCredentialsMatch(cfg, 'reviewer@example.com', ''));
  assert.ok(!reviewCredentialsMatch(cfg, undefined, 's3cret pass'));
  assert.ok(!reviewCredentialsMatch(null, 'reviewer@example.com', 's3cret pass'));
});

test('seeding only touches review: ids and places friends at Campiglio, fresh', async () => {
  const calls = [];
  await seedReviewFriends(async (text, params) => { calls.push({ text, params }); return { rows: [], rowCount: 1 }; }, 1000);
  assert.ok(calls.length > 0);
  for (const c of calls) {
    const ids = c.params.filter((p) => typeof p === 'string' && p.includes(':') && !p.startsWith('{'));
    assert.ok(ids.length > 0, c.text);
    for (const id of ids) assert.ok(id.startsWith('review:'), id);
  }
  const friendIds = REVIEW_FRIENDS.map((f) => f.id);
  assert.deepEqual(friendIds, ['review:friend-1', 'review:friend-2']);
  assert.deepEqual(REVIEW_FRIENDS.map((f) => f.name), ['Elena', 'Marco']);
  const locs = calls.filter((c) => /INSERT INTO locations/.test(c.text) && friendIds.includes(c.params[0]));
  assert.equal(locs.length, 2);
  for (const l of locs) {
    assert.ok(l.params.includes(1000), 'updated now');
    assert.ok(l.params.includes(REVIEW_AREA));
    assert.ok(Math.abs(l.params[1] - 46.23) < 0.02 && Math.abs(l.params[2] - 10.83) < 0.02);
  }
  // Marco is navigating to Elena, so the reviewer sees "Heading to Elena · ETA ~7 min".
  const marco = JSON.parse(locs[1].params.at(-1));
  assert.deepEqual(marco, { name: 'Elena', lat: 46.2305, lon: 10.8235, kind: 'friend', etaAt: 1420 });
  assert.equal(locs[0].params.at(-1), null);
  const friendships = calls.filter((c) => /INSERT INTO friendships/.test(c.text));
  assert.equal(friendships.length, 2);
  for (const f of friendships) assert.match(f.text, /\(\$1, \$2, \$3\), \(\$2, \$1, \$3\)/);
});

/** The app on a fake pool that answers just enough for startSession. */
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
  const app = createApp({ pool, env, overpass: {}, latestApk: async () => null, ...(limit ? { reviewLimit: limit } : {}) });
  const server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const post = async (body) => {
    const r = await fetch(`${base}/api/auth/review`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    return { status: r.status, body: await r.json() };
  };
  try { await fn({ post, queries, logs }); } finally { console.log = orig; server.close(); }
}

test('endpoint is 404 when the account is not configured', async () => {
  await withApp({ PISTIO_REVIEW_EMAIL: 'a@b.c' }, async ({ post, queries }) => {
    const r = await post({ email: 'a@b.c', password: 'x' });
    assert.equal(r.status, 404);
    assert.equal(queries.length, 0);
  });
});

test('wrong password: 401, nothing written, logged without the password', async () => {
  await withApp(ENV, async ({ post, queries, logs }) => {
    const r = await post({ email: 'reviewer@example.com', password: 'guess-123' });
    assert.equal(r.status, 401);
    assert.equal(r.body.error, 'bad_credentials');
    assert.equal(queries.length, 0);
    assert.ok(logs.some((l) => l.includes('failed') && l.includes('reviewer@example.com')));
    assert.ok(!logs.some((l) => l.includes('guess-123')));
  });
});

test('right credentials: a session for review:play, friends seeded, password never logged', async () => {
  await withApp(ENV, async ({ post, queries, logs }) => {
    const r = await post({ email: 'REVIEWER@example.com', password: 's3cret pass' });
    assert.equal(r.status, 200);
    assert.equal(typeof r.body.token, 'string');
    assert.ok(r.body.token.length > 20);
    assert.deepEqual(r.body.user, { id: REVIEW_USER.id, name: 'Play Reviewer' });
    assert.ok(queries.some((q) => /INSERT INTO sessions/.test(q.text) && q.params[1] === 'review:play'));
    assert.ok(queries.some((q) => /INSERT INTO friendships/.test(q.text)));
    for (const q of queries) for (const p of q.params) if (typeof p === 'string' && /^[a-z]+:/.test(p)) assert.ok(p.startsWith('review:'), p);
    assert.ok(logs.some((l) => l.includes('ok')));
    assert.ok(!logs.some((l) => l.includes('s3cret')));
  });
});

test('rate limited per IP', async () => {
  await withApp(ENV, async ({ post }) => {
    assert.equal((await post({ email: 'x@y.z', password: 'a' })).status, 401);
    assert.equal((await post({ email: 'x@y.z', password: 'b' })).status, 401);
    assert.equal((await post({ email: 'reviewer@example.com', password: 's3cret pass' })).status, 429);
  }, createRateLimiter({ max: 2, windowMs: 60_000 }));
});
