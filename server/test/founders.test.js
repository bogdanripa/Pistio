import test from 'node:test';
import assert from 'node:assert/strict';
import pg from 'pg';
import http from 'node:http';
import { createApp, migrate } from '../server.js';
import { attributeSignup, founderProgress, recordVerifiedDay } from '../founders.js';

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
    assert.deepEqual(await progress(id), { days:3, activated:0, badge:null, lifetime:false, remaining:10000 });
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
  assert.deepEqual(await progress('a'), { days:3, activated:3, badge:1, lifetime:true, remaining:9999 });
  const app = createApp({ pool, verify: async () => ({ id: 'a', name: 'Founder' }),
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
  await pool.query('UPDATE founder_counter SET issued = 9999');
  await Promise.all(['b1','b2','b3','c1','c2','c3'].map(id => day(id,1)));
  const pair = await Promise.all(['b','c'].map(progress));
  assert.equal(pair.filter(p => p.lifetime).length, 1);
  assert.equal(pair.find(p => p.lifetime).badge, 10000);
  assert.equal((await progress('a')).remaining, 0);
  await pool.query("DELETE FROM users WHERE id='a1'");
  assert.equal((await progress('a')).badge, 1);
});
