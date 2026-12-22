// Signing out, and sign-ins that stop working. Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import crypto from 'node:crypto';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { IDLE_DAYS, REVIEW_IDLE_DAYS } from '../sessions.js';

let pool, server, base, app;
const verify = async (t) => ({ id: `google:${t}`, name: t, email: null });
const hash = (t) => crypto.createHash('sha256').update(t).digest('hex');

before(async () => {
  pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool); await migrate(pool);  // a second start changes nothing
  app = createApp({ pool, verify, env: { PISTIO_REVIEW_EMAIL: 'r@example.com', PISTIO_REVIEW_PASSWORD: 'long-enough-password' },
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 }, briefingTiming: { sweepMs: 0 } });
  server = http.createServer(app);
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(async () => { server.close(); await pool.end(); });

async function call(method, path, token, body) {
  const r = await fetch(base + path, { method, body: body && JSON.stringify(body),
    headers: { 'content-type': 'application/json', ...(token ? { authorization: `Bearer ${token}` } : {}) } });
  return { status: r.status, body: await r.json() };
}
const signIn = async (who) => (await call('POST', '/api/session', null, { idToken: who })).body.token;
const me = async (t) => { const r = await call('GET', '/api/me', t); return r.status === 200 ? 200 : r.body.error; };
const unusedFor = (token, days) => pool.query(`UPDATE sessions SET last_used = now() - make_interval(days => $2) WHERE token_hash = $1`, [hash(token), days]);
const pushes = async (who) => (await pool.query('SELECT token FROM push_tokens WHERE user_id = $1 ORDER BY 1', [`google:${who}`])).rows.map((r) => r.token);
const addPush = (t, token) => call('PUT', '/api/push-token', t, { token, platform: 'android', lang: 'en' });

test('signing out ends that phone only, with its pushes', async () => {
  const [a, b, other] = [await signIn('ann'), await signIn('ann'), await signIn('bob')];
  for (const [t, p] of [[a, 'push-token-a'.repeat(4)], [b, 'push-token-b'.repeat(4)], [other, 'push-token-o'.repeat(4)]]) assert.equal((await addPush(t, p)).status, 200);
  // Someone else's push token is left alone.
  assert.equal((await call('POST', '/api/session/end', other, { pushToken: 'push-token-b'.repeat(4) })).status, 200);
  assert.equal((await call('POST', '/api/session/end', a, { pushToken: 'push-token-a'.repeat(4) })).body.ok, true);
  assert.equal(await me(a), 'no_session');
  assert.equal(await me(b), 200);
  assert.deepEqual(await pushes('ann'), ['push-token-b'.repeat(4)]);
  // Asked again (the first answer got lost): 401, nothing else happens.
  assert.equal((await call('POST', '/api/session/end', a, {})).status, 401);
  assert.equal((await call('POST', '/api/session/end', null, {})).status, 401);
  assert.equal(await me(b), 200);
});

test('signing out everywhere: the other phones hear "signed_out"; signing in again works', async () => {
  const [a, b, bob] = [await signIn('cat'), await signIn('cat'), await signIn('bob')];
  await addPush(b, 'push-token-c'.repeat(4));
  assert.equal((await call('POST', '/api/session/end', a, { everywhere: true })).status, 200);
  assert.equal(await me(a), 'no_session');
  assert.equal(await me(b), 'signed_out');
  assert.equal(await me(b), 'signed_out');
  assert.equal((await call('POST', '/api/session/end', b, { everywhere: true })).status, 401);
  assert.equal(await me(bob), 200);
  assert.deepEqual(await pushes('cat'), []);
  assert.equal(await me(await signIn('cat')), 200);
  assert.equal(await me(b), 'signed_out');
});

test('a token unused for over a year stops working; using it keeps it going; the cleanup removes it', async () => {
  const [old, kept] = [await signIn('dan'), await signIn('eve')];
  await addPush(old, 'push-token-d'.repeat(4)); await addPush(kept, 'push-token-e'.repeat(4));
  await unusedFor(kept, IDLE_DAYS - 1);
  assert.equal(await me(kept), 200);
  await unusedFor(old, IDLE_DAYS + 1);
  assert.equal(await me(old), 'no_session');
  assert.equal(await app.sessions.purge(), 1);
  assert.equal(await me(kept), 200);
  assert.deepEqual([await pushes('dan'), (await pushes('eve')).length], [[], 1]);
  assert.equal((await pool.query(`SELECT 1 FROM users WHERE id = 'google:dan'`)).rowCount, 1);
});

test('store reviewers: a shorter time, and one of them never signs out the others', async () => {
  const review = async () => (await call('POST', '/api/auth/review', null, { email: 'r@example.com', password: 'long-enough-password' })).body.token;
  const [a, b, c] = [await review(), await review(), await review()];
  assert.equal((await call('POST', '/api/session/end', a, { everywhere: true })).status, 200);
  assert.equal(await me(a), 'no_session');
  assert.equal(await me(b), 200);
  await unusedFor(c, REVIEW_IDLE_DAYS + 1);
  assert.equal(await me(c), 'no_session');
});
