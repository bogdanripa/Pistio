// The staff's map of skiers: who is live, who is only last seen, and that nothing in it says who. Needs TEST_DATABASE_URL.
import test from 'node:test';
import assert from 'node:assert/strict';
import pg from 'pg';
import { migrate } from '../server.js';
import { resortNames } from '../staff.js';
import { userMapReport } from '../usermap.js';

const url = process.env.TEST_DATABASE_URL;
test('skiers per ski area: live, last seen, not placed, and never who', { skip: !url }, async (t) => {
  const pool = new pg.Pool({ connectionString: url }), q = (sql, args) => pool.query(sql, args);
  t.after(() => pool.end());
  await q('DROP SCHEMA public CASCADE; CREATE SCHEMA public;'); await migrate(pool);
  const report = () => userMapReport(q, resortNames())();
  assert.deepEqual((({ skiers, live, resorts }) => ({ skiers, live, resorts }))(await report()), { skiers: 0, live: 0, resorts: [] });

  const T = Date.now() / 1000, H = 3600, M = 'madonna-di-campiglio', P = 'poiana-brasov';
  const user = (id) => q(`INSERT INTO users (id, name) VALUES ($1, 'Secret Name')`, [id]);
  const at = (id, area, lat, lon, ago, { paused = false, seen = null } = {}) => q('INSERT INTO locations (user_id, area, lat, lon, updated_at, paused, seen_at) VALUES ($1, $2, $3, $4, $5, $6, $7)',
    [id, area, lat, lon, T - ago, paused, seen === null ? null : T - seen]);
  const visit = (id, area, ago) => q(`INSERT INTO ski_visits (user_id, area, lat, lon, day, season, first_at) VALUES ($1, $2, 1, 1, $3, 's', $4)`, [id, area, String(ago), T - ago]);
  const log = (id, category, event, area, data) => q('INSERT INTO logs (ts, user_id, category, event, area, data) VALUES (now(), $1, $2, $3, $4, $5)', [id, category, event, area, data]);
  for (const id of ['live', 'hut', 'old', 'left', 'off', 'logs', 'looked', 'moved', 'stay', 'byplace'].map((x) => `google:${x}`).concat('review:x')) await user(id);
  await at('google:live', M, 46.2371, 10.8262, 60);
  await at('google:hut', M, 46.23, 10.82, 2 * H, { seen: 60 }); // the phone is on a table, but still in touch
  await at('google:old', P, 45.59, 25.55, 5 * H);
  await at('google:left', null, 0, 0, 60); await visit('google:left', P, 30 * H);
  await at('google:off', M, 46.23, 10.82, 60, { paused: true }); await visit('google:off', M, 30 * H);
  await log('google:logs', 'recording', 'day_finished', P, { runs: 4 });
  await log('google:looked', 'explore', 'enter', P, {}); await log('google:looked', 'recording', 'day_finished', P, { runs: 0 });
  await at('google:moved', P, 45.59, 25.55, 90 * H); await visit('google:moved', M, 10 * H); // a newer day elsewhere wins
  await q(`INSERT INTO resort_stays (user_id, token, area, area_name, lat, lon, top_lat, top_lon, tz, seen_at) VALUES ('google:stay', 't', $1, 'x', 1, 1, 1, 1, 'UTC', $2)`, [M, T]);
  await at('google:byplace', null, 46.24, 10.82, 60); // an older build sends no area
  await at('review:x', M, 46.23, 10.82, 60);

  const r = await report();
  assert.deepEqual([r.skiers, r.live, r.seen, r.off, r.unknown], [10, 3, 4, 1, 2]);
  assert.deepEqual(r.resorts.map((x) => [x.name, x.live, x.seen]), [['Madonna di Campiglio', 3, 1], ['Poiana Brașov', 0, 3]]);
  assert.match(r.resorts[1].last, /^\d{4}-\d\d-\d\d$/);
  assert.deepEqual([r.resorts[0].lat, r.resorts[0].lon], [46.24, 10.82], 'the middle of the ski area, not where someone is');
  assert.doesNotMatch(JSON.stringify(r), /Secret|google:|46\.23/);
});
