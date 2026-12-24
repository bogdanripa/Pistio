// "Report a problem" and map corrections: stored once, emailed to the admin, gone after a year. Against a real
// Postgres: TEST_DATABASE_URL=postgres://... npm test
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import pg from 'pg';
import { createApp, migrate } from '../server.js';
import { createRateLimiter } from '../testflight.js';
import { problemRoutes, PROBLEM_RETENTION_S } from '../problems.js';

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
    dayStartTiming: { sweepMs: 0 }, env: {}, problemLimit: createRateLimiter({ max: 5, windowMs: 3600 * 1000 }),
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
const report = (id, more = {}) => ({ id, kind: 'DANGER', text: 'rock on the slope', at: 1000, area: 'madonna', wayId: 'w1', lat: 46.2, lon: 10.8, client: 'ios 1.0.7', ...more });

test('a report is stored once, however often the phone sends it', async () => {
  const t = await signIn('ana');
  assert.equal((await call('POST', '/api/problems', null, report('report-0001'))).status, 401);
  for (let i = 0; i < 2; i++) assert.deepEqual((await call('POST', '/api/problems', t, report('report-0001'))).body, { ok: true });
  const { rows } = await pool.query('SELECT * FROM problem_reports');
  assert.equal(rows.length, 1);
  assert.equal(rows[0].user_id, 'google:ana');
  assert.equal(rows[0].text, 'rock on the slope');
  assert.equal(rows[0].lat, 46.2);
});

test('a missing slope comes with the line its skier drew, and a broken line is left out', async () => {
  const t = await signIn('eva');
  await call('POST', '/api/problems', t, report('report-line1', { kind: 'MAP_WRONG', line: [[46.2, 10.8], [46.1999999, 10.81]] }));
  await call('POST', '/api/problems', t, report('report-line2', { kind: 'MAP_WRONG', line: [[46.2, 10.8], ['x', 200]] }));
  const { rows } = await pool.query(`SELECT line FROM problem_reports WHERE id LIKE 'report-line%' ORDER BY id`);
  assert.deepEqual(rows.map((r) => r.line), [[[46.2, 10.8], [46.2, 10.81]], null]);
});

test('nonsense is refused, too many wait, and odd extras are left out', async () => {
  const t = await signIn('dan');
  assert.equal((await call('POST', '/api/problems', t, report('x'))).status, 400);
  assert.equal((await call('POST', '/api/problems', t, report('report-0002', { kind: 'NOPE' }))).status, 400);
  assert.equal((await call('POST', '/api/problems', t, report('report-0003', { text: 7, lat: 'a', lon: 999 }))).status, 200);
  const { rows: [r] } = await pool.query(`SELECT * FROM problem_reports WHERE id = 'report-0003'`);
  assert.deepEqual([r.text, r.lat, r.lon], ['', null, null]);
  for (let i = 4; i < 8; i++) await call('POST', '/api/problems', t, report(`report-000${i}`));
  assert.equal((await call('POST', '/api/problems', t, report('report-0009'))).status, 429);
});

test('reports go after a year, and with the account', async () => {
  await pool.query(`UPDATE problem_reports SET created_at = $1 WHERE id = 'report-0003'`, [Date.now() / 1000 - PROBLEM_RETENTION_S - 60]);
  await handle.problems.purge();
  assert.equal((await pool.query(`SELECT 1 FROM problem_reports WHERE id = 'report-0003'`)).rowCount, 0);
  await pool.query(`DELETE FROM users WHERE id = 'google:ana'`);
  assert.equal((await pool.query(`SELECT 1 FROM problem_reports WHERE user_id = 'google:ana'`)).rowCount, 0);
});

test('the admin gets one email per new report, without the position; store reviewers send none', async () => {
  const mails = [];
  let stored = 1;
  const { routes } = problemRoutes({
    q: async () => ({ rowCount: stored }), HttpError: Error, readJson: async (r) => r.body, now: () => 2000, limit: () => true,
    str: (v, max) => (typeof v === 'string' && v.trim() ? v.trim().slice(0, max) : null), log: { log: () => {} },
    notifyAdmin: async (text) => { mails.push(text); },
  });
  const post = (me) => routes['POST /api/problems']({ body: report('report-0001') }, me);
  await post('google:ana');
  assert.equal(mails.length, 1);
  assert.match(mails[0], /DANGER/); assert.match(mails[0], /rock on the slope/); assert.doesNotMatch(mails[0], /46\.2/);
  await post('review:apple');
  stored = 0; await post('google:ana');
  assert.equal(mails.length, 1);
});
