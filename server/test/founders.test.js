import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import zlib from 'node:zlib';
import pg from 'pg';
import http from 'node:http';
import { createApp, migrate } from '../server.js';
import { attributeSignup, founderProgress, recordVerifiedDay, checkRecording, syncBadgeDay, badgeStep } from '../founders.js';

const boxes = new Map([['poiana-brasov', [45.565,25.52,45.61,25.58]]]);
const start = Math.floor(Date.now()/1000) - 400;
/** Laps on the same piste: 31 fixes down, then a lift back to the top. */
const laps = (n, drop, climb = drop) => ({
  points: Array.from({ length: n * 31 }, (_, k) => {
    const lap = Math.floor(k / 31), i = k % 31;
    return { time: start + lap*110 + 3*i, altitude: 1800 - lap*(drop - climb) - drop/30*i,
      coordinate: { latitude: 45.57 + 0.00015*i, longitude: 25.55 + Math.sin(k)*0.00002 } };
  }),
  segments: Array.from({ length: n }, (_, lap) => ({ kind: 'SKIING', startIndex: lap*31, endIndex: lap*31 + 30 })),
});
const recording = { id: 'day', source: 'RECORDED', resortId: 'poiana-brasov', ...laps(3, 120) };

test('sync requires genuine downhill motion in a ski area, independent of the sharing setting', () => {
  const check = changes => checkRecording({ ...recording, ...changes }, boxes, start+300);
  assert.equal(check({}), 'qualified');
  assert.equal(check({ resortId: null }), 'qualified');
  for (const source of ['GPX', 'SKIZ', null]) assert.equal(check({ source }), 'source');
  for (const flag of ['replay','demo','simulated','synthetic']) assert.equal(check({ [flag]: true }), 'simulation');
  assert.equal(check({ importedAt: start }), 'source');
  assert.equal(check({ points: recording.points.map(p => ({ ...p, coordinate: { ...p.coordinate, longitude: 25.55 } })) }), 'simulation');
  assert.equal(check({ segments: [] }), 'motion');
  assert.equal(check({ segments: [...recording.segments, ...recording.segments] }), 'segments');
  assert.equal(check({ points: recording.points.map(p => ({ ...p, altitude: 1500 })) }), 'motion');
  assert.equal(check({ points: recording.points.map(p => ({ ...p, time: p.time+500 })) }), 'time');
  assert.equal(check({ points: recording.points.map(p => ({ ...p, coordinate: { ...p.coordinate, longitude: 0 } })) }), 'motion');
});

test('a day needs three runs and 300 m of descent in all', () => {
  const check = (...args) => checkRecording({ ...recording, ...laps(...args) }, boxes, start+400);
  assert.equal(check(3, 101), 'qualified');
  assert.equal(check(3, 99), 'short_day');
  assert.equal(check(2, 200), 'short_day');
  // One long descent with two stops on the way is a single run.
  assert.equal(check(3, 120, 0), 'short_day');
});

test('sync diagnostics contain reasons and timing without track or account details', async t => {
  const events = [];
  t.mock.method(console, 'log', line => events.push(JSON.parse(line)));
  await syncBadgeDay(null, 'private-account', { ...recording, source: 'GPX' }, boxes, start+300);
  assert.equal(events.length, 1);
  assert.deepEqual(events[0], { category: 'founders', event: 'sync_checked', reason: 'source', ms: events[0].ms });
  assert.ok(Number.isFinite(events[0].ms));
});

