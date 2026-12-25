import test from 'node:test';
import assert from 'node:assert/strict';
import { every, untilTomorrow } from '../jobs.js';
import { sendEach } from '../push.js';

const quiet = { error() {} };
const settle = async () => { for (let i = 0; i < 5; i++) await Promise.resolve(); };

test('a job runs right away or after its wait, then every so often, and a failure does not stop it', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  const errors = [];
  let now = 0; let later = 0;
  every(1000, 'now', () => { now++; throw new Error('no'); }, { first: 0, log: { error: (...a) => errors.push(a.join(' ')) } });
  every(1000, 'later', () => { later++; }, { log: quiet });
  assert.deepEqual([now, later], [1, 0]);
  await settle(); t.mock.timers.tick(1000); await settle(); t.mock.timers.tick(1000);
  assert.deepEqual([now, later], [3, 2]);
  assert.equal(errors[0], 'now: no');
});

test('a job still going is not started twice', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  let runs = 0; let finish;
  every(1000, 'slow', () => { runs++; return new Promise((r) => { finish = r; }); }, { first: 0 });
  t.mock.timers.tick(3000);
  assert.equal(runs, 1);
  finish(); await settle(); t.mock.timers.tick(1000);
  assert.equal(runs, 2);
});

test('a job can work out its own next time', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  let runs = 0;
  every(() => 500, 'midnight', () => { runs++; }, { first: 0 });
  await settle(); t.mock.timers.tick(500);
  assert.equal(runs, 2);
  assert.equal(untilTomorrow(new Date('2026-12-24T23:05:00Z')), 3600 * 1000);
  assert.equal(untilTomorrow(new Date('2026-12-24T00:01:00Z')), (24 * 60 + 4) * 60 * 1000);
});

test('one notice to someone\'s phones: each language once, phones that are gone forgotten', async () => {
  const sent = []; const deleted = [];
  const push = { send: async (to, msg) => { sent.push([to.map((x) => x.token), msg]); return { sent: 1, gone: to.filter((x) => x.old).map((x) => x.token), skipped: 0 }; } };
  const q = async (sql, params) => { deleted.push(params[0]); };
  const out = await sendEach(q, push, [{ token: 'a', lang: 'ro' }, { token: 'b' }, { token: 'c', lang: 'en', old: true }], (lang) => lang);
  assert.deepEqual(sent, [[['a'], 'ro'], [['b', 'c'], 'en']]);
  assert.deepEqual(deleted, [['c']]);
  assert.deepEqual(out, { sent: 2, gone: ['c'], skipped: 0, failed: 0 });
  assert.equal((await sendEach(q, push, [], () => assert.fail())).sent, 0);
});
