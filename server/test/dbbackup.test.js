// The nightly copies of the database: what's told, and what's deleted. No Postgres and no R2 needed.
import test from 'node:test';
import assert from 'node:assert/strict';
import { checkCopies, goneKey, untilCheck } from '../dbbackup.js';

const now = Date.parse('2027-02-10T03:00:00Z');
const name = (day) => `db/${day}T0145Z.dump.cms`;
function fake(files) {
  const kept = new Map(Object.entries(files)), told = [];
  const store = { list: async (p) => [...kept].filter(([k]) => k.startsWith(p)).map(([key, size]) => ({ key, size })), del: async (k) => { kept.delete(k); } };
  return { kept, told, run: () => checkCopies({ store, now, notify: async (t) => { told.push(t.split('\n')[0]); } }) };
}

test('a good night says nothing, and only what is over 30 days old goes', async () => {
  const oldMark = goneKey(Date.parse('2027-01-05T10:00:00Z') / 1000, 'a'), mark = goneKey(Date.parse('2027-01-20T10:00:00Z') / 1000, 'b');
  const f = fake({ [name('2027-02-10')]: 100, [name('2027-02-09')]: 100, [name('2027-01-12')]: 90, [name('2027-01-10')]: 90, 'db/notes.txt': 1, 'u/x/days/1': 1, [oldMark]: 0, [mark]: 0 });
  await f.run();
  assert.deepEqual(f.told, []);
  assert.deepEqual([...f.kept.keys()], [name('2027-02-10'), name('2027-02-09'), name('2027-01-12'), 'db/notes.txt', 'u/x/days/1', mark]);
});

test('a missing night is told, and the last copies stay however old they are', async () => {
  const f = fake({ [name('2026-12-30')]: 100, [name('2026-12-29')]: 100 });
  await f.run();
  assert.deepEqual(f.told, ["Last night's database backup is missing"]);
  assert.equal(f.kept.size, 2);
  const none = fake({});
  await none.run();
  assert.deepEqual(none.told, ["Last night's database backup is missing"]);
});

test('a copy half the size is told, and so is R2 not answering', async () => {
  const f = fake({ [name('2027-02-10')]: 40, [name('2027-02-09')]: 100 });
  await f.run();
  assert.deepEqual(f.told, ["Last night's database backup is much smaller"]);
  const told = [];
  await checkCopies({ now, store: { list: async () => { throw new Error('r2 GET 500'); } }, notify: async (t) => told.push(t.split('\n')[0]) });
  assert.deepEqual(told, ["Couldn't check the database backup"]);
});

test('looked at every day at 03:00 UTC', () => {
  assert.equal(untilCheck(new Date('2027-02-10T02:00:00Z')), 3600 * 1000);
  assert.equal(untilCheck(new Date('2027-02-10T03:00:00Z')), 24 * 3600 * 1000);
});