const url = process.env.TEST_DATABASE_URL;
test('founder attribution, activation, sequential awards and the final slot', { skip: !url }, async t => {
  const schema = 'founder_test_' + process.pid;
  const pool = new pg.Pool({ connectionString: url, options: '-c search_path=' + schema });
  await pool.query('CREATE SCHEMA ' + schema);
  t.after(async () => { await pool.query('DROP SCHEMA ' + schema + ' CASCADE'); await pool.end(); });
  await migrate(pool);
  const user = id => pool.query('INSERT INTO users (id,name) VALUES ($1,$1)', [id]);
  const progress = id => founderProgress(pool, id);
  const day = (id, d) => recordVerifiedDay(pool, id, '2026-12-0' + d);
  await user('existing');
  async function prepare(id) {
    await user(id);
    await pool.query("INSERT INTO invites(id,from_id,expires_at) VALUES ($1,$1,extract(epoch FROM now()) + 600)", [id]);
    for (const n of [1,2,3]) {
      await user(id + n);
      assert.equal(await attributeSignup(pool, id + n, id), true);
    }
    await Promise.all([day(id,1), day(id,2), day(id,3), day(id,3)]);
    assert.deepEqual(await progress(id), { days:3, activated:0, badge:null, earnedOn:null, lifetime:false, remaining:10000 });
  }
  await prepare('a');
  await prepare('b');
  await prepare('c');
  assert.equal(await attributeSignup(pool, 'existing', 'a'), false);
  assert.equal(await attributeSignup(pool, 'a', 'a'), false);
  assert.equal(await attributeSignup(pool, 'c1', 'a'), false);
  await user('review:play');
  assert.equal(await attributeSignup(pool, 'review:play', 'a'), false);
  await day('a1', 1);
  await day('a1', 2);
  assert.equal((await progress('a')).activated, 1);
  await Promise.all([day('a2',1), day('a3',1), day('a3',1)]);
  const earnedOn = (await progress('a')).earnedOn;
  assert.match(earnedOn, /^\d{4}-\d{2}-\d{2}$/);
  assert.deepEqual(await progress('a'), { days:3, activated:3, badge:37, earnedOn, lifetime:true, remaining:9999 });
  const app = createApp({ pool, backupStore: { async put() {}, async list() { return []; } }, verify: async token => ({ id: token === 'new' ? 'new' : 'a', name: 'Founder' }),
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 } });
  const server = http.createServer(app);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const base = 'http://127.0.0.1:' + server.address().port + '/api';
  const endpoint = base + '/founders/progress?user_id=b';
  assert.equal((await fetch(endpoint)).status, 401);
  const session = await fetch(base + '/session', { method: 'POST', body: JSON.stringify({ idToken: 'test' }) });
  const { token } = await session.json();
  const response = await fetch(endpoint, { headers: { authorization: 'Bearer ' + token } });
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), await progress('a'));
  const headers = { authorization: 'Bearer ' + token };
  const catalog = await (await fetch(base + '/badges', { headers })).json();
  assert.equal(catalog.badges[0].badge, 37);
  assert.equal(catalog.badges[0].earnedOn, earnedOn);
  const share = id => fetch(base + '/badges/share', { method: 'POST', headers, body: JSON.stringify({ id }) });
  assert.equal((await share('b')).status, 404);
  assert.equal((await share('a')).status, 200);
  const signup = await fetch(base + '/session', { method: 'POST', body: JSON.stringify({ idToken: 'new' }) });
  const auth = { authorization: 'Bearer ' + (await signup.json()).token };
  const joined = await fetch(base + '/invites/a/accept', { method: 'POST', headers: auth });
  assert.equal(joined.status, 200);
  assert.equal((await progress('a')).activated, 3);
  const upload = async (data, enabled = true) => {
    const response = await fetch(base + '/backup/days/' + data.id + '/1-2-00000000', {
      method: 'PUT', headers: enabled ? { ...auth, 'x-pistio-badges': '1' } : auth,
      body: zlib.deflateRawSync(JSON.stringify(data))
    });
    assert.equal(response.status, 200);
  };
  await upload(recording);
  assert.equal((await progress('new')).days, 0);
  await pool.query("UPDATE users SET created_at = now() - interval '2 days' WHERE id='new'");
  await upload(recording, false);
  await upload({ ...recording, source: 'GPX' });
  assert.equal((await progress('new')).days, 0);
  await upload(recording);
  await upload({ ...recording, id: 'another' });
  await user('duplicate');
  await pool.query("UPDATE users SET created_at = now() - interval '2 days' WHERE id='duplicate'");
  await syncBadgeDay(pool, 'duplicate', recording, boxes, start+300);
  assert.equal((await progress('duplicate')).days, 0);
  await upload({ ...recording, points: recording.points.map(p => ({ ...p, time: p.time - 86400 })) });
  assert.equal((await progress('new')).days, 1);
  assert.equal((await pool.query("SELECT share_id FROM founder_referrals WHERE skier='new'")).rows[0].share_id, 'a');
  assert.equal((await progress('a')).activated, 4);
  const reports = await pool.query(readFileSync(new URL('../reports/badges.sql', import.meta.url), 'utf8'));
  assert.equal(reports[1].rows[0].activated_link_pct, '100.00');
  assert.equal(reports[0].rows[0].kind, 'founding_skier');
  await migrate(pool); // a restart keeps the count and the numbers
  await pool.query('UPDATE founder_counter SET issued = 9999');
  await Promise.all(['b1','b2','b3','c1','c2','c3'].map(id => day(id,1)));
  const pair = await Promise.all(['b','c'].map(progress));
  assert.equal(pair.filter(p => p.lifetime).length, 1);
  assert.equal(pair.find(p => p.lifetime).badge, 10036);
  assert.equal((await progress('a')).remaining, 0);
  await pool.query("DELETE FROM users WHERE id='a1'");
  assert.equal((await progress('a')).badge, 37);
});

