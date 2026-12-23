import test from 'node:test';
import assert from 'node:assert/strict';
import pg from 'pg';
import { migrate } from '../server.js';
import { overviewReport, overviewRollup } from '../overview.js';

const url = process.env.TEST_DATABASE_URL;
test('overview: skiers apart from store robots, test accounts never, totals only', { skip: !url }, async (t) => {
  const pool = new pg.Pool({ connectionString: url });
  t.after(() => pool.end());
  await migrate(pool);
  const q = (sql, args) => pool.query(sql, args);
  assert.equal((await overviewReport(q)()).skiers, 0, 'an empty database answers too');

  const user = async (id, hoursAgo, lastHoursAgo = hoursAgo) => {
    await q(`INSERT INTO users (id, name, created_at, updated_at) VALUES ($1, 'Secret Name', now() - $2 * interval '1 hour', now() - $2 * interval '1 hour')`, [id, hoursAgo]);
    await q(`INSERT INTO sessions (token_hash, user_id, created_at, last_used) VALUES ($1, $1, now(), now() - $2 * interval '1 hour')`, [id, lastHoursAgo]);
  };
  const log = (id, hoursAgo, category, event, build = '40', platform = 'ios') => q(`INSERT INTO logs (ts, user_id, device_id, platform, build, category, event)
    VALUES (now() - $2 * interval '1 hour', $1, $1, $5, $6, $3, $4)`, [id, hoursAgo, category, event, platform, build]);
  await user('google:1', 240, 0); await log('google:1', 0, 'app', 'foreground', '44'); await log('google:1', 50, 'ui', 'screen');
  await user('google:2', 100, 30); await log('google:2', 30, 'presence', 'access'); // only checked in from the background
  await user('google:3', 100); await q(`INSERT INTO friendships (user_id, friend_id, since) VALUES ('google:3', 'google:1', 0), ('google:1', 'google:3', 0)`);
  await user('google:4', 90); await log('google:4', 89.9, 'app', 'foreground', '36', 'android'); // a robot: ten minutes, never again
  await user('google:5', 0); // too new to tell
  await user('review:play', 200, 0); await log('review:play', 0, 'app', 'foreground');
  await user('google:pistio-test-a', 30, 0); await log('google:pistio-test-a', 0, 'crash', 'previous_run');
  await q(`INSERT INTO app_builds VALUES ('appstore', '1.0.7', 42, 'x', 0), ('testflight', '1.0.8', 46, 'x', 0)`);
  await q(`INSERT INTO ski_visits (user_id, area, area_name, lat, lon, day, season, first_at)
    VALUES ('google:1', 'a', 'Sinaia', 1, 1, to_char(now() AT TIME ZONE 'Europe/Bucharest', 'YYYY-MM-DD'), '26', extract(epoch FROM now()))`);
  await overviewRollup(pool); await overviewRollup(pool);

  const o = await overviewReport(q)();
  assert.deepEqual([o.skiers, o.once, o.new7, o.before7], [4, 1, 3, 1]);
  assert.deepEqual(o.opened, { today: 1, week: 1, silent: 2 });
  assert.equal(o.days.reduce((n, d) => n + d.skiers, 0), 4);
  assert.equal(o.days.reduce((n, d) => n + d.once, 0), 1);
  assert.equal(o.days.at(-1).opened, 1);
  assert.equal(o.days.reduce((n, d) => n + d.opened, 0), 2, 'today and the screen two days ago');
  assert.deepEqual(o.doing, { friend: 2, group: 0, push: 0, skied: 1 });
  assert.deepEqual(o.phones, [{ platform: 'ios', version: '1.0.7', build: 42, skiers: 2, current: 1 }]);
  assert.deepEqual(o.snow, { today: 1, skiers: 1, days: 1, resorts: [{ name: 'Sinaia', skiers: 1, days: 1 }] });
  assert.equal(o.crashes.crashes, 0, 'a crash on a test phone is not a skier’s');
  for (const event of ['previous_run', 'metrickit']) await q(`INSERT INTO logs (ts, user_id, device_id, platform, build, category, event) VALUES (date_trunc('minute', now()), 'google:1', 'p', 'ios', '39', 'crash', $1)`, [event]);
  assert.deepEqual((await overviewReport(q)()).crashes, { crashes: 1, phones: 1, build: 39 }, 'one crash, told twice');
  assert.doesNotMatch(JSON.stringify(o), /Secret|google:/);
});
