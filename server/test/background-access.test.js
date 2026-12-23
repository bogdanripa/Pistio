import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import pg from 'pg';

const sql = readFileSync(new URL('../reports/background-access.sql', import.meta.url), 'utf8');
const url = process.env.TEST_DATABASE_URL;

test('background access uses latest evidence per active account and platform', { skip: !url }, async () => {
  const db = new pg.Client({ connectionString: url });
  await db.connect();
  try {
    await db.query(`CREATE TEMP TABLE logs (id serial, ts timestamptz, user_id text,
      platform text, category text, event text, data jsonb, device_id text)`);
    await db.query(`CREATE TEMP TABLE account_kinds AS SELECT x AS id, 'skier' AS kind FROM unnest(ARRAY['a','b','c','d','e','f','inactive']) x`);
    async function log(user, platform, event = 'screen', data = {}, hours = 1, device = 'phone') {
      await db.query(`INSERT INTO logs (ts,user_id,platform,category,event,data,device_id)
        VALUES (now() - $1 * interval '1 hour',$2,$3,$4,$5,$6,$7)`,
        [hours, user, platform, event === 'screen' ? 'ui' : 'presence', event, JSON.stringify(data), device]);
    }
    await log('a', 'ios');
    await log('a', 'ios', 'screen', {}, 2, 'tablet');
    await log('a', 'ios', 'off', { always: true });
    await log('a', 'ios', 'armed', {}, 2, 'tablet');
    await log('b', 'ios');
    await log('b', 'ios', 'armed');
    await log('c', 'ios');
    await log('c', 'ios', 'off', { always: false }, 169);
    await log(null, 'ios');
    await log('robot', 'ios'); // not a skier: left out
    await log('inactive', 'ios', 'armed');
    for (const user of ['a', 'd', 'e', 'f']) await log(user, 'android');
    await log('a', 'android', 'refresh', { on: false, background: false });
    await log('d', 'android', 'refresh', { on: true });
    await log('e', 'android', 'refresh', { on: false });
    await log('f', 'android', 'refresh', { on: false, background: 'false' });

    const { rows } = await db.query(sql);
    assert.deepEqual(rows.map(row => Object.values(row).slice(0, 11).map(String)), [
      ['android', '4', '2', '50.0', '1', '25.0', '1', '2', '1', '3', '0'],
      ['ios', '3', '2', '66.7', '2', '66.7', '0', '1', '1', '1', '1'],
    ]);
    await log('a', 'ios', 'access', { background: 'granted', monitoring: true }, 4);
    await log('a', 'ios', 'access', {
      background: 'unknown', monitoring: false, notifications: 'provisional',
      autoStart: true, reminders: false, arrival: true,
    }, 3);
    const ios = (await db.query(sql)).rows.find(row => row.platform === 'ios');
    assert.equal(Number(ios.unknown_users), 2);
    assert.equal(Number(ios.snapshots), 1);
    assert.equal(Number(ios.auto_start), 1);
    assert.equal(Number(ios.reminders), 0);
    assert.equal(Number(ios.arrival), 1);
    assert.equal(Number(ios.notifications_granted), 0);
    assert.equal(Number(ios.notifications_provisional), 1);
  } finally {
    await db.end();
  }
});