test('a badge step is tried twice and never throws', async t => {
  const events = [];
  t.mock.method(console, 'log', line => events.push(JSON.parse(line)));
  let calls = 0;
  assert.equal(await badgeStep('day', async () => { if (++calls === 1) throw Object.assign(new Error('private detail'), { code: '40P01' }); return 'done'; }), 'done');
  assert.deepEqual(events, [{ category: 'founders', event: 'step_failed', step: 'day', attempt: 1, code: '40P01' }]);
  calls = 0;
  assert.equal(await badgeStep('day', async () => { calls++; throw new Error('down'); }), undefined);
  assert.equal(calls, 2);
});

test('badges failing never fails an accepted invite or a stored backup', { skip: !url }, async t => {
  const schema = 'founder_down_' + process.pid;
  const pool = new pg.Pool({ connectionString: url, options: '-c search_path=' + schema });
  await pool.query('CREATE SCHEMA ' + schema);
  t.after(async () => { await pool.query('DROP SCHEMA ' + schema + ' CASCADE'); await pool.end(); });
  await migrate(pool);
  const stored = [];
  const app = createApp({ pool, backupStore: { async put(key) { stored.push(key); }, async list() { return []; } }, verify: async token => ({ id: token, name: token }),
    dayStartTiming: { sweepMs: 0 }, versionTiming: { sweepMs: 0 }, reengageTiming: { sweepMs: 0 } });
  const server = http.createServer(app);
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const base = 'http://127.0.0.1:' + server.address().port + '/api';
  await pool.query("INSERT INTO users (id,name) VALUES ('host','host')");
  await pool.query("INSERT INTO invites(id,from_id,expires_at) VALUES ('link','host',extract(epoch FROM now()) + 600)");
  const { token } = await (await fetch(base + '/session', { method: 'POST', body: JSON.stringify({ idToken: 'guest' }) })).json();
  const headers = { authorization: 'Bearer ' + token };
  await pool.query('ALTER TABLE founder_referrals RENAME TO broken_referrals');

  const accepted = await fetch(base + '/invites/link/accept', { method: 'POST', headers });
  assert.equal(accepted.status, 200);
  assert.equal((await accepted.json()).joined, true);
  assert.equal((await pool.query('SELECT 1 FROM friendships')).rowCount, 2);

  const upload = await fetch(base + '/backup/days/day/1-2-00000000', { method: 'PUT',
    headers: { ...headers, 'x-pistio-badges': '1' }, body: zlib.deflateRawSync(JSON.stringify(recording)) });
  assert.equal(upload.status, 200);
  assert.equal(stored.length, 1);
});
