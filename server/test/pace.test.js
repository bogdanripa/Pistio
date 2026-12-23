// The median skier: who counts, when it is worked out again, what sharing off does. Against a real Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { cleanPace, paceReference, REFRESH_S, RETENTION_S } from '../pace.js';

const url = process.env.TEST_DATABASE_URL;
let pool, server, base, handle;
const verify = async (t) => { const [sub, name] = t.split('|'); return { id: `google:${sub}`, name, email: null }; };

before(async () => {
  pool = new pg.Pool({ connectionString: url });
  await pool.query('DROP SCHEMA public CASCADE; CREATE SCHEMA public;');
  await migrate(pool);
  await migrate(pool);
  handle = createApp({
    pool, verify, overpass: { get: async () => ({ body: '{}', cache: 'hit' }), warm: async () => {} },
    dayStartTiming: { sweepMs: 0 }, env: {},
  });
  server = http.createServer(handle);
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
const signIn = async (sub) => (await call('POST', '/api/session', null, { idToken: `${sub}|${sub}` })).body.token;
const pace = (speed, seconds = 3600) => ({ pace: { easy: { speed, seconds } } });
const send = async (sub, body) => (await call('POST', '/api/pace', await signIn(sub), body)).body;
const weekLater = () => pool.query('UPDATE pace_reference SET computed_at = computed_at - $1', [REFRESH_S + 1]);

test('only sane speeds with enough skiing behind them are kept', () => {
  assert.deepEqual(cleanPace({
    easy: { speed: 4.123, seconds: 700 }, intermediate: { speed: 5, seconds: 60 }, advanced: { speed: 300, seconds: 900 },
    flat: { speed: '2', seconds: 900 }, purple: { speed: 4, seconds: 900 }, expert: null,
  }), { easy: 4.12 });
});

test('a median per colour, only from five skiers up', () => {
  const rows = [1, 2, 3, 4, 100].map((v, i) => ({ speeds: { easy: v, ...(i < 4 ? { advanced: v } : {}) } }));
  assert.deepEqual(paceReference(rows), { speeds: { easy: 3 }, skiers: 5 });
  assert.deepEqual(paceReference(rows.slice(1)), { speeds: {}, skiers: 0 });
});

test('the median skier: nothing under five, then once a week; each skier once; off means gone', async () => {
  assert.equal((await call('POST', '/api/pace', null, pace(4))).status, 401);
  for (const [i, v] of [3, 4, 5, 6].entries()) assert.deepEqual((await send(`p${i}`, pace(v))).speeds, {});
  // The fifth skier brings the first median at once, however often they send.
  const first = await send('p4', pace(9));
  assert.deepEqual([first.speeds, first.skiers], [{ easy: 5 }, 5]);
  await send('p4', pace(4.5));
  assert.equal((await pool.query('SELECT 1 FROM skier_pace')).rowCount, 5);
  // Same week: same median. A phone with nothing to say gets it too, and keeps what its owner sent before.
  assert.deepEqual((await send('p4', {})).speeds, { easy: 5 });
  assert.equal((await pool.query('SELECT 1 FROM skier_pace')).rowCount, 5);
  await weekLater();
  assert.deepEqual((await send('p4', {})).speeds, { easy: 4.5 });
  // Sharing switched off: deleted. With four left there's no median once the week is over.
  await send('p0', { pace: {} });
  assert.equal((await pool.query("SELECT 1 FROM skier_pace WHERE user_id = 'google:p0'")).rowCount, 0);
  await weekLater();
  assert.deepEqual((await send('p1', {})).speeds, {});
});

test('store reviewers and test accounts are not counted; an account takes its pace along; a silent year deletes it', async () => {
  await pool.query('DELETE FROM skier_pace');
  await send('pistio-test-a', pace(4));
  assert.equal((await pool.query('SELECT 1 FROM skier_pace')).rowCount, 0);
  await send('q1', pace(4)); await send('q2', pace(4));
  assert.equal((await call('DELETE', '/api/me', await signIn('q1'))).status, 200);
  assert.deepEqual((await pool.query('SELECT user_id FROM skier_pace')).rows, [{ user_id: 'google:q2' }]);
  await handle.pace.purge();
  assert.equal((await pool.query('SELECT 1 FROM skier_pace')).rowCount, 1);
  await pool.query('UPDATE skier_pace SET updated_at = updated_at - $1', [RETENTION_S + 60]);
  await handle.pace.purge();
  assert.equal((await pool.query('SELECT 1 FROM skier_pace')).rowCount, 0);
});
